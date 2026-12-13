"""Regenerate digit templates v2 - ONLY from text confirmed by eye."""
import os, shutil
import numpy as np
from PIL import Image

ROOT = r"F:/Workspace/DFScanSkin"
ASSETS = rf"{ROOT}/fbot-bridge/app/src/main/assets/digits"


def runs_of(col):
    runs = []
    inr = False
    for x in range(len(col)):
        if col[x] > 0 and not inr:
            s = x; inr = True
        elif col[x] == 0 and inr:
            runs.append((s, x)); inr = False
    if inr:
        runs.append((s, len(col)))
    return runs


def harvest(path, box, text, thr_pct=60, drop_leading_under=0):
    im = Image.open(path).convert("RGB")
    a = np.asarray(im.crop(box), dtype=np.int32)
    gray = (a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10
    thr = int(gray.max()) * thr_pct // 100
    col = (gray > thr).sum(axis=0)
    xs = [x for x in range(len(col)) if col[x] > 0]
    if not xs:
        print("  !! empty", os.path.basename(path), box)
        return []
    x0, x1 = xs[0], xs[-1] + 1
    ys = [y for y in range(gray.shape[0]) if (gray[y, x0:x1] > thr).sum() > 0]
    y0, y1 = ys[0], ys[-1] + 1
    band = gray[y0:y1, x0:x1]
    col = (band > thr).sum(axis=0)
    runs = runs_of(col)
    while drop_leading_under and runs and runs[0][1] - runs[0][0] < drop_leading_under:
        runs.pop(0)
    print("  ", os.path.basename(path), box, "runs=", len(runs), "text=", len(text), "widths=", [b - a for a, b in runs])
    if len(runs) != len(text):
        return []
    return [(ch, band[:, sa:sb].copy()) for (sa, sb), ch in zip(runs, text)]


def main():
    T = {}
    src = [
        (rf"{ROOT}/forge-bot/dbg_pull/dbg/craft_open_cyber.png", (2100, 862, 2300, 918), "00:47:59"),
        (rf"{ROOT}/forge-bot/dbg_pull/dbg/craft_open_armor.png", (2100, 862, 2300, 918), "00:46:55"),
        (rf"{ROOT}/forge-bot/dbg_pull/dbg/craft_open_pharmacy.png", (2030, 860, 2165, 920), "20:00:00"),
        (rf"{ROOT}/forge-bot/logs/au-lobby.png", (265, 30, 365, 62), "34,523K"),
        (rf"{ROOT}/forge-bot/logs/auction-list-form2.png", (1547, 505, 1563, 540), "1"),
        (rf"{ROOT}/forge-bot/logs/auction-list-form2.png", (1668, 640, 1785, 672), "396,823"),
    ]
    for path, box, text in src:
        for ch, g in harvest(path, box, text):
            if ch in "0123456789:":
                T.setdefault(ch, []).append(g)
    print("harvested:", {k: len(v) for k, v in sorted(T.items())})
    missing = set("0123456789") - set(T.keys())
    if missing:
        print("MISSING:", missing)

    if os.path.isdir(ASSETS):
        shutil.rmtree(ASSETS)
    os.makedirs(ASSETS)
    for ch, lst in sorted(T.items()):
        for i, g in enumerate(lst):
            safe = "colon" if ch == ":" else ch
            Image.fromarray(g.astype(np.uint8)).save(f"{ASSETS}/{safe}_{i}.png")
    print("written:", len(os.listdir(ASSETS)), "files")


if __name__ == "__main__":
    main()
