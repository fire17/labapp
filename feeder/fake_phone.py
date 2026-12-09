#!/Library/Frameworks/Python.framework/Versions/3.12/bin/python3
"""Fake lab-app phone: the phone side of ../CONTRACT.md, for testing labapp-link.py without a device.

  fake_phone.py [--code ABC234] [--info /tmp/labapp-fake.json] [--store DIR]

Writes {"node", "direct", "code", "line"} to --info once listening. Stores each accepted snapshot as
DIR/snap-<seq>.json and appends one row per frame to DIR/frames.jsonl (what a real phone would log), so a
test can count exactly how many frames crossed the link. Listener/framing copied from
phonestorage/controller/fake_phone.py.
"""
import argparse
import asyncio
import json
import os
import secrets
import struct
import sys
import time

sys.dont_write_bytecode = True
import iroh  # noqa: E402

ALPN = b"labapp/1"
ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"


class Phone:
    def __init__(self, code, store):
        self.code, self.token, self.genie, self.wrong = code, None, None, 0
        self.store, self.have_seq = store, None
        os.makedirs(store, exist_ok=True)

    def log(self, **row):
        with open(os.path.join(self.store, "frames.jsonl"), "a") as f:
            f.write(json.dumps({"at": time.time(), **row}) + "\n")

    def auth(self, req):
        given, genie = str(req.get("auth", "")), req.get("genie")
        if self.token:
            if given == self.token and genie == self.genie:
                return {"ok": True, "app": "labapp", "version": "0.0.1-fake"}
            return {"error": "bound" if genie != self.genie else "auth"}
        if self.code and given.upper() == self.code:
            self.token, self.genie, self.code = secrets.token_urlsafe(32), genie, None
            return {"ok": True, "paired": True, "token": self.token, "app": "labapp", "version": "0.0.1-fake"}
        self.wrong += 1
        if self.wrong >= 5:
            self.code, self.wrong = "".join(secrets.choice(ALPHABET) for _ in range(6)), 0
        return {"error": "auth"}

    def dispatch(self, req):
        c = req.get("cmd")
        self.log(cmd=c, seq=req.get("seq"), bytes=len(json.dumps(req)))
        if c == "ping":
            return {"ok": True, "app": "labapp", "version": "0.0.1-fake", "genie": self.genie, "have_seq": self.have_seq}
        if c == "snapshot":
            seq = req.get("seq")
            if not isinstance(seq, int) or not isinstance(req.get("data"), dict):
                return {"error": "bad_request"}
            if self.have_seq is not None and seq <= self.have_seq:
                return {"error": "stale", "have_seq": self.have_seq}
            with open(os.path.join(self.store, f"snap-{seq}.json"), "w") as f:
                json.dump(req["data"], f)
            self.have_seq = seq
            return {"ok": True, "seq": seq}
        return {"error": "unknown_cmd"}


async def wframe(send, body):
    await send.write_all(struct.pack(">I", len(body)) + body)


async def rframe(recv):
    n = struct.unpack(">I", await recv.read_exact(4))[0]
    if n > 1_000_000:
        raise ValueError("frame too large")
    return await recv.read_exact(n) if n else b""


async def reply(send, obj):
    await wframe(send, b"\x00" + json.dumps(obj).encode())


async def handle(phone, incoming):
    try:
        accepting = await incoming.accept()
        if await accepting.alpn() != ALPN:
            return
        conn = await accepting.connect()
        bi = await conn.accept_bi()
        send, recv = bi.send(), bi.recv()
        hello = phone.auth(json.loads(await rframe(recv)))
        await reply(send, hello)
        if not hello.get("ok"):
            await asyncio.sleep(0.5)
            conn.close(1, b"auth")
            return
        while True:
            await reply(send, phone.dispatch(json.loads(await rframe(recv))))
    except Exception as e:
        print(f"   session ended: {type(e).__name__}", flush=True)


async def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--code", default="".join(secrets.choice(ALPHABET) for _ in range(6)))
    ap.add_argument("--info", default=None)
    ap.add_argument("--store", default="/tmp/labapp-fake-phone")
    a = ap.parse_args()
    iroh.iroh_ffi.uniffi_set_event_loop(asyncio.get_running_loop())
    ep = await iroh.Endpoint.bind(iroh.EndpointOptions(preset=iroh.preset_n0(), alpns=[ALPN]))
    phone = Phone(a.code.upper(), a.store)
    node = str(ep.id())
    info = {"node": node, "direct": list(ep.addr().direct_addresses()), "code": phone.code,
            "line": f"LAB-APP {node}:{phone.code}"}
    print(json.dumps(info), flush=True)
    if a.info:
        with open(a.info, "w") as f:
            json.dump(info, f)
    while True:
        inc = await ep.accept_next()
        if inc is None:
            return
        asyncio.ensure_future(handle(phone, inc))


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        pass
