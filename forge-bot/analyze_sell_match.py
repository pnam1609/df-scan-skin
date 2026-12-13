"""How safe is icon matching on the real sell grid?

Runs the multi-scale search (same as Vision.findMultiScale) over the real frame and
prints the top candidates + a crop for each, so we can see the margin between the
armor we just crafted and every other item.
"""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
FRAME = ROOT / ".recon/auction-2026-11-04/probe_sell_best.png"
ICON = ROOT / ".recon/auction-2026-11-04/ledger_armor.png"
OUT = ROOT / ".recon/auction-2026-11-04"
DIV = 4
RX0, RY0, RX1, RY1 = 1180, 120, 2280, 1000
SCALES = [1.0, 0.85, 0.7, 0.55, 1.15, 1.3, 1.5, 1.75, 2.0]


def gray(im):
    a = np.asarray(im.convert("RGB"), dtype=np.int32)
    return ((a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10).astype(np.int32)


def block_mean(g, div):
    h = (g.shape[0] // div) * div
    w = (g.shape[1] // div) * div
    return g[:h, :w].reshape(h // div, div, w // div, div).mean(axis=(1, 3))


def score_map(screen_gray, tpl_gray):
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
        sc = np.where(den < 1.0, 0.0, num / np.sqrt(den * sumB2))
    return sc  # shape (sH-tH+1, sW-tW+1), coarse grid


def peaks(sc, k=10, min_dist=8):
    """Top-k distinct coarse positions."""
    out = []
    flat = sc.copy()
    for _ in range(k):
        iy, ix = np.unravel_index(flat.argmax(), flat.shape)
        v = float(flat[iy, ix])
        if v <= 0:
            break
        out.append((v, int(ix), int(iy)))
        y0 = max(0, iy - min_dist); y1 = min(flat.shape[0], iy + min_dist)
        x0 = max(0, ix - min_dist); x1 = min(flat.shape[1], ix + min_dist)
        flat[y0:y1, x0:x1] = -1
    return out


frame_g = gray(Image.open(FRAME))
tpl = Image.open(ICON)
all_peaks = []
for s in SCALES:
    w = int(tpl.width * s)
    h = int(tpl.height * s)
    if w < 24 or h < 24:
        continue
    scaled = tpl.resize((w, h), Image.BILINEAR)
    tg = gray(scaled)
    region = frame_g[RY0:RY1, RX0:RX1]
    sc = score_map(region, tg)
    if sc is None:
        continue
    for (v, ix, iy) in peaks(sc, k=4):
        all_peaks.append((v, s, RX0 + ix * DIV, RY0 + iy * DIV, w, h))

all_peaks.sort(key=lambda t: -t[0])
# de-duplicate by position (within 120px)
picked = []
for p in all_peaks:
    if all(abs(p[2] - q[2]) < 120 and abs(p[3] - q[3]) < 120 for q in picked):
        continue
    picked.append(p)
    if len(picked) >= 8:
        break

print(f"{'rank':<5}{'score':<8}{'scale':<8}{'center':<16}size")
for i, (v, s, cx, cy, w, h) in enumerate(picked):
    print(f"{i:<5}{v:<8.3f}{s:<8.2f}({cx + w // 2},{cy + h // 2})<{w}x{h}>")

# save crops for the top 6
for i, (v, s, cx, cy, w, h) in enumerate(picked[:6]):
    ccx, ccy = cx + w // 2, cy + h // 2
    box = (max(0, ccx - 190), max(0, ccy - 190), min(2400, ccx + 190), min(1080, ccy + 190))
    crop = Image.open(FRAME).convert("RGB").crop(box)
    crop = crop.resize((crop.width * 2, crop.height * 2), Image.NEAREST)
    crop.save(OUT / f"sell_cand_{i}_{v:.2f}.png")

print("\nfirst / second score gap:",
      round(picked[0][0] - picked[1][0], 3) if len(picked) > 1 else "n/a")
