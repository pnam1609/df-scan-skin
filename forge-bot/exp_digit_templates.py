"""Digit-template experiment: crop labeled glyphs from the 11-02 evening frame and
test them against held-out frames (11-01 golden, 11-02 READY frame).

Goal: decide whether to (re)generate assets/digits from on-device frames so the
card timers stop being misread (13:50:31 was read as 19:50:91).
"""
import shutil
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
DIG = ROOT / "fbot-bridge/app/src/main/assets/digits"
EVENING = ROOT / ".recon/bug-2026-11-04/ocr_fail_pharmacy.png"
GOLDEN = ROOT / "forge-bot/logs/audit-bs-main.png"
READY = ROOT / ".recon/bug-2026-11-04/ocr_fail_cyber.png"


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
    """Return the 8 timer runs (shape DD:DD:DD) plus the band rows, no OCR."""
    g = gray_arr(screen)[y0:y1, x0:x1]
    a = np.asarray(screen.convert("RGB"), dtype=np.int32)[y0:y1, x0:x1]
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
    best = None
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
            best = (win, y_start, y_end)
            break
    return best


def load_tpls(folder):
    out = []
    for f in sorted(folder.glob("*.png")):
        ch = ":" if f.name.startswith("colon") else f.name[0]
        out.append((ch, gray_arr(Image.open(f))))
    return out


def per_class(g, tpls):
    gh, gw = g.shape
    g = g.astype(float)
    m = g.mean()
    best = {}
    for ch, tg in tpls:
        b = np.asarray(Image.fromarray(np.clip(tg, 0, 255).astype(np.uint8))
                       .resize((gw, gh), Image.BILINEAR), dtype=float)
        tm = b.mean()
        aa = g - m
        bb = b - tm
        da = (aa * aa).sum()
        db = (bb * bb).sum()
        sc = 0.0 if da < 1 or db < 1 else (aa * bb).sum() / np.sqrt(da * db)
        if ch not in best or sc > best[ch]:
            best[ch] = sc
    return sorted(best.items(), key=lambda kv: -kv[1])


# ---- training: 4 timers of the 11-02 evening frame (known text) ----
TRAIN = [
    (EVENING, 330, 443, 620, 487, "02:11:53"),
    (EVENING, 700, 443, 1010, 487, "06:45:14"),
    (EVENING, 330, 848, 620, 892, "06:46:03"),
    (EVENING, 700, 848, 1010, 892, "06:46:50"),
]
# ---- held out ----
TEST = [
    (GOLDEN, 700, 443, 1010, 487, "06:44:53"),
    (GOLDEN, 700, 848, 1010, 892, "13:50:31"),
    (READY, 330, 443, 620, 487, "03:27:25"),
]

new_tpls = []
for path, x0, y0, x1, y1, text in TRAIN:
    im = Image.open(path)
    win, ys, ye = window_runs(im, x0, y0, x1, y1)
    g = gray_arr(im)[y0:y1, x0:x1]
    got = "".join(text[i] for i in range(8))
    assert len(win) == 8, (text, win)
    for i, (s, e) in enumerate(win):
        ch = text[i]
        glyph = g[ys:ye + 1, s:e]
        new_tpls.append((ch, glyph, f"{path.stem}_{ys}_{i}"))
print(f"training glyphs: {len(new_tpls)} from {len(TRAIN)} timers")
print("generated chars:", "".join(sorted(set(c for c, _, _ in new_tpls))))

old = load_tpls(DIG)
merged = old + [(c, g) for c, g, _ in new_tpls]

print("\nheld-out classification (per glyph):")
for tpls_label, tpls in [("OLD36", old), ("NEW32", [(c, g) for c, g, _ in new_tpls]), ("MERGED", merged)]:
    print(f"\n-- {tpls_label} --")
    for path, x0, y0, x1, y1, truth in TEST:
        im = Image.open(path)
        win, ys, ye = window_runs(im, x0, y0, x1, y1)
        g = gray_arr(im)[y0:y1, x0:x1]
        out, okall = "", True
        detail = []
        for i, (s, e) in enumerate(win):
            ranked = per_class(g[ys:ye + 1, s:e], tpls)
            ch, sc = ranked[0]
            out += ch
            good = ch == truth[i]
            okall &= good
            detail.append(f"{truth[i]}{'->' + ch if not good else '='}{sc:.2f}")
        print(f"  {path.name[:18]:<19} truth={truth} got={out} {'OK' if okall else 'WRONG'}  {detail}")
