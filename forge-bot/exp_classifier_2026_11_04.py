"""Try classification variants on the live frames to fix the 8->6 confusion."""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
DIG = ROOT / "fbot-bridge/app/src/main/assets/digits"
CASES = [
    (ROOT / ".recon/bug-2026-11-04/live_run2.png", 330, 443, 620, 487, "08:43:26"),
    (ROOT / ".recon/bug-2026-11-04/live_bs.png", 330, 443, 620, 487, "08:53:46"),
    (ROOT / ".recon/bug-2026-11-04/live_run2.png", 700, 443, 1010, 487, "07:13:20"),
    (ROOT / ".recon/bug-2026-11-04/live_run2.png", 330, 848, 620, 892, "06:03:39"),
    (ROOT / ".recon/bug-2026-11-04/live_run2.png", 700, 848, 1010, 892, "02:03:16"),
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


def window_runs(im, x0, y0, x1, y1):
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
            return win, ys, ye
    raise SystemExit("no window")


TPLS = []
for f in sorted(DIG.glob("*.png")):
    ch = ":" if f.name.startswith("colon") else f.name[0]
    TPLS.append((ch, gray_arr(Image.open(f))))


def score(g, b, mode):
    if mode in ("bin", "bin2"):
        gm = g.mean()
        bm = b.mean()
        gb = (g >= gm).astype(float)
        bb = (b >= bm).astype(float)
        a = gb - gb.mean()
        c = bb - bb.mean()
        num = (a * c).sum()
        den = np.sqrt((a * a).sum() * (c * c).sum())
        return 0.0 if den < 1e-6 else num / den
    a = g - g.mean()
    c = b - b.mean()
    num = (a * c).sum()
    den = np.sqrt((a * a).sum() * (c * c).sum())
    return 0.0 if den < 1e-6 else num / den


def classify(glyph, mode):
    gh, gw = glyph.shape
    g = glyph.astype(float)
    best = {}
    for ch, tg in TPLS:
        b = np.asarray(Image.fromarray(np.clip(tg, 0, 255).astype(np.uint8))
                       .resize((gw, gh), Image.BILINEAR), dtype=float)
        sc = score(g, b, mode)
        if ch not in best or sc > best[ch]:
            best[ch] = sc
    ranked = sorted(best.items(), key=lambda kv: -kv[1])
    return ranked[:2]


for mode in ("ncc", "bin"):
    print(f"\n=== mode={mode} ===")
    ok_all = 0
    for path, x0, y0, x1, y1, truth in CASES:
        im = Image.open(path)
        win, ys, ye = window_runs(im, x0, y0, x1, y1)
        g = gray_arr(im)[y0:y1, x0:x1]
        out = ""
        for i, (s, e) in enumerate(win):
            top = classify(g[ys:ye + 1, s:e], mode)
            out += top[0][0]
        print(f"  truth={truth} got={out} {'OK' if out == truth else 'WRONG'}")
        # per-glyph detail for mismatches
        for i, (s, e) in enumerate(win):
            top = classify(g[ys:ye + 1, s:e], mode)
            if top[0][0] != truth[i]:
                print(f"     pos {i}: truth {truth[i]} best {top[0][0]}={top[0][1]:.3f} "
                      f"second {top[1][0]}={top[1][1]:.3f}")
