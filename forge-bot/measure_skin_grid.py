"""Measure the skin listing grid (2 columns x 3 rows): cell bounds, price text boxes,
name text boxes. Uses the real frame captured 2026-11-04."""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
FR = ROOT / ".recon/market-2026-11-04/listings1.png"
OUT = ROOT / ".recon/market-2026-11-04"

a = np.asarray(Image.open(FR).convert("RGB"), dtype=np.int32)
r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
l = (r * 3 + g * 6 + b) // 10

# grid area = left of the detail panel; panel starts around x 1660
x0, x1 = 240, 1620
y0, y1 = 150, 1000
sub = l[y0:y1, x0:x1]
bright = sub > 120
print("size", a.shape[1], "x", a.shape[0])

# cell separator lines: rows/cols with a long run of slightly-brighter pixels
rows = (sub > 40).sum(axis=1)
cols = (sub > 40).sum(axis=0)
print("row peaks:", [(y0 + i, int(rows[i])) for i in range(1, len(rows) - 1)
                     if rows[i] > 0.8 * (x1 - x0) and rows[i] >= rows[i - 1]][:10])
print("col peaks:", [(x0 + i, int(cols[i])) for i in range(1, len(cols) - 1)
                     if cols[i] > 0.6 * (y1 - y0) and cols[i] >= cols[i - 1]][:10])

# price boxes: bright text in the lower part of each cell
print("\nbright text components in the grid (h 12..30):")
from scipy import ndimage  # may not exist; fallback below
