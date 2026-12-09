#!/usr/bin/env python3
"""Feeder test on a synthetic fixture (no real accounts, costs or sessions). Runs in CI and locally."""
import os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
FX = os.path.join(HERE, "fixture")
os.environ.update(LABAPP_APIPLAN_DIR=f"{FX}/apiplan", LABAPP_CSHIP_DIR=f"{FX}/cship", LABAPP_SIDUR_DIR=f"{FX}/sidur")
sys.path.insert(0, os.path.dirname(HERE))
import snapshot  # noqa: E402

snapshot.LIVE_SESSION_S = 10 ** 9          # fixture files are old; count them as live
NOW = 1796774400 + 6 * 3600 + 60          # one minute after the last poll
s = snapshot.snapshot(NOW)
fails = []
def check(name, cond):
    print(("PASS " if cond else "FAIL ") + name)
    cond or fails.append(name)

acc = {a["label"]: a for a in s["accounts"]}
check("4 accounts", len(acc) == 4)
check("active is acct-a", s["active_account"] == "acct-a" and acc["acct-a"]["active"])
near = lambda v, want, tol: v is not None and abs(v - want) <= tol
check("acct-a burn 1h ≈ 2 %/h", near(acc["acct-a"]["burn_pct_per_h"]["1h"], 2.0, 0.1))
check("acct-a burn 3h ≈ 2 %/h", near(acc["acct-a"]["burn_pct_per_h"]["3h"], 2.0, 0.1))
check("acct-a full in ≈ 30 h (60% left at 2%/h)", near(acc["acct-a"]["full_in_h"], 30.0, 2.0))
check("2 accounts capped", s["pool"]["capped"] == 2)
check("pool left = 60 + 90 = 150", s["pool"]["left_pct"] == 150.0)
check("pool runway ≈ 150 / 2 = 75 h", near(s["pool"]["runway_h"], 75.0, 4.0))
check("capped acct burn 0", acc["acct-b"]["burn_pct_per_h"]["1h"] == 0.0)
check("5h unknown stays null, not 0", acc["acct-b"]["five_hour_pct"] is None)
check("2 sessions, sorted by cost", [x["name"] for x in s["sessions"]] == ["demo-session-1", "demo-session-2"])
check("tier counts", s["system"]["tier_counts"] == {"skill": [1, 0, 0, 1, 0], "hook": [0, 1, 0, 0, 0]})
check("archived count", s["system"]["skills_archived"] == 1)
check("alert for capped accounts", any("2 מתוך 4" in a["text"] for a in s["alerts"]))
check("no runway alert at 75 h", not any(a["level"] == "bad" for a in s["alerts"]))
print(f"--- {len(fails)} failed")
sys.exit(1 if fails else 0)
