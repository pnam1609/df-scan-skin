"""Measure exact UI geometry from the 11-02 evening frames (2400x1080).

Outputs per-facility timer text boxes on the black-site screen, the yellow wrench
arc boxes (badge false positives), and the craft-screen action button / materials
boxes, so the engine constants can be recalibrated from evidence.
"""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
FRAMES = ROOT / ".recon/bug-2026-11-04"
OUT = FRAMES / "measure"
OUT.mkdir(exist_ok=True)

CARDS = [("cyber", 300, 250, 740, 560), ("workbench", 700, 250, 1140, 560),
         ("pharmacy", 300, 660, 740, 970), ("armor", 700, 660, 1140, 970)]


def arr(name):
    return np.asarray(Image.open(FRAMES / name).convert("RGB"), dtype=np.int32)


def neutral_white(a, thr=150):
    r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
    l = (r * 3 + g * 6 + b) // 10
    return (l > thr) & (np.abs(r - g) < 40) & (np.abs(g - b) < 40)


def bands(mask_rows, min_count=1):
    out, start = [], None
    for y, c in enumerate(mask_rows):
        if c >= min_count and start is None:
            start = y
        elif c < min_count and start is not None:
            out.append((start, y - 1))
            start = None
    if start is not None:
        out.append((start, len(mask_rows) - 1))
    return out


def report_text_bands(a, x0, y0, x1, y1, label, thr=150, save=None):
    sub = a[y0:y1, x0:x1]
    m = neutral_white(sub, thr)
    rows = m.sum(axis=1)
    bs = bands(rows, 2)
    print(f"  {label} region=({x0},{y0})-({x1},{y1}) text bands (abs y):")
    for (b0, b1) in bs:
        if b1 - b0 < 4:
            continue
        cols = m[b0:b1 + 1].sum(axis=0)
        xs = np.nonzero(cols)[0]
        print(f"     y {y0 + b0}-{y0 + b1} (h={b1 - b0 + 1})  x {x0 + xs.min()}-{x0 + xs.max()}"
              f"  maxrow={rows[b0:b1 + 1].max()}")
        if save:
            crop = Image.fromarray(a[y0 + b0 - 4:y0 + b1 + 5, x0 + xs.min() - 6:x0 + xs.max() + 7]
                                   .clip(0, 255).astype(np.uint8))
            crop = crop.resize((crop.width * 3, crop.height * 3), Image.NEAREST)
            crop.save(OUT / f"{save}_{y0 + b0}.png")
    return bs


print("=== black-site frame: timer bands + yellow arcs per card ===")
a = arr("ocr_fail_pharmacy.png")
for name, x0, y0, x1, y1 in CARDS:
    sub = a[y0:y1, x0:x1]
    r, g, b = sub[:, :, 0], sub[:, :, 1], sub[:, :, 2]
    yellow = (r > 180) & (g > 140) & (b < 110) & (r > b + 90) & (g > b + 40)
    ys, xs = np.nonzero(yellow)
    print(f"\n[{name}] card=({x0},{y0})-({x1},{y1})")
    if len(xs):
        print(f"  yellow bbox abs=({x0 + xs.min()},{y0 + ys.min()})-({x0 + xs.max()},{y0 + ys.max()})"
              f" px={len(xs)}")
    report_text_bands(a, x0 + 30, y0 + 150, x1 - 20, y1 - 15, f"{name}.timer", 150, name)
    # dark item image bbox (very dark, low saturation) inside the card body
    l = (r * 3 + g * 6 + b) // 10
    dark = (l < 40) & (np.abs(r - g) < 12) & (np.abs(g - b) < 12)
    ys2, xs2 = np.nonzero(dark)
    if len(xs2):
        print(f"  dark(item image?) bbox abs=({x0 + xs2.min()},{y0 + ys2.min()})-"
              f"({x0 + xs2.max()},{y0 + ys2.max()}) px={len(xs2)}")

print("\n=== craft screens: action button / materials / craft timer ===")
for n in ["craft_open_cyber.png", "craft_open_workbench.png",
          "craft_open_pharmacy.png", "craft_open_armor.png"]:
    a = arr(n)
    print(f"\n[{n}]")
    # bottom-right area: everything brighter than the near-black background
    sub = a[880:1080, 1550:2400]
    l = (sub[:, :, 0] * 3 + sub[:, :, 1] * 6 + sub[:, :, 2]) // 10
    m = l > 22
    rows = m.sum(axis=1)
    bs = bands(rows, 8)
    for (b0, b1) in bs:
        cols = m[b0:b1 + 1].sum(axis=0)
        xs = np.nonzero(cols)[0]
        print(f"   panel band y {880 + b0}-{880 + b1} x {1550 + xs.min()}-{1550 + xs.max()}")
    # green pixels = enabled action button
    r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
    green = (g > 90) & (g > r + 25) & (g > b + 15) & (r < 90)
    green[:, :900] = False  # ignore the left rail
    ys, xs = np.nonzero(green)
    if len(xs) > 200:
        print(f"   GREEN button bbox=({xs.min()},{ys.min()})-({xs.max()},{ys.max()}) px={len(xs)}")
    # red digits (materials) in the bottom strip
    red = (r > 170) & (g < 110) & (b < 110)
    red[:800, :] = False
    red[:, :600] = False
    ys, xs = np.nonzero(red)
    if len(xs) > 50:
        print(f"   RED digits bbox=({xs.min()},{ys.min()})-({xs.max()},{ys.max()}) px={len(xs)}")
    # "Time Left" timer near the top-right of the item panel
    report_text_bands(a, 1850, 820, 2400, 1000, f"{n}.timer", 140, n.replace('.png', ''))
