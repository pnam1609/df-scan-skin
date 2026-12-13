"""PC-side client for the Fbot Bridge app on the phone (adb reverse tcp:6200)."""
from __future__ import annotations

import json
import socket

HOST = "127.0.0.1"
PORT = 62083

_sock: socket.socket | None = None
_counter = 0


def _connect() -> socket.socket:
    global _sock
    if _sock is None:
        _sock = socket.create_connection((HOST, PORT), timeout=10)
    return _sock


def _reset() -> None:
    global _sock
    try:
        _sock.close()
    except Exception:
        pass
    _sock = None


def call(cmd: str, **kw) -> dict:
    global _counter
    _counter += 1
    req = {"id": _counter, "cmd": cmd, **kw}
    try:
        s = _connect()
        s.settimeout(90)
        s.sendall((json.dumps(req) + "\n").encode())
        f = s.makefile("rb")
        line = f.readline()
        if not line:
            raise ConnectionError("bridge closed")
        return json.loads(line.decode())
    except (OSError, ConnectionError, json.JSONDecodeError):
        _reset()
        raise


def available() -> bool:
    try:
        r = call("ping")
        return bool(r.get("ok")) and bool(r.get("service"))
    except Exception:
        return False


def tap(x: int, y: int) -> bool:
    return call("tap", x=x, y=y).get("ok", False)


def swipe(x1: int, y1: int, x2: int, y2: int, ms: int = 400) -> bool:
    return call("swipe", x1=x1, y1=y1, x2=x2, y2=y2, ms=ms).get("ok", False)


def back() -> bool:
    return call("back").get("ok", False)


def home() -> bool:
    return call("home").get("ok", False)


def set_text(text: str) -> dict:
    return call("text", text=text)


def tree(limit: int = 400) -> list[dict]:
    r = call("tree", limit=limit)
    return r.get("nodes", [])


def click_text(text: str, index: int = 0) -> dict:
    return call("click_text", text=text, index=index)
