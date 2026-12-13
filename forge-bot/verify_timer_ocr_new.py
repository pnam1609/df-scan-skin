"""Replica of the NEW TimerOCR (window scan + tighter band) to validate the fix
offline before building the APK."""
import re
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(r"F:/Workspace/DFScanSkin")
DIGITS = ROOT / "fbot-bridge/app/src/main/assets/digits"
EVENING = ROOT / ".recon/bug-2026-11-04/ocr_fail_pharmacy.png"
GOLDEN = ROOT / "forge-bot/logs/audit-bs-main.png"
READY = ROOT / ".recon/bug-2026-11-04/ocr_fail_cyber.png"

# NEW regions (measured from the frames)
CARD_TIMER = {
    "cyber": (330, 443, 620, 487),
    "workbench": (700, 443, 1010, 487),
    "pharmacy": (330, 848, 620, 892),
    "armor": (700, 848, 1010, 892),
}
CRAFT_TIMER = (1950, 885, 2340, 945)

_tpls = None


def tpls():
    global _tpls
    if _tpls is not None:
        return _tpls
    out = []
    for f in sorted(DIGITS.glob("*.png")):
        ch = ":" if f.name.startswith("colon") else f.name[0]
        im = Image.open(f).convert("RGB")
        a = np.asarray(im, dtype=np.int32)
        g = (a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10
        out.append((ch, g))
    _tpls = out
    return out


def classify(glyph_gray):
    gh, gw = glyph_gray.shape
    g = glyph_gray.astype(np.float64)
    mean = g.mean()
    best, best_score = None, -1.0
    for ch, tg in tpls():
        ti = Image.fromarray(np.clip(tg, 0, 255).astype(np.uint8)).resize((gw, gh), Image.BILINEAR)
        b = np.asarray(ti, dtype=np.float64)
        tm = b.mean()
        aa = g - mean
        bb = b - tm
        da = (aa * aa).sum()
        db = (bb * bb).sum()
        sc = 0.0 if da < 1.0 or db < 1.0 else (aa * bb).sum() / np.sqrt(da * db)
        if sc > best_score:
            best_score, best = sc, ch
    return (best, best_score) if best_score > 0.55 else (None, best_score)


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


def read_seconds(screen, x0, y0, x1, y1, verbose=False):
    a = np.asarray(screen.convert("RGB"), dtype=np.int32)[y0:y1, x0:x1]
    h, w = a.shape[:2]
    gray = (a[:, :, 0] * 3 + a[:, :, 1] * 6 + a[:, :, 2]) // 10
    maxL = int(gray.max())
    thr = maxL * 60 // 100 if maxL > 140 else 110
    neutral = (np.abs(a[:, :, 0] - a[:, :, 1]) < 40) & (np.abs(a[:, :, 1] - a[:, :, 2]) < 40)
    white = (gray > thr) & neutral
    rowsum = white.sum(axis=1)
    y_end = h - 1
    while y_end >= 0 and rowsum[y_end] < 2:
        y_end -= 1
    if y_end < 0:
        return None, {"why": "no text rows"}
    y_start = y_end
    while y_start > 0 and rowsum[y_start - 1] >= 2 and y_end - y_start < 38:
        y_start -= 1
    band_h = y_end - y_start + 1
    if band_h < 10 or band_h > 40:
        return None, {"why": f"band {band_h}px"}
    band = white[y_start:y_end + 1]
    rs = runs_of(band.sum(axis=0) > 0)
    if len(rs) < 8:
        return None, {"why": f"runs {len(rs)}"}
    best_text, best_avg, tried = None, -1.0, 0
    for i in range(len(rs) - 7):
        win = rs[i:i + 8]
        ws = [e - s for s, e in win]
        ok_shape = True
        for k, v in enumerate(ws):
            if k in (2, 5):
                if v > 6:
                    ok_shape = False
            elif v < 7 or v > 26:
                ok_shape = False
        if not ok_shape:
            continue
        tried += 1
        chars, total, ok = [], 0.0, True
        for (s, e) in win:
            ch, sc = classify(gray[y_start:y_end + 1, s:e])
            if ch is None:
                ok = False
                break
            chars.append(ch)
            total += sc
        if not ok:
            continue
        text = "".join(chars)
        if not re.fullmatch(r"\d{2}:\d{2}:\d{2}", text):
            continue
        avg = total / 8
        if avg > best_avg:
            best_avg, best_text = avg, text
    if not best_text:
        return None, {"why": "no valid window", "runs": len(rs),
                      "widths": [e - s for s, e in rs], "tried": tried}
    hh, mm, ss = [int(v) for v in best_text.split(":")]
    return hh * 3600 + mm * 60 + ss, {"text": best_text, "avg": round(best_avg, 2)}


for label, path in [("11-01 GOLDEN", GOLDEN), ("11-02 EVENING", EVENING), ("11-02 READY(!)", READY)]:
    print(f"\n== {label} ==")
    im = Image.open(path)
    for name, (x0, y0, x1, y1) in CARD_TIMER.items():
        secs, info = read_seconds(im, x0, y0, x1, y1)
        txt = f"{secs // 3600:02d}:{(secs % 3600) // 60:02d}:{secs % 60:02d}" if secs else "None"
        print(f"  {name:<10} -> {txt:<10} {info}")

print("\n== craft screen timers (new region 1950,885-2340,945) ==")
for p in ["forge-bot/logs/cy-produced.png", ".recon/bug-2026-11-04/craft_open_cyber.png",
          "forge-bot/logs/quickrefill-03.png", ".recon/bug-2026-11-04/craft_open_pharmacy.png",
          ".recon/bug-2026-11-04/craft_open_armor.png"]:
    fp = ROOT / p
    secs, info = read_seconds(Image.open(fp), *CRAFT_TIMER)
    txt = f"{secs // 3600:02d}:{(secs % 3600) // 60:02d}:{secs % 60:02d}" if secs else "None"
    print(f"  {fp.name:<26} -> {txt:<10} {info}")
