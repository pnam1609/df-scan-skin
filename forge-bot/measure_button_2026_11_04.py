import numpy as np
from PIL import Image
from pathlib import Path

ROOT = Path(r'F:/Workspace/DFScanSkin')
frames = {
    'cy-sel (QUICK REFILL)': ROOT / 'forge-bot/logs/cy-sel.png',
    'quickrefill-03 (PRODUCE)': ROOT / 'forge-bot/logs/quickrefill-03.png',
    'cy-produced (STOP)': ROOT / 'forge-bot/logs/cy-produced.png',
    'craft_open_cyber (IN USE)': ROOT / '.recon/bug-2026-11-04/craft_open_cyber.png',
    'craft_open_pharmacy (none)': ROOT / '.recon/bug-2026-11-04/craft_open_pharmacy.png',
    'cy-fillall (popup)': ROOT / 'forge-bot/logs/cy-fillall.png',
}
for k, p in frames.items():
    if not p.exists():
        print(k, 'MISSING')
        continue
    a = np.asarray(Image.open(p).convert('RGB'), dtype=np.int32)
    r, g, b = a[:, :, 0], a[:, :, 1], a[:, :, 2]
    green = (g > 90) & (g > r + 25) & (g > b + 15) & (r < 90)
    sub = green[930:1040, 1800:2360]
    ys, xs = np.nonzero(sub)
    line = f'{k:<30} green_px={len(xs):<6}'
    if len(xs) > 50:
        line += f' bbox=({1800 + xs.min()},{930 + ys.min()})-({1800 + xs.max()},{930 + ys.max()})'
    else:
        line += ' -> no enabled (green) button'
    print(line)
    red = (r > 170) & (g < 90) & (b < 90)
    sub2 = red[930:1040, 1800:2360]
    ys2, xs2 = np.nonzero(sub2)
    if len(xs2) > 50:
        print(f'{"":<30} RED in button area bbox=({1800 + xs2.min()},{930 + ys2.min()})-'
              f'({1800 + xs2.max()},{930 + ys2.max()}) px={len(xs2)}')
