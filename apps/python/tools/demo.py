"""The manual's demo GIF (docs/manuals/python/images/<lang>/demo.gif), rendered from the real window with no screen
(Qt's offscreen platform), as screenshots.py does: open a worn page, read it, keep one line, correct the other, and
come to the text. Frames go to a scratch folder; ffmpeg makes the GIF.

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

FPS = 10
lang = sys.argv[1] if len(sys.argv) > 1 else "en"
out = REPO / "docs/manuals/python/images" / lang / "demo.gif"
frames = Path(tempfile.mkdtemp())
gui.settings().setValue("theme", "light")
gui.settings().setValue("language", lang)
app = gui.make_app(sys.argv)
window = gui.Window()
window.resize(1100, 720)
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


record(1)
window.open_image((REPO / "samples/pages/golestan_worn.png").read_bytes(), "گلستان" if gui.FA else "Golestan")
record(1.5)
window.view.read_page.click()
record(0, lambda: window.step == "check")
record(2)
check = window.view
right = ["گناه فاحش ندرد و وظیفهٔ روزی به خطای منکر نبرد.", "دوستان را کجا کنی محروم"]  # as the book has them
for text in right:
    check.edit()
    record(0.5)
    check.text.setPlainText(text)
    check.edit()
    record(1.5)
    check.on_accept()
    record(0.8)
check.to_export()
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
