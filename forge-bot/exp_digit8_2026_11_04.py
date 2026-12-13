"""Why does '8' read as '6' on some live frames? Compare scoring variants on the
actual glyphs, then decide the fix."""
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
DIG = ROOT / "fbot-bridge/app/src/main/assets/digits"
CASES = [
    (ROOT / ".recon/bug-2026-11-04/live_final.png", 330, 443, 620, 487, "08:30:45"),
    (ROOT / ".recon/bug-2026-11-04/live_run2.png", 330, 443, 620, 487, "08:43:26"),
    (ROOT / ".recon/bug-2026-11-04/live_bs.png", 330, 443, 620, 487, "08:53:46"),
    (ROOT / ".recon/bug-2026-11-04/live_bs2.png", 330, 443, 620, 487, "08:51:34"),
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


def norm(a):
    a = a - a.mean()
    d = np.sqrt((a * a).sum())
    return a / d if d > 1e-6 else a


def scores(glyph):
    gh, gw = glyph.shape
    g = glyph.astype(float)
    gn = norm(g)
    gbin = norm((g >= g.mean()).astype(float))
    out = {}
    for ch, tg in TPLS:
        b = np.asarray(Image.fromarray(np.clip(tg, 0, 255).astype(np.uint8))
                       .resize((gw, gh), Image.BILINEAR), dtype=float)
        ncc = float((gn * norm(b)).sum())
        bi = norm((b >= b.mean()).astype(float))
        bin_ = float((gbin * bi).sum())
        mix = 0.5 * ncc + 0.5 * bin_
        e = out.setdefault(ch, [0.0, 0.0, 0.0])
        e[0] = max(e[0], ncc)
        e[1] = max(e[1], bin_)
        e[2] = max(e[2], mix)
    return out


for path, x0, y0, x1, y1, truth in CASES:
    im = Image.open(path)
    win, ys, ye = window(im, x0, y0, x1, y1)
    g = gray_arr(im)[y0:y1, x0:x1]
    print(f"\n{path.name} truth={truth} band=({ys},{ye})")
    for i, (s, e) in enumerate(win):
        if i in (2, 5):  # colons
            continue
        sc = scores(g[ys:ye + 1, s:e])
        ranked_ncc = sorted(sc.items(), key=lambda kv: -kv[1][0])[:3]
        ranked_bin = sorted(sc.items(), key=lambda kv: -kv[1][1])[:3]
        ranked_mix = sorted(sc.items(), key=lambda kv: -kv[1][2])[:3]
        flag = "" if ranked_ncc[0][0] == truth[i] else "  <-- ncc wrong"
        print(f"  pos{i} truth={truth[i]} ncc={[(c, round(v[0], 2)) for c, v in ranked_ncc]} "
              f"bin={[(c, round(v[1], 2)) for c, v in ranked_bin]} "
              f"mix={[(c, round(v[2], 2)) for c, v in ranked_mix]}{flag}")
