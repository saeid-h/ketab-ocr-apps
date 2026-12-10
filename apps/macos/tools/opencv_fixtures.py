# /// script
# requires-python = ">=3.10"
# dependencies = ["ketab-ocr==1.6.1"]
# ///
"""Writes Tests/KetabCoreTests/Fixtures/opencv.json: random images and what cv2 (the version ketab-ocr installs) makes
of them, for each OpenCV operation the Swift port rewrites. The Swift tests check they give the same.

    uv run apps/macos/tools/opencv_fixtures.py
"""

import base64
import json
from pathlib import Path

import cv2
import numpy as np

OUT = Path(__file__).resolve().parents[1] / "Tests/KetabCoreTests/Fixtures/opencv.json"
rng = np.random.default_rng(1404)


def enc(a: np.ndarray) -> dict:
    a = np.ascontiguousarray(a, dtype=np.uint8)
    return {"w": int(a.shape[1]), "h": int(a.shape[0]), "b64": base64.b64encode(a.tobytes()).decode()}


def image(h: int, w: int) -> np.ndarray:
    """Smooth shapes plus noise, so rounding cases come up as in real pages."""
    base = cv2.resize(rng.integers(0, 256, (max(2, h // 6), max(2, w // 6)), dtype=np.uint8), (w, h), interpolation=cv2.INTER_LINEAR)
    noise = rng.integers(-20, 21, (h, w))
    return np.clip(base.astype(int) + noise, 0, 255).astype(np.uint8)


cases: dict[str, list] = {"resize": [], "blur": [], "median": [], "otsu": [], "close": [], "contours": []}
modes = {"linear": cv2.INTER_LINEAR, "cubic": cv2.INTER_CUBIC, "area": cv2.INTER_AREA}
sizes = [(48, 300, 48, 151), (96, 200, 48, 100), (37, 53, 48, 69), (120, 77, 48, 31), (60, 60, 30, 30), (61, 90, 48, 71),
         (200, 333, 64, 96), (13, 40, 48, 148), (50, 50, 48, 50), (48, 20, 48, 8), (90, 1000, 48, 533), (33, 33, 99, 99),
         (64, 64, 32, 32), (100, 150, 50, 75), (75, 45, 25, 15), (31, 70, 64, 140), (200, 100, 160, 80)]
for h, w, dh, dw in sizes:
    src = image(h, w)
    for name, flag in modes.items():
        cases["resize"].append({"src": enc(src), "mode": name, "dst": enc(cv2.resize(src, (dw, dh), interpolation=flag))})
for h, w, k in [(40, 50, 3), (64, 80, 5), (90, 70, 15), (100, 120, 17), (150, 160, 33), (200, 210, 67), (31, 31, 9)]:
    src = image(h, w)
    cases["blur"].append({"src": enc(src), "k": k, "dst": enc(cv2.blur(src, (k, k)))})
for h, w in [(20, 30), (1, 5), (7, 1), (64, 64)]:
    src = image(h, w)
    cases["median"].append({"src": enc(src), "dst": enc(cv2.medianBlur(src, 3))})
for h, w in [(40, 60), (100, 100), (8, 8), (300, 200)]:
    src = image(h, w)
    t, _ = cv2.threshold(src, 0, 255, cv2.THRESH_BINARY | cv2.THRESH_OTSU)
    cases["otsu"].append({"src": enc(src), "t": t})
for h, w, k in [(40, 50, 3), (60, 70, 7), (90, 100, 13), (100, 120, 31), (150, 160, 51), (200, 220, 67)]:
    src = image(h, w)
    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k, k))
    cases["close"].append({"src": enc(src), "k": k, "dst": enc(cv2.morphologyEx(src, cv2.MORPH_CLOSE, kernel))})
for h, w in [(60, 90), (80, 80), (120, 200), (45, 300)]:
    mask = (cv2.GaussianBlur(rng.random((h, w)).astype(np.float32), (0, 0), 3) > 0.52).astype(np.uint8) * 255
    contours, _ = cv2.findContours(mask, cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
    rects = []
    for c in contours:
        rect = cv2.minAreaRect(c)
        rects.append({"corners": cv2.boxPoints(rect).tolist(), "short": float(min(rect[1]))})
    cases["contours"].append({"src": enc(mask), "rects": rects})

OUT.parent.mkdir(parents=True, exist_ok=True)
OUT.write_text(json.dumps({"cv2": cv2.__version__, "cases": cases}))
print(f"{OUT} ({OUT.stat().st_size // 1024} KB, cv2 {cv2.__version__})")
