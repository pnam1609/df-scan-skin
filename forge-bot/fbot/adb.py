"""ADB controller — works with a real phone (USB) or BlueStacks (HD-Adb)."""
from __future__ import annotations

import os
import subprocess
import time

PLATFORM_ADB = r"C:\Users\pnam1\AppData\Local\Microsoft\WinGet\Packages\Google.PlatformTools_Microsoft.Winget.Source_8wekyb3d8bbwe\platform-tools\adb.exe"
BLUESTACKS_ADB = r"C:\Program Files\BlueStacks_nxt\HD-Adb.exe"
ADB = PLATFORM_ADB if os.path.exists(PLATFORM_ADB) else BLUESTACKS_ADB
GAME_PKG = "com.garena.game.df"
GAME_ACTIVITY = "com.garena.game.df/com.epicgames.ue4.GameActivity"


ADB_SERVER_PORT = os.environ.get("FBOT_ADB_SERVER_PORT", "5038")


def _adb_env() -> dict:
    env = os.environ.copy()
    env["ANDROID_ADB_SERVER_PORT"] = ADB_SERVER_PORT
    return env


def _run(*args: str, timeout: float = 30.0, binary: bool = False) -> bytes | str:
    cmd = [ADB, "-s", serial(), *args]
    out = subprocess.run(cmd, capture_output=True, timeout=timeout, env=_adb_env())
    if binary:
        return out.stdout
    return out.stdout.decode("utf-8", errors="replace").strip()


def serial() -> str:
    """Explicit env override, else first USB device, else emulator."""
    env = os.environ.get("FBOT_SERIAL")
    if env:
        return env
    try:
        out = subprocess.run([ADB, "devices"], capture_output=True, timeout=10, env=_adb_env())
        for line in out.stdout.decode(errors="replace").splitlines()[1:]:
            s = line.strip()
            if s.endswith("\tdevice"):
                name = s.split("\t")[0]
                if not name.startswith("emulator-") and not name.startswith("127.0.0.1"):
                    return name
        for line in out.stdout.decode(errors="replace").splitlines()[1:]:
            s = line.strip()
            if s.endswith("\tdevice"):
                return s.split("\t")[0]
    except Exception:
        pass
    return "emulator-5554"


def connect() -> bool:
    if serial().startswith("127.0.0.1"):
        r = subprocess.run([ADB, "connect", serial()], capture_output=True, timeout=10, env=_adb_env())
        return b"connected" in r.stdout or b"already connected" in r.stdout
    return is_device_up()


def is_device_up() -> bool:
    try:
        out = subprocess.run([ADB, "-s", serial(), "get-state"], capture_output=True, timeout=10, env=_adb_env())
        return out.stdout.decode().strip() == "device"
    except Exception:
        return False


def shell(cmd: str, timeout: float = 30.0) -> str:
    return _run("shell", cmd, timeout=timeout)


def shell_checked(cmd: str, timeout: float = 30.0) -> str:
    """Run a shell command and raise if MIUI blocked input injection."""
    out = _run("shell", f"{cmd} 2>&1", timeout=timeout)
    if "SecurityException" in out or "INJECT_EVENTS" in out:
        raise PermissionError(
            "MIUI da chan input injection - hay bat lai "
            "'USB debugging (Security settings)' trong Developer options"
        )
    return out


def injection_ok() -> bool:
    """Probe whether input injection currently works (keycode 0 is a no-op)."""
    try:
        shell_checked("input keyevent 0")
        return True
    except PermissionError:
        return False


def tap(x: int, y: int) -> None:
    """Input via bridge app (preferred) or raw adb input."""
    try:
        from . import bridge
        if bridge.available():
            bridge.tap(x, y)
            return
    except Exception:
        pass
    shell_checked(f"input tap {x} {y}")


def swipe(x1: int, y1: int, x2: int, y2: int, ms: int = 400) -> None:
    try:
        from . import bridge
        if bridge.available():
            bridge.swipe(x1, y1, x2, y2, ms)
            return
    except Exception:
        pass
    shell(f"input swipe {x1} {y1} {x2} {y2} {ms}")


def text(s: str) -> None:
    """Type text: bridge SET_TEXT on focused field, else adb input text."""
    try:
        from . import bridge
        if bridge.available():
            r = bridge.set_text(s)
            if r.get("ok"):
                return
    except Exception:
        pass
    # input text cannot contain spaces unescaped; use %s for space
    shell_checked(f'input text "{s.replace(" ", "%s")}"')


def back() -> None:
    try:
        from . import bridge
        if bridge.available():
            bridge.back()
            return
    except Exception:
        pass
    shell("input keyevent 4")


def home_key() -> None:
    try:
        from . import bridge
        if bridge.available():
            bridge.home()
            return
    except Exception:
        pass
    shell("input keyevent 3")


def screencap() -> bytes:
    return _run("exec-out", "screencap", "-p", timeout=20.0, binary=True)


def current_focus() -> str:
    out = shell("dumpsys activity activities | grep mResumedActivity")
    return out.strip()


def game_pid() -> int:
    out = shell(f"pidof {GAME_PKG}")
    try:
        return int(out.split()[0])
    except Exception:
        return 0


def start_game() -> None:
    shell(f"am start -n {GAME_ACTIVITY}")


def stop_game() -> None:
    shell(f"am force-stop {GAME_PKG}")


def wait_game_running(deadline_s: float = 180.0) -> bool:
    t0 = time.time()
    while time.time() - t0 < deadline_s:
        if game_pid() > 0:
            return True
        time.sleep(3)
    return False
