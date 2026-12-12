# /// script
# requires-python = ">=3.10"
# dependencies = ["ketab-ocr==1.7.0", "PySide6>=6.8"]
# ///
"""Ketab OCR desktop: read printed Persian from images, screenshots and PDFs, and convert PDF books, with the
ketab-ocr package itself (no port). Run it with uv, on Windows, macOS or Linux:

    uv run ketab_gui.py

The reader is Ketab OCR by Nima Akbarzadeh (@iw4p), https://github.com/iw4p/ketab-ocr (Apache-2.0).
This file: MIT, https://github.com/saeid-h/ketab-ocr-apps.
"""

from __future__ import annotations

import contextlib
import hashlib
import io
import json
import os
import sys
import threading
import time
import webbrowser
from dataclasses import asdict, dataclass, field
from pathlib import Path

APP_VERSION = "0.2.0"
KETAB_OCR_VERSION = "1.7.0"
HF_REPO = "iw4p/ketab-ocr"
# The models are pinned to one Hugging Face revision (models/models.lock.json in the repository) and checked on download.
REVISION = "0ceafb03a68d9aa74376417e6bb516c2d6705342"
MODELS = {  # name -> (size, sha256)
    "models/v10.onnx": (23339550, "98208e30cc78d10baa4db833f6152904b70ff36d9690fb96dc310ae23e15d144"),
    "book/lines.onnx": (4826590, "6e58ad7b36ebe196f8dfabc26bb5a47e2dde247d8aba0c084149a00ef67af85e"),
    "book/layout.onnx": (171722087, "64adb853ad237a360abba97dbebd40e57e6074368c1ad6673b11430e9d0a565d"),
    "book/couplets.onnx": (7651657, "dde9a28ca81d40702cce02293f76321425727a976eb74cddb74b15693f649139"),
    "book/english.onnx": (7851242, "4fe33db7096d5f684c4432f857f395c82a6cdfae783bee493aff207ee1e888fb"),
    "book/tables.onnx": (7758305, "d57a942af6a2f57d6a4a0372573c696a2379bf5857c45e2ac69993f3b334514b"),
}
READER = ["models/v10.onnx", "book/lines.onnx"]
BOOK = ["book/layout.onnx", "book/couplets.onnx", "book/english.onnx", "book/tables.onnx"]
BOOK_NEEDS = READER + BOOK  # book mode reads the lines with the reader too
# the files ketab-ocr's build_outputs writes; the ones not chosen are deleted after it
FORMATS = {"pdf": "searchable.pdf", "docx": "book.docx", "epub": "book.epub", "md": "book.md", "html": "book.html"}
LOW_CONFIDENCE = 0.85  # lines below this are marked for checking, as in the other apps
MANUAL = "https://github.com/saeid-h/ketab-ocr-apps/blob/main/docs/manuals/python/"


def _data_dir() -> Path:
    """Settings, models and the list of conversions: %LOCALAPPDATA%\\KetabOCR, ~/Library/Application Support/KetabOCR
    or ~/.local/share/KetabOCR (KETAB_OCR_DATA overrides it)."""
    if os.environ.get("KETAB_OCR_DATA"):
        return Path(os.environ["KETAB_OCR_DATA"])
    if sys.platform == "win32":
        return Path(os.environ.get("LOCALAPPDATA", Path.home() / "AppData/Local")) / "KetabOCR"
    if sys.platform == "darwin":
        return Path.home() / "Library/Application Support/KetabOCR"
    return Path(os.environ.get("XDG_DATA_HOME", Path.home() / ".local/share")) / "KetabOCR"


DATA = _data_dir()
# laid out as on the Hub (models/v10.onnx, book/*.onnx); KETAB_OCR_MODELS points at another such folder (the tests do)
MODEL_DIR = Path(os.environ.get("KETAB_OCR_MODELS", DATA / "models"))
OUTPUT = (
    Path(os.environ["KETAB_OCR_DATA"]) / "Documents/Ketab OCR"
    if os.environ.get("KETAB_OCR_DATA")
    else (Path.home() / "Documents/Ketab OCR")
)

# ---------------------------------------------------------------- crash report

CRASH_LOG = DATA / "crash.log"  # shown in Help, to copy into an issue; no text or images read
_MARKER = DATA / "running.txt"  # what the app is doing; left behind when it does not end normally
_faults = None  # the file faulthandler writes crashes in native code to (kept open)


def crash_log_start() -> None:
    """Report the last run if it did not end normally; catch errors that would end this one."""
    global _faults
    import faulthandler
    import platform

    crash_record.environment = (  # type: ignore[attr-defined]
        f"Ketab OCR {APP_VERSION} (Python), ketab-ocr {KETAB_OCR_VERSION}, {platform.platform()} {platform.machine()}, "
        f"{os.cpu_count()} CPUs, Python {sys.version.split()[0]}"
    )
    DATA.mkdir(parents=True, exist_ok=True)
    if CRASH_LOG.exists() and CRASH_LOG.stat().st_size > 64 * 1024:  # keep the newest part
        CRASH_LOG.write_bytes(CRASH_LOG.read_bytes()[-64 * 1024 :])
    if _MARKER.exists():
        crash_record("The app closed unexpectedly", "Last activity: " + _MARKER.read_text(encoding="utf-8"))
    _faults = open(CRASH_LOG, "a", encoding="utf-8")  # noqa: SIM115
    faulthandler.enable(_faults)
    crash_note("started")
    previous = sys.excepthook

    def hook(kind, value, tb):
        import traceback

        crash_record("Unhandled error", "".join(traceback.format_exception(kind, value, tb)))
        previous(kind, value, tb)

    sys.excepthook = hook
    threading.excepthook = lambda a: hook(a.exc_type, a.exc_value, a.exc_traceback)


def crash_note(activity: str) -> None:
    """What the app is doing now: in the report if it crashes meanwhile."""
    with contextlib.suppress(OSError):
        _MARKER.write_text(time.strftime("%Y-%m-%d %H:%M:%S ") + activity, encoding="utf-8")


def crash_stop() -> None:
    """On a normal exit."""
    _MARKER.unlink(missing_ok=True)


def crash_record(what: str, details: str) -> None:
    try:
        env = getattr(crash_record, "environment", f"Ketab OCR {APP_VERSION} (Python)")
        with open(CRASH_LOG, "a", encoding="utf-8") as f:
            f.write(f"=== {time.strftime('%Y-%m-%d %H:%M:%S')} {what}\n{env}\n{details.rstrip()}\n\n")
    except OSError:
        pass


# ---------------------------------------------------------------- text, English and Farsi

FA = False

EN = {
    "app_name": "Ketab OCR",
    "tagline": "Read printed Persian text from images, screenshots and PDFs, on your computer.",
    "tab_read": "Read",
    "tab_books": "Books",
    "tab_about": "Help and about",
    "open_image": "Open image",
    "open_pdf": "Open PDF",
    "paste": "Paste",
    "page": "Page",
    "of": "of {0}",
    "read_selection": "Read selection",
    "read_page": "Read page",
    "reading": "Reading…",
    "loading_model": "Loading the reader…",
    "downloading_reader": "Downloading the reader ({0} of {1} MB, once)…",
    "reader_failed": "The reader could not be downloaded. Check your internet connection and try again.",
    "copy": "Copy",
    "copied": "Copied",
    "save": "Save",
    "saved": "Saved",
    "save_failed": "Could not save the file",
    "text_summary": "{0} lines · {1}% confidence · {2} s",
    "nothing_found": "No text was found. Select a smaller part of the image around the text, or use a sharper image.",
    "low_confidence": "Lines marked in red may have mistakes: check them, or select a smaller part and read again.",
    "error_open": "This image could not be opened.",
    "error_pdf": "This PDF could not be opened. It may be damaged or protected with a password.",
    "empty_read": "Open an image or a PDF, paste a screenshot (Ctrl+V), or drop a file here.",
    "select_hint": "Drag to select the lines to read, or read the whole page. Click a line on the page to copy it.",
    "text_hint": "The text appears here. You can correct it before copying or saving.",
    "line_copied": "Line copied",
    "language": "فارسی",
    "help_title": "How to use Ketab OCR",
    "help_1": "1. On the Read tab, open an image or a PDF, paste a screenshot with Ctrl+V, or drop a file on the window.",
    "help_2": "2. Drag over the page to select the paragraph or lines you want, or read the whole page. For a PDF, choose "
    "the page first.",
    "help_3": "3. After reading a whole page, each line is outlined (red: check it); click a line to copy just that "
    "line. The text on the right can be corrected, copied or saved.",
    "help_4": "4. To convert a whole PDF book, with its headings, poems and footnotes, to a searchable PDF, Word, EPUB, "
    "Markdown and HTML, use the Books tab. Its models (195 MB) are downloaded once, when you ask.",
    "help_tips_title": "Tips for good results",
    "help_tip_1": "• Select only the text: a few lines to a paragraph works best. Pictures and page edges in the "
    "selection can confuse the reader.",
    "help_tip_2": "• Scans and screenshots work very well. For photos, keep the page flat, evenly lit and sharp.",
    "help_tip_3": "• White text on a dark background is fine too.",
    "help_limits_title": "Limits",
    "help_limits": "Printed text only (no handwriting or calligraphy). The Read tab reads lines and paragraphs, one PDF "
    "page at a time; the Books tab converts whole PDF books with their layout. In books, formulas come out as "
    "pictures and text inside pictures is not read.",
    "full_manual": "Open the full user manual",
    "about_credit_title": "Built on Ketab OCR",
    "about_credit": "The text reader and the book pipeline are Ketab OCR by Nima Akbarzadeh (@iw4p): open-source "
    "Persian OCR models and code under the Apache-2.0 licence. This app runs his Python package as it is. Thank you "
    "for making it and sharing it.",
    "about_links": "Project: github.com/iw4p/ketab-ocr\nModels: huggingface.co/iw4p/ketab-ocr\n"
    "Article: “I Solved Persian OCR (Here’s the Proof)”",
    "about_app": "This app: github.com/saeid-h/ketab-ocr-apps (MIT licence)",
    "about_versions": "App {0} · ketab-ocr {1} · reader v10 · models {2} · Python {3} · Qt {4}",
    "crash_title": "If the app closes unexpectedly",
    "crash_none": "No crash recorded. If the app ever closes by itself, a crash report appears here that you can copy "
    "and send with your issue on GitHub.",
    "crash_some": "The app recorded a problem. Please copy the crash report and paste it into an issue on GitHub "
    "(github.com/saeid-h/ketab-ocr-apps/issues). It holds no text or images you read.",
    "crash_copy": "Copy crash report",
    "crash_folder": "Open its folder",
    "about_privacy_title": "Privacy",
    "about_privacy": "Everything runs on your computer. Images, books and text never leave it. The app uses the "
    "internet only to download the models from Hugging Face: the reader on first use, the book models when you ask.",
    "about_licenses_title": "Open-source licences",
    "about_licenses": "Ketab OCR models and code: Apache-2.0 (Nima Akbarzadeh)\nPP-OCRv5 line detector: Apache-2.0 "
    "(PaddlePaddle)\nONNX Runtime: MIT (Microsoft)\nOpenCV: Apache-2.0\nPDFium (pypdfium2): Apache-2.0 / BSD\n"
    "pikepdf: MPL-2.0; Pillow: MIT-CMU; NumPy: BSD\nQt for Python (PySide6): LGPL-3.0",
    "book_title": "Convert a book",
    "book_intro": "Turn a whole PDF book into a searchable PDF, a Word document, an EPUB, Markdown and HTML, with its "
    "headings, poems and footnotes. The conversion runs on your computer.",
    "book_models": "Book models",
    "book_models_missing": "Book mode needs extra models ({0} MB). They are downloaded once, when you ask, from the "
    "models' home on Hugging Face (huggingface.co/iw4p/ketab-ocr). Nothing of yours is sent.",
    "book_models_download": "Download",
    "book_models_progress": "{0} of {1} MB",
    "book_models_ready": "Installed ({0} MB).",
    "book_models_delete": "Delete models",
    "book_models_failed": "The download failed. Check your internet connection and try again.",
    "book_choose": "Choose a PDF book…",
    "book_name": "Book title",
    "book_pages": "Pages",
    "book_all_pages": "All ({0} pages), or e.g. 1-20, 25",
    "book_pages_bad": "Write pages like 1-20, 25 (the book has {0})",
    "book_make": "Make",
    "book_format_pdf": "Searchable PDF",
    "book_format_docx": "Word document",
    "book_format_epub": "EPUB e-book",
    "book_format_md": "Markdown",
    "book_format_html": "HTML",
    "book_makes": "The searchable PDF is made from scanned pages; a PDF with real text needs none.",
    "book_formats_none": "Choose at least one format.",
    "book_output": "Save to: {0}",
    "book_start": "Start",
    "cancel": "Cancel",
    "book_conversions": "Conversions",
    "book_none": "Books you convert are listed here.",
    "book_running": "Page {0} of {1}",
    "book_minutes_left": "about {0} min left",
    "book_writing": "Writing the files…",
    "book_stopped": "Stopped at page {0} of {1}",
    "book_failed": "The conversion failed. Try again: it goes on from the last page.",
    "book_done": "Done: {0} pages",
    "book_waiting": "Waiting",
    "book_stop": "Stop",
    "book_resume": "Continue",
    "book_open_folder": "Open folder",
    "delete": "Delete",
    "book_need_models": "Download the book models first.",
}

FA_TEXT = {
    "app_name": "کتاب OCR",
    "tagline": "متن چاپی فارسی را از تصویر، اسکرین‌شات و PDF بخوانید؛ روی رایانهٔ خودتان.",
    "tab_read": "خواندن",
    "tab_books": "کتاب‌ها",
    "tab_about": "راهنما و درباره",
    "open_image": "باز کردن تصویر",
    "open_pdf": "باز کردن PDF",
    "paste": "چسباندن",
    "page": "صفحه",
    "of": "از {0}",
    "read_selection": "خواندنِ انتخاب",
    "read_page": "خواندنِ صفحه",
    "reading": "در حال خواندن…",
    "loading_model": "در حال بارگذاری خواننده…",
    "downloading_reader": "در حال بارگیریِ خواننده ({0} از {1} مگابایت، یک بار)…",
    "reader_failed": "خواننده بارگیری نشد. اتصالِ اینترنت را بررسی کنید و دوباره امتحان کنید.",
    "copy": "کپی",
    "copied": "کپی شد",
    "save": "ذخیره",
    "saved": "ذخیره شد",
    "save_failed": "فایل ذخیره نشد",
    "text_summary": "{0} سطر · اطمینان {1}٪ · {2} ثانیه",
    "nothing_found": "متنی پیدا نشد. بخش کوچک‌تری از تصویر را دورِ متن انتخاب کنید یا تصویر واضح‌تری به کار ببرید.",
    "low_confidence": "سطرهای قرمز ممکن است غلط داشته باشند: بررسی‌شان کنید، یا بخش کوچک‌تری را انتخاب کنید و دوباره "
    "بخوانید.",
    "error_open": "این تصویر باز نشد.",
    "error_pdf": "این PDF باز نشد. شاید آسیب دیده یا رمز داشته باشد.",
    "empty_read": "تصویر یا PDF باز کنید، اسکرین‌شات را بچسبانید (Ctrl+V)، یا فایلی را این‌جا رها کنید.",
    "select_hint": "بکشید تا سطرهای دلخواه انتخاب شوند، یا کل صفحه را بخوانید. روی هر سطرِ صفحه کلیک کنید تا کپی شود.",
    "text_hint": "متن این‌جا می‌آید. پیش از کپی یا ذخیره می‌توانید اصلاحش کنید.",
    "line_copied": "سطر کپی شد",
    "language": "English",
    "help_title": "راهنمای «کتاب OCR»",
    "help_1": "۱. در زبانهٔ «خواندن» تصویر یا PDF باز کنید، اسکرین‌شات را با Ctrl+V بچسبانید، یا فایلی را روی پنجره رها "
    "کنید.",
    "help_2": "۲. روی صفحه بکشید تا بند یا سطرهای دلخواه انتخاب شوند، یا کل صفحه را بخوانید. در PDF، اول صفحه را انتخاب "
    "کنید.",
    "help_3": "۳. پس از خواندنِ کلِ صفحه، دورِ هر سطر کادر کشیده می‌شود (قرمز: بررسی کنید)؛ روی یک سطر کلیک کنید تا فقط "
    "همان کپی شود. متنِ سمتِ دیگر را می‌توانید اصلاح، کپی یا ذخیره کنید.",
    "help_4": "۴. برای تبدیلِ کلِ یک کتاب PDF، با عنوان‌ها و شعرها و پانویس‌هایش، به PDF جست‌وجوپذیر، Word، EPUB، "
    "مارک‌داون و HTML، به زبانهٔ «کتاب‌ها» بروید. مدل‌هایش (۱۹۵ مگابایت) یک بار و هر وقت بخواهید بارگیری می‌شوند.",
    "help_tips_title": "نکته‌هایی برای نتیجهٔ بهتر",
    "help_tip_1": "• فقط متن را انتخاب کنید؛ چند سطر تا یک بند بهترین نتیجه را می‌دهد. تصویر و لبهٔ صفحه در انتخاب "
    "ممکن است خواننده را گیج کند.",
    "help_tip_2": "• اسکن و اسکرین‌شات بسیار خوب خوانده می‌شوند. در عکس، صفحه صاف، با نورِ یکنواخت و واضح باشد.",
    "help_tip_3": "• متن روشن روی زمینهٔ تیره هم مشکلی ندارد.",
    "help_limits_title": "محدودیت‌ها",
    "help_limits": "فقط متن چاپی (نه دست‌نویس یا خوشنویسی). زبانهٔ «خواندن» سطر و بند را می‌خواند و از PDF هر بار یک "
    "صفحه را؛ زبانهٔ «کتاب‌ها» کلِ کتاب PDF را با چیدمانش تبدیل می‌کند. در کتاب‌ها فرمول‌ها به صورتِ تصویر می‌آیند و "
    "متنِ درونِ تصویرها خوانده نمی‌شود.",
    "full_manual": "باز کردن راهنمای کامل",
    "about_credit_title": "ساخته‌شده بر پایهٔ «کتاب OCR»",
    "about_credit": "خوانندهٔ متن و روشِ تبدیلِ کتاب، «کتاب OCR» ساختهٔ نیما اکبرزاده (@iw4p) است: مدل‌ها و کدِ متن‌باز "
    "OCR فارسی با پروانهٔ Apache-2.0. این برنامه بستهٔ پایتونِ او را همان‌طور که هست اجرا می‌کند. از او برای ساختن و به "
    "اشتراک گذاشتنش سپاسگزاریم.",
    "about_links": "پروژه: github.com/iw4p/ketab-ocr\nمدل‌ها: huggingface.co/iw4p/ketab-ocr\n"
    "مقاله: «I Solved Persian OCR (Here’s the Proof)‎»",
    "about_app": "این برنامه: github.com/saeid-h/ketab-ocr-apps (پروانهٔ MIT)",
    "about_versions": "برنامه {0}\u200f · ketab-ocr {1}\u200f · خواننده v10\u200f · مدل‌ها {2}\u200f · Python {3}\u200f · Qt {4}",
    "crash_title": "اگر برنامه ناگهان بسته شد",
    "crash_none": "خطایی ثبت نشده است. اگر برنامه روزی خودبه‌خود بسته شود، گزارشِ خطا این‌جا می‌آید تا آن را کپی کنید "
    "و همراهِ گزارشِ مشکل در گیت‌هاب بفرستید.",
    "crash_some": "برنامه مشکلی را ثبت کرده است. لطفاً گزارشِ خطا را کپی کنید و در بخشِ Issues صفحهٔ برنامه در گیت‌هاب "
    "بچسبانید. متن‌ها و تصویرهایی که خوانده‌اید در آن نیست.",
    "crash_copy": "کپیِ گزارشِ خطا",
    "crash_folder": "باز کردنِ پوشه‌اش",
    "about_privacy_title": "حریم خصوصی",
    "about_privacy": "همه‌چیز روی رایانهٔ شما اجرا می‌شود. تصویرها، کتاب‌ها و متن‌ها هرگز از آن خارج نمی‌شوند. برنامه "
    "فقط برای بارگیریِ مدل‌ها از هاگینگ‌فیس از اینترنت استفاده می‌کند: خواننده در اولین استفاده، و مدل‌های کتاب به "
    "خواستِ شما.",
    "about_licenses_title": "پروانه‌های متن‌باز",
    "about_licenses": "مدل‌ها و کدِ «کتاب OCR»: Apache-2.0 (نیما اکبرزاده)\nآشکارساز سطرِ PP-OCRv5: Apache-2.0 "
    "(PaddlePaddle)\nONNX Runtime: MIT (Microsoft)\nOpenCV: Apache-2.0\nPDFium (pypdfium2): Apache-2.0 / BSD\n"
    "pikepdf: MPL-2.0؛ Pillow: MIT-CMU؛ NumPy: BSD\nQt for Python (PySide6): LGPL-3.0",
    "book_title": "تبدیل کتاب",
    "book_intro": "کلِ یک کتابِ PDF را با عنوان‌ها، شعرها و پانویس‌هایش به PDF جست‌وجوپذیر، سندِ Word، EPUB، مارک‌داون "
    "و HTML تبدیل کنید. تبدیل روی رایانهٔ خودتان انجام می‌شود.",
    "book_models": "مدل‌های کتاب",
    "book_models_missing": "حالتِ کتاب مدل‌های بیشتری لازم دارد ({0} مگابایت) که یک بار و هر وقت بخواهید از خانهٔ "
    "مدل‌ها در هاگینگ‌فیس (huggingface.co/iw4p/ketab-ocr) بارگیری می‌شوند. چیزی از شما فرستاده نمی‌شود.",
    "book_models_download": "بارگیری",
    "book_models_progress": "{0} از {1} مگابایت",
    "book_models_ready": "نصب شده ({0} مگابایت).",
    "book_models_delete": "حذفِ مدل‌ها",
    "book_models_failed": "بارگیری انجام نشد. اتصالِ اینترنت را بررسی کنید و دوباره امتحان کنید.",
    "book_choose": "انتخابِ کتابِ PDF…",
    "book_name": "عنوانِ کتاب",
    "book_pages": "صفحه‌ها",
    "book_all_pages": "همه ({0} صفحه)، یا مثلاً ۱-۲۰، ۲۵",
    "book_pages_bad": "صفحه‌ها را این‌طور بنویسید: ۱-۲۰، ۲۵ (کتاب {0} صفحه دارد)",
    "book_make": "ساختن",
    "book_format_pdf": "PDF جست‌وجوپذیر",
    "book_format_docx": "سندِ Word",
    "book_format_epub": "کتابِ الکترونیکیِ EPUB",
    "book_format_md": "مارک‌داون",
    "book_format_html": "HTML",
    "book_makes": "از صفحه‌های اسکن‌شده PDF جست‌وجوپذیر ساخته می‌شود؛ PDFی که متنِ واقعی دارد به آن نیازی ندارد.",
    "book_formats_none": "دست‌کم یک قالب را انتخاب کنید.",
    "book_output": "ذخیره در: {0}",
    "book_start": "شروع",
    "cancel": "لغو",
    "book_conversions": "تبدیل‌ها",
    "book_none": "کتاب‌هایی که تبدیل می‌کنید این‌جا فهرست می‌شوند.",
    "book_running": "صفحهٔ {0} از {1}",
    "book_minutes_left": "حدودِ {0} دقیقه مانده",
    "book_writing": "در حالِ نوشتنِ فایل‌ها…",
    "book_stopped": "در صفحهٔ {0} از {1} متوقف شد",
    "book_failed": "تبدیل ناموفق بود. دوباره امتحان کنید: از آخرین صفحه ادامه می‌دهد.",
    "book_done": "انجام شد: {0} صفحه",
    "book_waiting": "در انتظار",
    "book_stop": "توقف",
    "book_resume": "ادامه",
    "book_open_folder": "باز کردنِ پوشه",
    "delete": "حذف",
    "book_need_models": "اول مدل‌های کتاب را بارگیری کنید.",
}

PERSIAN_DIGITS = str.maketrans("0123456789.", "۰۱۲۳۴۵۶۷۸۹٫")


def T(key: str, *args) -> str:
    """The text for ``key`` in the current language; numbers in ``args`` get Persian digits in Farsi."""
    text = (FA_TEXT if FA else EN).get(key) or EN.get(key, key)

    def show(a):
        if isinstance(a, float):
            a = f"{a:.1f}"
        elif isinstance(a, int):
            a = str(a)
        else:
            return str(a)
        return a.translate(PERSIAN_DIGITS) if FA else a

    return text.format(*(show(a) for a in args))


def mb(size: float) -> int:
    return round(size / 1e6)


def page_numbers(spec: str, count: int) -> list[int] | None:
    """'1-20, 25' (Persian digits and commas too) -> 1-based pages, or None when it isn't a range of this book."""
    from ketab_ocr.book.source import parse_page_range

    ascii_spec = spec.translate(str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩،", "01234567890123456789,"))
    try:
        pages = parse_page_range(ascii_spec)
    except ValueError:
        return None
    return pages if pages and all(p <= count for p in pages) else None


# ---------------------------------------------------------------- models


def installed(names: list[str]) -> bool:
    return all((MODEL_DIR / n).is_file() and (MODEL_DIR / n).stat().st_size == MODELS[n][0] for n in names)


def download(names: list[str], report, stop: threading.Event | None = None) -> None:
    """Downloads the models ``names`` from Hugging Face at the pinned revision into MODEL_DIR and checks each one's
    sha256. ``report(done, total)`` in bytes."""
    from huggingface_hub import hf_hub_download
    from tqdm.auto import tqdm

    total = sum(MODELS[n][0] for n in names)
    base = [0]

    class Progress(tqdm):  # hf_hub_download reports through a tqdm class
        def __init__(self, *args, **kwargs):
            kwargs["file"] = io.StringIO()
            super().__init__(*args, **kwargs)

        def update(self, n=1):
            if stop is not None and stop.is_set():
                raise InterruptedError
            super().update(n)
            report(base[0] + self.n, total)

    for name in names:
        size, sha256 = MODELS[name]
        if not installed([name]):
            hf_hub_download(HF_REPO, name, revision=REVISION, local_dir=MODEL_DIR, tqdm_class=Progress)
            digest = hashlib.sha256()
            with open(MODEL_DIR / name, "rb") as f:
                for block in iter(lambda: f.read(1 << 20), b""):
                    digest.update(block)
            if digest.hexdigest() != sha256:
                (MODEL_DIR / name).unlink()
                raise ValueError(f"{name} does not match its sha256")
        base[0] += size
        report(base[0], total)


def delete_book_models() -> None:
    for name in BOOK:
        (MODEL_DIR / name).unlink(missing_ok=True)


_reader = None
_reader_lock = threading.Lock()


def reader():
    """The Ketab OCR reader with the line finder (loaded once)."""
    global _reader
    with _reader_lock:
        if _reader is None:
            from ketab_ocr import KetabOCR

            _reader = KetabOCR(MODEL_DIR / "models/v10.onnx", lines=MODEL_DIR / "book/lines.onnx")
        return _reader


# ---------------------------------------------------------------- reading


@dataclass
class Line:
    text: str
    confidence: float
    box: tuple[int, int, int, int] | None = None  # x0, y0, x1, y1 in image pixels


def read_selection(gray, box) -> list[Line]:
    """A part of the image, read as ketab-ocr reads an image (``KetabOCR.recognize``): line by line."""
    x0, y0, x1, y1 = box
    result = reader().recognize([gray[y0:y1, x0:x1]])[0]
    return [Line(t, result.confidence) for t in result.text.split("\n") if t]


def read_page(gray) -> list[Line]:
    """A whole page, as book mode reads it: every line the line finder sees, read on its own, in reading order
    (columns right to left; the book rules without the layout model). Falls back to ``read_selection`` when the
    finder sees no line."""
    from ketab_ocr.book.layout.rules import layout
    from ketab_ocr.book.lines.detect import line_crop

    ocr = reader()
    boxes = ocr.finder.detect(gray)
    if not boxes:
        return read_selection(gray, (0, 0, gray.shape[1], gray.shape[0]))
    reads = ocr.recognize([line_crop(gray, b) for b in boxes], crop=True, split=False)
    texts = [r.text for r in reads]
    # hints={} as the Android and Windows apps (their ports have no rules-only branch): the same order everywhere
    order = layout(boxes, texts, gray.shape[1], gray.shape[0], hints={}).order
    order += [i for i in range(len(boxes)) if i not in order]
    return [
        Line(texts[i], reads[i].confidence, tuple(int(v) for v in boxes[i]))  # type: ignore[arg-type]
        for i in order
        if texts[i]
    ]


def open_image(path: str | Path):
    """An image file as (RGB PIL image, gray array), turned upright as its EXIF says."""
    from ketab_ocr.ocr import to_gray
    from PIL import Image, ImageOps

    image = ImageOps.exif_transpose(Image.open(path)).convert("RGB")
    return image, to_gray(image)


def pdf_page(path: str | Path, number: int):
    """PDF page ``number`` (1-based) as book mode renders it: (PIL image, gray array)."""
    from ketab_ocr.book.source import iter_pages
    from ketab_ocr.ocr import to_gray

    item = next(iter_pages(path, [number]))
    return item.image, to_gray(item.image)


def pdf_page_count(path: str | Path) -> int:
    import pypdfium2 as pdfium

    pdf = pdfium.PdfDocument(path)
    try:
        return len(pdf)
    finally:
        pdf.close()


# ---------------------------------------------------------------- book conversions


@dataclass
class Conversion:
    """One book: its pages are analysed one by one into ``out``/pages (as ketab-ocr's ``convert`` writes them), so a
    stopped conversion goes on where it stopped; then ``build_outputs`` writes the book files."""

    pdf: str
    title: str
    pages: list[int]  # 1-based
    out: str
    formats: list[str] = field(default_factory=lambda: list(FORMATS))  # keys of FORMATS
    state: str = "waiting"  # waiting, running, writing, stopped, failed, done
    done: int = 0
    seconds_per_page: float = field(default=0.0, repr=False)

    def name(self, number: int) -> str:
        return f"{Path(self.pdf).stem[:30]}_p{number:04d}"  # as ketab_ocr.book.source names pages

    def page_file(self, number: int) -> Path:
        return Path(self.out) / "pages" / f"{self.name(number)}.json"

    def count_done(self) -> int:
        return sum(self.page_file(n).exists() for n in self.pages)


def convert(c: Conversion, models, stop: threading.Event, changed) -> None:
    """Analyses the pages not done yet, then writes the book (unless stopped)."""
    from ketab_ocr.book.convert import build_outputs
    from ketab_ocr.book.layout.analyze import analyze_page
    from ketab_ocr.book.page import Page
    from ketab_ocr.book.source import iter_pages

    out = Path(c.out)
    (out / "pages").mkdir(parents=True, exist_ok=True)
    (out / "assets").mkdir(exist_ok=True)
    todo = [n for n in c.pages if not c.page_file(n).exists()]
    started = time.monotonic()
    for k, item in enumerate(iter_pages(c.pdf, todo) if todo else []):
        if stop.is_set():
            raise InterruptedError
        crash_note(f"converting a book: page {k + 1} of the {len(todo)} left")
        result = analyze_page(models, item.name, item.image, item.source)
        for name, crop in result.crops.items():
            crop.save(out / "assets" / name)
        if item.source is not None and item.source.scan:
            item.image.save(out / "pages" / f"{item.name}.jpg", quality=80)
        part = out / "pages" / f"{item.name}.part"
        part.write_text(json.dumps(result.page.to_dict(), ensure_ascii=False), encoding="utf-8")
        part.replace(out / "pages" / f"{item.name}.json")  # only a whole page counts as done
        c.done = c.count_done()
        c.seconds_per_page = (time.monotonic() - started) / (k + 1)
        changed()
    if stop.is_set():
        raise InterruptedError
    c.state = "writing"
    changed()
    crash_note("writing a converted book")
    pages = [Page.from_dict(json.loads(c.page_file(n).read_text(encoding="utf-8"))) for n in c.pages]
    build_outputs(pages, out, c.title)
    for key, name in FORMATS.items():
        if key not in c.formats:
            (out / name).unlink(missing_ok=True)


class Conversions:
    """The conversions (kept in DATA/books.json), run one at a time on a worker thread."""

    def __init__(self, changed):
        self.changed = changed  # called from any thread
        self.all: list[Conversion] = []
        self.models = None
        self.running: Conversion | None = None
        self.stop = threading.Event()
        self.lock = threading.Lock()
        file = DATA / "books.json"
        if file.exists():
            for item in json.loads(file.read_text(encoding="utf-8")):
                c = Conversion(**{k: item[k] for k in ("pdf", "title", "pages", "out", "state")})
                c.formats = item.get("formats", c.formats)
                c.done = c.count_done()
                if c.state != "done":
                    c.state = "stopped"
                self.all.append(c)

    def save(self) -> None:
        DATA.mkdir(parents=True, exist_ok=True)
        items = [{k: v for k, v in asdict(c).items() if k != "seconds_per_page"} for c in self.all]
        (DATA / "books.json").write_text(json.dumps(items, ensure_ascii=False, indent=1), encoding="utf-8")

    def add(self, c: Conversion) -> None:
        self.all.insert(0, c)
        self.start(c)

    def start(self, c: Conversion) -> None:
        with self.lock:
            if c.state in ("running", "writing"):
                return
            c.state = "waiting"
        self.save()
        self.changed()
        self._next()

    def stop_one(self, c: Conversion) -> None:
        with self.lock:
            if c is self.running:
                self.stop.set()
            elif c.state == "waiting":
                c.state = "stopped"
        self.save()
        self.changed()

    def delete(self, c: Conversion) -> None:
        if c is self.running:
            return
        self.all.remove(c)
        self.save()
        self.changed()

    def _next(self) -> None:
        with self.lock:
            if self.running is not None:
                return
            waiting = [c for c in self.all if c.state == "waiting"]
            if not waiting:
                return
            self.running = c = waiting[-1]  # the oldest first
            self.stop.clear()
        threading.Thread(target=self._run, args=(c,), daemon=True).start()

    def _run(self, c: Conversion) -> None:
        try:
            c.state = "running"
            self.changed()
            if self.models is None:
                crash_note("loading the book models")
                from ketab_ocr.book.convert import load_models

                self.models = load_models(model_dir=MODEL_DIR)
            convert(c, self.models, self.stop, self.changed)
            c.state = "done"
        except InterruptedError:
            c.state = "stopped"
        except Exception:
            import traceback

            traceback.print_exc()
            crash_record("Book conversion failed", traceback.format_exc())
            c.state = "failed"
        crash_note("idle")
        with self.lock:
            self.running = None
        self.save()
        self.changed()
        self._next()


# ---------------------------------------------------------------- the window

if __name__ == "__main__" or os.environ.get("KETAB_GUI_IMPORT"):
    from PySide6.QtCore import QObject, QPoint, QRect, QSettings, Qt, QThread, QUrl, Signal
    from PySide6.QtGui import (
        QColor,
        QDesktopServices,
        QImage,
        QKeySequence,
        QPainter,
        QPen,
        QPixmap,
        QRegion,
        QShortcut,
        QTextOption,
    )
    from PySide6.QtWidgets import (
        QApplication,
        QCheckBox,
        QFileDialog,
        QFrame,
        QHBoxLayout,
        QLabel,
        QLineEdit,
        QMainWindow,
        QPlainTextEdit,
        QProgressBar,
        QPushButton,
        QScrollArea,
        QSpinBox,
        QSplitter,
        QTabWidget,
        QVBoxLayout,
        QWidget,
    )

    TEAL = "#17777D"
    ACCENT = f"QPushButton[accent='true'] {{ background: {TEAL}; color: white; border: none; border-radius: 4px; "
    ACCENT += "padding: 6px 14px; } QPushButton[accent='true']:disabled { background: #9bbcbe; }"
    CARD = "QFrame#card { background: rgba(23, 119, 125, 0.08); border-radius: 8px; }"

    def button(key: str, accent: bool = False) -> QPushButton:
        b = QPushButton(T(key))
        if accent:
            b.setProperty("accent", True)
        return b

    def label(text: str, bold: bool = False, size: int | None = None, faint: bool = False) -> QLabel:
        w = QLabel(text)
        w.setWordWrap(True)
        if FA:  # lines of only Latin text too, on the right with the rest
            w.setAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignAbsolute)
        w.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        font = w.font()
        if bold:
            font.setBold(True)
        if size:
            font.setPointSize(size)
        w.setFont(font)
        if faint:
            w.setStyleSheet("color: palette(placeholder-text);")
        return w

    def card() -> tuple[QFrame, QVBoxLayout]:
        frame = QFrame()
        frame.setObjectName("card")
        box = QVBoxLayout(frame)
        box.setContentsMargins(14, 12, 14, 12)
        return frame, box

    def to_pixmap(image) -> QPixmap:
        rgb = image.convert("RGB")
        data = rgb.tobytes()
        q = QImage(data, rgb.width, rgb.height, 3 * rgb.width, QImage.Format.Format_RGB888)
        return QPixmap.fromImage(q.copy())

    class Task(QThread):
        """Runs ``fn(report)`` on a worker thread; its result, error and progress come back as signals."""

        done = Signal(object)
        failed = Signal(str)
        progress = Signal(object)

        def __init__(self, fn, parent=None):
            super().__init__(parent)
            self.fn = fn

        def run(self):
            try:
                self.done.emit(self.fn(self.progress.emit))
            except Exception as e:  # shown to the user
                import traceback

                crash_record("Task failed", traceback.format_exc())
                self.failed.emit(str(e))

    class PageView(QWidget):
        """The page fitted to the view: drag to select (image pixels in ``selection``); lines read are outlined (red
        when unsure) and a click on one copies it."""

        selection_changed = Signal()
        line_clicked = Signal(object)

        def __init__(self):
            super().__init__()
            self.pixmap: QPixmap | None = None
            self.selection: QRect | None = None
            self.lines: list[Line] = []
            self.start: QPoint | None = None
            self.setMinimumSize(300, 300)
            self.setCursor(Qt.CursorShape.CrossCursor)
            self.setLayoutDirection(Qt.LayoutDirection.LeftToRight)

        def set_pixmap(self, pixmap: QPixmap | None) -> None:
            self.pixmap, self.selection, self.lines = pixmap, None, []
            self.update()
            self.selection_changed.emit()

        def fit(self) -> tuple[QRect, float]:
            w, h = self.pixmap.width(), self.pixmap.height()
            scale = min(self.width() / w, self.height() / h)
            dw, dh = int(w * scale), int(h * scale)
            return QRect((self.width() - dw) // 2, (self.height() - dh) // 2, dw, dh), scale

        def to_view(self, x0, y0, x1, y1) -> QRect:
            area, s = self.fit()
            return QRect(int(area.x() + x0 * s), int(area.y() + y0 * s), int((x1 - x0) * s), int((y1 - y0) * s))

        def to_image(self, p: QPoint) -> QPoint:
            area, s = self.fit()
            x = min(max(0, (p.x() - area.x()) / s), self.pixmap.width())
            y = min(max(0, (p.y() - area.y()) / s), self.pixmap.height())
            return QPoint(int(x), int(y))

        def paintEvent(self, _):
            if self.pixmap is None:
                return
            p = QPainter(self)
            p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
            area, _ = self.fit()
            p.drawPixmap(area, self.pixmap)
            for line in self.lines:
                if line.box is not None:
                    low = line.confidence < LOW_CONFIDENCE
                    p.setPen(QPen(QColor("#D32F2F" if low else "#B017777D"), 2 if low else 1.5))
                    p.drawRect(self.to_view(*line.box))
            if self.selection is not None:
                s = self.selection
                view = self.to_view(s.left(), s.top(), s.right(), s.bottom())
                p.setClipRegion(QRegion(area).subtracted(QRegion(view)))
                p.fillRect(area, QColor(0, 0, 0, 100))
                p.setClipping(False)
                p.setPen(QPen(QColor("#FFC857"), 2))
                p.drawRect(view)

        def mousePressEvent(self, e):
            if self.pixmap is not None and e.button() == Qt.MouseButton.LeftButton:
                self.start = self.to_image(e.position().toPoint())

        def mouseMoveEvent(self, e):
            if self.start is not None:
                self.selection = QRect(self.start, self.to_image(e.position().toPoint())).normalized()
                self.update()

        def mouseReleaseEvent(self, e):
            if self.start is None:
                return
            end = self.to_image(e.position().toPoint())
            _, s = self.fit()
            if abs(end.x() - self.start.x()) * s < 6 and abs(end.y() - self.start.y()) * s < 6:  # a click
                hits = [
                    ln
                    for ln in self.lines
                    if ln.box and ln.box[0] <= end.x() <= ln.box[2] and ln.box[1] <= end.y() <= ln.box[3]
                ]
                if hits:
                    self.line_clicked.emit(min(hits, key=lambda ln: (ln.box[2] - ln.box[0]) * (ln.box[3] - ln.box[1])))
                else:
                    self.selection = None
            else:
                self.selection = QRect(self.start, end).normalized()
            self.start = None
            self.update()
            self.selection_changed.emit()

    class ReadTab(QWidget):
        def __init__(self):
            super().__init__()
            self.gray = None
            self.pdf: str | None = None
            self.name = "text"
            self.busy = False
            self.tasks: list[Task] = []
            self.setAcceptDrops(True)

            self.page = PageView()
            self.empty = label(T("empty_read"), faint=True)
            self.empty.setAlignment(Qt.AlignmentFlag.AlignCenter)
            self.text = QPlainTextEdit()
            self.text.setPlaceholderText(T("text_hint"))
            self.text.setLayoutDirection(Qt.LayoutDirection.RightToLeft)
            option = QTextOption()  # Persian: right to left, on the right in either language
            option.setTextDirection(Qt.LayoutDirection.RightToLeft)
            option.setAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignAbsolute)
            self.text.document().setDefaultTextOption(option)
            font = self.text.font()
            font.setPointSize(font.pointSize() + 3)
            self.text.setFont(font)
            self.summary = label("", faint=True)
            self.warning = label("")
            self.warning.setStyleSheet("color: #C62828;")
            self.warning.hide()
            self.status = label("", faint=True)
            self.read_sel = button("read_selection", accent=True)
            self.read_all = button("read_page")
            self.page_box = QSpinBox()
            self.page_box.setMinimum(1)
            self.page_count = QLabel()
            self.pdf_bar = QWidget()
            pb = QHBoxLayout(self.pdf_bar)
            pb.setContentsMargins(0, 0, 0, 0)
            for w in (QLabel(T("page")), self.page_box, self.page_count):
                pb.addWidget(w)
            self.pdf_bar.hide()

            open_image_b, open_pdf_b, paste_b = button("open_image"), button("open_pdf"), button("paste")
            open_image_b.clicked.connect(lambda: self.pick(False))
            open_pdf_b.clicked.connect(lambda: self.pick(True))
            paste_b.clicked.connect(self.paste)
            self.read_sel.clicked.connect(lambda: self.read(True))
            self.read_all.clicked.connect(lambda: self.read(False))
            self.page_box.valueChanged.connect(self.show_pdf_page)
            self.page.selection_changed.connect(self.update_state)
            self.page.line_clicked.connect(lambda ln: self.copy(ln.text, "line_copied"))
            QShortcut(QKeySequence.StandardKey.Paste, self, self.paste_unless_typing)

            bar = QHBoxLayout()
            for w in (open_image_b, open_pdf_b, paste_b, self.pdf_bar, self.read_sel, self.read_all):
                bar.addWidget(w)
            bar.addWidget(self.status, 1)

            page_area = QFrame()
            page_area.setObjectName("card")
            stack = QVBoxLayout(page_area)
            stack.addWidget(self.empty)
            stack.addWidget(self.page)
            copy_b, save_b = button("copy"), button("save")
            copy_b.clicked.connect(lambda: self.copy(self.text.toPlainText(), "copied"))
            save_b.clicked.connect(self.save)
            right = QWidget()
            rl = QVBoxLayout(right)
            rl.setContentsMargins(0, 0, 0, 0)
            rl.addWidget(self.summary)
            rl.addWidget(self.warning)
            rl.addWidget(self.text, 1)
            actions = QHBoxLayout()
            actions.addWidget(copy_b)
            actions.addWidget(save_b)
            actions.addStretch()
            rl.addLayout(actions)
            split = QSplitter()
            split.addWidget(page_area)
            split.addWidget(right)
            split.setSizes([600, 400])
            layout = QVBoxLayout(self)
            layout.addLayout(bar)
            layout.addWidget(split, 1)
            self.update_state()

        def update_state(self):
            has = self.gray is not None
            self.empty.setVisible(not has)
            self.page.setVisible(has)
            sel = self.page.selection
            self.read_sel.setEnabled(not self.busy and has and sel is not None and sel.width() > 4 and sel.height() > 4)
            self.read_all.setEnabled(not self.busy and has)

        def pick(self, pdf: bool):
            kinds = "PDF (*.pdf)" if pdf else "Images (*.png *.jpg *.jpeg *.bmp *.tif *.tiff *.webp)"
            path, _ = QFileDialog.getOpenFileName(self, "", "", kinds)
            if path:
                self.open(path)

        def open(self, path: str):
            self.name = Path(path).stem
            if path.lower().endswith(".pdf"):
                try:
                    count = pdf_page_count(path)
                except Exception:
                    self.status.setText(T("error_pdf"))
                    return
                self.pdf = path
                self.page_box.blockSignals(True)
                self.page_box.setMaximum(count)
                self.page_box.setValue(1)
                self.page_box.blockSignals(False)
                self.page_count.setText(T("of", count))
                self.pdf_bar.show()
                self.show_pdf_page(1)
                return
            try:
                image, gray = open_image(path)
            except Exception:
                self.status.setText(T("error_open"))
                return
            self.pdf = None
            self.pdf_bar.hide()
            self.show(image, gray)

        def show_pdf_page(self, number: int):
            if self.pdf is None:
                return
            pdf = self.pdf
            self.run(lambda _: pdf_page(pdf, number), lambda r: pdf == self.pdf and self.show(*r), "error_pdf")

        def show(self, image, gray):
            self.gray = gray
            self.page.set_pixmap(to_pixmap(image))
            self.text.clear()
            self.summary.clear()
            self.warning.hide()
            self.status.setText(T("select_hint"))
            self.update_state()

        def paste_unless_typing(self):
            if self.text.hasFocus():
                self.text.paste()
            else:
                self.paste()

        def paste(self):
            clip = QApplication.clipboard()
            urls = [u.toLocalFile() for u in clip.mimeData().urls() if u.isLocalFile()]
            if urls:
                self.open(urls[0])
                return
            image = clip.image()
            if image.isNull():
                return
            from PySide6.QtCore import QBuffer

            buffer = QBuffer()
            buffer.open(QBuffer.OpenModeFlag.ReadWrite)
            image.save(buffer, "PNG")
            path = DATA / "screenshot.png"
            DATA.mkdir(parents=True, exist_ok=True)
            path.write_bytes(bytes(buffer.data()))
            self.open(str(path))
            self.name = "screenshot"
            self.pdf = None

        def dragEnterEvent(self, e):
            if e.mimeData().hasUrls():
                e.acceptProposedAction()

        def dropEvent(self, e):
            files = [u.toLocalFile() for u in e.mimeData().urls() if u.isLocalFile()]
            if files:
                self.open(files[0])

        def run(self, fn, done, error_key: str):
            task = Task(fn, self)
            self.tasks.append(task)
            task.done.connect(done)
            task.failed.connect(lambda _: self.status.setText(T(error_key)))
            task.finished.connect(lambda: self.tasks.remove(task))
            task.start()
            return task

        def read(self, selection: bool):
            if self.gray is None or self.busy:
                return
            gray = self.gray
            if selection:
                s = self.page.selection
                box = (s.left(), s.top(), s.right() + 1, s.bottom() + 1)
            else:
                self.page.selection = None
                self.page.update()
            self.busy = True
            self.update_state()
            started = time.monotonic()

            def work(report):
                if not installed(READER):
                    download(READER, lambda d, t: report(("download", d, t)))
                report(("loading",))
                crash_note("loading the reader model")
                reader()
                report(("reading",))
                crash_note("reading an image")
                try:
                    return read_selection(gray, box) if selection else read_page(gray)
                finally:
                    crash_note("idle")

            def progress(p):
                if p[0] == "download":
                    self.status.setText(T("downloading_reader", mb(p[1]), mb(p[2])))
                else:
                    self.status.setText(T("loading_model" if p[0] == "loading" else "reading"))

            def done(lines: list[Line]):
                self.busy = False
                self.update_state()
                if gray is not self.gray:
                    return
                self.page.lines = [ln for ln in lines if ln.box is not None]
                self.page.update()
                self.text.setPlainText("\n".join(ln.text for ln in lines))
                confidence = round(100 * sum(ln.confidence for ln in lines) / len(lines)) if lines else 0
                self.summary.setText(T("text_summary", len(lines), confidence, time.monotonic() - started))
                self.warning.setText(T("nothing_found" if not lines else "low_confidence"))
                self.warning.setVisible(not lines or any(ln.confidence < LOW_CONFIDENCE for ln in lines))
                self.status.clear()

            def failed(_):
                self.busy = False
                self.update_state()
                self.status.setText(T("reader_failed"))

            task = Task(work, self)
            self.tasks.append(task)
            task.progress.connect(progress)
            task.done.connect(done)
            task.failed.connect(failed)
            task.finished.connect(lambda: self.tasks.remove(task))
            task.start()

        def copy(self, text: str, done_key: str):
            if text:
                QApplication.clipboard().setText(text)
                self.status.setText(T(done_key))

        def save(self):
            path, _ = QFileDialog.getSaveFileName(self, "", f"{self.name}.txt", "Text (*.txt)")
            if not path:
                return
            try:
                Path(path).write_text(self.text.toPlainText(), encoding="utf-8")
                self.status.setText(T("saved"))
            except OSError:
                self.status.setText(T("save_failed"))

    class Bus(QObject):
        changed = Signal()

    class BooksTab(QScrollArea):
        def __init__(self, conversions: Conversions, bus: Bus):
            super().__init__()
            self.conversions = conversions
            self.download_task: Task | None = None
            self.download_stop = threading.Event()
            self.setWidgetResizable(True)
            body = QWidget()
            body.setMaximumWidth(780)
            self.layout_ = QVBoxLayout(body)
            self.layout_.addWidget(label(T("book_title"), bold=True, size=15))
            self.layout_.addWidget(label(T("book_intro")))
            self.models_card, self.models_box = card()
            self.layout_.addWidget(self.models_card)
            row = QHBoxLayout()
            self.choose = button("book_choose", accent=True)
            self.choose.clicked.connect(self.pick)
            self.choose_hint = label("", faint=True)
            row.addWidget(self.choose)
            row.addWidget(self.choose_hint, 1)
            self.layout_.addLayout(row)
            self.setup_card, self.setup_box = card()
            self.setup_card.hide()
            self.layout_.addWidget(self.setup_card)
            self.layout_.addWidget(label(T("book_conversions"), bold=True, size=15))
            self.list = QVBoxLayout()
            self.layout_.addLayout(self.list)
            self.layout_.addStretch()
            outer = QWidget()
            centre = QHBoxLayout(outer)
            centre.addStretch()
            centre.addWidget(body, 10)
            centre.addStretch()
            self.setWidget(outer)
            self.progress = (0, 1)
            self.failed = False
            bus.changed.connect(self.show_list)
            self.show_models()
            self.show_list()

        @staticmethod
        def clear(box):
            while box.count():
                item = box.takeAt(0)
                if item.widget():
                    item.widget().hide()  # off the screen now; deleted at the next event loop turn
                    item.widget().deleteLater()
                elif item.layout():
                    BooksTab.clear(item.layout())

        def show_models(self):
            self.clear(self.models_box)
            ready = installed(BOOK_NEEDS)
            size = sum(MODELS[n][0] for n in BOOK_NEEDS if not installed([n])) or sum(MODELS[n][0] for n in BOOK)
            self.choose.setEnabled(ready)
            self.choose_hint.setText("" if ready else T("book_need_models"))
            self.models_box.addWidget(label(T("book_models"), bold=True))
            row = QHBoxLayout()
            if ready:
                self.models_box.addWidget(label(T("book_models_ready", mb(size))))
                delete = button("book_models_delete")
                delete.clicked.connect(
                    lambda: (setattr(self.conversions, "models", None), delete_book_models(), self.show_models())
                )
                row.addWidget(delete)
            elif self.download_task is not None:
                bar = QProgressBar()
                bar.setRange(0, 1000)
                bar.setValue(int(1000 * self.progress[0] / max(1, self.progress[1])))
                bar.setTextVisible(False)
                self.models_box.addWidget(bar)
                self.models_box.addWidget(label(T("book_models_progress", mb(self.progress[0]), mb(self.progress[1]))))
                cancel = button("cancel")
                cancel.clicked.connect(self.download_stop.set)
                row.addWidget(cancel)
            else:
                if self.failed:
                    error = label(T("book_models_failed"))
                    error.setStyleSheet("color: #C62828;")
                    self.models_box.addWidget(error)
                self.models_box.addWidget(label(T("book_models_missing", mb(size))))
                start = button("book_models_download", accent=True)
                start.clicked.connect(self.download)
                row.addWidget(start)
            row.addStretch()
            self.models_box.addLayout(row)

        def download(self):
            self.download_stop.clear()
            self.failed = False
            missing = [n for n in BOOK_NEEDS if not installed([n])]  # the reader too, if nothing was read yet
            self.progress = (0, sum(MODELS[n][0] for n in missing))
            task = Task(lambda report: download(missing, lambda d, t: report((d, t)), self.download_stop), self)
            self.download_task = task

            def progress(p):
                self.progress = p
                self.show_models()

            def finished():
                self.download_task = None
                self.show_models()

            task.progress.connect(progress)
            task.failed.connect(lambda _: setattr(self, "failed", not self.download_stop.is_set()))
            task.finished.connect(finished)
            task.start()
            self.show_models()

        def pick(self):
            path, _ = QFileDialog.getOpenFileName(self, "", "", "PDF (*.pdf)")
            if not path:
                return
            try:
                count = pdf_page_count(path)
            except Exception:
                self.choose_hint.setText(T("error_pdf"))
                return
            self.setup(path, count)

        def setup(self, path: str, count: int):
            self.clear(self.setup_box)
            title = QLineEdit(Path(path).stem)
            pages = QLineEdit()
            pages.setPlaceholderText(T("book_all_pages", count))
            error = label("")
            error.setStyleSheet("color: #C62828;")
            error.hide()
            where = label("", faint=True)
            checks = {}
            for key in FORMATS:
                checks[key] = QCheckBox(T(f"book_format_{key}"))
                checks[key].setChecked(key in ("pdf", "docx"))

            def show_where():
                where.setText(T("book_output", self.folder(title.text())))

            title.textChanged.connect(show_where)
            show_where()
            start, cancel = button("book_start", accent=True), button("cancel")
            cancel.clicked.connect(self.setup_card.hide)

            def go():
                spec = pages.text().strip()
                chosen = list(range(1, count + 1)) if not spec else page_numbers(spec, count)
                if not chosen:
                    error.setText(T("book_pages_bad", count))
                    error.show()
                    return
                formats = [k for k, box in checks.items() if box.isChecked()]
                if not formats:
                    error.setText(T("book_formats_none"))
                    error.show()
                    return
                name = title.text().strip() or Path(path).stem
                self.conversions.add(Conversion(path, name, sorted(set(chosen)), str(self.folder(name)), formats))
                self.setup_card.hide()

            start.clicked.connect(go)
            self.setup_box.addWidget(label(Path(path).name, bold=True))
            for w in (
                label(T("book_name")),
                title,
                label(T("book_pages")),
                pages,
                label(T("book_make")),
            ):
                self.setup_box.addWidget(w)
            formats_row = QHBoxLayout()
            for box in checks.values():
                formats_row.addWidget(box)
            formats_row.addStretch()
            self.setup_box.addLayout(formats_row)
            for w in (label(T("book_makes"), faint=True), error, where):
                self.setup_box.addWidget(w)
            row = QHBoxLayout()
            row.addWidget(start)
            row.addWidget(cancel)
            row.addStretch()
            self.setup_box.addLayout(row)
            self.setup_card.show()

        def folder(self, title: str) -> Path:
            safe = "".join("_" if c in '<>:"/\\|?*' else c for c in title).strip() or "book"
            taken = {c.out for c in self.conversions.all}
            folder, n = OUTPUT / safe, 2
            while folder.exists() or str(folder) in taken:
                folder, n = OUTPUT / f"{safe} ({n})", n + 1
            return folder

        def show_list(self):
            self.clear(self.list)
            if not self.conversions.all:
                self.list.addWidget(label(T("book_none")))
            for c in self.conversions.all:
                frame, box = card()
                total = len(c.pages)
                status = {
                    "running": T("book_running", min(total, c.done + 1), total)
                    + (
                        " · " + T("book_minutes_left", max(1, round((total - c.done) * c.seconds_per_page / 60)))
                        if c.seconds_per_page
                        else ""
                    ),
                    "writing": T("book_writing"),
                    "waiting": T("book_waiting"),
                    "failed": T("book_failed"),
                    "done": T("book_done", total),
                }.get(c.state, T("book_stopped", c.done, total))
                box.addWidget(label(c.title, bold=True))
                box.addWidget(label(status, faint=True))
                if c.state != "done":
                    bar = QProgressBar()
                    bar.setRange(0, max(1, total))
                    bar.setValue(c.done)
                    bar.setTextVisible(False)
                    box.addWidget(bar)
                row = QHBoxLayout()
                if c.state in ("running", "waiting"):
                    b = button("book_stop")
                    b.clicked.connect(lambda _=False, c=c: self.conversions.stop_one(c))
                    row.addWidget(b)
                if c.state in ("stopped", "failed") and installed(BOOK_NEEDS):
                    b = button("book_resume", accent=True)
                    b.clicked.connect(lambda _=False, c=c: self.conversions.start(c))
                    row.addWidget(b)
                if c.state == "done":
                    b = button("book_open_folder", accent=True)
                    b.clicked.connect(lambda _=False, c=c: QDesktopServices.openUrl(QUrl.fromLocalFile(c.out)))
                    row.addWidget(b)
                if c.state not in ("running", "writing"):
                    b = button("delete")
                    b.clicked.connect(lambda _=False, c=c: self.conversions.delete(c))
                    row.addWidget(b)
                row.addStretch()
                box.addLayout(row)
                self.list.addWidget(frame)

    class AboutTab(QScrollArea):
        def __init__(self):
            super().__init__()
            self.setWidgetResizable(True)
            body = QWidget()
            body.setMaximumWidth(780)
            box = QVBoxLayout(body)

            def title(key):
                w = label(T(key), bold=True, size=15)
                w.setContentsMargins(0, 10, 0, 0)
                box.addWidget(w)

            title("help_title")
            for k in ("help_1", "help_2", "help_3", "help_4"):
                box.addWidget(label(T(k)))
            title("help_tips_title")
            for k in ("help_tip_1", "help_tip_2", "help_tip_3"):
                box.addWidget(label(T(k)))
            title("help_limits_title")
            box.addWidget(label(T("help_limits")))
            manual = button("full_manual")
            manual.clicked.connect(lambda: webbrowser.open(MANUAL + ("fa.md" if FA else "en.md")))
            row = QHBoxLayout()
            row.addWidget(manual)
            row.addStretch()
            box.addLayout(row)
            title("crash_title")
            report = CRASH_LOG.read_text(encoding="utf-8", errors="replace") if CRASH_LOG.exists() else ""
            box.addWidget(label(T("crash_some" if report.strip() else "crash_none")))
            if report.strip():
                copy = button("crash_copy")
                folder = button("crash_folder")
                copy.clicked.connect(lambda: (QApplication.clipboard().setText(report), copy.setText(T("copied"))))
                folder.clicked.connect(lambda: QDesktopServices.openUrl(QUrl.fromLocalFile(str(DATA))))
                row = QHBoxLayout()
                row.addWidget(copy)
                row.addWidget(folder)
                row.addStretch()
                box.addLayout(row)
            title("about_credit_title")
            box.addWidget(label(T("about_credit")))
            box.addWidget(label(T("about_links")))
            box.addWidget(label(T("about_app")))
            import PySide6

            versions = (APP_VERSION, KETAB_OCR_VERSION, REVISION[:10], sys.version.split()[0], PySide6.__version__)
            box.addWidget(label(T("about_versions", *versions), faint=True))
            title("about_privacy_title")
            box.addWidget(label(T("about_privacy")))
            title("about_licenses_title")
            box.addWidget(label(T("about_licenses")))
            box.addStretch()
            outer = QWidget()
            centre = QHBoxLayout(outer)
            centre.addStretch()
            centre.addWidget(body, 10)
            centre.addStretch()
            self.setWidget(outer)

    class Window(QMainWindow):
        def __init__(self, open_path: str | None = None):
            super().__init__()
            self.resize(1280, 820)
            self.bus = Bus()
            self.conversions = Conversions(self.bus.changed.emit)
            self.build()
            if open_path:
                self.read_tab.open(open_path)

        def build(self, tab: int = 0):
            global FA
            QApplication.instance().setLayoutDirection(
                Qt.LayoutDirection.RightToLeft if FA else Qt.LayoutDirection.LeftToRight
            )
            self.setWindowTitle(T("app_name"))
            root = QWidget()
            layout = QVBoxLayout(root)
            header = QHBoxLayout()
            name = label(T("app_name"), bold=True, size=17)
            header.addWidget(name)
            header.addWidget(label(T("tagline"), faint=True), 1)
            language = QPushButton(T("language"))

            def switch():
                global FA
                FA = not FA
                QSettings("KetabOCR", "KetabOCR").setValue("language", "fa" if FA else "en")
                self.build(self.tabs.currentIndex())

            language.clicked.connect(switch)
            header.addWidget(language)
            layout.addLayout(header)
            self.tabs = QTabWidget()
            self.read_tab = ReadTab()
            self.books_tab = BooksTab(self.conversions, self.bus)
            self.tabs.addTab(self.read_tab, T("tab_read"))
            self.tabs.addTab(self.books_tab, T("tab_books"))
            self.tabs.addTab(AboutTab(), T("tab_about"))
            self.tabs.setCurrentIndex(tab)
            layout.addWidget(self.tabs, 1)
            old = self.centralWidget()
            self.setCentralWidget(root)
            if old is not None:
                old.deleteLater()

    def make_app(argv: list[str]) -> QApplication:
        global FA
        app = QApplication.instance() or QApplication(argv)
        app.setApplicationName("Ketab OCR")
        app.setStyleSheet(ACCENT + CARD)
        FA = QSettings("KetabOCR", "KetabOCR").value("language", "en") == "fa"
        return app

    def main() -> None:
        app = make_app(sys.argv)
        path = next((a for a in sys.argv[1:] if Path(a).is_file()), None)  # "Open with"
        crash_log_start()
        window = Window(path)
        window.show()
        code = app.exec()
        crash_stop()
        sys.exit(code)


if __name__ == "__main__":
    main()
