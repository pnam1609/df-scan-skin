"""Drive the game via bridge and save screenshots locally (base64 shot cmd)."""
import sys, time, base64
sys.path.insert(0, r"F:/Workspace/DFScanSkin/forge-bot")
from fbot import bridge

OUT = r"F:/Workspace/DFScanSkin/forge-bot/dbg_pull"


def snap(name):
    r = bridge.call("shot")
    if r.get("ok"):
        with open(f"{OUT}/{name}.png", "wb") as f:
            f.write(base64.b64decode(r["png_base64"]))
        print("saved", name)
    else:
        print("shot fail", name, r.get("error"))


if __name__ == "__main__":
    steps = sys.argv[1:] or ["s0"]
    snap("probe_" + "_".join(steps))
