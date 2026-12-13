"""Locate the price / rarity text boxes inside each listing cell (real frame)."""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
FR = ROOT / ".recon/market-2026-11-04/listings1.png"
OUT = ROOT / ".recon/market-2026-11-04"

a = np.asarray(Image.open(FR).convert("RGB"), dtype=np.int32)
l = (a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10
bright = l > 115

# cell boxes guessed from the frame (will be verified by the printed text boxes)
CELLS = []
for cy0, cy1 in [(184, 453), (459, 716), (722, 980)]:
    CELLS.append((263, cy0, 951, cy1))
    CELLS.append((967, cy0, 1604, cy1))


def runs_of(mask, min_len=1):
    out, s = [], None
    for i, v in enumerate(mask):
        if v and s is None:
            s = i
        elif not v and s is not None:
            if i - s >= min_len:
                out.append((s, i))
            s = None
    if s is not None and len(mask) - s >= min_len:
        out.append((s, len(mask)))
    return out


for k, (x0, y0, x1, y1) in enumerate(CELLS):
    sub = bright[y0:y1, x0:x1]
    # text rows in the bottom 70px = footer (rarity | variant ... price)
    footer = sub[max(0, sub.shape[0] - 70):, :]
    rowsum = footer.sum(axis=1)
    rows = runs_of(rowsum > 2)
    if not rows:
        print(f"cell {k}: no footer text")
        continue
    ry0, ry1 = rows[-1]
    band = footer[ry0:ry1]
    colsum = band.sum(axis=0)
    cols = runs_of(colsum > 0, 2)
    # merge runs closer than 12px (letters of one word)
    merged = []
    for s, e in cols:
        if merged and s - merged[-1][1] < 14:
            merged[-1] = (merged[-1][0], e)
        else:
            merged.append((s, e))
    parts = [(x0 + s, x0 + e) for s, e in merged]
    price = parts[-1] if parts else None
    rarity = parts[0] if parts else None
    print(f"cell {k}: box=({x0},{y0})-({x1},{y1}) footer_y={y0 + max(0, sub.shape[0] - 70) + ry0}"
          f" parts={parts[:3]}...{parts[-2:] if len(parts) > 2 else ''} rarity={rarity} price={price}")
