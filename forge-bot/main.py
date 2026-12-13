"""DF Forge Bot CLI.

Usage:
  python main.py check                 adb + accounts status
  python main.py shot [name]           save screenshot to logs/<name|last>.png
  python main.py anchor NAME x y w h   crop anchor from last shot
  python main.py tap X Y               raw tap (calibration helper)
  python main.py text S                raw type (calibration helper)
  python main.py logout                logout current game account
  python main.py login LABEL           login account LABEL from accounts.json
  python main.py run                   full daily forge loop (all enabled accounts)
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from fbot import adb, accounts, flows, vision  # noqa: E402

LOGS = Path(__file__).resolve().parent / "logs"
LAST = LOGS / "last.png"


def cmd_check() -> None:
    adb.connect()
    print("adb device:", "UP" if adb.is_device_up() else "DOWN")
    print("game pid:", adb.game_pid())
    print("focus:", adb.current_focus())
    print("--- accounts ---")
    print(accounts.status())


def cmd_shot(name: str) -> None:
    LOGS.mkdir(exist_ok=True)
    scr = vision.grab()
    out = LOGS / f"{name or 'last'}.png"
    scr.save(out)
    print(f"saved {out} ({scr.width}x{scr.height})")


def cmd_anchor(name: str, x: int, y: int, w: int, h: int) -> None:
    scr = vision.Screen(LAST.read_bytes())
    vision.save_anchor(scr, name, (x, y, w, h))
    print(f"anchor saved: anchors/{name}.png")


def cmd_run() -> None:
    accs = [a for a in accounts.load_accounts() if a.enabled and a.ready]
    if not accs:
        print("Khong co account nao READY - dien credentials vao accounts.json")
        return
    print(f"chay voi {len(accs)} account: {[a.label for a in accs]}")
    # TODO: scheduler loop; login+forge per account, wait for forge completion
    for a in accs:
        flows.logout()
        flows.login(a)
        # forge flow placeholder
        print(f"TODO forge for {a.label}")


COMMANDS = {
    "check": lambda args: cmd_check(),
    "shot": lambda args: cmd_shot(args[0] if args else ""),
    "anchor": lambda args: cmd_anchor(args[0], int(args[1]), int(args[2]), int(args[3]), int(args[4])),
    "tap": lambda args: adb.tap(int(args[0]), int(args[1])),
    "text": lambda args: adb.text(args[0]),
    "logout": lambda args: flows.logout(),
    "login": lambda args: flows.login(accounts.get_account(args[0])),
    "run": lambda args: cmd_run(),
}


if __name__ == "__main__":
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        print(__doc__)
        sys.exit(1)
    COMMANDS[sys.argv[1]](sys.argv[2:])
