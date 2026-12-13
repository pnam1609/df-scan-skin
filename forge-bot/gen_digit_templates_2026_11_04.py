"""Generate extra digit templates from LABELED on-device frames (11-02 evening,
11-01 golden, 11-02 READY frame) and install them into assets/digits.

Why: the old 36 templates read a thin timer font as 13:50:31 -> 19:50:91 and
03:27:25 -> 09:27:25 (3 confused with 9). Adding glyphs cropped from frames whose
text is known makes every one of those timers read correctly while keeping the
old templates for other fonts.

Naming: "<char>_n<idx>.png" so TimerOCR derives the char from the first letter.
"""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
DIG = ROOT / "fbot-bridge/app/src/main/assets/digits"

LABELED = [
    (ROOT / ".recon/bug-2026-11-04/ocr_fail_pharmacy.png", 330, 443, 620, 487, "02:11:53"),
    (ROOT / ".recon/bug-2026-11-04/ocr_fail_pharmacy.png", 700, 443, 1010, 487, "06:45:14"),
    (ROOT / ".recon/bug-2026-11-04/ocr_fail_pharmacy.png", 330, 848, 620, 892, "06:46:03"),
    (ROOT / ".recon/bug-2026-11-04/ocr_fail_pharmacy.png", 700, 848, 1010, 892, "06:46:50"),
    (ROOT / "forge-bot/logs/audit-bs-main.png", 700, 443, 1010, 487, "06:44:53"),
    (ROOT / "forge-bot/logs/audit-bs-main.png", 700, 848, 1010, 892, "13:50:31"),
    (ROOT / ".recon/bug-2026-11-04/ocr_fail_cyber.png", 330, 443, 620, 487, "03:27:25"),
]


def gray_arr(im):
    a = np.asarray(im.convert("RGB"), dtype=np.int32)
    return (a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10


def runs_of(mask):
    out, s = [], None
    for i, v in enumerate(mask):
        if v and s is None:
            s = i
        elif not v and s is not None:
            out.append((s, i))
            s = None
    if s is not None:
        out.append((s, len(mask)))
    return out


def window_runs(screen, x0, y0, x1, y1):
    a = np.asarray(screen.convert("RGB"), dtype=np.int32)[y0:y1, x0:x1]
    g = gray_arr(screen)[y0:y1, x0:x1]
    maxL = int(g.max())
    thr = maxL * 60 // 100 if maxL > 140 else 110
    neutral = (np.abs(a[:, :, 0] - a[:, :, 1]) < 40) & (np.abs(a[:, :, 1] - a[:, :, 2]) < 40)
    white = (g > thr) & neutral
    rowsum = white.sum(axis=1)
    y_end = len(rowsum) - 1
    while y_end >= 0 and rowsum[y_end] < 2:
        y_end -= 1
    y_start = y_end
    while y_start > 0 and rowsum[y_start - 1] >= 2 and y_end - y_start < 38:
        y_start -= 1
    rs = runs_of(white[y_start:y_end + 1].sum(axis=0) > 0)
    for i in range(len(rs) - 7):
        win = rs[i:i + 8]
        ws = [e - s for s, e in win]
        ok = True
        for k, v in enumerate(ws):
            if k in (2, 5):
                if v > 6:
                    ok = False
            elif v < 7 or v > 26:
                ok = False
        if ok:
            return win, y_start, y_end
    raise SystemExit(f"no timer window in {x0},{y0}-{x1},{y1}")


added, per_char = 0, {}
for path, x0, y0, x1, y1, text in LABELED:
    im = Image.open(path)
    win, ys, ye = window_runs(im, x0, y0, x1, y1)
    g = gray_arr(im)[y0:y1, x0:x1]
    for i, (s, e) in enumerate(win):
        ch = text[i]
        if ch == ':':
            # ':' cannot be a Windows filename prefix — the existing colon
            # templates already classify at >= 0.90, keep them
            continue
        glyph = np.clip(g[ys:ye + 1, s:e], 0, 255).astype(np.uint8)
        idx = per_char.get(ch, 0)
        per_char[ch] = idx + 1
        name = f"{ch}_n{idx}.png"
        rgb = np.stack([glyph] * 3, axis=-1)
        Image.fromarray(rgb).save(DIG / name)
        added += 1

print(f"added {added} templates -> {DIG}")
print("counts per char:", per_char)
print("files now:", len(list(DIG.glob('*.png'))))
