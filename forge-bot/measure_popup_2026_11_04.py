import numpy as np
from PIL import Image
from pathlib import Path

ROOT = Path(r'F:/Workspace/DFScanSkin')
frames = {
    'fillall popup': ROOT / 'forge-bot/logs/quickrefill-02.png',
    'fillall ticked': ROOT / 'forge-bot/logs/quickrefill-01.png',
    'cy-sel craft screen': ROOT / 'forge-bot/logs/cy-sel.png',
    'craft_open_cyber': ROOT / '.recon/bug-2026-11-04/craft_open_cyber.png',
    'black site': ROOT / '.recon/bug-2026-11-04/ocr_fail_pharmacy.png',
}
REGIONS = {
    'total_btn_green': (980, 835, 1425, 935),
    'checkbox_col': (420, 250, 480, 460),
    'veil_top': (200, 170, 2200, 200),
}
for k, p in frames.items():
    if not p.exists():
        print(k, 'MISSING')
        continue
    a = np.asarray(Image.open(p).convert('RGB'), dtype=np.int32)
    r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
    green = (g > 90) & (g > r + 25) & (g > b + 15) & (r < 90)
    print(f'[{k}]')
    for rn, (x0, y0, x1, y1) in REGIONS.items():
        sub = green[y0:y1, x0:x1]
        ys, xs = np.nonzero(sub)
        extra = ''
        if len(xs) > 20:
            extra = f' bbox=({x0 + xs.min()},{y0 + ys.min()})-({x0 + xs.max()},{y0 + ys.max()})'
        print(f'   green {rn:<18} px={len(xs):<6}{extra}')
    # grey checkbox squares in the popup column
    sub = a[250:470, 415:490]
    rr, gg, bb = sub[:, :, 0], sub[:, :, 1], sub[:, :, 2]
    grey = (rr >= 55) & (rr <= 118) & (gg >= 55) & (gg <= 118) & (bb >= 55) & (bb <= 118) & \
           (abs(rr - gg) < 18) & (abs(gg - bb) < 18)
    ys, xs = np.nonzero(grey)
    print(f'   grey checkbox px={len(xs)}')
