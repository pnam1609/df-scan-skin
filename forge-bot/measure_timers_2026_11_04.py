"""Precise glyph-run measurement for the black-site card timer rows.

Prints the column runs (x ranges + widths) of neutral-bright pixels for the timer
row of each facility card, on both the 11-01 golden frame and the 11-02 frame.
Also measures the yellow "!" badge boxes.
"""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
OUT = ROOT / ".recon/bug-2026-11-04/measure"
OUT.mkdir(exist_ok=True)

FRAMES = {
    "11-01_golden": ROOT / "forge-bot/logs/audit-bs-main.png",
    "11-02_evening": ROOT / ".recon/bug-2026-11-04/ocr_fail_pharmacy.png",
}
# card body boxes measured from the frames (include the top edge where "!" sits)
CARDS = {
    "cyber": (300, 270, 735, 500),
    "workbench": (700, 270, 1135, 500),
    "pharmacy": (300, 675, 735, 905),
    "armor": (700, 675, 1135, 905),
}


def arr(p):
    return np.asarray(Image.open(p).convert("RGB"), dtype=np.int32)


def runs_of(mask_1d):
    runs, in_run, start = [], False, 0
    for i, v in enumerate(mask_1d):
        if v and not in_run:
            start, in_run = i, True
        elif not v and in_run:
            runs.append((start, i))
            in_run = False
    if in_run:
        runs.append((start, len(mask_1d)))
    return runs


for fname, path in FRAMES.items():
    if not path.exists():
        print(f"missing {path}")
        continue
    a = arr(path)
    print(f"\n########## {fname}  {path.name} ##########")
    for name, (x0, y0, x1, y1) in CARDS.items():
        sub = a[y0:y1, x0:x1]
        r, g, b = sub[:, :, 0], sub[:, :, 1], sub[:, :, 2]
        l = (r * 3 + g * 6 + b) // 10
        white = (l > 150) & (np.abs(r - g) < 40) & (np.abs(g - b) < 40)
        yellow = (r > 175) & (g > 135) & (b < 115) & (r > b + 80) & (g > b + 30)
        ys, xs = np.nonzero(yellow)
        print(f"\n[{name}] box=({x0},{y0})-({x1},{y1})")
        if len(xs):
            print(f"  yellow bbox=({x0 + xs.min()},{y0 + ys.min()})-({x0 + xs.max()},{y0 + ys.max()}) px={len(xs)}")
        rowsum = white.sum(axis=1)
        for (a0, b0) in runs_of(rowsum > 1):
            if b0 - a0 < 10:
                continue
            band = white[a0:b0]
            col = band.sum(axis=0)
            rs = [r_ for r_ in runs_of(col > 0)]
            widths = [e - s for s, e in rs]
            print(f"  band y {y0 + a0}-{y0 + b0 - 1} (h={b0 - a0}) runs={len(rs)} "
                  f"widths={widths}")
            print(f"      x abs: {[ (x0 + s, x0 + e) for s, e in rs][:12]}")
