"""Measure the AUCTION > SELL screen geometry from the 2026-11-01 deep-scroll frame.

Answers: where are the 3 rail buttons, where does the stash grid start, what is the
cell pitch, and how do locked (dark) cells differ from sellable ones.
"""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
FR = ROOT / "forge-bot/dbg_pull/deep_5.png"
OUT = ROOT / ".recon/auction-2026-11-04"

a = np.asarray(Image.open(FR).convert("RGB"), dtype=np.int32)
r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
l = (r * 3 + g * 6 + b) // 10

print("size", a.shape[1], "x", a.shape[0])

# 1) the SELL tile is the one with the bright green border
green = (g > 120) & (g > r + 40) & (g > b + 40)
# left rail area
rail = green[:, 0:260]
ys, xs = np.nonzero(rail)
if len(xs):
    print("green rail bbox:", (xs.min(), ys.min()), (xs.max(), ys.max()), "px", len(xs))

# 2) grid: find the vertical divider (bright column) between the left panel and stash
col = (l > 60).sum(axis=0)
# the stash title row
print("\nrows with the 'SELECT AN ITEM' title:")
for y in range(50, 160, 1):
    row = (l[y] > 150).sum()
    if row > 200:
        print("  y", y, "bright px", row)

# cluster bright columns in the header band 90..130 (title + grid top edge)
band = (l[95:135] > 140).sum(axis=0)
runs = []
inr = False
for x, v in enumerate(band):
    if v > 0 and not inr:
        s, inr = x, True
    elif v == 0 and inr:
        runs.append((s, x)); inr = False
if inr:
    runs.append((s, len(band)))
print("\nheader runs (x ranges):", [(s, e) for s, e in runs if e - s > 20][:8])

# 3) cell pitch: vertical edges in the grid (bright 1px lines)
for x in [1180, 1200, 1400, 1500, 1600]:
    colmask = l[120:1000, x] > 90
    print(f"  col {x}: bright rows={colmask.sum()}")

# 4) brightness statistics of the grid area, split into dark (locked) vs bright cells
grid = l[140:960, 1180:2260]
print("\ngrid luma: mean", int(grid.mean()), "p10", int(np.percentile(grid, 10)),
      "p90", int(np.percentile(grid, 90)))
