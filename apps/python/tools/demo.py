"""The manual's demo GIF (docs/manuals/python/images/<lang>/demo.gif), rendered from the real window with no screen
(Qt's offscreen platform), as screenshots.py does: open a page of the test book, select a paragraph, read it, read the
whole page. Frames go to a scratch folder; ffmpeg makes the GIF.

    KETAB_OCR_DATA=<scratch folder> uv run --project apps/python apps/python/tools/demo.py en   (then fa)
"""

import importlib.util
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
os.environ["KETAB_GUI_IMPORT"] = "1"
if not os.environ.get("KETAB_OCR_DATA"):
    sys.exit("set KETAB_OCR_DATA to a scratch folder")
spec = importlib.util.spec_from_file_location("ketab_gui", REPO / "apps/python/ketab_gui.py")
gui = importlib.util.module_from_spec(spec)
sys.modules["ketab_gui"] = gui
spec.loader.exec_module(gui)

from PySide6.QtCore import QRect  # noqa: E402
from PySide6.QtWidgets import QPushButton  # noqa: E402

FPS = 10
lang = sys.argv[1] if len(sys.argv) > 1 else "en"
out = REPO / "docs/manuals/python/images" / lang / "demo.gif"
frames = Path(tempfile.mkdtemp())
app = gui.make_app(sys.argv)
gui.FA = lang == "fa"
window = gui.Window()
window.show()
count = 0


def record(seconds, until=None):
    """Frames for `seconds`, or until `until()` holds (then nothing more)."""
    global count
    start = time.monotonic()
    while (until is None and time.monotonic() - start < seconds) or (until is not None and not until()):
        app.processEvents()
        window.grab().save(str(frames / f"{count:05d}.png"))
        count += 1
        time.sleep(1 / FPS)


def click(key):
    next(b for b in window.findChildren(QPushButton) if b.text() == gui.T(key) and b.isVisible()).click()


read = window.read_tab
record(1)
read.open(str(REPO / "samples/pages/golestan_p3.png"))
record(1)
x, y, w, h = 78, 235, 1010, 330  # the first paragraph, dragged open from its top-right corner
for k in range(1, 11):
    read.page.selection = QRect(x + w - w * k // 10, y, w * k // 10, h * k // 10)
    read.page.selection_changed.emit()
    record(0.1)
record(0.5)
click("read_selection")
record(0, lambda: not read.busy and read.text.toPlainText())
record(2)
click("read_page")
record(0, lambda: not read.busy and len(read.page.lines) > 10)
record(3)
# a palette per GIF keeps the text sharp; 900 px wide at most
scale = "fps=10,scale='min(900,iw)':-1:flags=lanczos"
pattern = str(frames / "%05d.png")
subprocess.run(
    [
        "ffmpeg",
        "-v",
        "error",
        "-y",
        "-framerate",
        str(FPS),
        "-i",
        pattern,
        "-vf",
        f"{scale},palettegen=stats_mode=diff",
        str(frames / "palette.png"),
    ],
    check=True,
)
subprocess.run(
    [
        "ffmpeg",
        "-v",
        "error",
        "-y",
        "-framerate",
        str(FPS),
        "-i",
        pattern,
        "-i",
        str(frames / "palette.png"),
        "-lavfi",
        f"{scale} [x]; [x][1:v] paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle",
        str(out),
    ],
    check=True,
)
print(out, f"{count} frames, {out.stat().st_size // 1024} KB")
