"""Canonical-size classification test: resize both glyph and template to 16x24
before NCC. This removes platform resampling differences and lets us precompute
template vectors once."""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
DIG = ROOT / "fbot-bridge/app/src/main/assets/digits"
CANON = (16, 24)  # w, h

CASES = [
    (ROOT / ".recon/bug-2026-11-04/live_final.png", 330, 443, 620, 487, "08:30:45"),
    (ROOT / ".recon/bug-2026-11-04/live_final.png", 700, 443, 1010, 487, "07:00:39"),
    (ROOT / ".recon/bug-2026-11-04/live_final.png", 330, 848, 620, 892, "05:50:58"),
    (ROOT / ".recon/bug-2026-11-04/live_final.png", 700, 848, 1010, 892, "01:50:35"),
    (ROOT / ".recon/bug-2026-11-04/live_bs.png", 330, 443, 620, 487, "08:53:46"),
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


def canon(a):
    """float array -> canonical vector (zero-mean, unit-norm)."""
    h, w = a.shape
    im = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)).resize(CANON, Image.BILINEAR)
    v = np.asarray(im, dtype=float).ravel()
    v -= v.mean()
    d = np.sqrt((v * v).sum())
    return v / d if d > 1e-6 else v


TPLS = []
for f in sorted(DIG.glob("*.png")):
    ch = ":" if f.name.startswith("colon") else f.name[0]
    TPLS.append((ch, canon(gray_arr(Image.open(f)))))


def classify(glyph):
    g = canon(glyph.astype(float))
    best, bestscore = None, -2.0
    for ch, v in TPLS:
        s = float((g * v).sum())
        if s > bestscore:
            bestscore, best = s, ch
    return best, bestscore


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


def window(im, x0, y0, x1, y1):
    a = np.asarray(im.convert("RGB"), dtype=np.int32)[y0:y1, x0:x1]
    g = gray_arr(im)[y0:y1, x0:x1]
    maxL = int(g.max())
    thr = maxL * 60 // 100 if maxL > 140 else 110
    neutral = (np.abs(a[:, :, 0] - a[:, :, 1]) < 40) & (np.abs(a[:, :, 1] - a[:, :, 2]) < 40)
    white = (g > thr) & neutral
    rowsum = white.sum(axis=1)
    ye = len(rowsum) - 1
    while ye >= 0 and rowsum[ye] < 2:
        ye -= 1
    ys = ye
    while ys > 0 and rowsum[ys - 1] >= 2 and ye - ys < 38:
        ys -= 1
    rs = runs_of(white[ys:ye + 1].sum(axis=0) > 0)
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
            chars, tot = "", 0.0
            for (s, e) in win:
                ch, sc = classify(g[ys:ye + 1, s:e])
                chars += ch if ch else "?"
                tot += sc
            if best is None or tot > best[1]:
                best = (chars, tot)
    return best


ok = 0
for path, x0, y0, x1, y1, truth in CASES:
    got, sc = window(Image.open(path), x0, y0, x1, y1)
    good = got == truth
    ok += good
    print(f"{path.name:<24} truth={truth} got={got} {'OK' if good else 'WRONG'} totalscore={sc:.2f}")
print(f"\n{ok}/{len(CASES)} correct")
