#!/Library/Frameworks/Python.framework/Versions/3.12/bin/python3
"""labapp-link — the Mac side of the lab app (com.fire17.labapp). Contract: ../CONTRACT.md (ALPN labapp/1).

  labapp-link.py pair "LAB-APP <nodehex>:<CODE>" --genie agent:sidur
  labapp-link.py ping --genie agent:sidur
  labapp-link.py push --genie agent:sidur [--force]      one snapshot, only if it changed
  labapp-link.py watch --genie agent:sidur               push on every source change (no polling)
  labapp-link.py forget --genie agent:sidur              local config only

Dial pattern, framing, relay lookup and the per-genie private store are copied from
phonestorage/controller/storage-genie.py (Storage Genie), with ALPN and names changed.
Store: ~/.labapp/<slug>/ (0700) with config.json + sent.json (0600). The token is never printed.
No model, no agent, no API key: snapshots come from snapshot.py, which reads local files only.
"""
import argparse
import asyncio
import hashlib
import json
import os
import re
import struct
import sys
import time

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import iroh  # noqa: E402
import snapshot as snap  # noqa: E402

ALPN = b"labapp/1"
HOME = os.path.expanduser(os.environ.get("LABAPP_HOME", "~/.labapp"))
DIAL_TIMEOUT = 15.0
CMD_TIMEOUT = 20.0
CODE_ALPHABET = set("ABCDEFGHJKMNPQRSTUVWXYZ23456789")
OFFLINE = "phone offline: open the lab app (מעבדה) on the phone"
VOLATILE = ("generated_at", "source_age_s")
WATCH_SETTLE_S = 30.0         # coalesce file writes (cship rewrites every few seconds) into one look
COST_BUCKET_USD = 5           # a session's $ must cross a $5 step to count as a change
CTX_BUCKET_PCT = 5            # context % must cross a 5% step
RETRY_S = (30, 60, 120, 300)  # backoff while the phone is unreachable


class Fail(Exception):
    pass


# ---------- wire (byte-compatible with Storage Genie) ----------
async def wframe(send, body: bytes):
    await send.write_all(struct.pack(">I", len(body)) + body)


async def rframe(recv) -> bytes:
    n = struct.unpack(">I", await recv.read_exact(4))[0]
    return await recv.read_exact(n) if n else b""


async def cmd(send, recv, obj, timeout=CMD_TIMEOUT):
    await asyncio.wait_for(wframe(send, json.dumps(obj, ensure_ascii=False).encode()), timeout)
    p = await asyncio.wait_for(rframe(recv), timeout)
    return json.loads(p[1:].decode()) if p and p[0] == 0 else {}


def relay_of(node_hex):
    import subprocess
    z = "ybndrfg8ejkmcpqxot1uwisza345h769"
    bits = "".join(f"{b:08b}" for b in bytes.fromhex(node_hex))
    name = "_iroh." + "".join(z[int(bits[i:i + 5].ljust(5, "0"), 2)] for i in range(0, len(bits), 5)) + ".dns.iroh.link"
    for server in ("@1.1.1.1", "@8.8.8.8"):
        try:
            out = subprocess.run(["dig", "+short", "+time=3", server, "TXT", name],
                                 capture_output=True, text=True, timeout=8).stdout
        except Exception:
            continue
        for line in out.splitlines():
            if "relay=" in line:
                return line.split("relay=", 1)[1].strip().strip('"')
    return None


# ---------- per-genie private store ----------
def slug(genie):
    s = re.sub(r"[^A-Za-z0-9._-]", "_", genie.strip()) or "_"
    if s in (".", ".."):
        raise Fail(f"invalid genie id: {genie!r}")
    return s


def gdir(genie):
    return os.path.join(HOME, slug(genie))


def _check_private(path, what, want_dir):
    import stat as st
    try:
        m = os.lstat(path)
    except FileNotFoundError:
        return False
    if st.S_ISLNK(m.st_mode):
        raise Fail(f"refusing: {what} {path} is a symlink")
    if want_dir != st.S_ISDIR(m.st_mode):
        raise Fail(f"refusing: {what} {path} has the wrong type")
    if m.st_uid != os.getuid():
        raise Fail(f"refusing: {what} {path} is not owned by the current user")
    if m.st_mode & 0o077:
        raise Fail(f"refusing: {what} {path} is group/world accessible; fix: chmod {'700' if want_dir else '600'} {path}")
    return True


def _mkdir_private(path, what):
    if not _check_private(path, what, True):
        try:
            os.mkdir(path, 0o700)
        except FileExistsError:
            pass
        os.chmod(path, 0o700)
        _check_private(path, what, True)


def _read_json(path, what):
    if not _check_private(path, what, False):
        return None
    fd = os.open(path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0))
    with os.fdopen(fd) as f:
        return json.load(f)


def _write_private(path, obj):
    tmp = path + ".tmp"
    try:
        os.unlink(tmp)
    except FileNotFoundError:
        pass
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL | getattr(os, "O_NOFOLLOW", 0), 0o600)
    with os.fdopen(fd, "w") as f:
        json.dump(obj, f)
    os.replace(tmp, path)


def store(genie, create=False):
    if create:
        _mkdir_private(HOME, "store")
        _mkdir_private(gdir(genie), "genie dir")
    elif not (_check_private(HOME, "store", True) and _check_private(gdir(genie), "genie dir", True)):
        return None
    return gdir(genie)


def load_cfg(genie):
    cfg = _read_json(os.path.join(gdir(genie), "config.json"), "config") if store(genie) else None
    if not cfg:
        raise Fail(f"not paired: no phone for {genie} (ask for the LAB-APP line from the app's חיבור tab)")
    if cfg.get("genie") != genie:
        raise Fail("refusing: config belongs to another genie id")
    return cfg


def save_json(genie, name, obj):
    store(genie, create=True)
    _write_private(os.path.join(gdir(genie), name), obj)


def parse_line(line):
    s = re.sub(r"\s+", "", line or "")
    s = re.sub(r"(?i)^.*?lab-?app", "", s)
    m = re.search(r"([0-9a-fA-F]{64}):([A-Za-z0-9]{4,12})", s)
    if not m:
        raise Fail("could not read the pairing line; expected: LAB-APP <node-id>:<CODE>")
    node, code = m.group(1).lower(), m.group(2).upper()
    if not set(code) <= CODE_ALPHABET:
        raise Fail(f"pairing code has characters the app never uses: {code}")
    return node, code


# ---------- link ----------
async def endpoint():
    iroh.iroh_ffi.uniffi_set_event_loop(asyncio.get_running_loop())
    return await iroh.Endpoint.bind(iroh.EndpointOptions(preset=iroh.preset_n0(), alpns=[ALPN]))


async def dial(ep, node, relay_hint, auth, genie):
    async def go():
        relay = await asyncio.to_thread(relay_of, node) or relay_hint
        direct = [a for a in os.environ.get("LABAPP_DIRECT", "").split(",") if a]
        conn = await ep.connect(iroh.EndpointAddr(iroh.EndpointId.from_string(node), relay, direct), ALPN)
        bi = await conn.open_bi()
        send, recv = bi.send(), bi.recv()
        return conn, send, recv, await cmd(send, recv, {"auth": auth, "genie": genie}, DIAL_TIMEOUT), relay
    try:
        conn, send, recv, hello, relay = await asyncio.wait_for(go(), DIAL_TIMEOUT)
    except (asyncio.TimeoutError, iroh.IrohError, OSError, struct.error) as e:
        raise Fail(f"{OFFLINE} ({type(e).__name__})")
    err = hello.get("error")
    if err == "bound":
        raise Fail("phone is bound to another genie")
    if err == "auth":
        raise Fail("auth")
    if err or not hello.get("ok"):
        raise Fail(f"phone refused: {err or hello}")
    return conn, send, recv, hello, relay


async def close(ep, conn=None, send=None):
    for f in (lambda: send and send.finish(), lambda: ep.close()):
        try:
            r = f()
            if r is not None:
                await asyncio.wait_for(r, 3)
        except Exception:
            pass
    try:
        conn and conn.close(0, b"bye")
    except Exception:
        pass


async def session(genie, frames):
    cfg = load_cfg(genie)
    ep = await endpoint()
    conn = send = None
    try:
        try:
            conn, send, recv, _, relay = await dial(ep, cfg["node"], cfg.get("relay"), cfg["token"], genie)
        except Fail as e:
            if str(e) == "auth":
                raise Fail("token rejected: the person tapped Forget; ask for a fresh LAB-APP line")
            raise
        if relay and relay != cfg.get("relay"):
            cfg["relay"] = relay
            save_json(genie, "config.json", cfg)
        return [await cmd(send, recv, fr) for fr in frames]
    finally:
        await close(ep, conn, send)


# ---------- change detection ----------
def coarse(data):
    """What counts as a change worth a frame. Session cost and context move every few seconds while
    agents work; bucket them ($5, 5%) and drop liveness timestamps, so only a visible change is sent."""
    stable = {k: v for k, v in data.items() if k not in VOLATILE}
    stable["sessions"] = [{**s, "seen_at": None,
                           "cost_usd": int((s.get("cost_usd") or 0) // COST_BUCKET_USD),
                           "ctx_pct": None if s.get("ctx_pct") is None else int(s["ctx_pct"] // CTX_BUCKET_PCT)}
                          for s in data.get("sessions") or []]
    return stable


def fingerprint(data):
    return hashlib.sha256(json.dumps(coarse(data), sort_keys=True, ensure_ascii=False).encode()).hexdigest()


async def push(genie, force=False):
    """Send the current snapshot iff its content differs from the last one the PHONE confirmed."""
    data = snap.snapshot()
    fp = fingerprint(data)
    sent = (_read_json(os.path.join(gdir(genie), "sent.json"), "sent") if store(genie) else None) or {}
    if not force and sent.get("fp") == fp:
        return "unchanged"
    seq = int(sent.get("seq") or 0) + 1
    ping, reply = await session(genie, [{"cmd": "ping"}, {"cmd": "snapshot", "seq": seq, "data": data}])
    if reply.get("error") == "stale":                      # phone holds a newer seq (e.g. after a Mac reset)
        seq = int(reply.get("have_seq") or 0) + 1
        (reply,) = await session(genie, [{"cmd": "snapshot", "seq": seq, "data": data}])
    if not reply.get("ok") or reply.get("seq") != seq:
        raise Fail(f"phone did not store the snapshot: {reply}")
    save_json(genie, "sent.json", {"fp": fp, "seq": seq, "at": int(time.time())})  # only after the phone confirmed
    return f"sent seq {seq} ({len(json.dumps(data))} bytes)"


def watched_paths():
    return [snap.APIPLAN, snap.CSHIP, f"{snap.SIDUR}/notes/archive-t4t5", f"{snap.SIDUR}/notes/tier-drilldown-v1"]


def source_mtimes():
    """Latest mtime per watched path (directory entries included). Local stat calls only, no network."""
    out = {}
    for p in watched_paths():
        try:
            m = os.stat(p).st_mtime
            if os.path.isdir(p):
                with os.scandir(p) as it:
                    m = max([m] + [e.stat().st_mtime for e in it if e.is_file()])
            out[p] = m
        except OSError:
            out[p] = None
    return out


async def watch(genie):
    """Push when a source file changes. Every WATCH_SETTLE_S it stats the sources (a local check, nothing on
    the network); the link is used only when content changed. Retries with backoff while the phone is away."""
    seen, pending, tries, next_try = None, True, 0, 0.0   # push once at start
    while True:
        now = source_mtimes()
        if now != seen:
            seen, pending = now, True
        if pending and time.time() >= next_try:
            try:
                r = await push(genie)
                if r != "unchanged":
                    print(time.strftime("%H:%M:%S"), r, flush=True)
                pending, tries = False, 0
            except Fail as e:
                print(time.strftime("%H:%M:%S"), "push failed:", e, flush=True)
                if "Forget" in str(e) or "another genie" in str(e):
                    raise
                tries += 1
                next_try = time.time() + RETRY_S[min(tries, len(RETRY_S)) - 1]
        await asyncio.sleep(WATCH_SETTLE_S)


# ---------- commands ----------
async def do_pair(a):
    node, code = parse_line(a.line)
    ep = await endpoint()
    conn = send = None
    try:
        try:
            conn, send, _, hello, relay = await dial(ep, node, None, code, a.genie)
        except Fail as e:
            raise Fail("wrong or expired pairing code: ask for the code shown in the app now") if str(e) == "auth" else e
    finally:
        await close(ep, conn, send)
    if not hello.get("token"):
        raise Fail(f"phone did not issue a token: {sorted(hello)}")
    save_json(a.genie, "config.json", {"node": node, "token": hello["token"], "genie": a.genie, "relay": relay,
                                       "paired_at": int(time.time()), "app_version": hello.get("version")})
    print(f"paired {a.genie} <-> phone {node[:10]}… (app {hello.get('version', '?')})")


async def do_ping(a):
    (r,) = await session(a.genie, [{"cmd": "ping"}])
    print(json.dumps({k: v for k, v in r.items() if k != "token"}, ensure_ascii=False))


async def do_push(a):
    print(await push(a.genie, a.force))


async def do_watch(a):
    await watch(a.genie)


def do_forget(a):
    p = os.path.join(gdir(a.genie), "config.json")
    if store(a.genie) and os.path.lexists(p):
        os.remove(p)
        print(f"forgot the phone for {a.genie} (local only; the person can also tap Forget in the app)")
    else:
        print("nothing to forget")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="verb", required=True)
    for v in ("pair", "ping", "push", "watch", "forget"):
        p = sub.add_parser(v)
        p.add_argument("--genie", required=True)
        if v == "pair":
            p.add_argument("line")
        if v == "push":
            p.add_argument("--force", action="store_true")
    a = ap.parse_args()
    try:
        if a.verb == "forget":
            do_forget(a)
        else:
            asyncio.run({"pair": do_pair, "ping": do_ping, "push": do_push, "watch": do_watch}[a.verb](a))
    except Fail as e:
        print(f"error: {e}", file=sys.stderr)
        sys.exit(2)


if __name__ == "__main__":
    main()
