"""The app's reading and book code against the Python reference outputs (samples/expected).

Run: uv run --project apps/python pytest apps/python/tests  (models from `uv run scripts/fetch_models.py`)."""

import base64
import importlib.util
import json
import os
import re
import sys
import threading
import time
from pathlib import Path

import pytest
import tomllib
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.hashes import SHA256
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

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
        tops = [ln.box[1] for ln in lines]  # each line knows its place, so Check can show its print
        assert tops == sorted(set(tops)) and all(ln.box[3] - ln.box[1] < gray.shape[0] for ln in lines[1:]), name


def test_selection_lines_are_placed_on_the_page(gui):
    """The lines of a part of the page are where the whole page has them."""
    _, gray = gui.open_image(REPO / "samples/pages/golestan_p3.png")
    whole = {ln.text: ln.box for ln in gui.read_page(gray)}
    part = [ln for ln in gui.read_selection(gray, (78, 235, 1088, 565)) if ln.text in whole]
    assert len(part) >= 3
    for ln in part:
        assert all(abs(a - b) < 25 for a, b in zip(ln.box, whole[ln.text], strict=True)), ln


def test_read_page_finds_a_whole_newspaper_page(gui):
    _, gray = gui.open_image(REPO / "samples/pages/kaveh_1921_no11_p3.jpg")
    lines = gui.read_page(gray)
    assert len(lines) > 50
    assert all(ln.box is not None and ln.text for ln in lines)


def test_book_stops_and_goes_on_to_the_reference_markdown(gui, tmp_path):
    """The test book, stopped after two pages and continued, gives the reference's book.md."""
    from ketab_ocr.book.convert import load_models

    models = load_models(model_dir=CACHE)
    pdf = str(REPO / "samples/book/test_book.pdf")
    c = gui.Conversion.new(pdf, "گلستان", list(range(1, 7)), tmp_path / "out")
    stop = threading.Event()

    def changed():
        if c.done >= 2:
            stop.set()

    with pytest.raises(InterruptedError):
        gui.read_book(c, models, stop, changed)
    assert c.count_done() == 2 and c.check_pages() == [1, 2]
    gui.read_book(c, models, threading.Event(), lambda: None)
    assert c.count_done() == 6
    gui.write_book(c, ["md", "docx", "pdf"])
    markdown = (tmp_path / "out/book.md").read_text(encoding="utf-8")
    assert markdown == (REPO / "samples/expected/book/book.md").read_text(encoding="utf-8")
    for name in ("book.docx", "searchable.pdf"):
        assert (tmp_path / "out" / name).stat().st_size > 1000, name
    for name in ("book.epub", "book.html"):  # not chosen
        assert not (tmp_path / "out" / name).exists(), name
    assert c.written == ["pdf", "docx", "md"]


@pytest.fixture(scope="module")
def worn(gui, tmp_path_factory):
    """Page 3 of the worn book, read: it has lines the reader was not sure of."""
    from ketab_ocr.book.convert import load_models

    out = tmp_path_factory.mktemp("worn") / "out"
    c = gui.Conversion.new(str(REPO / "samples/book/golestan_worn.pdf"), "گلستان", [3], out)
    gui.read_book(c, load_models(model_dir=CACHE), threading.Event(), lambda: None)
    c.state = "read"
    return c


def test_correction_goes_into_every_file(gui, worn):
    out = Path(worn.out)
    assert worn.left(3) == 2 and worn.page_image(3).width > 500
    first, second = [i for i, ln in worn.check_lines(3) if ln.unsure]
    gui.write_book(worn, ["docx"])
    (out / "book.docx").write_bytes(b"the user's own changes")
    worn.correct(3, first, "سطرِ اصلاح‌شدهٔ ۱۲")
    worn.correct(3, second, dict(worn.check_lines(3))[second].text)  # it was right
    gui.write_book(worn, ["md"])
    assert "سطرِ اصلاح‌شدهٔ ۱۲" in (out / "book.md").read_text(encoding="utf-8")
    assert worn.left(3) == 0 and worn.written == ["docx", "md"]
    assert (out / "book.docx").read_bytes() == b"the user's own changes"  # made again only when asked for
    again = gui.Conversion(worn.pdf, worn.title, [3], worn.out)  # as after a restart
    assert again.left(3) == 0
    line = json.loads(worn.page_file(3).read_text(encoding="utf-8"))["lines"][first]
    from ketab_ocr.bidi import visual_label

    assert line["visual"] == visual_label(line["text"])  # what the searchable PDF is made from


def test_books_of_the_version_before(gui, worn):
    """books.json of 0.2: a book that was done has its files, one that was not goes on; neither has .check files."""
    old = {"pdf": worn.pdf, "title": "x", "pages": [3], "out": worn.out, "formats": ["md"], "done": 1}
    file = gui.DATA / "books.json"
    file.write_text(json.dumps([{**old, "state": "done"}, {**old, "state": "stopped", "pages": [3, 4]}]))
    try:
        done, stopped = gui.Conversions(lambda: None).all
    finally:
        file.unlink()
    assert (done.state, done.written, done.finished) == ("read", ["md"], True)
    assert (stopped.state, stopped.done, stopped.written) == ("stopped", 1, [])
    marks = worn.page_file(3, "check")
    kept = marks.read_text()
    marks.unlink()
    assert gui.Conversion(worn.pdf, "x", [3], worn.out).left(3) == 0
    marks.write_text(kept)


def test_document_is_kept_with_its_corrections(gui):
    d = gui.Document.create((REPO / "samples/lines/synth_three_lines.png").read_bytes(), "three")
    box = (0, 0, 9, 9)
    d.set_lines([gui.Line("یک", 0.99, box), gui.Line("دو", 0.5, box), gui.Line("سه", 0.6, box)], 1.0)
    assert d.left(0) == 2 and not d.finished
    d.correct(0, 1, "دوم")
    assert d.text == "یک\nدوم\nسه"
    d.text = "سرآغاز\nیک\nدوم\nسه"  # the user's own changes stay
    d.correct(0, 2, "سوم")
    assert d.text == "سرآغاز\nیک\nدوم\nسوم" and d.finished
    again = next(x for x in gui.Documents().all if x.id == d.id)
    assert (again.text, again.lines, again.title) == (d.text, d.lines, "three")
    documents = gui.Documents()
    documents.delete(documents.all[0])
    assert not d.folder.exists()
    with pytest.raises(Exception):  # noqa: B017
        gui.Document.create(b"no image", "x")


def test_app_update_check(gui, monkeypatch):
    """apps.json as the release makes it: newer, the same, older, a bad name, not signed by us, no network."""
    keys = ec.generate_private_key(ec.SECP256R1())
    public = keys.public_key().public_bytes(Encoding.DER, PublicFormat.SubjectPublicKeyInfo)
    monkeypatch.setattr(gui, "UPDATE_KEY", base64.b64encode(public).decode())
    files = {"any": {"name": "ketab_gui.py", "size": 1000, "sha256": "0" * 64}}
    entry = {"schema": 1, "release": "release-2030.01.01", "news": {"en": "New", "fa": "تازه"}}

    def serve(version, signature=None, **changes):
        data = {**entry, "apps": {"python": {"version": version, "files": files}}, **changes}
        text = json.dumps(data).encode()
        sig = keys.sign(text, ec.ECDSA(SHA256())) if signature is None else signature
        monkeypatch.setattr(
            gui, "_get", {gui.MODEL_LIST + "apps.json": text, gui.MODEL_LIST + "apps.json.sig": sig}.get
        )

    serve("99.0.0")
    update = gui.check_app()
    assert update.version == "99.0.0" and update.news["fa"] == "تازه"
    assert update.url.endswith("/ketab-ocr-apps/releases/download/release-2030.01.01/ketab_gui.py")
    for version in (gui.APP_VERSION, "0.0.1"):
        serve(version)
        assert gui.check_app() is None
    for changes in ({"release": "../../other/repo"}, {"schema": 2}):
        serve("99.0.0", **changes)
        with pytest.raises(ValueError):
            gui.check_app()

    def offline(url):
        raise OSError("no network")

    monkeypatch.setattr(gui, "_get", offline)
    with pytest.raises(OSError):
        gui.check_app()

    for signature in (keys.sign(b"another list", ec.ECDSA(SHA256())), b"", b"not a signature"):
        serve("99.0.0", signature)
        with pytest.raises(ValueError, match="not signed by us"):
            gui.check_app()


def test_the_real_update_key_is_in_the_app(gui, monkeypatch):
    """samples/app-update is signed with the real key, whose public half is in the app."""

    def read(url):
        return (REPO / "samples/app-update" / url.rsplit("/", 1)[1]).read_bytes()

    monkeypatch.setattr(gui, "_get", read)
    assert gui.check_app() is None
    monkeypatch.setattr(gui, "_get", lambda url: read(url) if url.endswith(".sig") else read(url) + b" ")
    with pytest.raises(ValueError, match="not signed by us"):
        gui.check_app()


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


@pytest.fixture
def window(gui):
    app = gui.make_app([])
    gui.FA = False
    w = gui.Window()
    w.show()
    w.wait = lambda done: _wait(app, done)
    yield w
    w.close()
    gui.FA = False


def _wait(app, done, seconds=120):
    end = time.monotonic() + seconds
    while not done():
        assert time.monotonic() < end, "the app did not get there in time"
        app.processEvents()
        time.sleep(0.01)
    app.processEvents()


def test_photo_from_open_to_export(gui, window):
    """As a user does it: open, read, check with the keyboard, correct a line, copy the text; then find it again."""
    from PySide6.QtCore import Qt
    from PySide6.QtTest import QTest

    window.open_file(str(REPO / "samples/pages/golestan_worn.png"))
    assert window.step == "read" and not window.available("export")
    d = window.item
    window.view.read_page.click()
    window.wait(lambda: window.step == "check")
    left = d.left(0)
    assert left >= 2
    window.wait(window.view.hasFocus)
    QTest.keyClick(window.view, Qt.Key.Key_Return)  # it's right
    assert d.left(0) == left - 1
    line = window.view.line
    QTest.keyClick(window.view, Qt.Key.Key_Tab)
    assert window.view.text.hasFocus()
    window.view.text.setPlainText("سطرِ درست")
    assert window.view.accept.text() == gui.T("check_save")
    QTest.keyClick(window.view.text, Qt.Key.Key_Return)
    assert d.lines[line].text == "سطرِ درست" and "سطرِ درست" in d.text.split("\n")
    window.view.page.line_clicked.emit(0)  # a line the app was sure of
    assert window.view.line == 0
    window.home()
    assert d.finished and d.image is None  # both unsure lines are answered; the image is read again when needed
    window.open(d)
    assert window.step == "export"
    window.view.copy()
    assert gui.QApplication.clipboard().text() == d.text
    window.home()
    assert d.finished


def test_book_from_open_to_export(gui, window):
    """Whole PDF, one page: the book is read, checked and written, and its files are listed."""
    window.open_file(str(REPO / "samples/book/golestan_worn.pdf"))
    view = window.view
    view.radios["some"].setChecked(True)
    view.pages.setText("30")
    view.go()
    assert not view.wrong.isHidden()
    view.pages.setText("3")
    view.go()
    book = window.item
    window.wait(lambda: book.state == "read")
    assert window.available("check")
    window.go("check")
    window.wait(lambda: window.view.page.pixmap is not None)
    while window.view.line is not None:
        window.view.on_accept()
    assert book.left(3) == 0
    window.view.to_export()
    for key, box in window.view.checks.items():
        box.setChecked(key == "md")
    window.view.make.click()
    window.wait(lambda: not book.writing)
    assert [p.name for p in book.files()] == ["book.md"]
    window.home()
    assert book.finished
    window.conversions.delete(book)
    assert (Path(book.out) / "book.md").exists() and not (Path(book.out) / "pages").exists()


def test_every_screen_in_both_languages_and_themes(gui, window, monkeypatch):
    from PySide6.QtCore import Qt

    app = gui.QApplication.instance()
    monkeypatch.setattr(gui, "check_app", lambda: gui.AppUpdate("99.0.0", "r", "ketab_gui.py", 120000, {"en": "New"}))
    window.settings()
    window.check_for_app(None)
    window.wait(lambda: window.offer is not None)
    for theme in ("dark", "light"):
        window.set_theme(theme)
        assert app.palette().window().color().name().upper() == gui.COLORS["background"][theme == "dark"]
        for language, direction in (("fa", Qt.LayoutDirection.RightToLeft), ("en", Qt.LayoutDirection.LeftToRight)):
            window.set_language(language)
            window.wait(lambda direction=direction: app.layoutDirection() == direction)
            assert any("99" in x.text() or "۹۹" in x.text() for x in window.findChildren(gui.QLabel))
            window.home()
            window.settings()


def test_documents_are_not_kept_when_the_user_says_so(gui, window):
    window.open_file(str(REPO / "samples/lines/synth_three_lines.png"))
    folder = window.item.folder
    gui.settings().setValue("keep_documents", False)
    window.close()
    gui.settings().setValue("keep_documents", True)
    assert not folder.exists()
