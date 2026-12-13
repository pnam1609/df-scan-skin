"""Game UI flows: login / logout / forge.

All coordinates are calibrated for the Rvc64 BlueStacks instance at 1920x1080.
Anchors (cropped button images) live in forge-bot/anchors/.
"""
from __future__ import annotations

import time

from . import adb, vision


def log(msg: str) -> None:
    print(f"[{time.strftime('%H:%M:%S')}] {msg}", flush=True)


def dismiss_popups(max_rounds: int = 6) -> None:
    """Close common popups (ads, notices) via their X/close anchors."""
    close_names = ["btn_close_x", "btn_close_x2"]
    for _ in range(max_rounds):
        scr = vision.grab()
        hit = vision.find_any(scr, close_names, threshold=0.8)
        if not hit:
            return
        _, (x, y) = hit
        log(f"dismiss popup at {x},{y}")
        adb.tap(x, y)
        time.sleep(2)


def open_game_from_scratch() -> None:
    """Cold start: ensure emulator app is up, launch game, wait for load."""
    if not adb.is_device_up():
        raise RuntimeError("BlueStacks ADB not reachable - is HD-Player running?")
    if adb.game_pid() == 0:
        log("starting game")
        adb.start_game()
    if not adb.wait_game_running(120):
        raise RuntimeError("game process did not start")
    # wait until lobby or login screen anchor appears
    hit = vision.wait_for(["lobby_root", "login_root"], timeout_s=240)
    if not hit:
        raise RuntimeError("game loaded but neither lobby nor login screen detected")
    log(f"game screen: {hit[0]}")


# ---------------------------------------------------------------- logout

def logout() -> None:
    """From lobby: Settings -> Log out -> confirm. Ends at login screen."""
    open_game_from_scratch()
    dismiss_popups()
    scr = vision.grab()
    hit = vision.find_any(scr, ["btn_settings"], threshold=0.8)
    if not hit:
        raise RuntimeError("settings button not found on lobby")
    _, (x, y) = hit
    adb.tap(x, y)
    log("opened settings")
    hit = vision.wait_for(["btn_logout", "btn_logout_text"], timeout_s=20)
    if not hit:
        # settings may be a tabbed panel; scroll to find logout
        scr = vision.grab()
        scr.save("logs/last-logout-search.png")
        raise RuntimeError("logout button not found (saved logs/last-logout-search.png)")
    _, (x, y) = hit
    adb.tap(x, y)
    log("clicked logout")
    hit = vision.wait_for(["btn_confirm_logout", "btn_confirm_ok"], timeout_s=20)
    if hit:
        _, (x, y) = hit
        adb.tap(x, y)
    hit = vision.wait_for(["login_root", "btn_garena_login"], timeout_s=90)
    if not hit:
        raise RuntimeError("logout did not reach login screen")
    log("logout OK - at login screen")


# ---------------------------------------------------------------- login

def _safe_type(s: str) -> None:
    """Type text via adb input, escaping shell-hostile characters."""
    safe = (
        s.replace("\\", "\\\\")
        .replace('"', '\\"')
        .replace("$", "\\$")
        .replace("`", "\\`")
        .replace("&", "\\&")
        .replace("<", "\\<")
        .replace(">", "\\>")
        .replace("|", "\\|")
        .replace(";", "\\;")
        .replace("(", "\\(")
        .replace(")", "\\)")
        .replace(" ", "%s")
    )
    adb.shell(f'input text "{safe}"')


def login(account) -> None:
    """From login screen: Garena login -> id + password -> submit."""
    open_game_from_scratch()
    scr = vision.grab()
    hit = vision.find_any(scr, ["login_root", "btn_garena_login"], threshold=0.8)
    if not hit:
        raise RuntimeError("not at login screen (already logged in? run logout first)")
    dismiss_popups()
    scr = vision.grab()
    garena_btn = vision.find_any(scr, ["btn_garena_login"], threshold=0.8)
    if garena_btn:
        _, (x, y) = garena_btn
        adb.tap(x, y)
        log("tapped Garena login")
        time.sleep(3)
    scr = vision.grab()
    id_field = vision.find_anchor(scr, "field_garena_id", threshold=0.75)
    if not id_field:
        scr.save("logs/last-login.png")
        raise RuntimeError("garena id field not found (saved logs/last-login.png)")
    adb.tap(*id_field)
    time.sleep(1)
    _safe_type(account.garena_id)
    log("typed garena id")
    adb.back()  # dismiss keyboard, keep dialog
    time.sleep(1)
    scr = vision.grab()
    pw_field = vision.find_anchor(scr, "field_garena_password", threshold=0.75)
    if not pw_field:
        scr.save("logs/last-login-pw.png")
        raise RuntimeError("password field not found (saved logs/last-login-pw.png)")
    adb.tap(*pw_field)
    time.sleep(1)
    _safe_type(account.password)
    log("typed password")
    scr = vision.grab()
    submit = vision.find_any(scr, ["btn_login_submit", "btn_agree_login"], threshold=0.8)
    if not submit:
        scr.save("logs/last-login-submit.png")
        raise RuntimeError("login submit button not found")
    _, (x, y) = submit
    adb.tap(x, y)
    log("submitted login, waiting for lobby")
    hit = vision.wait_for(["lobby_root"], timeout_s=180)
    if not hit:
        raise RuntimeError("login did not reach lobby (captcha/OTP/wrong creds?)")
    log(f"login OK as {account.label}")


# ---------------------------------------------------------------- forge

def navigate_to_forge() -> tuple[int, int]:
    """Lobby -> items/forge section. Returns the start-forge button position."""
    open_game_from_scratch()
    dismiss_popups()
    scr = vision.grab()
    hit = vision.find_any(scr, ["btn_items", "btn_stash"], threshold=0.8)
    if not hit:
        raise RuntimeError("items entry not found on lobby")
    _, (x, y) = hit
    adb.tap(x, y)
    time.sleep(4)
    scr = vision.grab()
    hit = vision.find_any(scr, ["btn_forge_tab", "forge_screen_root"], threshold=0.8)
    if not hit:
        scr.save("logs/last-forge-search.png")
        raise RuntimeError("forge section not found (saved logs/last-forge-search.png)")
    return hit[1]
