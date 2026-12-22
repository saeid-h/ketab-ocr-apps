"""The manual's screenshots (docs/manuals/python/images/<lang>/), rendered from the real window with no screen
(Qt's offscreen platform), walking the four steps as a user does. One language per empty data folder, so the model
downloads are shown (and tested):

    KETAB_OCR_DATA=<empty folder> uv run --project apps/python apps/python/tools/screenshots.py en   (then fa)

KETAB_SHOTS=<folder> writes the pictures there instead. With KETAB_OCR_MODELS=models/.cache nothing is downloaded (and
05-pdf, which shows the question about the book models, is not made).
"""

import importlib.util
import os
import sys
import time
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
os.environ["KETAB_GUI_IMPORT"] = "1"
if not os.environ.get("KETAB_OCR_DATA"):
    sys.exit("set KETAB_OCR_DATA to an empty scratch folder")
spec = importlib.util.spec_from_file_location("ketab_gui", REPO / "apps/python/ketab_gui.py")
gui = importlib.util.module_from_spec(spec)
sys.modules["ketab_gui"] = gui
spec.loader.exec_module(gui)

lang = sys.argv[1] if len(sys.argv) > 1 else "en"
out = Path(os.environ.get("KETAB_SHOTS", REPO / "docs/manuals/python/images")) / lang
out.mkdir(parents=True, exist_ok=True)
gui.settings().setValue("theme", "light")
gui.settings().setValue("language", lang)
app = gui.make_app(sys.argv)
window = gui.Window()
window.resize(1200, 780)
window.show()
name = "گلستان" if gui.FA else "Golestan"


def wait(done, seconds=1800):
    start = time.monotonic()
    while not done():
        if time.monotonic() - start > seconds:
            raise TimeoutError("the app did not get there in time")
        app.processEvents()
        time.sleep(0.05)
    for _ in range(5):
        app.processEvents()
        time.sleep(0.05)


def shot(file):
    wait(lambda: not gui.TASKS)
    window.grab().save(str(out / f"{file}.png"))
    print(f"{lang}/{file}.png", flush=True)


# a photo, through the four steps
window.open_image((REPO / "samples/pages/golestan_worn.png").read_bytes(), name)
shot("02-read")
window.view.read_page.click()
wait(lambda: window.step == "check")
shot("03-check")
while window.view.line is not None:
    window.view.on_accept()
window.go("export")
shot("04-export")

# a book
window.open_file(str(REPO / "samples/book/golestan_worn.pdf"))
window.view.name.setText(name)
if not gui.installed(gui.active().book_needs):
    shot("05-pdf")
    window.book_models.download()
    wait(lambda: window.book_models.task is None)
    if not gui.installed(gui.active().book_needs):
        sys.exit("the book models were not installed")
window.view.go()
book = window.item
if book.reading:
    wait(lambda: book.done >= 4 or not book.reading)
shot("06-book-read")
wait(lambda: not book.reading)
window.go("check")
wait(lambda: window.view.page.pixmap is not None)
shot("07-book-check")
while window.view.line is not None:
    window.view.on_accept()
window.go("export")
window.view.make.click()
wait(lambda: not book.writing)
if not book.files():
    sys.exit("the book's files were not made")
shot("08-book-export")

# the first screen, with something left to check
window.open_image((REPO / "samples/pages/golestan_worn.png").read_bytes(), gui.T("screenshot"))
window.view.read_page.click()
wait(lambda: window.step == "check")
window.set_theme("dark")
shot("11-dark")
window.set_theme("light")
window.home()
shot("01-home")

window.settings()
shot("09-settings")
if os.environ.get("KETAB_SHOTS"):  # for looking at, not for the manual
    bar = window.view.verticalScrollBar()
    bar.setValue(bar.maximum())
    shot("10-settings-end")
    news = {"en": "What is new in this version.", "fa": "تازه‌های این نسخه."}
    window.offer = gui.AppUpdate("99.0.0", "r", "ketab_gui.py", 120000, news)
    window.home()
    shot("x-offer")
gui.crash_stop()
app.quit()
