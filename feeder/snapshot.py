#!/usr/bin/env python3
"""Lab app feeder: build one JSON snapshot of the lab's state from local files only.

No model, no agent, no API key: this must keep working when every agent is out of tokens.
Sources (read-only): APIPlan pool-state + poll-history + usage-ledger, cship live session files,
and sidur-lab's tier/skill/archive data.

    python3 snapshot.py            # print the snapshot
    python3 snapshot.py --pretty
"""
import json, os, sys, time, glob
from collections import defaultdict
from datetime import datetime

HOME = os.path.expanduser("~")
APIPLAN = os.environ.get("LABAPP_APIPLAN_DIR", f"{HOME}/.apiplan")
CSHIP = os.environ.get("LABAPP_CSHIP_DIR", f"{HOME}/.cship/live")
SIDUR = os.environ.get("LABAPP_SIDUR_DIR", f"{HOME}/Creations/sidur-lab")
RUNWAY_ALERT_H = float(os.environ.get("LABAPP_RUNWAY_ALERT_H", "6"))
LIVE_SESSION_S = 15 * 60          # a session counts as live if its snapshot moved in the last 15 min
BURN_WINDOWS_H = (1, 3)           # short and steadier slope of weekly %
HISTORY_DAYS = 30


def ts(v):
    """Epoch seconds from epoch-ms, epoch-s or ISO-8601."""
    if v is None:
        return None
    if isinstance(v, (int, float)):
        return v / 1000 if v > 1e11 else float(v)
    try:
        return datetime.fromisoformat(str(v).replace("Z", "+00:00")).timestamp()
    except ValueError:
        return None


def read_json(path):
    try:
        with open(path) as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def tail_jsonl(path, since):
    """Rows of a jsonl file newer than `since`, reading only the tail that can contain them."""
    rows = []
    try:
        size = os.path.getsize(path)
    except OSError:
        return rows
    chunk = 1 << 20
    with open(path, "rb") as f:
        start = max(0, size - chunk)
        while True:
            f.seek(start)
            data = f.read(size - start).decode(errors="replace").split("\n")
            if start:
                data = data[1:]               # first line may be partial
            parsed = []
            for line in data:
                try:
                    parsed.append(json.loads(line))
                except ValueError:
                    pass
            first = next((ts(r.get("at") or r.get("ts")) for r in parsed if (r.get("at") or r.get("ts"))), None)
            if start == 0 or (first is not None and first < since):
                rows = parsed
                break
            start = max(0, start - chunk * 4)
    return [r for r in rows if (ts(r.get("at") or r.get("ts")) or 0) >= since]


def slope(points, hours, now):
    """%/hour over the last `hours`, from (t, value) points; None if too little data or a reset happened."""
    pts = [(t, v) for t, v in points if v is not None and now - t <= hours * 3600]
    if len(pts) < 2:
        return None
    (t0, v0), (t1, v1) = pts[0], pts[-1]
    dt = (t1 - t0) / 3600
    if dt < 0.25 or v1 < v0:
        return None
    return round((v1 - v0) / dt, 2)


def accounts(now):
    state = read_json(f"{APIPLAN}/pool-state.json") or {}
    a = (state.get("providers") or {}).get("anthropic") or {}
    usage = a.get("usage") or {}
    capped = a.get("capped") or {}
    hist = tail_jsonl(f"{APIPLAN}/poll-history.jsonl", now - HISTORY_DAYS * 86400)
    series = defaultdict(list)
    real = {}
    for r in hist:
        if r.get("provider") != "anthropic" or not r.get("label"):
            continue
        t = ts(r.get("at"))
        series[r["label"]].append((t, r.get("seven_day"), r.get("five_hour")))
        real[r["label"]] = r.get("acct") or r["label"]
    out = []
    for label in sorted(set(usage) | set(series)):
        u = usage.get(label, {})
        pts = sorted(series.get(label, []))
        week = [(t, s) for t, s, _ in pts]
        five = [(t, f) for t, _, f in pts]
        burn = {f"{h}h": slope(week, h, now) for h in BURN_WINDOWS_H}
        pct = u.get("seven_day")
        reset = ts(u.get("seven_day_resets_at"))
        rate = burn["1h"] if burn["1h"] is not None else burn["3h"]
        full_in_h = round((100 - pct) / rate, 1) if (pct is not None and rate) else None
        out.append({
            "label": label,
            "account": real.get(label, label),
            "active": label == a.get("active"),
            "weekly_pct": pct,
            "weekly_resets_at": reset,
            "five_hour_pct": u.get("five_hour"),
            "capped_until": ts(capped.get(label)),
            "burn_pct_per_h": burn,
            "full_in_h": full_in_h,
            "full_before_reset": (full_in_h is not None and reset is not None and now + full_in_h * 3600 < reset),
            "sampled_at": ts(u.get("at")),
            "history": [[int(t), s] for t, s in week[:: max(1, len(week) // 400)]],  # ≤ ~400 points
            "five_hour_coverage": round(sum(1 for _, f in five if f is not None) / len(five), 2) if five else None,
        })
    return out, a.get("active"), ts(a.get("switched_at"))


def pool(accts, now):
    """Remaining capacity across distinct real accounts, in account-percent, and the hours it lasts at the current burn."""
    seen, left, burn = set(), 0.0, 0.0
    for x in accts:
        if x["account"] in seen or x["weekly_pct"] is None:
            continue
        seen.add(x["account"])
        if not (x["capped_until"] and x["capped_until"] > now):
            left += max(0, 100 - x["weekly_pct"])
        b = x["burn_pct_per_h"]["1h"] if x["burn_pct_per_h"]["1h"] is not None else x["burn_pct_per_h"]["3h"]
        burn += b or 0
    next_reset = min((x["capped_until"] for x in accts if x["capped_until"] and x["capped_until"] > now), default=None)
    return {
        "accounts": len(seen),
        "capped": sum(1 for x in accts if x["capped_until"] and x["capped_until"] > now),
        "left_pct": round(left, 1),
        "burn_pct_per_h": round(burn, 2),
        "runway_h": round(left / burn, 1) if burn > 0 else None,
        "next_reset_at": next_reset,
    }


def spend(now):
    rows = tail_jsonl(f"{APIPLAN}/usage-ledger.jsonl", now - 7 * 86400)
    day0 = datetime.fromtimestamp(now).replace(hour=0, minute=0, second=0, microsecond=0).timestamp()
    today = hour = week = 0.0
    by_model = defaultdict(float)
    for r in rows:
        t = ts(r.get("ts")) or 0
        c = float(r.get("cost_usd") or 0)
        week += c
        if t >= day0:
            today += c
            by_model[r.get("model") or "?"] += c
        if t >= now - 3600:
            hour += c
    return {"today_usd": round(today, 2), "last_hour_usd": round(hour, 2), "week_usd": round(week, 2),
            "today_by_model": {k: round(v, 2) for k, v in sorted(by_model.items(), key=lambda kv: -kv[1])},
            "source": "apiplan usage-ledger (requests routed through APIPlan only)"}


def sessions(now):
    out = []
    for f in glob.glob(f"{CSHIP}/*.json"):
        try:
            if now - os.path.getmtime(f) > LIVE_SESSION_S:
                continue
        except OSError:
            continue
        d = read_json(f)
        if not d:
            continue
        cw = d.get("context_window") or {}
        out.append({
            "id": (d.get("session_id") or "")[:8],
            "name": d.get("session_name") or "",
            "model": (d.get("model") or {}).get("display_name"),
            "effort": d.get("_effort_label") or (d.get("effort") or {}).get("level"),
            "ctx_pct": cw.get("used_percentage"),
            "cost_usd": round(float((d.get("cost") or {}).get("total_cost_usd") or 0), 2),
            "seen_at": ts(d.get("_captured_at")) or os.path.getmtime(f),
        })
    out.sort(key=lambda s: -s["cost_usd"])
    return out


def system():
    items = (read_json(f"{SIDUR}/notes/tier-drilldown-v1/items.json") or {}).get("items") or []
    counts = defaultdict(lambda: [0] * 5)
    for d in items:
        t = d.get("tier", "")
        if t[:1] == "T" and t[1:].isdigit() and 1 <= int(t[1:]) <= 5:
            counts[d["category"]][int(t[1:]) - 1] += 1
    manifest = read_json(f"{SIDUR}/notes/archive-t4t5/manifest.json") or {}
    live = os.path.expanduser("~/.claude/skills")
    return {"tiers_snapshot": "2026-11-28", "tier_counts": dict(counts),
            "skills_live": len([n for n in os.listdir(live) if not n.startswith(".")]) if os.path.isdir(live) else None,
            "skills_archived": len(manifest.get("moved") or []), "archived_on": manifest.get("created")}


def alerts(acc, pl, now, src_age):
    a = []
    if pl["capped"]:
        a.append({"level": "warn", "text": f"{pl['capped']} מתוך {pl['accounts']} חשבונות מלאים לשבוע"})
    if pl["runway_h"] is not None and pl["runway_h"] < RUNWAY_ALERT_H:
        a.append({"level": "bad", "text": f"נשארו פחות מ־{RUNWAY_ALERT_H:g} שעות בקצב הנוכחי"})
    for x in acc:
        if x["active"] and x["full_before_reset"]:
            a.append({"level": "warn", "text": f"{x['label']} יתמלא לפני האיפוס"})
    if src_age is not None and src_age > 20 * 60:
        a.append({"level": "bad", "text": f"נתוני APIPlan לא התעדכנו {int(src_age // 60)} דקות"})
    return a


def snapshot(now=None):
    now = now or time.time()
    acc, active, switched = accounts(now)
    pl = pool(acc, now)
    try:
        src_age = now - os.path.getmtime(f"{APIPLAN}/pool-state.json")
    except OSError:
        src_age = None
    return {
        "v": 1,
        "generated_at": now,
        "source_age_s": round(src_age) if src_age is not None else None,
        "active_account": active,
        "switched_at": switched,
        "pool": pl,
        "accounts": acc,
        "spend": spend(now),
        "sessions": sessions(now),
        "system": system(),
        "alerts": alerts(acc, pl, now, src_age),
    }


if __name__ == "__main__":
    json.dump(snapshot(), sys.stdout, ensure_ascii=False, indent=1 if "--pretty" in sys.argv else None)
    sys.stdout.write("\n")
