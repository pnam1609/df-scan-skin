import numpy as np
from PIL import Image
from pathlib import Path
from numpy.lib.stride_tricks import sliding_window_view

ROOT = Path(r"F:/Workspace/DFScanSkin")
FRAME = ROOT / ".recon/auction-2026-11-04/probe_sell_best.png"
ICON = ROOT / ".recon/auction-2026-11-04/ledger_armor.png"


def gray(im):
    a = np.asarray(im.convert("RGB"), dtype=np.int32)
    return ((a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10).astype(np.int32)


def block_mean(g, div):
    h = (g.shape[0] // div) * div
    w = (g.shape[1] // div) * div
    return g[:h, :w].reshape(h // div, div, w // div, div).mean(axis=(1, 3))


f = gray(Image.open(FRAME))
region = f[120:1000, 1180:2280]
S = block_mean(region, 4)
print("region coarse", S.shape)

cands = []
for s in [1.0, 0.85, 0.7, 0.55, 1.15, 1.3, 1.5, 1.75, 2.0]:
    size = int(190 * s)
    ti = Image.open(ICON).resize((size, size), Image.BILINEAR)
    T = block_mean(gray(ti), 4)
    if S.shape[0] < T.shape[0] or S.shape[1] < T.shape[1]:
        print(f"  s={s:.2f} skip (template {T.shape} > {S.shape})")
        continue
    tm = T.mean()
    b2 = ((T - tm) ** 2).sum()
    if b2 < 1.0:
        print(f"  s={s:.2f} skip (flat template)")
        continue
    win = sliding_window_view(S, T.shape)
    sm = win.mean(axis=(2, 3))
    A = win - sm[:, :, None, None]
    B = T - tm
    num = np.einsum("ijkl,kl->ij", A, B)
    den = np.einsum("ijkl,ijkl->ij", A, A)
    den = np.where(den < 1.0, np.nan, den)
    with np.errstate(divide="ignore", invalid="ignore"):
        sc = num / np.sqrt(den * b2)
    sc = np.nan_to_num(sc, nan=0.0, posinf=0.0, neginf=0.0)
    print(f"  s={s:.2f} shape={sc.shape} max={sc.max():.3f} min={sc.min():.3f}")
    flat = sc.copy()
    for _ in range(4):
        iy, ix = np.unravel_index(flat.argmax(), flat.shape)
        v = float(flat[iy, ix])
        if v < 0.15:
            break
        # center in full-frame coords: coarse cell + half template
        cx = 1180 + (ix * 4) + size // 2
        cy = 120 + (iy * 4) + size // 2
        cands.append((v, s, cx, cy, size))
        y0 = max(0, iy - 30); y1 = min(flat.shape[0], iy + 30)
        x0 = max(0, ix - 30); x1 = min(flat.shape[1], ix + 30)
        flat[y0:y1, x0:x1] = -1

print("\ncandidates:", len(cands))
cands.sort(key=lambda t: -t[0])
picked = []
for c in cands:
    if any(abs(c[2] - p[2]) < 150 and abs(c[3] - p[3]) < 150 for p in picked):
        continue
    picked.append(c)
    if len(picked) >= 6:
        break
for p in picked:
    print("  %.3f  s=%.2f  center=(%d,%d)  size=%d" % p)
if len(picked) > 1:
    print("margin:", round(picked[0][0] - picked[1][0], 3))

for i, p in enumerate(picked[:6]):
    cx, cy = p[2], p[3]
    box = (max(0, cx - 190), max(0, cy - 190), min(2400, cx + 190), min(1080, cy + 190))
    crop = Image.open(FRAME).convert("RGB").crop(box)
    crop = crop.resize((crop.width * 2, crop.height * 2), Image.NEAREST)
    crop.save(ROOT / f".recon/auction-2026-11-04/cand_{i}_{p[0]:.2f}.png")
