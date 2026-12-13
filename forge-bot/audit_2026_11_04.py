"""Audit the 2026-11-02 evening debug frames against the CURRENT engine logic.

Replicates Vision.kt (NCC + findIn + findYellowBadges) and TimerOCR.kt so we can
see, offline, exactly where the on-device engine misreads the screen.

Usage: python audit_2026_11_04.py
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
FRAMES = ROOT / ".recon/bug-2026-11-04"
ASSETS = ROOT / "fbot-bridge/app/src/main/assets"
DIGITS = ASSETS / "digits"
DIV = 4


def gray_arr(im):
    a = np.asarray(im.convert("RGB"), dtype=np.int32)
    return ((a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10).astype(np.int32)


def block_mean(g, div):
    h = (g.shape[0] // div) * div
    w = (g.shape[1] // div) * div
    return g[:h, :w].reshape(h // div, div, w // div, div).mean(axis=(1, 3))


def match_scaled(screen_gray, tpl_gray, threshold):
    """Mirror of Vision.kt matchScaled (div=4 coarse + full-res refine)."""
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


def find_in(screen_gray, tpl_gray, rx0, ry0, rx1, ry1, threshold):
    """Mirror of Vision.findIn: pad by half template, crop, match, offset back."""
    sh, sw = screen_gray.shape
    pad = max(tpl_gray.shape[0], tpl_gray.shape[1]) // 2
    cx0, cy0 = max(0, rx0 - pad), max(0, ry0 - pad)
    cx1, cy1 = min(sw, rx1 + pad), min(sh, ry1 + pad)
    th, tw = tpl_gray.shape
    if cx1 - cx0 < tw or cy1 - cy0 < th:
        return None
    region = screen_gray[cy0:cy1, cx0:cx1]
    m = match_scaled(region, tpl_gray, threshold)
    if m is None:
        return None
    return (m[0], m[1] + cx0, m[2] + cy0)


def find_yellow_badges(screen_rgb, x0, y0, x1, y1):
    a = np.asarray(screen_rgb.convert("RGB"), dtype=np.int32)
    r = a[y0:y1, x0:x1, 0]
    g = a[y0:y1, x0:x1, 1]
    b = a[y0:y1, x0:x1, 2]
    mask = (r > 180) & (g > 140) & (b < 110) & (r > b + 90) & (g > b + 40)
    ys, xs = np.nonzero(mask)
    pts = list(zip(xs.tolist(), ys.tolist()))
    clusters = []
    for p in pts:
        for cl in clusters:
            hx, hy = cl[0]
            if abs(hx - p[0]) < 60 and abs(hy - p[1]) < 60:
                cl.append(p)
                break
        else:
            clusters.append([p])
    out = []
    for cl in clusters:
        if len(cl) < 120:
            continue
        sx = sum(p[0] for p in cl) // len(cl)
        sy = sum(p[1] for p in cl) // len(cl)
        out.append((sx + x0, sy + y0, len(cl)))
    return out


# ---------------- TimerOCR replica ----------------

_tpls = None


def load_templates():
    global _tpls
    if _tpls is not None:
        return _tpls
    out = []
    for f in sorted(DIGITS.glob("*.png")):
        ch = ":" if f.name.startswith("colon") else f.name[0]
        g = gray_arr(Image.open(f))
        out.append((ch, g, f.name))
    _tpls = out
    return out


def classify(glyph_gray):
    gh, gw = glyph_gray.shape
    g = glyph_gray.astype(np.float64)
    mean = g.mean()
    best, best_score = None, -1.0
    for ch, tg, name in load_templates():
        ti = Image.fromarray(np.clip(tg, 0, 255).astype(np.uint8)).resize((gw, gh), Image.BILINEAR)
        b = np.asarray(ti, dtype=np.float64)
        tm = b.mean()
        aa = g - mean
        bb = b - tm
        da = (aa * aa).sum()
        db = (bb * bb).sum()
        sc = 0.0 if da < 1.0 or db < 1.0 else (aa * bb).sum() / np.sqrt(da * db)
        if sc > best_score:
            best_score, best = sc, ch
    return (best, best_score) if best_score > 0.55 else (None, best_score)


def read_seconds(screen_rgb, x0, y0, x1, y1, verbose=False):
    a = np.asarray(screen_rgb.convert("RGB"), dtype=np.int32)
    region = a[y0:y1, x0:x1]
    h, w = region.shape[:2]
    gray = (region[:, :, 0] * 3 + region[:, :, 1] * 6 + region[:, :, 2]) // 10
    maxL = int(gray.max())
    thr = maxL * 60 // 100 if maxL > 140 else 110
    neutral = (np.abs(region[:, :, 0] - region[:, :, 1]) < 40) & \
              (np.abs(region[:, :, 1] - region[:, :, 2]) < 40)
    whiteish = (gray > thr) & neutral
    row_sum = whiteish.sum(axis=1)
    y_end = h - 1
    while y_end >= 0 and row_sum[y_end] == 0:
        y_end -= 1
    if y_end < 0:
        return None, {"why": "no white rows", "maxL": maxL, "thr": thr}
    y_start = y_end
    while y_start > 0 and row_sum[y_start - 1] > 0:
        y_start -= 1
    band = whiteish[y_start:y_end + 1, :]
    col = band.sum(axis=0)
    runs = []
    in_run, start = False, 0
    for x in range(w):
        if col[x] > 0 and not in_run:
            start, in_run = x, True
        elif col[x] == 0 and in_run:
            runs.append((start, x))
            in_run = False
    if in_run:
        runs.append((start, w))
    while runs and runs[0][1] - runs[0][0] < 10:
        runs.pop(0)
    info = {"maxL": maxL, "thr": thr, "band": (y_start, y_end),
            "runs": len(runs), "run_widths": [b - a for a, b in runs]}
    if len(runs) != 8:
        info["why"] = f"runs={len(runs)} (need 8)"
        return None, info
    chars, scores = [], []
    band_h = y_end - y_start + 1
    for (a0, b0) in runs:
        glyph = gray[y_start:y_end + 1, a0:b0]
        ch, sc = classify(glyph)
        if ch is None:
            info["why"] = f"glyph {a0}-{b0} unclassified (best={sc:.2f})"
            return None, info
        chars.append(ch)
        scores.append(round(sc, 2))
    s = "".join(chars)
    info["text"] = s
    info["scores"] = scores
    import re
    m = re.fullmatch(r"(\d{2}):(\d{2}):(\d{2})", s)
    if not m:
        info["why"] = f"text '{s}' not HH:MM:SS"
        return None, info
    secs = int(m.group(1)) * 3600 + int(m.group(2)) * 60 + int(m.group(3))
    return secs, info


# ---------------- engine constants ----------------

FACILITIES = [
    # name, cx, cy, bx0, by0, bx1, by1
    ("cyber", 490, 398, 300, 290, 680, 520),
    ("workbench", 872, 398, 700, 290, 1090, 520),
    ("pharmacy", 486, 800, 300, 700, 680, 930),
    ("armor", 872, 800, 700, 700, 1090, 930),
]

ANCHORS = ["login_guest", "login_garena", "compliance_ok", "bs_enter", "bs_tab",
           "lobby_prepare", "slot_idle", "craft_filters", "btn_logout",
           "btn_close_x2", "topup_title", "settings_title", "obtained_text",
           "press_continue", "badge_ready", "btn_list", "btn_cancel",
           "btn_goto_prod", "btn_produce_upg", "craft_unlocked"]


def frame(name):
    p = FRAMES / name
    return Image.open(p).convert("RGB") if p.exists() else None


def section_matrix():
    names = ["ocr_fail_pharmacy.png", "craft_open_cyber.png", "craft_open_pharmacy.png",
             "craft_open_workbench.png", "craft_open_armor.png",
             "no_craft_cyber.png", "no_craft_armor.png", "ocr_fail_cyber.png"]
    frames = {}
    for n in names:
        im = frame(n)
        if im is None:
            continue
        if im.size[0] < im.size[1]:
            print(f"  (skip portrait {n} {im.size})")
            continue
        frames[n] = gray_arr(im)
    print("\n=== A. full-screen anchor scores on the 11-02 evening frames ===")
    hdr = f"{'anchor':<16}" + "".join(f"{k[:17]:>19}" for k in frames)
    print(hdr)
    for an in ANCHORS:
        p = ASSETS / "anchors" / f"{an}.png"
        if not p.exists():
            continue
        tg = gray_arr(Image.open(p))
        row = f"{an:<16}"
        for k, sg in frames.items():
            m = match_scaled(sg, tg, 0.0)
            row += f"{m[0]:>12.3f}@({m[1]},{m[2]})" if m else f"{'-':>19}"
        print(row)


def section_card_state():
    im = frame("ocr_fail_pharmacy.png")
    print("\n=== B. black-site card state (frame: ocr_fail_pharmacy.png) ===")
    slot = gray_arr(Image.open(ASSETS / "anchors/slot_idle.png"))
    for (name, cx, cy, bx0, by0, bx1, by1) in FACILITIES:
        m = find_in(gray_arr(im), slot, bx0, by0, bx1, by1, 0.0)
        badges = find_yellow_badges(im, bx0, by0, bx1, by1)
        print(f"  {name:<10} slot_idle best={m[0]:.3f}@({m[1]},{m[2]})" if m
              else f"  {name:<10} slot_idle none")
        print(f"  {'':<10} yellow badges={badges} "
              f"(engine: READY if >=1 cluster of 120px)")
        secs, info = read_seconds(im, bx0 + 40, by0 + 115, bx0 + 245, by0 + 200)
        print(f"  {'':<10} TimerOCR -> {secs} {info}")


def section_craft_buttons():
    print("\n=== C. craft-screen action button / materials geometry ===")
    for n in ["craft_open_cyber.png", "craft_open_workbench.png",
              "craft_open_pharmacy.png", "craft_open_armor.png"]:
        im = frame(n)
        if im is None:
            continue
        a = np.asarray(im, dtype=np.int32)
        r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
        # the green action button (PRODUCE / QUICK REFILL) — emerald green fill
        green = (g > 90) & (g > r + 25) & (g > b + 15) & (r < 90)
        ys, xs = np.nonzero(green)
        if len(xs):
            # keep the biggest cluster by y-band to ignore the UPGRADE-screen rail
            print(f"  {n}: green px={len(xs)} bbox=({xs.min()},{ys.min()})-({xs.max()},{ys.max()})")
        else:
            print(f"  {n}: no green action button")
        # red material digits in the materials strip
        red = (r > 170) & (g < 110) & (b < 110)
        ys2, xs2 = np.nonzero(red)
        if len(xs2):
            print(f"  {'':<22} red digits bbox=({xs2.min()},{ys2.min()})-({xs2.max()},{ys2.max()})")
        # the "IN USE"/"STOP" button text is grey; report the button rectangle
        # by looking for the outlined panel in the bottom-right quadrant
        for (y0, y1) in [(940, 1060)]:
            sub = a[y0:y1, 1600:2350]
            grey = (np.abs(sub[:, :, 0] - sub[:, :, 1]) < 12) & \
                   (np.abs(sub[:, :, 1] - sub[:, :, 2]) < 12) & \
                   (sub[:, :, 0] > 30) & (sub[:, :, 0] < 90)
            ys3, xs3 = np.nonzero(grey)
            if len(xs3):
                print(f"  {'':<22} button-panel(y940-1060) bbox=(2400-2350+1600+{xs3.min()},{y0 + ys3.min()})"
                      f"-({1600 + xs3.max()},{y0 + ys3.max()})")


if __name__ == "__main__":
    section_matrix()
    section_card_state()
    section_craft_buttons()
