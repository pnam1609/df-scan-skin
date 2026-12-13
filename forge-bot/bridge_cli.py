"""Run one bridge command with a long timeout (probe/login can take minutes)."""
import json
import os
import socket
import sys

PORT = int(os.environ.get("FBOT_PORT", "61083"))  # 62083 sits in a Windows excluded range


def call(cmd, timeout=600, **kw):
    s = socket.create_connection(("127.0.0.1", PORT), timeout=15)
    with s:
        s.settimeout(timeout)
        s.sendall((json.dumps({"id": 1, "cmd": cmd, **kw}) + "\n").encode())
        f = s.makefile("rb")
        line = f.readline()
        if not line:
            raise SystemExit("bridge closed")
        return json.loads(line.decode())


if __name__ == "__main__":
    cmd = sys.argv[1]
    kwargs = {}
    for a in sys.argv[2:]:
        k, v = a.split("=", 1)
        kwargs[k] = v
    r = call(cmd, **kwargs)
    print(json.dumps(r, ensure_ascii=False, indent=2))
