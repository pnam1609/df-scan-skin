"""Test card-state detectors (slot_idle anchor vs yellow "!" badge) on the two
golden frames, using the same NCC as Vision.kt."""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
ASSETS = ROOT / "fbot-bridge/app/src/main/assets/anchors"
DIV = 4
GOLDEN = ROOT / "forge-bot/logs/audit-bs-main.png"
EVENING = ROOT / ".recon/bug-2026-11-04/ocr_fail_pharmacy.png"
CARDS = {"cyber": (300, 270, 700, 500), "workbench": (704, 270, 1100, 500),
         "pharmacy": (300, 675, 700, 910), "armor": (704, 675, 1100, 910)}


def gray_arr(im):
    a = np.asarray(im.convert("RGB"), dtype=np.int32)
    return ((a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10).astype(np.int32)


def block_mean(g, div):
    h = (g.shape[0] // div) * div
    w = (g.shape[1] // div) * div
    return g[:h, :w].reshape(h // div, div, w // div, div).mean(axis=(1, 3))


def match_scaled(screen_gray, tpl_gray, threshold):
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
    tSub = tpl_gray[::2, ::2].astype(np.float64)
    tSubMean = tSub.mean()
    tSubB2 = ((tSub - tSubMean) ** 2).sum()
    if tSubB2 < 1.0:
        return None
    sh, sw = screen_gray.shape
    bestRef, bx, by = -1.0, fx, fy
    R = DIV * 2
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
    sh, sw = screen_gray.shape
    pad = max(tpl_gray.shape[0], tpl_gray.shape[1]) // 2
    cx0, cy0 = max(0, rx0 - pad), max(0, ry0 - pad)
    cx1, cy1 = min(sw, rx1 + pad), min(sh, ry1 + pad)
    th, tw = tpl_gray.shape
    if cx1 - cx0 < tw or cy1 - cy0 < th:
        return None
    m = match_scaled(screen_gray[cy0:cy1, cx0:cx1], tpl_gray, threshold)
    return None if m is None else (m[0], m[1] + cx0, m[2] + cy0)


for label, path in [("GOLDEN 11-01", GOLDEN), ("EVENING 11-02", EVENING)]:
    print(f"\n===== {label} =====")
    im = Image.open(path).convert("RGB")
    g = gray_arr(im)
    slot = gray_arr(Image.open(ASSETS / "slot_idle.png"))
    badge = gray_arr(Image.open(ASSETS / "badge_ready.png"))
    print(f"{'card':<11} {'slot_idle(full box)':<30} {'badge_ready(top-right)':<30}")
    for name, (x0, y0, x1, y1) in CARDS.items():
        m1 = find_in(g, slot, x0, y0, x1, y1, 0.0)
        m2 = find_in(g, badge, x1 - 130, y0, x1, y0 + 70, 0.0)
        s1 = f"{m1[0]:.3f}@({m1[1]},{m1[2]})" if m1 else "-"
        s2 = f"{m2[0]:.3f}@({m2[1]},{m2[2]})" if m2 else "-"
        print(f"{name:<11} {s1:<30} {s2:<30}")
    # full-screen badge_ready best (to see if the "!" only exists on the rail)
    print(f"badge_ready full-screen best: {match_scaled(g, badge, 0.0)}")
    print(f"slot_idle  full-screen best: {match_scaled(g, slot, 0.0)}")
