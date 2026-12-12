"""The app's reading and book code against the Python reference outputs (samples/expected).

Run: uv run --project apps/python pytest apps/python/tests  (models from `uv run scripts/fetch_models.py`)."""

import importlib.util
import json
import os
import re
import sys
import threading
from pathlib import Path

import pytest
import tomllib

REPO = Path(__file__).resolve().parents[3]
CACHE = REPO / "models/.cache"


@pytest.fixture(scope="module")
def gui(tmp_path_factory):
    os.environ["KETAB_OCR_DATA"] = str(tmp_path_factory.mktemp("data"))
    os.environ["KETAB_OCR_MODELS"] = str(CACHE)  # laid out as on the Hub, as the app's model folder
    os.environ["KETAB_GUI_IMPORT"] = "1"  # the window classes too
    os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
    spec = importlib.util.spec_from_file_location("ketab_gui", REPO / "apps/python/ketab_gui.py")
    module = importlib.util.module_from_spec(spec)
    sys.modules["ketab_gui"] = module  # dataclasses look their module up here
    spec.loader.exec_module(module)
    return module


def test_header_matches_dev_project():
    header = (REPO / "apps/python/ketab_gui.py").read_text(encoding="utf-8")
    deps = json.loads(re.search(r"^# dependencies = (\[.*\])$", header, re.M).group(1))
    project = tomllib.loads((REPO / "apps/python/pyproject.toml").read_text(encoding="utf-8"))
    assert deps == project["project"]["dependencies"]


def test_models_match_the_lock(gui):
    lock = json.loads((REPO / "models/models.lock.json").read_text(encoding="utf-8"))
    assert lock["revision"] == gui.REVISION
    assert {name: (f["size"], f["sha256"]) for name, f in lock["files"].items()} == gui.MODELS
    assert set(gui.PINNED.book_files) == {name for name, f in lock["files"].items() if f.get("pack") == "book"}
    assert gui.PINNED.tag == lock["upstream_tag"]


def test_page_numbers(gui):
    assert gui.page_numbers("1-3, 5", 10) == [1, 2, 3, 5]
    assert gui.page_numbers("۱-۳، ۵", 10) == [1, 2, 3, 5]
    assert gui.page_numbers("8-12", 10) is None
    assert gui.page_numbers("x", 10) is None


def test_selection_reads_like_the_reference(gui):
    """A selection over the whole image reads as KetabOCR with the line finder does (samples/expected)."""
    reference = json.loads((REPO / "samples/expected/reference.json").read_text(encoding="utf-8"))["images"]
    for name in ("lines/real_kaveh_paragraph.png", "lines/synth_three_lines.png", "lines/upstream_example_1.png"):
        _, gray = gui.open_image(REPO / "samples" / name)
        lines = gui.read_selection(gray, (0, 0, gray.shape[1], gray.shape[0]))
        assert "\n".join(ln.text for ln in lines) == reference[name]["finder"]["text"], name


def test_read_page_finds_a_whole_newspaper_page(gui):
    _, gray = gui.open_image(REPO / "samples/pages/kaveh_1921_no11_p3.jpg")
    lines = gui.read_page(gray)
    assert len(lines) > 50
    assert all(ln.box is not None and ln.text for ln in lines)


def test_book_stops_and_goes_on_to_the_reference_markdown(gui, tmp_path):
    """The test book, stopped after two pages and continued, gives the reference's book.md."""
    from ketab_ocr.book.convert import load_models

    models = load_models(model_dir=CACHE)
    c = gui.Conversion(str(REPO / "samples/book/test_book.pdf"), "گلستان", list(range(1, 7)), str(tmp_path / "out"))
    c.formats = ["md", "docx", "pdf"]
    stop = threading.Event()

    def changed():
        if c.done >= 2:
            stop.set()

    with pytest.raises(InterruptedError):
        gui.convert(c, models, stop, changed)
    assert c.count_done() == 2
    gui.convert(c, models, threading.Event(), lambda: None)
    assert c.count_done() == 6
    markdown = (tmp_path / "out/book.md").read_text(encoding="utf-8")
    assert markdown == (REPO / "samples/expected/book/book.md").read_text(encoding="utf-8")
    for name in ("book.docx", "searchable.pdf"):
        assert (tmp_path / "out" / name).stat().st_size > 1000, name
    for name in ("book.epub", "book.html"):  # not chosen
        assert not (tmp_path / "out" / name).exists(), name


def test_book_models_include_the_reader(gui, tmp_path):
    """Book mode reads with the reader too: with only the book models in place, they are not ready."""
    m = gui.ModelSet("v0", "0" * 40, "v10", gui.MODELS, tmp_path)
    for name in m.book_files:
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        (tmp_path / name).symlink_to(CACHE / name)
    assert gui.installed(m.book_files, m) and not gui.installed(m.book_needs, m)
    from ketab_ocr.book.convert import load_models

    for name in m.reader_files:
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        (tmp_path / name).symlink_to(CACHE / name)
    assert gui.installed(m.book_needs, m)
    load_models(model_dir=tmp_path)  # everything book mode loads is in book_needs


def test_window_in_both_languages(gui):
    """The real window, with no screen: opens a page, reads it, switches to Farsi (right to left) and back."""
    from PySide6.QtCore import Qt

    app = gui.make_app([])
    gui.FA = False
    window = gui.Window(str(REPO / "samples/lines/synth_three_lines.png"))
    window.show()
    read = window.read_tab
    assert read.gray is not None and read.read_all.isEnabled()
    read.read(False)
    while read.busy:
        app.processEvents()
    assert read.text.toPlainText()
    for fa in (True, False):
        gui.FA = fa
        window.build(2)
        assert window.tabs.tabText(0) == gui.T("tab_read")
        assert app.layoutDirection() == (Qt.LayoutDirection.RightToLeft if fa else Qt.LayoutDirection.LeftToRight)
    window.close()
