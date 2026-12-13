"""True-NCC replica of the FIXED Vision.kt matchScaled (div=4 coarse + full-res refine).

Usage: python ncc_check.py  -> prints the anchor x screen calibration matrix.
"""
import numpy as np
from PIL import Image
from pathlib import Path

ROOT = Path(r"F:/Workspace/DFScanSkin")
ASSETS = ROOT / "fbot-bridge/app/src/main/assets/anchors"
DIV = 4


def gray_arr(im):
    a = np.asarray(im.convert("RGB"), dtype=np.int32)
    return (a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10


def block_mean(g, div):
    h = (g.shape[0] // div) * div
    w = (g.shape[1] // div) * div
    return g[:h, :w].reshape(h // div, div, w // div, div).mean(axis=(1, 3))


def ncc_best(patch_a, patch_b_stats=True):
    pass


def match_scaled(screen_gray, tpl_gray, threshold):
    """Mirror of the fixed Kotlin matchScaled. Returns (score, cx, cy) or None."""
    s = block_mean(screen_gray, DIV)
    t = block_mean(tpl_gray, DIV)
    sH, sW = s.shape
    tH, tW = t.shape
    if sH < tH or sW < tW:
        return None
    tMean = t.mean()
    sumB2 = ((t - tMean) ** 2).sum()
    if sumB2 < 1.0:
        return None
    from numpy.lib.stride_tricks import sliding_window_view
    win = sliding_window_view(s, (tH, tW))
    sMean = win.mean(axis=(2, 3))
    a = win - sMean[:, :, None, None]
    b = t - tMean
    num = np.einsum("ijkl,kl->ij", a, b)
    den = np.einsum("ijkl,ijkl->ij", a, a)
    with np.errstate(divide="ignore", invalid="ignore"):
        score = np.where(den < 1.0, 0.0, num / np.sqrt(den * sumB2))
    iy, ix = np.unravel_index(score.argmax(), score.shape)
    best = float(score[iy, ix])
    if best < threshold * 0.9:
        return None
    # refine at full resolution, every 2nd pixel, +/- div*2 around coarse hit
    fx, fy = int(ix) * DIV, int(iy) * DIV
    refH, refW = tpl_gray.shape
    R = DIV * 2
    tSub = tpl_gray[::2, ::2].astype(np.float64)
    tSubMean = tSub.mean()
    tSubB2 = ((tSub - tSubMean) ** 2).sum()
    if tSubB2 < 1.0:
        return None
    sh, sw = screen_gray.shape
    bestRef, bx, by = -1.0, fx, fy
    for yy in range(max(0, fy - R), min(sh - refH - 1, fy + R) + 1):
        for xx in range(max(0, fx - R), min(sw - refW - 1, fx + R) + 1):
            patch = screen_gray[yy:yy + refH:2, xx:xx + refW:2].astype(np.float64)
            pm = patch.mean()
            aa = patch - pm
            bb = tSub - tSubMean
            d = (aa * aa).sum()
            sc = 0.0 if d < 1.0 else (aa * bb).sum() / np.sqrt(d * tSubB2)
            if sc > bestRef:
                bestRef, bx, by = sc, xx, yy
    final = bestRef if bestRef > 0 else best
    if final < threshold:
        return None
    return (final, bx + refW // 2, by + refH // 2)


def find(screen_gray, tpl_gray, threshold=0.80):
    # full-screen find (no region) — mirror Vision.find
    return match_scaled(screen_gray, tpl_gray, threshold)


SCREENS = {
    "login": "forge-bot/dbg_pull/current_screen.png",
    "login_formfail": "forge-bot/dbg_pull/dbg/form_fail_acc3.png",
    "craft_cyber": "forge-bot/dbg_pull/dbg/craft_open_cyber.png",
    "craft_armor": "forge-bot/dbg_pull/dbg/craft_open_armor.png",
    "select_cyber": "forge-bot/dbg_pull/dbg/after_select_cyber.png",
    "bs_main": "forge-bot/logs/audit-bs-main.png",
    "lobby": "forge-bot/logs/acc3-lobby.png",
    "auction_sell": "forge-bot/logs/auction-sell-01.png",
    "list_form": "forge-bot/logs/auction-list-form2.png",
    "settings": "forge-bot/logs/after-logout.png",
}

ANCHORS = ["login_guest", "login_garena", "compliance_ok", "bs_enter", "bs_tab",
           "lobby_prepare", "slot_idle", "craft_unlocked", "btn_logout",
           "btn_close_x2", "topup_title", "settings_title", "obtained_text",
           "press_continue", "badge_ready", "btn_list"]

if __name__ == "__main__":
    screens = {}
    for k, rel in SCREENS.items():
        p = ROOT / rel
        if p.exists():
            screens[k] = gray_arr(Image.open(p))
    print(f"{'anchor':<16}" + "".join(f"{k:>14}" for k in screens))
    for an in ANCHORS:
        p = ASSETS / f"{an}.png"
        if not p.exists():
            continue
        tpl_gray = gray_arr(Image.open(p))
        row = f"{an:<16}"
        for k, sg in screens.items():
            m = find(sg, tpl_gray, 0.0)  # threshold 0 -> always report best score
            row += f"{m[0]:>14.3f}" if m else f"{'-':>14}"
        print(row)
