"""The manual's screenshots (docs/manuals/python/images/<lang>/), rendered from the real window with no screen
(Qt's offscreen platform). One language per empty data folder, so the model downloads are shown (and tested):

    KETAB_OCR_DATA=<empty folder> uv run --project apps/python apps/python/tools/screenshots.py en   (then fa)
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

from PySide6.QtCore import QRect  # noqa: E402
from PySide6.QtWidgets import QApplication, QLabel, QLineEdit, QPushButton  # noqa: E402

lang = sys.argv[1] if len(sys.argv) > 1 else "en"
out = REPO / "docs/manuals/python/images" / lang
out.mkdir(parents=True, exist_ok=True)
app = gui.make_app(sys.argv)
gui.FA = lang == "fa"
window = gui.Window()
window.show()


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


def shot(name):
    wait(lambda: True)
    window.grab().save(str(out / f"{name}.png"))
    print(f"{lang}/{name}.png", flush=True)


def click(parent, key):
    next(b for b in parent.findChildren(QPushButton) if b.text() == gui.T(key) and b.isVisible()).click()


shot("01-home")
read = window.read_tab
read.open(str(REPO / "samples/pages/kaveh_1921_no11_p3.jpg"))
read.page.selection = QRect(655, 745, 480, 200)
read.page.selection_changed.emit()
shot("02-select")
click(read, "read_selection")
wait(lambda: not read.busy and read.text.toPlainText())
shot("03-result")
click(read, "read_page")
wait(lambda: not read.busy and len(read.page.lines) > 20)
shot("04-page")
read.open(str(REPO / "samples/book/test_book.pdf"))
wait(lambda: read.gray is not None and not read.tasks)
read.page_box.setValue(2)
wait(lambda: not read.tasks)
click(read, "read_page")
wait(lambda: not read.busy and read.page.lines)
shot("05-pdf")

window.tabs.setCurrentIndex(1)
books = window.books_tab
if not gui.installed(gui.BOOK):
    shot("06-models")
    click(books, "book_models_download")
    wait(lambda: books.progress[0] > books.progress[1] / 4)
    shot("07-download")
    wait(lambda: books.download_task is None)
    if not gui.installed(gui.BOOK):
        sys.exit("the book models were not installed")
books.setup(str(REPO / "samples/book/test_book.pdf"), 6)
books.setup_card.findChildren(QLineEdit)[0].setText("گلستان" if gui.FA else "Golestan")
shown = Path("~/Documents/Ketab OCR") / (
    "گلستان" if gui.FA else "Golestan"
)  # as a user sees it, not the scratch folder
where = gui.T("book_output", gui.OUTPUT / ("گلستان" if gui.FA else "Golestan"))
next(w for w in books.setup_card.findChildren(QLabel) if w.text() == where).setText(gui.T("book_output", shown))
shot("08-setup")
click(books, "book_start")
conversion = window.conversions.all[0]
wait(lambda: conversion.done >= 2)
shot("09-running")
wait(lambda: conversion.state in ("done", "failed"))
shot("10-done")

window.tabs.setCurrentIndex(2)
shot("11-help")
about = window.tabs.currentWidget()
about.verticalScrollBar().setValue(about.verticalScrollBar().maximum())
shot("12-about")
QApplication.quit()
