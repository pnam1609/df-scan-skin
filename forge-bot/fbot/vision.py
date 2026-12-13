"""Screen capture + anchor matching."""
from __future__ import annotations

import io
import os
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

from . import adb

ANCHOR_DIR = Path(__file__).resolve().parent.parent / "anchors"


def _anchor_dir() -> Path:
    """Per-device anchors first (anchors/<serial>/), then shared anchors/."""
    dev = ANCHOR_DIR / adb.serial().replace(":", "_")
    if dev.is_dir():
        return dev
    return ANCHOR_DIR


class Screen:
    def __init__(self, png: bytes):
        self.image = Image.open(io.BytesIO(png)).convert("RGB")
        self.arr = cv2.cvtColor(np.array(self.image), cv2.COLOR_RGB2BGR)
        self.width, self.height = self.image.size

    def save(self, path: str | Path) -> None:
        self.image.save(path)


def grab() -> Screen:
    png = adb.screencap()
    if not png or len(png) < 1000:
        raise RuntimeError("screencap failed")
    return Screen(png)


def find_anchor(screen: Screen, name: str, threshold: float = 0.85) -> tuple[int, int] | None:
    """Locate anchors/<name>.png on screen; returns center (x, y) or None."""
    tpl_path = _anchor_dir() / f"{name}.png"
    if not tpl_path.exists():
        raise FileNotFoundError(f"missing anchor: {tpl_path}")
    tpl = cv2.imread(str(tpl_path), cv2.IMREAD_COLOR)
    if tpl is None:
        raise FileNotFoundError(f"unreadable anchor: {tpl_path}")
    res = cv2.matchTemplate(screen.arr, tpl, cv2.TM_CCOEFF_NORMED)
    _, maxv, _, maxloc = cv2.minMaxLoc(res)
    if maxv >= threshold:
        h, w = tpl.shape[:2]
        return (maxloc[0] + w // 2, maxloc[1] + h // 2)
    return None


def find_any(screen: Screen, names: list[str], threshold: float = 0.85) -> tuple[str, tuple[int, int]] | None:
    for n in names:
        pos = find_anchor(screen, n, threshold)
        if pos:
            return n, pos
    return None


def save_anchor(screen: Screen, name: str, box: tuple[int, int, int, int]) -> None:
    """Crop box (x, y, w, h) from screen and save as anchor <name>.png."""
    x, y, w, h = box
    crop = screen.image.crop((x, y, x + w, y + h))
    ANCHOR_DIR.mkdir(parents=True, exist_ok=True)
    crop.save(_anchor_dir() / f"{name}.png")


def wait_for(names: list[str], timeout_s: float = 60.0, threshold: float = 0.85, poll_s: float = 2.5) -> tuple[str, tuple[int, int]] | None:
    """Poll the screen until one of the anchors appears."""
    import time

    t0 = time.time()
    while time.time() - t0 < timeout_s:
        scr = grab()
        hit = find_any(scr, names, threshold)
        if hit:
            return hit
        time.sleep(poll_s)
    return None
