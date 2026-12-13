"""Offline replica of the NEW TimerOCR.readSeconds (band-finding + classify)."""
import sys
from PIL import Image
import numpy as np

ROOT = r"F:/Workspace/DFScanSkin"
TW, TH = 20, 28


def load_templates():
    import os
    out = []
    d = rf"{ROOT}/fbot-bridge/app/src/main/assets/digits"
    for f in sorted(os.listdir(d)):
        if not f.endswith(".png"):
            continue
        ch = ":" if f.startswith("colon") else f[0]
        im = Image.open(f"{d}/{f}").convert("RGB")
        a = np.asarray(im, dtype=np.int32)
        g = (a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10
        out.append((ch, g))
    return out


def classify(g, tmpl):
    from PIL import Image as I
    gh, gw = g.shape
    gf = g.astype(np.float64)
    mean = gf.mean()
    best, bch = -1.0, None
    for ch, t in tmpl:
        timg = I.fromarray(t.astype(np.uint8)).resize((gw, gh))
        tf = np.asarray(timg, dtype=np.float64)
        tm = tf.mean()
        a = gf - mean
        b = tf - tm
        den = (a * a).sum()
        db = (b * b).sum()
        if den < 1 or db < 1:
            continue
        s = (a * b).sum() / np.sqrt(den * db)
        if s > best:
            best, bch = s, ch
    return (bch if best > 0.55 else None), best


def read_seconds(im, x0, y0, x1, y1, tmpl, verbose=False):
    reg = im.crop((x0, y0, x1, y1)).convert("RGB")
    w, h = reg.size
    a = np.asarray(reg, dtype=np.int32)
    gray = (a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10
    maxL = int(gray.max())
    thr = maxL * 60 // 100 if maxL > 140 else 110
    rowSum = (gray > thr).sum(axis=1)
    yEnd = h - 1
    while yEnd >= 0 and rowSum[yEnd] == 0:
        yEnd -= 1
    if yEnd < 0:
        return None, "no text"
    yStart = yEnd
    while yStart > 0 and rowSum[yStart - 1] > 0:
        yStart -= 1
    band = gray[yStart:yEnd + 1, :]
    col = (band > thr).sum(axis=0)
    runs = []
    inr = False
    for x in range(w):
        if col[x] > 0 and not inr:
            s = x; inr = True
        elif col[x] == 0 and inr:
            runs.append((s, x)); inr = False
    if inr:
        runs.append((s, w))
    while runs and runs[0][1] - runs[0][0] < 10:
        runs.pop(0)
    while len(runs) > 8:
        runs.pop(0)
    if verbose:
        print(f"  band y{yStart}-{yEnd} thr={thr} runs={len(runs)} widths={[b-a for a,b in runs]}")
    if len(runs) != 8:
        return None, f"runs={len(runs)}"
    chars = []
    for (sa, sb) in runs:
        glyph = band[:, sa:sb]
        ch, sc = classify(glyph, tmpl)
        if verbose:
            print(f"  glyph {sa}-{sb} -> {ch} ({sc:.2f})")
        if ch is None:
            return None, f"classify fail @ {sa}"
        chars.append(ch)
    s = "".join(chars)
    import re
    m = re.search(r"(\d{2}):(\d{2}):(\d{2})", s)
    if not m:
        return None, f"bad string {s}"
    return int(m.group(1)) * 3600 + int(m.group(2)) * 60 + int(m.group(3)), s


if __name__ == "__main__":
    tmpl = load_templates()
    print(f"{len(tmpl)} templates")
    for name, bx0 in [("ocr_fail_cyber", 300), ("ocr_fail_workbench", 700), ("ocr_fail_pharmacy", 300)]:
        im = Image.open(rf"{ROOT}/forge-bot/dbg_pull/{name}.png")
        secs, info = read_seconds(im, bx0 + 40, 290 + 115, bx0 + 245, 290 + 200, tmpl, verbose=True)
        print(f"{name}: -> {secs} ({info})  = {secs//3600}h{(secs%3600)//60}m" if secs else f"{name}: FAIL {info}")
