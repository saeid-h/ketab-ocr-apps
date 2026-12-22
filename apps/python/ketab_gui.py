# /// script
# requires-python = ">=3.10"
# dependencies = ["ketab-ocr==1.8.1", "PySide6>=6.8", "cryptography>=42"]
# ///
"""Ketab OCR desktop: read printed Persian from images, screenshots and PDFs, and convert PDF books, with the
ketab-ocr package itself (no port). Run it with uv, on Windows, macOS or Linux:

    uv run ketab_gui.py

The reader is Ketab OCR by Nima Akbarzadeh (@iw4p), https://github.com/iw4p/ketab-ocr (Apache-2.0).
This file: MIT, https://github.com/saeid-h/ketab-ocr-apps.
"""

from __future__ import annotations

import base64
import contextlib
import hashlib
import io
import json
import os
import re
import shutil
import sys
import threading
import time
import webbrowser
from dataclasses import asdict, dataclass, field, replace
from pathlib import Path
from string import Template

APP_VERSION = "0.3.0"
KETAB_OCR_VERSION = "1.8.1"
HF_REPO = "iw4p/ketab-ocr"
# The models are pinned to one Hugging Face revision (models/models.lock.json in the repository) and checked on download.
REVISION = "0ba393d07de65852f465f76abdf794e17837456a"
MODELS = {  # name -> (size, sha256)
    "models/v10.onnx": (23339550, "98208e30cc78d10baa4db833f6152904b70ff36d9690fb96dc310ae23e15d144"),
    "book/lines.onnx": (4826590, "6e58ad7b36ebe196f8dfabc26bb5a47e2dde247d8aba0c084149a00ef67af85e"),
    "book/layout.onnx": (171722087, "64adb853ad237a360abba97dbebd40e57e6074368c1ad6673b11430e9d0a565d"),
    "book/couplets.onnx": (7651657, "dde9a28ca81d40702cce02293f76321425727a976eb74cddb74b15693f649139"),
    "book/english.onnx": (7851242, "4fe33db7096d5f684c4432f857f395c82a6cdfae783bee493aff207ee1e888fb"),
    "book/tables.onnx": (7758305, "d57a942af6a2f57d6a4a0372573c696a2379bf5857c45e2ac69993f3b334514b"),
}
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
    crash_log_start.last_run_crashed = _MARKER.exists()  # type: ignore[attr-defined]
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
    "open_pdf": "Open PDF",
    "paste": "Paste",
    "page": "Page",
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
    "error_open": "This image could not be opened.",
    "error_pdf": "This PDF could not be opened. It may be damaged or protected with a password.",
    "line_copied": "Line copied",
    "language": "فارسی",
    "help_1": "1. Open: choose an image or a PDF, paste a screenshot ({0}), or drop a file on the window.",
    "help_2": "2. Read: drag over the lines you want, or read the whole page. For a PDF, choose the whole book, some "
    "pages, or one page.",
    "help_3": "3. Check: the app shows each line it was not sure of, next to its print. Say it is right, or correct it. "
    "You can also click any other line on the page and correct that one.",
    "help_4": "4. Export: copy or save the text. A book becomes a Word document, an EPUB, a searchable PDF, Markdown or "
    "HTML, with your corrections; you can make another format later.",
    "help_tips_title": "Tips for good results",
    "help_tip_1": "• Select only the text: a few lines to a paragraph works best. Pictures and page edges in the "
    "selection can confuse the reader.",
    "help_tip_2": "• Scans and screenshots work very well. For photos, keep the page flat, evenly lit and sharp.",
    "help_tip_3": "• White text on a dark background is fine too.",
    "help_limits_title": "Limits",
    "help_limits": "Printed text only (no handwriting or calligraphy). In books, formulas come out as pictures and text "
    "inside pictures is not read.",
    "full_manual": "Open the full user manual",
    "about_credit_title": "Built on Ketab OCR",
    "about_credit": "The text reader and the book pipeline are Ketab OCR by Nima Akbarzadeh (@iw4p): open-source "
    "Persian OCR models and code under the Apache-2.0 licence. This app runs his Python package as it is. Thank you "
    "for making it and sharing it.",
    "about_links": "Project: github.com/iw4p/ketab-ocr\nModels: huggingface.co/iw4p/ketab-ocr\n"
    "Article: “I Solved Persian OCR (Here’s the Proof)”",
    "about_app": "This app: github.com/saeid-h/ketab-ocr-apps (MIT licence)",
    "about_versions": "App {0} · ketab-ocr {1} · reader {2} · models {3} · Python {4} · Qt {5}",
    "crash_title": "If the app closes unexpectedly",
    "models_title": "Model updates",
    "models_builtin": "Reader {0} from Ketab OCR {1}, as this app version came with it.",
    "models_updated": "Reader {0} from Ketab OCR {1}, installed by a model update.",
    "models_privacy": "The app looks for a newer model only when you ask (or once a week, if you turn that on). "
    "It downloads the list from this app's releases on GitHub, or else from huggingface.co/iw4p/ketab-ocr; "
    "nothing about you or your files is sent.",
    "models_check": "Check for model updates",
    "models_weekly": "Check once a week",
    "models_builtin_button": "Use the built-in model",
    "models_checking": "Checking…",
    "models_current": "You have the newest model.",
    "models_app": "A newer model needs a newer version of this app.",
    "models_untestable": "A newer model can't be tested right now (no test lines yet). Try again when GitHub can be reached.",
    "models_offer": "Reader {0} from Ketab OCR {1} is available ({2} MB to download from huggingface.co/iw4p/ketab-ocr). "
    "It is tested on a few sample lines before it is used; if anything goes wrong, the current model stays.\n\n"
    "Download it now?",
    "models_downloading": "Downloading the new model… {0} of {1} MB",
    "models_testing": "Testing the new model on sample lines…",
    "models_done": "Done: the app now reads with reader {0} from Ketab OCR {1}.",
    "models_failed": "The model was not changed: {0}",
    "models_selftest_failed": "the new model misread the sample lines ({0}% of the letters)",
    "models_no_network": "The model list could not be downloaded. Check the internet connection and try again.",
    "models_back": "The app went back to its built-in model: {0}.",
    "crash_none": "No crash recorded. If the app ever closes by itself, a crash report appears here that you can copy "
    "and send with your issue on GitHub.",
    "crash_some": "The app recorded a problem. Please copy the crash report and paste it into an issue on GitHub "
    "(github.com/saeid-h/ketab-ocr-apps/issues). It holds no text or images you read.",
    "crash_copy": "Copy crash report",
    "crash_folder": "Open its folder",
    "about_privacy_title": "Privacy",
    "about_privacy": "Everything runs on your computer. Images, books and text never leave it. The app uses the internet only "
    "to download the models from Hugging Face (the reader on first use, the book models when you ask) and, "
    "when you check for updates, the lists of versions and models from GitHub, a new app version from GitHub "
    "and a new model from Hugging Face.",
    "about_licenses_title": "Open-source licences",
    "about_licenses": "Ketab OCR models and code: Apache-2.0 (Nima Akbarzadeh)\nPP-OCRv5 line detector: Apache-2.0 "
    "(PaddlePaddle)\nONNX Runtime: MIT (Microsoft)\nOpenCV: Apache-2.0\nPDFium (pypdfium2): Apache-2.0 / BSD\n"
    "pikepdf: MPL-2.0; Pillow: MIT-CMU; NumPy: BSD\nQt for Python (PySide6): LGPL-3.0",
    "book_models": "Book models",
    "book_models_missing": "Book mode needs extra models ({0} MB). They are downloaded once, when you ask, from the "
    "models' home on Hugging Face (huggingface.co/iw4p/ketab-ocr). Nothing of yours is sent.",
    "book_models_download": "Download",
    "book_models_progress": "{0} of {1} MB",
    "book_models_ready": "Installed ({0} MB).",
    "book_models_delete": "Delete models",
    "book_models_failed": "The download failed. Check your internet connection and try again.",
    "book_name": "Book title",
    "book_pages_bad": "Write pages like 1-20, 25 (the book has {0})",
    "book_format_pdf": "Searchable PDF",
    "book_format_docx": "Word document",
    "book_format_epub": "EPUB e-book",
    "book_format_md": "Markdown",
    "book_format_html": "HTML",
    "book_makes": "The searchable PDF is made from scanned pages; a PDF with real text needs none.",
    "cancel": "Cancel",
    "book_minutes_left": "about {0} min left",
    "book_writing": "Writing the files…",
    "book_stopped": "Stopped at page {0} of {1}",
    "book_failed": "The conversion failed. Try again: it goes on from the last page.",
    "book_waiting": "Waiting",
    "book_stop": "Stop",
    "book_resume": "Continue",
    "book_open_folder": "Open folder",
    "delete": "Delete",
    "step_open": "Open",
    "step_read": "Read",
    "step_check": "Check",
    "step_export": "Export",
    "settings": "Settings",
    "back": "Back",
    "choose_image": "Choose image",
    "unfinished": "Unfinished",
    "finished": "Finished",
    "home_empty": "Open a photo, a screenshot or a PDF. Your work is listed here, so you can come back to it.",
    "to_check_one": "1 line to check",
    "to_check": "{0} lines to check",
    "go_on": "Go on",
    "not_read": "Not read yet",
    "lines_read": "{0} lines",
    "screenshot": "Screenshot",
    "read_hint": "Drag over the lines you want, or read the whole page.",
    "check_title": "Does this match?",
    "check_count": "{0} of {1}",
    "check_right": "It's right",
    "check_fix": "Fix",
    "check_save": "Save the correction",
    "check_skip": "Skip checking",
    "check_next": "Next line",
    "check_previous": "Previous line",
    "check_none": "Nothing to check",
    "check_none_text": "The app was sure of every line. You can still open any line on the page and correct it.",
    "check_done": "All lines are checked",
    "check_waiting": "The lines read so far are checked. More come as the book is read.",
    "check_keys": "Enter keeps the line, Tab edits it.",
    "to_export": "Go to export",
    "pdf_title": "What should be read?",
    "pdf_whole": "The whole book ({0} pages)",
    "pdf_some": "Some pages",
    "pdf_one": "Only this page",
    "pdf_start": "Start reading",
    "pdf_open_page": "Open this page",
    "pdf_pages_hint": "e.g. 1-20, 25",
    "book_all_read": "All {0} pages are read",
    "book_check_now": "Check now",
    "book_legend": "Yellow pages have lines to check. You can check them while the rest is read.",
    "book_reading": "Reading page {0} of {1}",
    "export_what": "Which files?",
    "export_make_one": "Make 1 file",
    "export_make": "Make {0} files",
    "export_again": "Your corrections go into every file. You can come back and make another format later.",
    "export_unread": "The files can be made when every page is read.",
    "export_done": "The files are ready.",
    "export_failed": "The files could not be written.",
    "export_unchecked_one": "1 line was not checked.",
    "export_unchecked": "{0} lines were not checked.",
    "open": "Open",
    "language_title": "Language",
    "theme": "Theme",
    "theme_system": "System",
    "theme_light": "Light",
    "theme_dark": "Dark",
    "keep_documents": "Keep recent documents",
    "keep_documents_text": "Images you read stay on this device, so you can come back to them. When this is off, they are deleted "
    "when the app closes.",
    "app_updates": "App updates",
    "app_version": "Version {0}",
    "app_check": "Check for a new version",
    "app_weekly": "Check once a week",
    "app_checking": "Checking…",
    "app_current": "You have the newest version.",
    "app_no_network": "The list of versions could not be downloaded. Check the internet connection and try again.",
    "app_privacy": "The app looks for a new version only when you ask (or once a week, if you turn that on), on its release "
    "page on GitHub. Nothing about you or your files is sent, and nothing is installed without your say.",
    "app_offer": "Version {0} is available ({1} MB)",
    "app_get": "Download",
    "app_later": "Later",
    "help": "Help",
    "about": "About and licences",
    "help_5": "Reading a book with its headings, poems and footnotes needs extra models (195 MB). They are downloaded "
    "once, when you ask.",
    "number": "{0}",
    "drop_hint": "or drop a file here",
    "read_failed": "The page could not be read. Try again, or select a smaller part.",
    "app_offer_note": "Your browser downloads the new version. Close the app, put the new file in the place of {0}, and run it "
    "as before; your documents, books and settings stay.",
}

FA_TEXT = {
    "app_name": "Ketab OCR",
    "open_pdf": "باز کردن PDF",
    "paste": "چسباندن",
    "page": "صفحه",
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
    "error_open": "این تصویر باز نشد.",
    "error_pdf": "این PDF باز نشد. شاید آسیب دیده یا رمز داشته باشد.",
    "line_copied": "سطر کپی شد",
    "language": "English",
    "help_1": "۱. باز کردن: تصویر یا PDF انتخاب کنید، اسکرین‌شات را بچسبانید ({0})، یا فایلی را روی پنجره رها کنید.",
    "help_2": "۲. خواندن: روی سطرهای دلخواه بکشید، یا کلِ صفحه را بخوانید. در PDF، کلِ کتاب، چند صفحه یا یک صفحه را "
    "انتخاب کنید.",
    "help_3": "۳. بررسی: برنامه هر سطری را که از آن مطمئن نبوده، کنارِ چاپش نشان می‌دهد. بگویید درست است، یا اصلاحش "
    "کنید. روی هر سطرِ دیگرِ صفحه هم می‌توانید کلیک و آن را اصلاح کنید.",
    "help_4": "۴. خروجی: متن را کپی یا ذخیره کنید. کتاب با اصلاح‌های شما به سندِ Word، EPUB، PDF جست‌وجوپذیر، مارک‌داون "
    "یا HTML تبدیل می‌شود؛ بعداً هم می‌توانید قالبِ دیگری بسازید.",
    "help_tips_title": "نکته‌هایی برای نتیجهٔ بهتر",
    "help_tip_1": "• فقط متن را انتخاب کنید؛ چند سطر تا یک بند بهترین نتیجه را می‌دهد. تصویر و لبهٔ صفحه در انتخاب "
    "ممکن است خواننده را گیج کند.",
    "help_tip_2": "• اسکن و اسکرین‌شات بسیار خوب خوانده می‌شوند. در عکس، صفحه صاف، با نورِ یکنواخت و واضح باشد.",
    "help_tip_3": "• متن روشن روی زمینهٔ تیره هم مشکلی ندارد.",
    "help_limits_title": "محدودیت‌ها",
    "help_limits": "فقط متن چاپی (نه دست‌نویس یا خوشنویسی). در کتاب‌ها فرمول‌ها به صورتِ تصویر می‌آیند و متنِ درونِ تصویرها "
    "خوانده نمی‌شود.",
    "full_manual": "باز کردن راهنمای کامل",
    "about_credit_title": "ساخته‌شده بر پایهٔ Ketab OCR",
    "about_credit": "خوانندهٔ متن و روشِ تبدیلِ کتاب، Ketab OCR ساختهٔ نیما اکبرزاده (@iw4p) است: مدل‌ها و کدِ متن‌باز "
    "OCR فارسی با لیسانسِ Apache-2.0. این برنامه بستهٔ پایتونِ او را همان‌طور که هست اجرا می‌کند. از او برای ساختن و به "
    "اشتراک گذاشتنش سپاسگزاریم.",
    "about_links": "پروژه: github.com/iw4p/ketab-ocr\nمدل‌ها: huggingface.co/iw4p/ketab-ocr\n"
    "مقاله: «I Solved Persian OCR (Here’s the Proof)‎»",
    "about_app": "این برنامه: github.com/saeid-h/ketab-ocr-apps (لیسانسِ MIT)",
    "about_versions": "برنامه {0}\u200f · ketab-ocr {1}\u200f · خواننده {2}\u200f · مدل‌ها {3}\u200f · Python {4}\u200f · Qt {5}",
    "crash_title": "اگر برنامه ناگهان بسته شد",
    "models_title": "به‌روزرسانیِ مدل",
    "models_builtin": "خوانندهٔ {0} از Ketab OCR {1}، همان که با این نسخهٔ برنامه آمده است.",
    "models_updated": "خوانندهٔ {0} از Ketab OCR {1}، که با به‌روزرسانیِ مدل نصب شده است.",
    "models_privacy": "برنامه فقط وقتی شما بخواهید (یا اگر روشنش کنید، هفته‌ای یک بار) دنبالِ مدلِ تازه‌تر می‌گردد. "
    "فهرست را از صفحهٔ انتشارِ همین برنامه در گیت‌هاب، یا اگر نشد از huggingface.co/iw4p/ketab-ocr می‌گیرد؛ "
    "چیزی دربارهٔ شما یا فایل‌هایتان فرستاده نمی‌شود.",
    "models_check": "جست‌وجوی مدلِ تازه",
    "models_weekly": "هفته‌ای یک بار بررسی شود",
    "models_builtin_button": "استفاده از مدلِ همراهِ برنامه",
    "models_checking": "در حالِ بررسی…",
    "models_current": "تازه‌ترین مدل را دارید.",
    "models_app": "مدلِ تازه‌تر به نسخهٔ تازه‌ترِ این برنامه نیاز دارد.",
    "models_untestable": "مدلِ تازه را الان نمی‌شود آزمود (هنوز سطرِ آزمونی نیست). وقتی گیت‌هاب در دسترس بود دوباره امتحان کنید.",
    "models_offer": "خوانندهٔ {0} از Ketab OCR {1} آماده است ({2} مگابایت بارگیری از huggingface.co/iw4p/ketab-ocr). "
    "پیش از استفاده روی چند سطرِ نمونه آزموده می‌شود؛ اگر مشکلی پیش بیاید، مدلِ فعلی می‌ماند.\n\n"
    "الان بارگیری شود؟",
    "models_downloading": "بارگیریِ مدلِ تازه… {0} از {1} مگابایت",
    "models_testing": "آزمودنِ مدلِ تازه روی سطرهای نمونه…",
    "models_done": "انجام شد: برنامه حالا با خوانندهٔ {0} از Ketab OCR {1} می‌خواند.",
    "models_failed": "مدل عوض نشد: {0}",
    "models_selftest_failed": "مدلِ تازه سطرهای نمونه را درست نخواند ({0}٪ از حرف‌ها)",
    "models_no_network": "فهرستِ مدل‌ها بارگیری نشد. اتصالِ اینترنت را بررسی کنید و دوباره امتحان کنید.",
    "models_back": "برنامه به مدلِ همراهِ خودش برگشت: {0}.",
    "crash_none": "خطایی ثبت نشده است. اگر برنامه روزی خودبه‌خود بسته شود، گزارشِ خطا این‌جا می‌آید تا آن را کپی کنید "
    "و همراهِ گزارشِ مشکل در گیت‌هاب بفرستید.",
    "crash_some": "برنامه مشکلی را ثبت کرده است. لطفاً گزارشِ خطا را کپی کنید و در بخشِ Issues صفحهٔ برنامه در گیت‌هاب "
    "بچسبانید. متن‌ها و تصویرهایی که خوانده‌اید در آن نیست.",
    "crash_copy": "کپیِ گزارشِ خطا",
    "crash_folder": "باز کردنِ پوشه‌اش",
    "about_privacy_title": "حریم خصوصی",
    "about_privacy": "همه‌چیز روی رایانهٔ شما اجرا می‌شود. تصویرها، کتاب‌ها و متن‌ها هرگز از آن خارج نمی‌شوند. برنامه فقط برای "
    "بارگیریِ مدل‌ها از هاگینگ‌فیس (خواننده در اولین استفاده، و مدل‌های کتاب به خواستِ شما) و، وقتی دنبالِ "
    "به‌روزرسانی می‌گردید، برای گرفتنِ فهرستِ نسخه‌ها و مدل‌ها و نسخهٔ تازهٔ برنامه از گیت‌هاب و مدلِ تازه از "
    "هاگینگ‌فیس از اینترنت استفاده می‌کند.",
    "about_licenses_title": "لیسانس‌های متن‌باز",
    "about_licenses": "مدل‌ها و کدِ Ketab OCR: Apache-2.0 (نیما اکبرزاده)\nآشکارساز سطرِ PP-OCRv5: Apache-2.0 "
    "(PaddlePaddle)\nONNX Runtime: MIT (Microsoft)\nOpenCV: Apache-2.0\nPDFium (pypdfium2): Apache-2.0 / BSD\n"
    "pikepdf: MPL-2.0؛ Pillow: MIT-CMU؛ NumPy: BSD\nQt for Python (PySide6): LGPL-3.0",
    "book_models": "مدل‌های کتاب",
    "book_models_missing": "حالتِ کتاب مدل‌های بیشتری لازم دارد ({0} مگابایت) که یک بار و هر وقت بخواهید از خانهٔ "
    "مدل‌ها در هاگینگ‌فیس (huggingface.co/iw4p/ketab-ocr) بارگیری می‌شوند. چیزی از شما فرستاده نمی‌شود.",
    "book_models_download": "بارگیری",
    "book_models_progress": "{0} از {1} مگابایت",
    "book_models_ready": "نصب شده ({0} مگابایت).",
    "book_models_delete": "حذفِ مدل‌ها",
    "book_models_failed": "بارگیری انجام نشد. اتصالِ اینترنت را بررسی کنید و دوباره امتحان کنید.",
    "book_name": "عنوانِ کتاب",
    "book_pages_bad": "صفحه‌ها را این‌طور بنویسید: ۱-۲۰، ۲۵ (کتاب {0} صفحه دارد)",
    "book_format_pdf": "PDF جست‌وجوپذیر",
    "book_format_docx": "سندِ Word",
    "book_format_epub": "کتابِ الکترونیکیِ EPUB",
    "book_format_md": "مارک‌داون",
    "book_format_html": "HTML",
    "book_makes": "از صفحه‌های اسکن‌شده PDF جست‌وجوپذیر ساخته می‌شود؛ PDFی که متنِ واقعی دارد به آن نیازی ندارد.",
    "cancel": "لغو",
    "book_minutes_left": "حدودِ {0} دقیقه مانده",
    "book_writing": "در حالِ نوشتنِ فایل‌ها…",
    "book_stopped": "در صفحهٔ {0} از {1} متوقف شد",
    "book_failed": "تبدیل ناموفق بود. دوباره امتحان کنید: از آخرین صفحه ادامه می‌دهد.",
    "book_waiting": "در انتظار",
    "book_stop": "توقف",
    "book_resume": "ادامه",
    "book_open_folder": "باز کردنِ پوشه",
    "delete": "حذف",
    "step_open": "باز کردن",
    "step_read": "خواندن",
    "step_check": "بررسی",
    "step_export": "خروجی",
    "settings": "تنظیمات",
    "back": "بازگشت",
    "choose_image": "انتخابِ تصویر",
    "unfinished": "ناتمام",
    "finished": "تمام‌شده",
    "home_empty": "عکس، اسکرین‌شات یا PDF باز کنید. کارهایتان این‌جا فهرست می‌شوند تا بعد به آن‌ها برگردید.",
    "to_check_one": "۱ سطر برای بررسی",
    "to_check": "{0} سطر برای بررسی",
    "go_on": "ادامه",
    "not_read": "هنوز خوانده نشده",
    "lines_read": "{0} سطر",
    "screenshot": "اسکرین‌شات",
    "read_hint": "روی سطرهای دلخواه بکشید، یا کلِ صفحه را بخوانید.",
    "check_title": "درست خوانده شده؟",
    "check_count": "{0} از {1}",
    "check_right": "درست است",
    "check_fix": "اصلاح",
    "check_save": "ذخیرهٔ اصلاح",
    "check_skip": "رد شدن از بررسی",
    "check_next": "سطرِ بعدی",
    "check_previous": "سطرِ قبلی",
    "check_none": "چیزی برای بررسی نیست",
    "check_none_text": "برنامه از همهٔ سطرها مطمئن بود. باز هم می‌توانید هر سطری را روی صفحه باز و اصلاح کنید.",
    "check_done": "همهٔ سطرها بررسی شد",
    "check_waiting": "سطرهایی که تا حالا خوانده شده‌اند بررسی شدند. با ادامهٔ خواندنِ کتاب، سطرهای تازه می‌آیند.",
    "check_keys": "\u200fEnter سطر را نگه می‌دارد، Tab ویرایشش می‌کند.",
    "to_export": "رفتن به خروجی",
    "pdf_title": "چه چیزی خوانده شود؟",
    "pdf_whole": "کلِ کتاب ({0} صفحه)",
    "pdf_some": "چند صفحه",
    "pdf_one": "فقط این صفحه",
    "pdf_start": "شروعِ خواندن",
    "pdf_open_page": "باز کردنِ این صفحه",
    "pdf_pages_hint": "مثلاً ۱-۲۰، ۲۵",
    "book_all_read": "همهٔ {0} صفحه خوانده شد",
    "book_check_now": "بررسی از حالا",
    "book_legend": "صفحه‌های زرد سطرِ بررسی‌نشده دارند. تا بقیه خوانده شود می‌توانید بررسی‌شان کنید.",
    "book_reading": "خواندنِ صفحهٔ {0} از {1}",
    "export_what": "کدام فایل‌ها؟",
    "export_make_one": "ساختنِ ۱ فایل",
    "export_make": "ساختنِ {0} فایل",
    "export_again": "اصلاح‌هایتان در همهٔ فایل‌ها می‌آید. هر وقت خواستید برگردید و قالبِ دیگری بسازید.",
    "export_unread": "فایل‌ها را وقتی می‌شود ساخت که همهٔ صفحه‌ها خوانده شده باشند.",
    "export_done": "فایل‌ها آماده‌اند.",
    "export_failed": "فایل‌ها نوشته نشدند.",
    "export_unchecked_one": "۱ سطر بررسی نشده است.",
    "export_unchecked": "{0} سطر بررسی نشده است.",
    "open": "باز کردن",
    "language_title": "زبان",
    "theme": "پوسته",
    "theme_system": "سیستم",
    "theme_light": "روشن",
    "theme_dark": "تیره",
    "keep_documents": "نگه داشتنِ کارهای اخیر",
    "keep_documents_text": "تصویرهایی که می‌خوانید روی همین دستگاه می‌مانند تا به آن‌ها برگردید. اگر خاموش باشد، با بسته شدنِ برنامه "
    "پاک می‌شوند.",
    "app_updates": "به‌روزرسانیِ برنامه",
    "app_version": "نسخهٔ {0}",
    "app_check": "جست‌وجوی نسخهٔ تازه",
    "app_weekly": "هفته‌ای یک بار بررسی شود",
    "app_checking": "در حالِ بررسی…",
    "app_current": "تازه‌ترین نسخه را دارید.",
    "app_no_network": "فهرستِ نسخه‌ها بارگیری نشد. اتصالِ اینترنت را بررسی کنید و دوباره امتحان کنید.",
    "app_privacy": "برنامه فقط وقتی شما بخواهید (یا اگر روشنش کنید، هفته‌ای یک بار) در صفحهٔ انتشارش در گیت‌هاب دنبالِ نسخهٔ "
    "تازه می‌گردد. چیزی دربارهٔ شما یا فایل‌هایتان فرستاده نمی‌شود و بدونِ اجازهٔ شما چیزی نصب نمی‌شود.",
    "app_offer": "نسخهٔ {0} آماده است ({1} مگابایت)",
    "app_get": "بارگیری",
    "app_later": "بعداً",
    "help": "راهنما",
    "about": "درباره و لیسانس‌ها",
    "help_5": "خواندنِ کتاب با عنوان‌ها و شعرها و پانویس‌هایش مدل‌های بیشتری لازم دارد (۱۹۵ مگابایت) که یک بار و هر وقت "
    "بخواهید بارگیری می‌شوند.",
    "number": "{0}",
    "drop_hint": "یا فایلی را این‌جا رها کنید",
    "read_failed": "صفحه خوانده نشد. دوباره امتحان کنید، یا بخشِ کوچک‌تری را انتخاب کنید.",
    "app_offer_note": "مرورگر نسخهٔ تازه را بارگیری می‌کند. برنامه را ببندید، فایلِ تازه را به جای {0} بگذارید و مثلِ قبل اجرایش "
    "کنید؛ کارها، کتاب‌ها و تنظیمات می‌مانند.",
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

    text = text.format(*(show(a) for a in args))
    return "\u200f" + text if FA and text[:1].isascii() and text[:1].isalpha() else text  # still right to left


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


@dataclass(frozen=True)
class ModelSet:
    """The model files the app reads with: the pinned ones, or a set a model update installed."""

    tag: str  # the Hub tag, e.g. "v1.8.1"
    revision: str  # the Hub commit the files come from
    reader_name: str  # e.g. "v10"
    files: dict  # name -> (size, sha256)
    folder: Path  # laid out as on the Hub

    @property
    def reader_files(self) -> list[str]:
        return [f"models/{self.reader_name}.onnx", "book/lines.onnx"]

    @property
    def book_files(self) -> list[str]:
        return [n for n in self.files if n.startswith("book/") and n != "book/lines.onnx"]

    @property
    def book_needs(self) -> list[str]:  # book mode reads the lines with the reader too
        return self.reader_files + self.book_files


PINNED = ModelSet(f"v{KETAB_OCR_VERSION}", REVISION, "v10", MODELS, MODEL_DIR)
UPDATES = MODEL_DIR / "updates"  # the set an update installed, in a folder named after its commit
ACTIVE = MODEL_DIR / "active.json"  # which update set is in use; none: the pinned models
SELFTEST = MODEL_DIR / "selftest"  # the self-test lines from the last model list, kept for the Hub's list
_active: ModelSet | None = None
fell_back = ""  # why the app went back to the pinned models this run, shown once


def active() -> ModelSet:
    global _active
    if _active is None:
        _active = PINNED
        try:
            d = json.loads(ACTIVE.read_text(encoding="utf-8"))
            files = {k: (v["size"], v["sha256"]) for k, v in d["files"].items()}
            update = ModelSet(d["tag"], d["revision"], d["reader"], files, UPDATES / d["revision"][:10])
            if installed(update.reader_files, update):
                _active = update
        except (OSError, ValueError, KeyError, TypeError):
            pass
    return _active


def installed(names: list[str], models: ModelSet | None = None) -> bool:
    m = models or active()
    return all((m.folder / n).is_file() and (m.folder / n).stat().st_size == m.files[n][0] for n in names)


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def download(names: list[str], report, stop: threading.Event | None = None, models: ModelSet | None = None) -> None:
    """Downloads the models ``names`` of the active set (or ``models``) from Hugging Face at its revision into its
    folder and checks each one's sha256. ``report(done, total)`` in bytes."""
    from huggingface_hub import hf_hub_download
    from tqdm.auto import tqdm

    m = models or active()
    total = sum(m.files[n][0] for n in names)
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
        size, sha256 = m.files[name]
        if not installed([name], m):
            hf_hub_download(HF_REPO, name, revision=m.revision, local_dir=m.folder, tqdm_class=Progress)
            if _sha256(m.folder / name) != sha256:
                (m.folder / name).unlink()
                raise ValueError(f"{name} does not match its sha256")
        base[0] += size
        report(base[0], total)


def delete_book_models() -> None:
    m = active()
    for name in m.book_files:
        (m.folder / name).unlink(missing_ok=True)


_reader = None
_reader_lock = threading.Lock()


def reader():
    """The Ketab OCR reader with the line finder (loaded once). An update set that does not load is given up for the
    pinned models."""
    global _reader
    with _reader_lock:
        if _reader is None:
            from ketab_ocr import KetabOCR

            m = active()
            try:
                _reader = KetabOCR(m.folder / m.reader_files[0], lines=m.folder / m.reader_files[1])
            except Exception as e:
                if m is PINNED:
                    raise
                use_pinned(f"the updated reader did not load: {e}")
                if not installed(PINNED.reader_files):
                    download(PINNED.reader_files, lambda d, t: None)
                _reader = KetabOCR(PINNED.folder / PINNED.reader_files[0], lines=PINNED.folder / PINNED.reader_files[1])
        return _reader


# ---------------------------------------------------------------- model updates (docs/models.md)

MODEL_LIST = "https://github.com/saeid-h/ketab-ocr-apps/releases/latest/download/"  # models.json and its self-test
LIST_SCHEMA = 1  # the models.json layout this app reads
CONTRACTS = {1}  # the reader contracts this app can run (iw4p/ketab-ocr MODELS.md)


@dataclass
class Offer:
    """A newer model set: what it is and which files would be downloaded."""

    models: ModelSet
    download: list[str]  # files to download (the others are linked from the set in use)
    size: int  # bytes to download
    selftest: dict  # {"max_cer": ..., "lines": [{"image": path, "text": ...}]}


def _version(v: str) -> tuple[int, ...]:
    return tuple(int(x) for x in v.split(".") if x.isdigit())


def _get(url: str) -> bytes:
    import urllib.request

    with urllib.request.urlopen(url, timeout=30) as response:
        return response.read()


def _release_list() -> dict:
    """models.json of our latest release; its self-test images are kept (sha256-checked) for later checks."""
    entry = json.loads(_get(MODEL_LIST + "models.json"))
    SELFTEST.mkdir(parents=True, exist_ok=True)
    lines = []
    for line in entry["selftest"]["lines"]:
        path = SELFTEST / Path(line["image"]).name
        if not path.is_file() or _sha256(path) != line["sha256"]:
            data = _get(MODEL_LIST + line["image"])
            if hashlib.sha256(data).hexdigest() != line["sha256"]:
                raise ValueError(f"{line['image']} does not match its sha256")
            path.write_bytes(data)
        lines.append({"image": str(path), "text": line["text"]})
    selftest = {"max_cer": entry["selftest"]["max_cer"], "lines": lines}
    (SELFTEST / "selftest.json").write_text(json.dumps(selftest, ensure_ascii=False), encoding="utf-8")
    entry["selftest"] = selftest
    return entry


def _hub_list() -> dict:
    """The newest tagged config.json on the Hub, when it says which contract its readers follow and every file's
    sha256 (iw4p/ketab-ocr MODELS.md); the self-test from the last release list."""
    api = f"https://huggingface.co/api/models/{HF_REPO}"
    tags = [t for t in json.loads(_get(api + "/refs"))["tags"] if _version(t["name"].lstrip("v"))]
    tag = max(tags, key=lambda t: _version(t["name"].lstrip("v")))
    config = json.loads(_get(f"https://huggingface.co/{HF_REPO}/resolve/{tag['targetCommit']}/config.json"))
    if "contract" not in config or not isinstance(config.get("files"), dict):
        raise ValueError("the Hub's config.json does not list its files yet")
    tree = json.loads(_get(f"{api}/tree/{tag['targetCommit']}?recursive=true"))
    sizes = {t["path"]: t["size"] for t in tree if t.get("type") == "file"}
    selftest = json.loads((SELFTEST / "selftest.json").read_text(encoding="utf-8"))
    return {
        "schema": LIST_SCHEMA,
        "contract": config["contract"],
        "hub_tag": tag["name"],
        "revision": tag["targetCommit"],
        "reader": config["default_version"],
        "files": {n: {"size": sizes[n], "sha256": h} for n, h in config["files"].items() if n in sizes},
        "min_app": {},
        "selftest": selftest,
    }


def check_models() -> Offer | str:
    """A newer model set to offer, or why there is none: "current", "app" (the app is too old for it) or "untestable".
    Our release's list first; the Hub's when GitHub can't be reached. Raises when neither can be read."""
    try:
        entry = _release_list()
    except Exception as first:
        try:
            entry = _hub_list()
        except FileNotFoundError:
            return "untestable"  # no self-test lines kept yet
        except Exception:
            raise first from None
    if entry.get("schema") != LIST_SCHEMA or entry.get("contract") not in CONTRACTS:
        return "app"
    if _version(APP_VERSION) < _version(entry.get("min_app", {}).get("python", "0")):
        return "app"
    files = {n: (f["size"], f["sha256"]) for n, f in entry["files"].items()}
    new = ModelSet(entry["hub_tag"], entry["revision"], entry["reader"], files, UPDATES / entry["revision"][:10])
    old = active()
    needed = new.book_needs if installed(old.book_files, old) else new.reader_files
    if any(n not in files for n in needed):
        return "app"
    changed = [n for n in needed if old.files.get(n, (0, ""))[1] != files[n][1]]
    if not changed:
        return "current"
    return Offer(new, changed, sum(files[n][0] for n in changed), entry["selftest"])


def _cer(text: str, truth: str) -> float:
    previous = list(range(len(truth) + 1))
    for i, a in enumerate(text, 1):
        row = [i]
        for j, b in enumerate(truth, 1):
            row.append(min(previous[j] + 1, row[j - 1] + 1, previous[j - 1] + (a != b)))
        previous = row
    return previous[-1] / max(1, len(truth))


def install_update(offer: Offer, report, stop: threading.Event | None = None) -> None:
    """Download into a staging folder (sha256-checked), read the self-test lines with the new reader, then switch to
    it in one step and delete the set it replaces. On any failure the models in use stay as they are."""
    from ketab_ocr import KetabOCR

    old, new = active(), offer.models
    staging = MODEL_DIR / "staging"
    shutil.rmtree(staging, ignore_errors=True)
    staged = ModelSet(new.tag, new.revision, new.reader_name, new.files, staging)
    try:
        keep = new.book_needs if installed(old.book_files, old) else new.reader_files
        for name in keep:
            if name not in offer.download:  # unchanged: linked (or copied) from the set in use
                (staging / name).parent.mkdir(parents=True, exist_ok=True)
                try:
                    os.link(old.folder / name, staging / name)
                except OSError:
                    shutil.copyfile(old.folder / name, staging / name)
        report(("download", 0, offer.size))
        download(offer.download, lambda d, t: report(("download", d, t)), stop, staged)
        report(("test", 0, 0))
        test = KetabOCR(staging / new.reader_files[0], lines=staging / new.reader_files[1])
        lines = offer.selftest["lines"]
        cer = sum(_cer(test.read(line["image"]), line["text"]) for line in lines) / len(lines)
        if cer > offer.selftest["max_cer"]:
            raise ValueError(T("models_selftest_failed", f"{100 * cer:.1f}"))
        target = new.folder
        shutil.rmtree(target, ignore_errors=True)
        target.parent.mkdir(parents=True, exist_ok=True)
        staging.rename(target)
    except BaseException:
        shutil.rmtree(staging, ignore_errors=True)
        raise
    record = {
        "tag": new.tag,
        "revision": new.revision,
        "reader": new.reader_name,
        "files": {n: {"size": size, "sha256": sha} for n, (size, sha) in new.files.items()},
    }
    part = ACTIVE.with_suffix(".part")
    part.write_text(json.dumps(record, indent=2), encoding="utf-8")
    os.replace(part, ACTIVE)  # the switch
    if old is not PINNED and old.folder != new.folder:
        shutil.rmtree(old.folder, ignore_errors=True)
    _reset_models()


def use_pinned(reason: str = "") -> None:
    """Back to the pinned models: the update set is deleted."""
    global fell_back
    ACTIVE.unlink(missing_ok=True)
    shutil.rmtree(UPDATES, ignore_errors=True)
    if reason:
        fell_back = reason
        crash_record("Back to the built-in models", reason)
    _reset_models()


def _reset_models() -> None:
    global _active, _reader
    _active = None
    _reader = None


def check_update_crashes(last_run_crashed: bool) -> None:
    """An update set in use when the app closed unexpectedly twice in a row is given up for the pinned models."""
    counter = MODEL_DIR / "update-crashes.txt"
    if not ACTIVE.exists() or not last_run_crashed:
        counter.unlink(missing_ok=True)
        return
    count = int(counter.read_text() or 0) + 1 if counter.exists() else 1
    if count >= 2:
        counter.unlink(missing_ok=True)
        use_pinned("the app closed unexpectedly twice in a row with the updated models")
    else:
        counter.write_text(str(count))


# ---------------------------------------------------------------- the app's own updates (docs/decisions/0013)


# the public half of the update key (ECDSA P-256), the same in every app; see docs/releasing.md
UPDATE_KEY = (
    "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEY45S2sWhU4ALJRyHGqo/IpRclnkv"
    "KzobcV/NFSG7IotidXfcUPn5X9Xv56ZQFrc6iWrZB8kNnIADJQyOBBfSVQ=="
)


@dataclass(frozen=True)
class AppUpdate:
    """A newer version of this app: its file in our latest release, and what is new (English and Farsi)."""

    version: str
    release: str
    file: str
    size: int
    news: dict

    @property
    def url(self) -> str:  # the file in that release (never one the list could point elsewhere)
        return f"https://github.com/saeid-h/ketab-ocr-apps/releases/download/{self.release}/{self.file}"


def check_app() -> AppUpdate | None:
    """The newer version in apps.json of our latest release, or None when this is the newest. Raises when the list
    can't be read or isn't signed by us (apps.json.sig, made with a key that is not on GitHub)."""
    from cryptography.exceptions import InvalidSignature
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.hazmat.primitives.hashes import SHA256
    from cryptography.hazmat.primitives.serialization import load_der_public_key

    data, signature = _get(MODEL_LIST + "apps.json"), _get(MODEL_LIST + "apps.json.sig")
    try:
        load_der_public_key(base64.b64decode(UPDATE_KEY)).verify(signature, data, ec.ECDSA(SHA256()))
    except InvalidSignature:
        raise ValueError("the app list is not signed by us") from None
    entry = json.loads(data)
    if entry["schema"] != 1:
        raise ValueError("unknown app list")
    app = entry["apps"]["python"]
    if _version(app["version"]) <= _version(APP_VERSION) or "any" not in app["files"]:
        return None
    file = app["files"]["any"]
    if not all(re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9._-]*", name) for name in (entry["release"], file["name"])):
        raise ValueError("unexpected name in the app list")
    return AppUpdate(app["version"], entry["release"], file["name"], file["size"], entry["news"])


# ---------------------------------------------------------------- reading


@dataclass
class Line:
    text: str
    confidence: float
    box: tuple[int, int, int, int]  # x0, y0, x1, y1 in image pixels
    checked: bool = False  # by the user, or a line that needs no check (a page number, a header)

    @property
    def unsure(self) -> bool:
        """The user should look at this line."""
        return not self.checked and bool(self.text) and self.confidence < LOW_CONFIDENCE


def read_selection(gray, box) -> list[Line]:
    """A part of the image, read as ketab-ocr reads an image (``KetabOCR.recognize``): line by line, each with its
    place on the page."""
    from ketab_ocr.ocr import line_crops

    x0, y0, x1, y1 = box
    part = gray[y0:y1, x0:x1].copy()
    ocr = reader()
    crops = line_crops(part, True, ocr.finder.detect)
    lines = []
    for crop, read in zip(crops, ocr.recognize(crops, crop=False), strict=True):
        x, y, (h, w) = 0, 0, crop.shape
        whole = crop if crop.base is None else crop.base  # the crops are views of the whole part: where they start
        if whole.shape == part.shape:
            y, x = divmod(crop.ctypes.data - whole.ctypes.data, whole.strides[0])
        if read.text:
            lines.append(Line(read.text, read.confidence, (x0 + x, y0 + y, x0 + x + w, y0 + y + h)))
    return lines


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


# ---------------------------------------------------------------- documents and books: what the four steps work on
#
# Both have the same members for the Check step: ``check_pages()``, ``check_lines(page)``, ``left(page)``,
# ``page_image(page)``, ``correct(page, line, text)`` and ``reading`` (more lines may still come).

DOCUMENTS = DATA / "documents"


def new_id() -> str:
    """Of a document or a book: the time it was made, so ids sort by age."""
    return f"{time.strftime('%Y%m%d-%H%M%S')}-{time.time_ns() // 1000 % 1000000:06d}"


def _write(path: Path, data) -> None:
    """The whole file or none of it."""
    part = path.with_name(path.name + ".part")
    part.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    part.replace(path)


def left_in_all(item) -> int:
    return sum(item.left(p) for p in item.check_pages())


@dataclass
class Document:
    """An image read (a photo, a screenshot, one PDF page), kept so the user can come back to it."""

    id: str
    title: str
    lines: list[Line] = field(default_factory=list)
    text: str = ""  # what is exported: the lines, and the user's own changes to them
    exported: bool = False  # copied or saved: no longer among the unfinished
    image: object = field(default=None, repr=False)  # RGB PIL image
    gray: object = field(default=None, repr=False)
    busy: bool = False
    summary: str = ""

    reading = False

    @property
    def folder(self) -> Path:
        return DOCUMENTS / self.id

    @property
    def finished(self) -> bool:
        return bool(self.lines) and (self.exported or not self.left(0))

    @staticmethod
    def create(data: bytes, title: str) -> Document:
        """A new document from an image file's bytes; raises when it is no image."""
        d = Document(new_id(), title)
        d.image, d.gray = open_image(io.BytesIO(data))
        d.folder.mkdir(parents=True)
        (d.folder / "image").write_bytes(data)
        d.save()
        return d

    @staticmethod
    def load(folder: Path) -> Document | None:
        try:
            d = json.loads((folder / "document.json").read_text(encoding="utf-8"))
            lines = [Line(x["text"], x["confidence"], tuple(x["box"]), x["checked"]) for x in d["lines"]]
            return Document(folder.name, d["title"], lines, d["text"], d["exported"])
        except (OSError, ValueError, KeyError, TypeError):
            return None

    def save(self) -> None:
        lines = [asdict(line) for line in self.lines]
        _write(
            self.folder / "document.json",
            {"title": self.title, "text": self.text, "exported": self.exported, "lines": lines},
        )

    def load_image(self) -> None:
        if self.image is None:
            self.image, self.gray = open_image(self.folder / "image")

    def set_lines(self, lines: list[Line], seconds: float) -> None:
        self.lines, self.exported = lines, False
        self.text = "\n".join(ln.text for ln in lines)
        confidence = round(100 * sum(ln.confidence for ln in lines) / len(lines)) if lines else 0
        self.summary = T("text_summary", len(lines), confidence, seconds)
        self.save()

    def check_pages(self) -> list[int]:
        return [0] if self.lines else []

    def left(self, page: int) -> int:
        return sum(ln.unsure for ln in self.lines)

    def check_lines(self, page: int) -> list[tuple[int, Line]]:
        return list(enumerate(self.lines))

    def page_image(self, page: int):
        return self.image

    def correct(self, page: int, line: int, text: str) -> None:
        old = self.lines[line].text
        self.lines[line] = replace(self.lines[line], text=text, checked=True)
        rows = self.text.split("\n")  # the text may hold the user's own changes: replace this line only
        if len(rows) == len(self.lines):
            rows[line] = text
            self.text = "\n".join(rows)
        else:
            self.text = self.text.replace(old, text, 1)
        self.save()


class Documents:
    """The images read, newest first."""

    def __init__(self):
        folders = sorted(DOCUMENTS.iterdir(), reverse=True) if DOCUMENTS.is_dir() else []
        self.all = [d for d in map(Document.load, folders) if d is not None]

    def delete(self, d: Document) -> None:
        self.all.remove(d)
        shutil.rmtree(d.folder, ignore_errors=True)


@dataclass
class Conversion:
    """A book: its pages are read one by one into ``out``/pages (as ketab-ocr's ``convert`` writes them), so a stopped
    book goes on where it stopped. The files are made from the saved pages, whenever the user asks, so corrections go
    into every one of them. Beside each page's .json, a .check file holds how sure the reader was of each line and
    which ones the user checked (the package's own pages have no place for that)."""

    pdf: str
    title: str
    pages: list[int]  # 1-based
    out: str
    id: str = ""  # "" for books converted before 0.3
    written: list[str] = field(default_factory=list)  # the files made (keys of FORMATS)
    state: str = "waiting"  # waiting, running, stopped, failed, read
    done: int = 0
    seconds_per_page: float = field(default=0.0, repr=False)
    writing: bool = field(default=False, repr=False)
    write_failed: bool = field(default=False, repr=False)
    _lines: dict = field(default_factory=dict, repr=False)  # page -> its lines, read once

    @staticmethod
    def new(pdf: str, title: str, pages: list[int], out: Path) -> Conversion:
        """With its own copy of the PDF, so the pages can be shown and the files made when the original is gone."""
        copy = out / "pages" / Path(pdf).name
        copy.parent.mkdir(parents=True)
        shutil.copyfile(pdf, copy)
        return Conversion(str(copy), title, pages, str(out), new_id())

    @property
    def reading(self) -> bool:
        return self.state in ("waiting", "running")

    @property
    def finished(self) -> bool:
        return bool(self.written)

    def name(self, number: int) -> str:
        return f"{Path(self.pdf).stem[:30]}_p{number:04d}"  # as ketab_ocr.book.source names pages

    def page_file(self, number: int, kind: str = "json") -> Path:
        return Path(self.out) / "pages" / f"{self.name(number)}.{kind}"

    def is_read(self, number: int) -> bool:
        return number in self._lines or self.page_file(number).exists()

    def count_done(self) -> int:
        return sum(self.page_file(n).exists() for n in self.pages)

    def files(self) -> list[Path]:
        return [p for p in (Path(self.out) / FORMATS[k] for k in self.written) if p.is_file()]

    def check_pages(self) -> list[int]:
        return [n for n in self.pages if self.is_read(n)]

    def left(self, page: int) -> int:
        return sum(ln.unsure for _, ln in self.check_lines(page)) if self.is_read(page) else 0

    def _marks(self, number: int, count: int) -> dict:
        try:
            return json.loads(self.page_file(number, "check").read_text(encoding="utf-8"))
        except (OSError, ValueError):  # read before 0.3: how sure the reader was is not known
            return {"confidence": [1.0] * count, "checked": []}

    def check_lines(self, page: int) -> list[tuple[int, Line]]:
        if page not in self._lines:
            from ketab_ocr.book.roles import OUT_OF_FLOW

            d = json.loads(self.page_file(page).read_text(encoding="utf-8"))
            marks = self._marks(page, len(d["lines"]))
            order = d["order"] + [i for i in range(len(d["lines"])) if i not in d["order"]]
            found = []
            for i in order:
                x = d["lines"][i]
                checked = i in marks["checked"] or x["role"] in OUT_OF_FLOW
                found.append((i, Line(x["text"], marks["confidence"][i], tuple(x["box"]), checked)))
            self._lines[page] = found
        return self._lines[page]

    def page_image(self, page: int):
        """The page as it was read (RGB PIL image)."""
        from PIL import Image

        saved = self.page_file(page, "jpg")
        return Image.open(saved).convert("RGB") if saved.exists() else pdf_page(self.pdf, page)[0]

    def correct(self, page: int, line: int, text: str) -> None:
        from ketab_ocr.bidi import visual_label

        d = json.loads(self.page_file(page).read_text(encoding="utf-8"))
        x = d["lines"][line]
        x["text"], x["visual"] = text, text if x["reader"] == "english" else visual_label(text)
        marks = self._marks(page, len(d["lines"]))
        marks["checked"] = sorted({*marks["checked"], line})
        _write(self.page_file(page), d)
        _write(self.page_file(page, "check"), marks)
        self._lines[page] = [
            (i, replace(ln, text=text, checked=True) if i == line else ln) for i, ln in self.check_lines(page)
        ]


class _Reader:
    """The reader (or the English one), remembering how sure it was of each line: the book pipeline drops that."""

    def __init__(self, model):
        self.model = model
        self.reads: list = []  # of the last ``recognize``
        self.confidence: dict = {}  # of each text ``read``

    def recognize(self, crops, **options):
        self.reads = self.model.recognize(crops, **options)
        return self.reads

    def read(self, crop):
        text, confidence = self.model.read(crop)
        self.confidence[text] = confidence
        return text, confidence


def read_book(c: Conversion, models, stop: threading.Event, changed) -> None:
    """Reads the pages not read yet."""
    from ketab_ocr.book.layout.analyze import analyze_page
    from ketab_ocr.book.source import iter_pages

    out = Path(c.out)
    (out / "pages").mkdir(parents=True, exist_ok=True)
    (out / "assets").mkdir(exist_ok=True)
    todo = [n for n in c.pages if not c.page_file(n).exists()]
    started = time.monotonic()
    for k, item in enumerate(iter_pages(c.pdf, todo) if todo else []):
        if stop.is_set():
            raise InterruptedError
        crash_note(f"reading a book: page {k + 1} of the {len(todo)} left")
        ours, english = _Reader(models.reader), _Reader(models.english)
        listening = replace(models, reader=ours, english=models.english and english)
        result = analyze_page(listening, item.name, item.image, item.source)
        for name, crop in result.crops.items():
            crop.save(out / "assets" / name)
        if item.source is not None and item.source.scan:
            item.image.save(out / "pages" / f"{item.name}.jpg", quality=80)
        confidence = [
            english.confidence[line.text] if line.reader == "english" else read.confidence
            for line, read in zip(result.page.lines, ours.reads, strict=True)
        ]
        _write(out / "pages" / f"{item.name}.check", {"confidence": confidence, "checked": []})
        _write(out / "pages" / f"{item.name}.json", result.page.to_dict())  # last: only a whole page counts as read
        c.done = c.count_done()
        c.seconds_per_page = (time.monotonic() - started) / (k + 1)
        changed()
    if stop.is_set():
        raise InterruptedError


def write_book(c: Conversion, formats: list[str]) -> None:
    """Makes the files from the saved pages, with the user's corrections. The package writes every format: the ones
    not asked for go, and a file made earlier stays as it was (the user may have worked on it)."""
    from ketab_ocr.book.convert import build_outputs
    from ketab_ocr.book.page import Page

    crash_note("writing a book")
    out = Path(c.out)
    pages = [Page.from_dict(json.loads(c.page_file(n).read_text(encoding="utf-8"))) for n in c.pages]
    others = [out / name for key, name in FORMATS.items() if key not in formats]
    kept = [(p, p.with_name(p.name + ".kept")) for p in others if p.is_file()]
    for path, aside in kept:
        path.replace(aside)
    try:
        build_outputs(pages, out, c.title)
    finally:
        for path in others:
            path.unlink(missing_ok=True)
        for path, aside in kept:
            aside.replace(path)
    c.written = [k for k, name in FORMATS.items() if (k in formats or k in c.written) and (out / name).is_file()]


class Conversions:
    """The books (kept in DATA/books.json), read one at a time on a worker thread."""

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
                c = Conversion(**{k: item[k] for k in ("pdf", "title", "pages", "out")}, id=item.get("id", ""))
                # before 0.3 a book was "done" when its files were written
                c.written = item.get("written", item.get("formats", list(FORMATS)) if item["state"] == "done" else [])
                c.done = c.count_done()
                c.state = "read" if c.done == len(c.pages) else "stopped"
                self.all.append(c)

    def save(self) -> None:
        DATA.mkdir(parents=True, exist_ok=True)
        keys = ("id", "pdf", "title", "pages", "out", "written", "state")
        _write(DATA / "books.json", [{k: getattr(c, k) for k in keys} for c in self.all])

    def add(self, c: Conversion) -> None:
        self.all.insert(0, c)
        self.start(c)

    def start(self, c: Conversion) -> None:
        with self.lock:
            if c.state == "running":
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
        """Off the list, with its saved pages; the files made stay in their folder."""
        if c is self.running or c.writing:
            return
        self.all.remove(c)
        shutil.rmtree(Path(c.out) / "pages", ignore_errors=True)
        if not c.written:
            shutil.rmtree(Path(c.out) / "assets", ignore_errors=True)
            with contextlib.suppress(OSError):  # not empty: the user's own files
                Path(c.out).rmdir()
        self.save()
        self.changed()

    def write(self, c: Conversion, formats: list[str]) -> None:
        """Makes the files on a worker thread."""
        if c.state != "read" or c.writing or not formats:
            return
        c.writing, c.write_failed = True, False
        self.changed()

        def work():
            try:
                write_book(c, formats)
            except Exception:
                import traceback

                crash_record("Writing a book failed", traceback.format_exc())
                c.write_failed = True
            crash_note("idle")
            c.writing = False
            self.save()
            self.changed()

        threading.Thread(target=work, daemon=True).start()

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

                self.models = load_models(version=active().reader_name, model_dir=active().folder)
            read_book(c, self.models, self.stop, self.changed)
            c.state = "read"
        except InterruptedError:
            c.state = "stopped"
        except Exception:
            import traceback

            traceback.print_exc()
            crash_record("Reading a book failed", traceback.format_exc())
            c.state = "failed"
        crash_note("idle")
        with self.lock:
            self.running = None
        self.save()
        self.changed()
        self._next()


# ---------------------------------------------------------------- the window

if __name__ == "__main__" or os.environ.get("KETAB_GUI_IMPORT"):
    from PySide6.QtCore import (
        QBuffer,
        QEvent,
        QObject,
        QPoint,
        QRect,
        QSettings,
        QSize,
        Qt,
        QThread,
        QTimer,
        QUrl,
        Signal,
    )
    from PySide6.QtGui import (
        QColor,
        QDesktopServices,
        QIcon,
        QImage,
        QKeySequence,
        QPainter,
        QPalette,
        QPen,
        QPixmap,
        QRegion,
        QShortcut,
        QTextCursor,
        QTextOption,
    )
    from PySide6.QtWidgets import (
        QApplication,
        QButtonGroup,
        QCheckBox,
        QFileDialog,
        QFrame,
        QHBoxLayout,
        QLabel,
        QLineEdit,
        QMainWindow,
        QMessageBox,
        QPlainTextEdit,
        QProgressBar,
        QPushButton,
        QRadioButton,
        QScrollArea,
        QSizePolicy,
        QSpinBox,
        QVBoxLayout,
        QWidget,
    )
    from shiboken6 import isValid

    # The look of "Proofread" (docs/decisions/0012-proofread-design.md): name -> (light, dark). Yellow only ever means
    # "check this".
    COLORS = {
        "background": ("#F5F6F8", "#10131B"),
        "card": ("#FFFFFF", "#191E2A"),
        "line": ("#D9DDE5", "#323A4C"),
        "desk": ("#DFE3EA", "#090B10"),  # behind the page
        "text": ("#13182A", "#E8EBF5"),
        "muted": ("#59607A", "#A5ADC3"),
        "accent": ("#2346B0", "#9DB4FF"),
        "soft": ("#E2E8FA", "#252F50"),
        "on": ("#FFFFFF", "#0C1536"),  # text on the accent colour
        "check": ("#C27A00", "#F0B04D"),
    }
    CHECK_FILL, CHECK_INK, PAPER_TEXT = "#FFE2A8", "#C27A00", "#13182A"
    CHECK_MARK = "#59FFBE3C"  # over the page: the print stays readable
    STYLE = """
        QFrame#card { background: $card; border: 1px solid $line; border-radius: 9px; }
        QFrame#header { background: $card; border: none; border-bottom: 1px solid $line; }
        QScrollArea { border: none; background: transparent; }
        QLabel[tone="muted"] { color: $muted; }
        QLabel[tone="check"] { color: $check; }
        QPushButton { background: $card; color: $text; border: 1px solid $line; border-radius: 9px; padding: 7px 16px; }
        QPushButton:hover { background: $soft; }
        QPushButton:focus { border-color: $accent; }
        QPushButton:disabled { color: $muted; background: $background; }
        QPushButton[look="accent"] { background: $accent; color: $on; border-color: $accent; font-weight: 600; }
        QPushButton[look="accent"]:disabled { background: $line; color: $muted; border-color: $line; }
        QPushButton[look="link"] { background: transparent; color: $accent; border: 1px solid transparent; padding: 5px 6px; }
        QPushButton[look="link"]:hover { background: $soft; }
        QPushButton[look="link"]:focus { border-color: $accent; }
        QPushButton[look="step"], QPushButton[look="here"] { background: transparent; border: 1px solid transparent;
            padding: 3px 6px; color: $muted; }
        QPushButton[look="step"]:hover { background: $soft; }
        QPushButton[look="step"]:focus { border-color: $accent; }
        QPushButton[look="here"] { color: $text; font-weight: 600; }
        QPlainTextEdit, QLineEdit { background: $card; color: $text; border: 1px solid $line; border-radius: 9px;
            padding: 6px; selection-background-color: $accent; selection-color: $on; }
        QPlainTextEdit:focus, QLineEdit:focus { border-color: $accent; }
        QProgressBar { background: $line; border: none; border-radius: 3px; max-height: 6px; min-height: 6px; }
        QProgressBar::chunk { background: $accent; border-radius: 3px; }
        QScrollBar:vertical { background: transparent; width: 12px; margin: 2px; }
        QScrollBar::handle:vertical { background: $line; border-radius: 4px; min-height: 40px; }
        QScrollBar::handle:vertical:hover { background: $muted; }
        QScrollBar::add-line, QScrollBar::sub-line, QScrollBar::add-page, QScrollBar::sub-page { background: none; height: 0; }
    """

    def settings() -> QSettings:
        if os.environ.get("KETAB_OCR_DATA"):
            return QSettings(str(DATA / "settings.ini"), QSettings.Format.IniFormat)
        return QSettings("KetabOCR", "KetabOCR")

    def setting(key: str, default):
        return settings().value(key, default, type=type(default))

    def is_dark() -> bool:
        theme = setting("theme", "system")
        return theme == "dark" or (theme == "system" and QApplication.styleHints().colorScheme() == Qt.ColorScheme.Dark)

    def color(name: str) -> str:
        return COLORS[name][is_dark()]

    def paint_app() -> None:
        """The colours of the theme chosen, for the whole app."""
        colors = {name: color(name) for name in COLORS}
        palette = QPalette()
        roles = QPalette.ColorRole
        for role, name in (
            (roles.Window, "background"),
            (roles.WindowText, "text"),
            (roles.Base, "card"),
            (roles.AlternateBase, "soft"),
            (roles.Text, "text"),
            (roles.Button, "card"),
            (roles.ButtonText, "text"),
            (roles.ToolTipBase, "card"),
            (roles.ToolTipText, "text"),
            (roles.PlaceholderText, "muted"),
            (roles.Highlight, "accent"),
            (roles.HighlightedText, "on"),
            (roles.Accent, "accent"),
            (roles.Link, "accent"),
        ):
            palette.setColor(role, QColor(colors[name]))
        for role in (roles.WindowText, roles.Text, roles.ButtonText):
            palette.setColor(QPalette.ColorGroup.Disabled, role, QColor(colors["muted"]))
        app = QApplication.instance()
        app.setPalette(palette)
        app.setStyleSheet(Template(STYLE).substitute(colors))

    # small helpers for building the interface

    def button(text: str, look: str = "", click=None) -> QPushButton:
        b = QPushButton(text)
        if look:
            b.setProperty("look", look)
        if click:
            b.clicked.connect(lambda _=False: click())
        return b

    def label(text: str, bold: bool = False, tone: str = "", select: bool = True) -> QLabel:
        w = QLabel(text)
        w.setTextFormat(Qt.TextFormat.PlainText)
        w.setWordWrap(True)
        if FA:  # lines of only Latin text too, on the right with the rest
            w.setAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignAbsolute | Qt.AlignmentFlag.AlignVCenter)
        if select:
            w.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        if bold:
            font = w.font()
            font.setBold(True)
            w.setFont(font)
        if tone:
            w.setProperty("tone", tone)
        return w

    def title(text: str) -> QLabel:
        w = label(text, bold=True)
        font = w.font()
        font.setPointSizeF(font.pointSizeF() * 1.2)
        w.setFont(font)
        return w

    def put(box, *items, stretch: bool = False):
        """Adds widgets and layouts to a layout; ``stretch`` leaves the rest of it empty."""
        for item in items:
            if isinstance(item, QWidget):
                box.addWidget(item)
            else:
                box.addLayout(item)
        if stretch:
            box.addStretch()
        return box

    def row(*items) -> QHBoxLayout:
        box = QHBoxLayout()
        box.setSpacing(10)
        return put(box, *items, stretch=True)

    def column(*items, spacing: int = 8) -> QVBoxLayout:
        box = QVBoxLayout()
        box.setSpacing(spacing)
        return put(box, *items)

    def card(*items, spacing: int = 8) -> QFrame:
        frame = QFrame()
        frame.setObjectName("card")
        box = QVBoxLayout(frame)
        box.setContentsMargins(14, 12, 14, 12)
        box.setSpacing(spacing)
        put(box, *items)
        return frame

    def clear(box) -> None:
        while box.count():
            item = box.takeAt(0)
            if item.widget():
                item.widget().hide()  # off the screen now; deleted at the next event loop turn
                item.widget().deleteLater()
            elif item.layout():
                clear(item.layout())
                item.layout().deleteLater()

    def progress_bar(done: float, total: float) -> QProgressBar:
        bar = QProgressBar()
        bar.setRange(0, 1000)
        bar.setValue(int(1000 * done / max(1, total)))
        bar.setTextVisible(False)
        return bar

    def group(*radios) -> None:
        """One of them at a time, wherever they are laid out."""
        g = QButtonGroup(radios[0])
        for r in radios:
            g.addButton(r)

    def set_direction(edit: QPlainTextEdit, text: str) -> None:
        """Persian text in its own direction, whatever the interface's."""
        rtl = any("\u0590" <= c <= "\u08ff" for c in text)
        edit.setLayoutDirection(Qt.LayoutDirection.RightToLeft if rtl else Qt.LayoutDirection.LeftToRight)
        option = QTextOption()
        option.setTextDirection(edit.layoutDirection())
        side = Qt.AlignmentFlag.AlignRight if rtl else Qt.AlignmentFlag.AlignLeft
        option.setAlignment(side | Qt.AlignmentFlag.AlignAbsolute)
        edit.document().setDefaultTextOption(option)

    def text_edit() -> QPlainTextEdit:
        edit = QPlainTextEdit()
        font = edit.font()
        font.setPointSizeF(font.pointSizeF() * 1.3)
        edit.setFont(font)
        return edit

    def open_file(path) -> None:
        QDesktopServices.openUrl(QUrl.fromLocalFile(str(path)))

    def to_pixmap(image) -> QPixmap:
        rgb = image.convert("RGB")
        data = rgb.tobytes()
        q = QImage(data, rgb.width, rgb.height, 3 * rgb.width, QImage.Format.Format_RGB888)
        return QPixmap.fromImage(q.copy())

    def to_check(count: int) -> str:
        return T("to_check_one") if count == 1 else T("to_check", count)

    def unchecked(count: int) -> str:
        return T("export_unchecked_one") if count == 1 else T("export_unchecked", count)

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

    TASKS: set[Task] = set()  # running: a view can close before its task ends

    def run_task(view: QWidget, fn, done=None, failed=None, progress=None) -> Task:
        """A task whose answers go to ``view`` while it is on the screen."""
        task = Task(fn)
        TASKS.add(task)
        for signal, answer in ((task.done, done), (task.failed, failed), (task.progress, progress)):
            if answer:
                signal.connect(lambda x, answer=answer: answer(x) if isValid(view) else None)
        task.finished.connect(lambda: TASKS.discard(task))
        task.start()
        return task

    class Bus(QObject):
        changed = Signal()

    class PageView(QWidget):
        """The page fitted to the view, with its lines: the unsure ones in yellow, the one looked at outlined. A click
        on a line raises ``line_clicked``; with ``can_select``, a drag selects the part to read (image pixels in
        ``selection``)."""

        selection_changed = Signal()
        line_clicked = Signal(int)

        def __init__(self, image=None, can_select: bool = False):
            super().__init__()
            self.can_select = can_select
            self.pixmap: QPixmap | None = to_pixmap(image) if image is not None else None
            self.selection: QRect | None = None
            self.lines: list[tuple[int, Line]] = []
            self.current: int | None = None
            self.start: QPoint | None = None
            self.setMinimumSize(300, 300)
            self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Expanding)
            if can_select:
                self.setCursor(Qt.CursorShape.CrossCursor)
            self.setLayoutDirection(Qt.LayoutDirection.LeftToRight)  # an image is never mirrored

        def set_image(self, image) -> None:
            self.pixmap, self.selection = to_pixmap(image) if image is not None else None, None
            self.update()

        def select(self, area: QRect) -> None:
            self.selection = area
            self.update()
            self.selection_changed.emit()

        def fit(self) -> tuple[QRect, float]:
            w, h = self.pixmap.width(), self.pixmap.height()
            scale = max(0.001, min((self.width() - 24) / w, (self.height() - 24) / h))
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
            p = QPainter(self)
            p.fillRect(self.rect(), QColor(color("desk")))
            if self.pixmap is None:
                return
            p.setRenderHints(QPainter.RenderHint.SmoothPixmapTransform | QPainter.RenderHint.Antialiasing)
            area, _ = self.fit()
            p.drawPixmap(area, self.pixmap)
            for i, line in self.lines:
                if line.unsure or i == self.current:
                    p.setPen(QPen(QColor(CHECK_INK), 2.5 if i == self.current else 1))
                    p.setBrush(QColor(CHECK_MARK))
                    p.drawRoundedRect(self.to_view(*line.box).adjusted(-2, -2, 2, 2), 2, 2)
            if self.selection is not None:
                s = self.selection
                view = self.to_view(s.left(), s.top(), s.right(), s.bottom())
                p.setClipRegion(QRegion(area).subtracted(QRegion(view)))
                p.fillRect(area, QColor(0, 0, 0, 100))
                p.setClipping(False)
                p.setPen(QPen(QColor(COLORS["accent"][0]), 2))
                p.setBrush(Qt.BrushStyle.NoBrush)
                p.drawRect(view)

        def mousePressEvent(self, e):
            if self.pixmap is not None and e.button() == Qt.MouseButton.LeftButton:
                self.start = self.to_image(e.position().toPoint())

        def mouseMoveEvent(self, e):
            if self.start is not None and self.can_select:
                self.selection = QRect(self.start, self.to_image(e.position().toPoint())).normalized()
                self.update()

        def mouseReleaseEvent(self, e):
            if self.start is None:
                return
            start, self.start = self.start, None
            end = self.to_image(e.position().toPoint())
            _, s = self.fit()
            if abs(end.x() - start.x()) * s < 6 and abs(end.y() - start.y()) * s < 6:  # a click, not a drag
                hits = [
                    ((x1 - x0) * (y1 - y0), i)
                    for i, (x0, y0, x1, y1) in ((i, ln.box) for i, ln in self.lines)
                    if x0 - 4 <= end.x() <= x1 + 4 and y0 - 4 <= end.y() <= y1 + 4
                ]
                self.selection = None
                if hits:
                    self.line_clicked.emit(min(hits)[1])
            elif self.can_select:
                self.selection = QRect(start, end).normalized()
            self.update()
            self.selection_changed.emit()

    class PageTiles(QWidget):
        """The pages of a book as numbered tiles: "waiting", "reading", "read" or "check" (yellow: lines to check)."""

        clicked = Signal(int)
        W, H, GAP = 50, 34, 8

        def __init__(self):
            super().__init__()
            self.tiles: list[tuple[int, str]] = []
            self.current: int | None = None

        def show_tiles(self, tiles: list[tuple[int, str]], current: int | None = None) -> None:
            self.tiles, self.current = tiles, current
            self.arrange()
            self.update()

        def arrange(self) -> None:
            rows = -(-len(self.tiles) // self.columns())
            self.setFixedHeight(max(1, rows * (self.H + self.GAP)))

        def columns(self) -> int:
            return max(1, (self.width() + self.GAP) // (self.W + self.GAP))

        def resizeEvent(self, _):
            self.arrange()

        def tile(self, k: int) -> QRect:
            line, at = divmod(k, self.columns())
            x = at * (self.W + self.GAP)
            if self.layoutDirection() == Qt.LayoutDirection.RightToLeft:
                x = self.width() - x - self.W
            return QRect(x, line * (self.H + self.GAP), self.W, self.H)

        def paintEvent(self, _):
            p = QPainter(self)
            p.setRenderHint(QPainter.RenderHint.Antialiasing)
            for k, (number, state) in enumerate(self.tiles):
                strong = number == self.current or state == "reading"
                fill = CHECK_FILL if state == "check" else color("card" if state == "waiting" else "soft")
                edge = color("accent") if strong else CHECK_INK if state == "check" else color("line")
                p.setPen(QPen(QColor(edge), 2 if strong else 1))
                p.setBrush(QColor(fill))
                p.drawRoundedRect(self.tile(k).adjusted(1, 1, -1, -1), 6, 6)
                ink = PAPER_TEXT if state == "check" else color("muted" if state == "waiting" else "accent")
                p.setPen(QColor(ink))
                p.drawText(self.tile(k), Qt.AlignmentFlag.AlignCenter, T("number", number))

        def mouseReleaseEvent(self, e):
            for k, (number, _) in enumerate(self.tiles):
                if self.tile(k).contains(e.position().toPoint()):
                    self.clicked.emit(number)

    class Scrolled(QScrollArea):
        """A scrolled column of cards, at most a comfortable reading width."""

        def __init__(self, width: int = 760):
            super().__init__()
            self.setWidgetResizable(True)
            body = QWidget()
            body.setMaximumWidth(width)
            self.box = QVBoxLayout(body)
            self.box.setContentsMargins(20, 20, 20, 20)
            self.box.setSpacing(14)
            outer = QWidget()
            centre = QHBoxLayout(outer)
            centre.setContentsMargins(0, 0, 0, 0)
            centre.addStretch()
            centre.addWidget(body, 100)
            centre.addStretch()
            self.setWidget(outer)

    # the first screen

    class Row(QFrame):
        """A document or a book in the lists; a click anywhere on it opens it."""

        def __init__(self, name: str, detail: str, check: bool, finished: bool, open_, delete):
            super().__init__()
            self.setObjectName("card")
            self.setCursor(Qt.CursorShape.PointingHandCursor)
            self.open = open_
            box = QHBoxLayout(self)
            box.setContentsMargins(14, 8, 8, 8)
            texts = column(
                label(name, bold=True, select=False),
                label(detail, tone="check" if check else "muted", select=False),
                spacing=2,
            )
            box.addLayout(texts, 1)
            box.addWidget(button(T("open" if finished else "go_on"), "link", open_))
            box.addWidget(button(T("delete"), "link", delete))

        def mouseReleaseEvent(self, e):
            if self.rect().contains(e.position().toPoint()):
                self.open()

    class HomeView(Scrolled):
        """Open something, or go on with something."""

        def __init__(self, window: Window, message: str):
            super().__init__()
            self.main = window
            offer = window.app_offer()
            if offer:
                self.box.addWidget(offer)
            hint = label(T("drop_hint"), tone="muted")
            hint.setWordWrap(False)
            put(
                self.box,
                row(
                    button(T("choose_image"), "accent", lambda: window.pick(False)),
                    button(T("open_pdf"), "accent", lambda: window.pick(True)),
                    button(T("paste"), "", window.paste),
                    hint,
                ),
            )
            if message:
                self.box.addWidget(label(T(message), tone="check"))
            self.lists = column(spacing=10)
            self.box.addLayout(self.lists)
            self.box.addStretch()
            window.bus.changed.connect(self.refresh)
            self.refresh()

        def refresh(self):
            clear(self.lists)
            items = sorted([*self.main.documents.all, *self.main.conversions.all], key=lambda x: x.id, reverse=True)
            if not items:
                self.lists.addWidget(label(T("home_empty"), tone="muted"))
            for finished in (False, True):
                part = [x for x in items if x.finished == finished]
                if part:
                    self.lists.addSpacing(6)
                    self.lists.addWidget(title(T("finished" if finished else "unfinished")))
                for x in part:
                    self.lists.addWidget(self.row(x))

        def row(self, x) -> Row:
            left = 0 if x.finished else left_in_all(x)
            if isinstance(x, Document):
                detail = to_check(left) if left else T("lines_read", len(x.lines)) if x.lines else T("not_read")
            elif x.finished:
                detail = ("، " if FA else ", ").join(T(f"book_format_{k}") for k in x.written)
            else:
                detail = book_status(x) + (" · " + to_check(left) if left else "")
            ready = left > 0 and (isinstance(x, Document) or x.state == "read")
            return Row(x.title, detail, ready, x.finished, lambda: self.main.open(x), lambda: self.delete(x))

        def delete(self, x):
            (self.main.documents if isinstance(x, Document) else self.main.conversions).delete(x)
            self.refresh()

    # a PDF just opened

    @dataclass
    class PdfChoice:
        """What the user said to read of a PDF, so far."""

        path: str
        count: int
        title: str
        scope: str = "whole"  # whole, some, one
        pages: str = ""
        page: int = 1

    class PdfChoiceView(QWidget):
        def __init__(self, window: Window, choice: PdfChoice):
            super().__init__()
            self.main, self.choice = window, choice
            self.image = None
            self.page = PageView()
            side = Scrolled()
            side.setFixedWidth(420)
            box = QHBoxLayout(self)
            box.setContentsMargins(0, 0, 0, 0)
            box.setSpacing(0)
            put(box, self.page, side)
            self.radios = {
                "whole": QRadioButton(T("pdf_whole", choice.count)),
                "some": QRadioButton(T("pdf_some")),
                "one": QRadioButton(T("pdf_one")),
            }
            group(*self.radios.values())
            self.pages = QLineEdit(choice.pages)
            self.pages.setPlaceholderText(T("pdf_pages_hint"))
            self.wrong = label(T("book_pages_bad", choice.count), tone="check")
            self.wrong.hide()
            self.number = QSpinBox()
            self.number.setRange(1, choice.count)
            self.number.setValue(choice.page)
            self.number_row = QWidget()
            number_box = row(label(T("page")), self.number)
            number_box.setContentsMargins(28, 0, 28, 0)
            self.number_row.setLayout(number_box)
            pages_row = QHBoxLayout()
            pages_row.setContentsMargins(28, 0, 28, 0)
            pages_row.addWidget(self.pages)
            r = self.radios
            self.name = QLineEdit(choice.title)
            self.name_label = label(T("book_name"), tone="muted")
            self.start = button("", "accent", self.go)
            self.models = BookModelsRows(window)
            self.models_card = card(self.models)
            put(
                side.box,
                title(T("pdf_title")),
                card(r["whole"], r["some"], pages_row, self.wrong, r["one"], self.number_row),
                column(self.name_label, self.name),
                self.models_card,
                row(self.start),
                stretch=True,
            )
            r[choice.scope].setChecked(True)
            for scope, radio in r.items():
                radio.toggled.connect(lambda on, scope=scope: self.scope(scope) if on else None)
            self.pages.textChanged.connect(lambda text: setattr(choice, "pages", text))
            self.name.textChanged.connect(lambda text: setattr(choice, "title", text))
            self.number.valueChanged.connect(self.show_page)
            window.book_models.changed.connect(self.refresh)
            self.refresh()
            self.show_page(choice.page)

        def scope(self, scope: str):
            self.choice.scope = scope
            self.wrong.hide()
            self.refresh()

        def refresh(self):
            one = self.choice.scope == "one"
            ready = installed(active().book_needs)
            self.pages.setVisible(self.choice.scope == "some")
            self.number_row.setVisible(one and self.choice.count > 1)
            self.name.setVisible(not one)
            self.name_label.setVisible(not one)
            self.models_card.setVisible(not one and not ready)
            self.start.setVisible(one or ready)
            self.start.setText(T("pdf_open_page" if one else "pdf_start"))

        def show_page(self, number: int):
            self.choice.page = number
            self.image = None

            def show(result):
                if number == self.choice.page:
                    self.image = result[0]
                    self.page.set_image(self.image)

            run_task(self, lambda _: pdf_page(self.choice.path, number), show)

        def go(self):
            c = self.choice
            name = c.title.strip() or Path(c.path).stem
            if c.scope == "one":
                if self.image is not None:
                    data = io.BytesIO()
                    self.image.save(data, "PNG")
                    self.main.open_image(data.getvalue(), f"{name} · {T('page')} {T('number', c.page)}")
                return
            pages = list(range(1, c.count + 1)) if c.scope == "whole" else page_numbers(c.pages, c.count)
            if not pages:
                self.wrong.show()
                return
            try:
                book = Conversion.new(c.path, name, sorted(set(pages)), self.main.new_folder(name))
            except OSError:
                self.main.home("error_pdf")
                return
            self.main.conversions.add(book)
            self.main.open(book)

    class BookModels(QObject):
        """The download of the book models: it goes on while the user is elsewhere in the app."""

        changed = Signal()

        def __init__(self):
            super().__init__()
            self.task: Task | None = None
            self.stop = threading.Event()
            self.progress = (0, 1)
            self.failed = False

        def download(self):
            self.stop.clear()
            self.failed = False
            m = active()
            missing = [n for n in m.book_needs if not installed([n])]  # the reader too, if nothing was read yet
            self.progress = (0, sum(m.files[n][0] for n in missing))
            self.task = Task(lambda report: download(missing, lambda d, t: report((d, t)), self.stop), self)
            self.task.progress.connect(self.on_progress)
            self.task.failed.connect(self.on_failed)
            self.task.finished.connect(self.on_finished)
            self.task.start()
            self.changed.emit()

        def on_progress(self, p):
            self.progress = p
            self.changed.emit()

        def on_failed(self, _):
            self.failed = not self.stop.is_set()

        def on_finished(self):
            self.task = None
            self.changed.emit()

    class BookModelsRows(QWidget):
        """The book models: asked for once, at the first book; then in Settings."""

        def __init__(self, window: Window):
            super().__init__()
            self.main = window
            self.box = QVBoxLayout(self)
            self.box.setContentsMargins(0, 0, 0, 0)
            window.book_models.changed.connect(self.refresh)
            self.refresh()

        def refresh(self):
            clear(self.box)
            m, models = active(), self.main.book_models
            if installed(m.book_needs):
                delete = button(T("book_models_delete"), "", self.delete)
                delete.setEnabled(self.main.conversions.running is None)
                size = sum(m.files[n][0] for n in m.book_files)
                put(self.box, label(T("book_models_ready", mb(size))), row(delete))
            elif models.task is not None:
                done, total = models.progress
                put(
                    self.box,
                    progress_bar(done, total),
                    label(T("book_models_progress", mb(done), mb(total))),
                    row(button(T("cancel"), "", models.stop.set)),
                )
            else:
                if models.failed:
                    self.box.addWidget(label(T("book_models_failed"), tone="check"))
                size = sum(m.files[n][0] for n in m.book_needs if not installed([n]))
                put(
                    self.box,
                    label(T("book_models_missing", mb(size))),
                    row(button(T("book_models_download"), "accent", models.download)),
                )

        def delete(self):
            self.main.conversions.models = None
            delete_book_models()
            self.main.book_models.changed.emit()

    # Read

    class DocumentReadView(QWidget):
        """An image: the whole page, or the part dragged over."""

        def __init__(self, window: Window, d: Document):
            super().__init__()
            self.main, self.document = window, d
            self.page = PageView(d.image, can_select=True)
            self.status = label(T("reading" if d.busy else "read_hint"), tone="muted")
            self.status.setAlignment(Qt.AlignmentFlag.AlignCenter)
            self.read_page = button(T("read_page"), "accent", lambda: self.read(False))
            self.read_part = button(T("read_selection"), "", lambda: self.read(True))
            buttons = QHBoxLayout()
            buttons.addStretch()
            put(buttons, self.read_page, self.read_part, stretch=True)
            bar = column(self.status, buttons, spacing=10)
            bar.setContentsMargins(14, 14, 14, 14)
            box = QVBoxLayout(self)
            box.setContentsMargins(0, 0, 0, 0)
            box.setSpacing(0)
            box.addWidget(self.page, 1)
            box.addLayout(bar)
            self.page.selection_changed.connect(self.refresh)
            self.refresh()

        def refresh(self):
            s = self.page.selection
            self.read_page.setEnabled(not self.document.busy)
            self.read_part.setEnabled(not self.document.busy and s is not None and s.width() > 4 and s.height() > 4)

        def read(self, part: bool):
            d, s = self.document, self.page.selection
            if d.busy:
                return
            gray = d.gray
            box = (s.left(), s.top(), s.right() + 1, s.bottom() + 1) if part else None
            d.busy = True
            self.refresh()

            def work(report):
                try:
                    if not installed(active().reader_files):
                        download(active().reader_files, lambda done, total: report(("download", done, total)))
                    report(("loading",))
                    crash_note("loading the reader model")
                    reader()
                    report(("reading",))
                    crash_note("reading an image")
                    started = time.monotonic()
                    d.set_lines(read_selection(gray, box) if box else read_page(gray), time.monotonic() - started)
                finally:
                    d.busy = False
                    crash_note("idle")

            def progress(p):
                if p[0] == "download":
                    self.status.setText(T("downloading_reader", mb(p[1]), mb(p[2])))
                else:
                    self.status.setText(T("loading_model" if p[0] == "loading" else "reading"))

            def done(_):
                self.refresh()
                if not d.lines:
                    self.status.setText(T("nothing_found"))
                elif self.main.item is d and self.main.step == "read":
                    self.main.go("check" if d.left(0) else "export")

            def failed(_):
                self.refresh()
                self.status.setText(T("read_failed" if installed(active().reader_files) else "reader_failed"))

            run_task(self, work, done, failed, progress)

    def book_status(c: Conversion) -> str:
        total = len(c.pages)
        if c.state == "running":
            left = max(1, round((total - c.done) * c.seconds_per_page / 60))
            text = T("book_reading", min(total, c.done + 1), total)
            return text + (" · " + T("book_minutes_left", left) if c.seconds_per_page else "")
        if c.state == "stopped":
            return T("book_stopped", c.done, total)
        return {"waiting": T("book_waiting"), "failed": T("book_failed"), "read": T("book_all_read", total)}[c.state]

    class BookReadView(Scrolled):
        """A book's pages as they are read."""

        def __init__(self, window: Window, book: Conversion):
            super().__init__()
            self.main, self.book = window, book
            self.top = column(spacing=14)
            self.legend = label(T("book_legend"), tone="muted")
            self.tiles = PageTiles()
            self.models = card(BookModelsRows(window))
            put(self.box, self.top, self.models, self.legend, self.tiles, stretch=True)
            window.bus.changed.connect(self.refresh)
            window.book_models.changed.connect(self.refresh)
            self.refresh()

        def refresh(self):
            c, main = self.book, self.main
            left = left_in_all(c)
            read, stopped = c.state == "read", c.state in ("stopped", "failed")
            ready = installed(active().book_needs)
            buttons = []
            if read:
                step = "check" if left else "export"
                buttons.append(button(to_check(left) if left else T("to_export"), "accent", lambda: main.go(step)))
            elif left:
                now = f"{T('book_check_now')} ({T('number', left)})"
                buttons.append(button(now, "accent", lambda: main.go("check")))
            if c.reading:
                buttons.append(button(T("book_stop"), "", lambda: main.conversions.stop_one(c)))
            if stopped and ready:
                buttons.append(button(T("book_resume"), "", lambda: main.conversions.start(c)))
            bar = [] if read else [progress_bar(c.done, len(c.pages))]
            clear(self.top)
            self.top.addWidget(card(title(book_status(c)), *bar, row(*buttons), spacing=10))
            self.models.setVisible(stopped and not ready)
            self.legend.setVisible(left > 0 and not read)
            reading = next((n for n in c.pages if not c.is_read(n)), None) if c.state == "running" else None
            self.tiles.show_tiles(
                [
                    (n, "check" if c.left(n) else "read" if c.is_read(n) else "reading" if n == reading else "waiting")
                    for n in c.pages
                ]
            )

    # Check

    class CheckView(QWidget):
        """The same for an image and a book: one unsure line after another, its print above, the text below, right or
        corrected. Any other line can be picked on the page."""

        def __init__(self, window: Window, item):
            super().__init__()
            self.main, self.item = window, item
            self.setFocusPolicy(Qt.FocusPolicy.StrongFocus)
            self.number: int | None = None  # the page
            self.line: int | None = None  # the line looked at
            self.lines: list[tuple[int, Line]] = []
            self.answered = 0
            self.page = PageView()
            self.page.line_clicked.connect(self.look)
            self.tiles = PageTiles()
            self.tiles.clicked.connect(self.open_page)
            self.strip = QScrollArea()
            self.strip.setWidgetResizable(True)
            self.strip.setFixedWidth(PageTiles.W + 36)
            strip_body = QWidget()
            strip_box = QVBoxLayout(strip_body)
            strip_box.setContentsMargins(10, 10, 10, 10)
            put(strip_box, self.tiles, stretch=True)
            self.strip.setWidget(strip_body)
            self.strip.setVisible(isinstance(item, Conversion) and len(item.pages) > 1)

            self.question = QWidget()  # shown while a line is looked at
            q = QVBoxLayout(self.question)
            q.setContentsMargins(0, 0, 0, 0)
            q.setSpacing(12)
            self.count = label("", tone="muted")
            self.count.setSizePolicy(QSizePolicy.Policy.Maximum, QSizePolicy.Policy.Preferred)
            self.count.setWordWrap(False)
            head = QHBoxLayout()
            head.addWidget(title(T("check_title")), 1)
            head.addWidget(self.count)
            self.print = QLabel()
            self.print.setAlignment(Qt.AlignmentFlag.AlignCenter)
            self.text = text_edit()
            self.text.setFixedHeight(self.text.fontMetrics().lineSpacing() * 3 + 24)
            self.text.setTabChangesFocus(True)
            self.text.installEventFilter(self)
            self.text.textChanged.connect(self.name_accept)
            self.accept = button(T("check_right"), "accent", self.on_accept)
            moves = [button(sign, "link", lambda by=by: self.move_by(by)) for sign, by in (("‹", -1), ("›", 1))]
            for b, key in zip(moves, ("check_previous", "check_next"), strict=True):
                b.setToolTip(T(key))
                b.setAccessibleName(T(key))
            buttons = row(self.accept, button(T("check_fix"), "", self.edit))
            put(buttons, *moves)
            keys = label(T("check_keys"), tone="muted")
            put(q, head, self.print, self.text, buttons, keys, row(button(T("check_skip"), "link", self.to_export)))

            self.end = QWidget()  # shown when nothing is left
            self.end_box = QVBoxLayout(self.end)
            self.end_box.setContentsMargins(0, 0, 0, 0)
            self.end_box.setSpacing(12)
            side = Scrolled()
            side.setFixedWidth(410)
            put(side.box, self.question, self.end, stretch=True)
            box = QHBoxLayout(self)
            box.setContentsMargins(0, 0, 0, 0)
            box.setSpacing(0)
            box.addWidget(self.strip)
            box.addWidget(self.page, 1)
            box.addWidget(side)
            window.bus.changed.connect(self.on_read)
            QTimer.singleShot(0, self, self.setFocus)
            self.next()

        def to_export(self):
            self.main.go("export")

        @property
        def current(self) -> Line | None:
            return next((ln for i, ln in self.lines if i == self.line), None)

        def on_read(self):
            """More of the book was read."""
            self.show_strip()
            if self.line is None:
                self.show_pane()

        # keys: Enter keeps the line, Tab edits it

        def keyPressEvent(self, e):
            if e.key() in (Qt.Key.Key_Return, Qt.Key.Key_Enter) and self.line is not None:
                self.on_accept()
            else:
                super().keyPressEvent(e)

        def focusNextPrevChild(self, forward: bool) -> bool:
            if forward and self.line is not None and self.hasFocus():
                self.edit()
                return True
            return super().focusNextPrevChild(forward)

        def eventFilter(self, watched, e):
            if e.type() == QEvent.Type.KeyPress and e.key() in (Qt.Key.Key_Return, Qt.Key.Key_Enter):
                self.on_accept()
                return True
            return super().eventFilter(watched, e)

        def edit(self):
            self.text.setFocus()
            self.text.moveCursor(QTextCursor.MoveOperation.End)

        def name_accept(self):
            line = self.current
            same = line is None or self.text.toPlainText() == line.text
            self.accept.setText(T("check_right" if same else "check_save"))

        # showing

        def show_strip(self):
            pages = self.item.check_pages()
            self.tiles.show_tiles([(n, "check" if self.item.left(n) else "read") for n in pages], self.number)
            if self.number in pages:
                at = self.tiles.tile(pages.index(self.number)).center()
                QTimer.singleShot(0, self, lambda: self.strip.ensureVisible(at.x(), at.y() + 10, 0, 60))

        def show_pane(self):
            line = self.current
            self.question.setVisible(line is not None)
            self.end.setVisible(line is None)
            if line is not None:
                total = self.answered + left_in_all(self.item)
                self.count.setText(T("check_count", self.answered + 1, total) if line.unsure else "")
                self.show_print(line)
                return
            clear(self.end_box)
            reading, left = self.item.reading, left_in_all(self.item)
            self.end_box.addWidget(title(T("check_done" if self.answered or reading else "check_none")))
            if reading or not self.answered:
                self.end_box.addWidget(label(T("check_waiting" if reading else "check_none_text"), tone="muted"))
            onward = (T("check_next"), "accent", self.next) if left else (T("to_export"), "accent", self.to_export)
            self.end_box.addLayout(row(button(*onward)))

        def show_print(self, line: Line):
            """The line as it is printed."""
            if self.page.pixmap is None:
                self.print.clear()
                return
            x0, y0, x1, y1 = line.box
            pad = (y1 - y0) // 4
            crop = self.page.pixmap.copy(
                QRect(QPoint(x0 - pad, y0 - pad), QPoint(x1 + pad, y1 + pad)).intersected(self.page.pixmap.rect())
            )
            ratio = self.devicePixelRatioF()
            size = QSize(int(346 * ratio), int(90 * ratio))
            crop = crop.scaled(size, Qt.AspectRatioMode.KeepAspectRatio, Qt.TransformationMode.SmoothTransformation)
            crop.setDevicePixelRatio(ratio)
            self.print.setPixmap(crop)
            edge = CHECK_INK if line.unsure else "transparent"
            self.print.setStyleSheet(
                f"background: white; border: 1px solid {edge}; border-radius: 9px; padding: 8px 4px;"
            )

        def mark(self):
            self.page.lines, self.page.current = self.lines, self.line
            self.page.update()

        def look(self, line: int | None):
            self.line = line
            text = self.current.text if self.current else ""
            set_direction(self.text, text)
            self.text.setPlainText(text)
            self.mark()
            self.show_strip()
            self.show_pane()

        def load_page(self, number: int):
            self.lines = self.item.check_lines(number)
            if self.number == number:
                return
            self.number = number
            self.page.set_image(None)

            def show(image):
                if self.number == number:
                    self.page.set_image(image)
                    self.mark()
                    self.show_pane()

            if isinstance(self.item, Document):
                show(self.item.page_image(number))
            else:
                run_task(self, lambda _: self.item.page_image(number), show)

        def open_page(self, number: int):
            self.load_page(number)
            self.look(next((i for i, ln in self.lines if ln.unsure), None))

        # moving

        def place(self) -> int:
            return next((k for k, (i, _) in enumerate(self.lines) if i == self.line), -1)

        def next(self):
            """The next unsure line after this one, on this page or a later one, then from the start."""
            pages = self.item.check_pages()
            at = self.place()
            after = [i for i, ln in self.lines[at + 1 :] if ln.unsure] if at >= 0 else []
            if after:
                self.look(after[0])
                return
            start = pages.index(self.number) + 1 if self.number in pages else 0
            for number in pages[start:] + pages[:start]:
                if self.item.left(number):
                    self.open_page(number)
                    return
            if self.number is None:
                self.load_page(pages[0])  # nothing to check: the page is there to pick a line
            self.look(None)

        def move_by(self, by: int):
            """To the unsure line before or after, without an answer."""
            if by > 0:
                self.next()
                return
            at = self.place()
            before = [i for i, ln in self.lines[: at if at >= 0 else None] if ln.unsure]
            if before:
                self.look(before[-1])
                return
            pages = self.item.check_pages()
            earlier = [n for n in pages[: pages.index(self.number)] if self.item.left(n)]
            if earlier:
                self.load_page(earlier[-1])
                self.look([i for i, ln in self.lines if ln.unsure][-1])

        def on_accept(self):
            line, text = self.current, " ".join(self.text.toPlainText().split())
            if line is None or not text:
                return
            self.item.correct(self.number, self.line, text)
            self.lines = self.item.check_lines(self.number)
            self.answered += line.unsure
            self.setFocus()
            self.next()

    # Export

    class DocumentExportView(QWidget):
        """An image's text, corrected, to copy or save."""

        def __init__(self, window: Window, d: Document):
            super().__init__()
            self.document = d
            self.page = PageView(d.image)
            self.page.lines = d.check_lines(0)
            self.page.line_clicked.connect(self.copy_line)
            self.text = text_edit()
            set_direction(self.text, d.text)
            self.text.setPlainText(d.text)
            self.text.textChanged.connect(self.changed)
            self.status = label("", tone="muted")
            actions = row(
                button(T("copy"), "accent", self.copy),
                button(T("save"), "", self.save),
                self.status,
            )
            side = QWidget()
            side.setFixedWidth(460)
            box = QVBoxLayout(side)
            box.setContentsMargins(20, 20, 20, 20)
            box.setSpacing(10)
            if d.left(0):
                box.addWidget(label(unchecked(d.left(0)), tone="check"))
            box.addWidget(self.text, 1)
            put(box, actions, label(d.summary, tone="muted"))
            whole = QHBoxLayout(self)
            whole.setContentsMargins(0, 0, 0, 0)
            whole.setSpacing(0)
            whole.addWidget(self.page, 1)
            whole.addWidget(side)

        def changed(self):
            self.document.text = self.text.toPlainText()
            self.document.save()

        def exported(self, key: str):
            self.status.setText(T(key))
            self.document.exported = True
            self.document.save()

        def copy(self):
            QApplication.clipboard().setText(self.document.text)
            self.exported("copied")

        def copy_line(self, line: int):
            QApplication.clipboard().setText(self.document.lines[line].text)
            self.status.setText(T("line_copied"))

        def save(self):
            path, _ = QFileDialog.getSaveFileName(self, "", f"{self.document.title}.txt", "Text (*.txt)")
            if not path:
                return
            try:
                Path(path).write_text(self.document.text, encoding="utf-8")
                self.exported("saved")
            except OSError:
                self.status.setText(T("save_failed"))

    class BookExportView(Scrolled):
        """Which files; made again whenever the user likes."""

        def __init__(self, window: Window, book: Conversion):
            super().__init__()
            self.main, self.book = window, book
            self.checks = {}
            for key in ("docx", "epub", "pdf", "md", "html"):
                self.checks[key] = QCheckBox(T(f"book_format_{key}"))
                self.checks[key].setChecked(key in ("docx", "epub", "pdf"))
                self.checks[key].toggled.connect(self.refresh)
            self.make = button("", "accent", lambda: window.conversions.write(book, self.chosen()))
            self.status = label("", tone="muted")
            self.unchecked = label("", tone="check")
            self.note = label("", tone="muted")
            self.failed = label(T("export_failed"), tone="check")
            self.made = column()
            put(
                self.box,
                title(T("export_what")),
                self.unchecked,
                card(*self.checks.values(), label(T("book_makes"), tone="muted")),
                row(self.make, self.status),
                self.note,
                self.failed,
                self.made,
                stretch=True,
            )
            window.bus.changed.connect(self.refresh)
            self.refresh()

        def chosen(self) -> list[str]:
            return [k for k, box in self.checks.items() if box.isChecked()]

        def refresh(self):
            c, count, left = self.book, len(self.chosen()), left_in_all(self.book)
            self.make.setText(T("export_make_one") if count == 1 else T("export_make", count))
            self.make.setEnabled(c.state == "read" and not c.writing and count > 0)
            self.status.setText(T("book_writing") if c.writing else "")
            self.unchecked.setText(unchecked(left))
            self.unchecked.setVisible(left > 0)
            self.note.setText(T("export_again" if c.state == "read" else "export_unread"))
            self.failed.setVisible(c.write_failed)
            clear(self.made)
            if c.written and not c.writing:
                links = [row(button(p.name, "link", lambda p=p: open_file(p))) for p in c.files()]
                folder = button(T("book_open_folder"), "", lambda: open_file(c.out))
                folder.setToolTip(c.out)
                self.made.addWidget(card(label(T("export_done"), bold=True), *links, row(folder)))

    # Settings

    class SettingsView(Scrolled):
        """Settings, updates, help, credits and licences on one page."""

        def __init__(self, window: Window):
            super().__init__()
            self.main = window
            offer = window.app_offer()
            languages = {"en": "English", "fa": "فارسی"}
            themes = {k: T(f"theme_{k}") for k in ("system", "light", "dark")}
            put(
                self.box,
                card(
                    self.choice("language_title", languages, "fa" if FA else "en", window.set_language),
                    self.choice("theme", themes, setting("theme", "system"), window.set_theme),
                    spacing=12,
                ),
                *([offer] if offer else []),
                self.section("app_updates", *self.updates()),
                self.section("models_title", *self.model_updates()),
                self.section("book_models", BookModelsRows(window)),
                card(self.toggle("keep_documents", True), label(T("keep_documents_text"), tone="muted")),
                self.fold("help", self.help()),
                self.fold("about", self.about()),
                self.section("about_privacy_title", label(T("about_privacy"))),
                stretch=True,
            )

        def section(self, key: str, *items) -> QFrame:
            return card(title(T(key)), *items)

        def fold(self, key: str, body: QVBoxLayout) -> QFrame:
            content = QWidget()
            body.setContentsMargins(0, 0, 0, 0)
            content.setLayout(body)
            content.hide()
            head = button("", "link")

            def show(on: bool):
                content.setVisible(on)
                head.setText(("▾ " if on else "◂ " if FA else "▸ ") + T(key))

            head.setCheckable(True)
            head.toggled.connect(show)
            show(False)
            return card(row(head), content)

        def choice(self, key: str, options: dict, now: str, choose) -> QHBoxLayout:
            radios = []
            for value, text in options.items():
                radio = QRadioButton(text)
                radio.setChecked(value == now)
                radio.toggled.connect(lambda on, value=value: choose(value) if on else None)
                radios.append(radio)
            group(*radios)
            box = QHBoxLayout()
            box.setSpacing(14)
            box.addWidget(label(T(key)), 1)
            return put(box, *radios)

        def toggle(self, key: str, default: bool = False) -> QCheckBox:
            box = QCheckBox(T(key))
            box.setChecked(setting(key, default))
            box.toggled.connect(lambda on: settings().setValue(key, on))
            return box

        def updates(self) -> list:
            status = label("")
            status.hide()
            check = button(T("app_check"), "", lambda: self.main.check_for_app(status))
            return [
                label(T("app_version", APP_VERSION)),
                row(check),
                status,
                self.toggle("app_weekly"),
                label(T("app_privacy"), tone="muted"),
            ]

        def model_updates(self) -> list:
            m = active()
            status = label("")
            status.hide()
            buttons = [button(T("models_check"), "", lambda: self.main.check_for_models(status))]
            if m is not PINNED:
                buttons.append(button(T("models_builtin_button"), "", self.main.use_builtin_models))
            return [
                label(T("models_builtin" if m is PINNED else "models_updated", m.reader_name, m.tag)),
                *([label(T("models_back", fell_back))] if fell_back else []),
                row(*buttons),
                status,
                self.toggle("models_weekly"),
                label(T("models_privacy"), tone="muted"),
            ]

        def help(self) -> QVBoxLayout:
            keys = QKeySequence(QKeySequence.StandardKey.Paste).toString(QKeySequence.SequenceFormat.NativeText)
            manual = button(T("full_manual"), "", lambda: webbrowser.open(MANUAL + ("fa.md" if FA else "en.md")))
            body = column(
                label(T("help_1", keys)),
                *(label(T(f"help_{k}")) for k in (2, 3, 4, 5)),
                label(T("help_tips_title"), bold=True),
                *(label(T(f"help_tip_{k}")) for k in (1, 2, 3)),
                label(T("help_limits_title"), bold=True),
                label(T("help_limits")),
                row(manual),
                label(T("crash_title"), bold=True),
            )
            report = CRASH_LOG.read_text(encoding="utf-8", errors="replace") if CRASH_LOG.exists() else ""
            body.addWidget(label(T("crash_some" if report.strip() else "crash_none")))
            if report.strip():
                copy = button(T("crash_copy"))
                copy.clicked.connect(lambda: (QApplication.clipboard().setText(report), copy.setText(T("copied"))))
                body.addLayout(row(copy, button(T("crash_folder"), "", lambda: open_file(DATA))))
            return body

        def about(self) -> QVBoxLayout:
            import PySide6

            m = active()
            models = f"{m.tag} {m.revision[:10]}"
            python = sys.version.split()[0]
            versions = (APP_VERSION, KETAB_OCR_VERSION, m.reader_name, models, python, PySide6.__version__)
            return column(
                label(T("about_credit_title"), bold=True),
                label(T("about_credit")),
                label(T("about_links"), tone="muted"),
                label(T("about_app")),
                label(T("about_versions", *versions), tone="muted"),
                label(T("about_licenses_title"), bold=True),
                label(T("about_licenses"), tone="muted"),
            )

    class Window(QMainWindow):
        """What is open, and the frame around it: the title, the four steps, settings."""

        STEPS = ("open", "read", "check", "export")

        def __init__(self, open_path: str | None = None):
            super().__init__()
            self.resize(1280, 820)
            self.setMinimumSize(900, 560)
            self.setAcceptDrops(True)
            self.bus = Bus()
            self.conversions = Conversions(self.bus.changed.emit)
            self.documents = Documents()
            self.book_models = BookModels()
            self.forget_unkept()  # left by a crash
            self.item = None  # None: the first screen; else a PdfChoice, a Document or a Conversion
            self.step = "open"
            self.in_settings = False
            self.message = ""  # a text key, shown on the first screen
            self.offer: AppUpdate | None = None
            self.view: QWidget | None = None
            QShortcut(QKeySequence.StandardKey.Paste, self, self.paste_unless_typing)
            QApplication.styleHints().colorSchemeChanged.connect(self.repaint_theme)
            self.bus.changed.connect(self.show_steps)  # a book's pages come in: there may be lines to check now
            self.build()
            if open_path:
                self.open_file(open_path)
            week_ago = time.time() - 7 * 24 * 3600
            for key, look in (("app", self.check_for_app), ("models", self.check_for_models)):
                if setting(f"{key}_weekly", False) and setting(f"{key}_checked", 0.0) < week_ago:
                    QTimer.singleShot(5000, self, lambda look=look: look(None))

        def closeEvent(self, e):
            self.forget_unkept()
            super().closeEvent(e)

        def forget_unkept(self):
            """The user can turn off keeping the images read."""
            if not setting("keep_documents", True):
                for d in list(self.documents.all):
                    self.documents.delete(d)

        # building

        def build(self):
            """Builds the window again: another place, step, language or model."""
            QApplication.instance().setLayoutDirection(
                Qt.LayoutDirection.RightToLeft if FA else Qt.LayoutDirection.LeftToRight
            )
            self.setWindowTitle(T("app_name"))
            item = self.item
            if self.in_settings:
                view = SettingsView(self)
            elif item is None:
                view = HomeView(self, self.message)
            elif isinstance(item, PdfChoice):
                view = PdfChoiceView(self, item)
            elif self.step == "check":
                view = CheckView(self, item)
            elif isinstance(item, Document):
                view = (DocumentExportView if self.step == "export" else DocumentReadView)(self, item)
            else:
                view = (BookExportView if self.step == "export" else BookReadView)(self, item)
            root = QWidget()
            box = QVBoxLayout(root)
            box.setContentsMargins(0, 0, 0, 0)
            box.setSpacing(0)
            box.addWidget(self.header())
            box.addWidget(view, 1)
            self.view = view
            old = self.takeCentralWidget()
            self.setCentralWidget(root)
            if old is not None:
                old.deleteLater()
            root.setFocusPolicy(Qt.FocusPolicy.ClickFocus)
            root.setFocus()  # not on the Back button

        def header(self) -> QFrame:
            frame = QFrame()
            frame.setObjectName("header")
            box = QHBoxLayout(frame)
            box.setContentsMargins(12, 6, 12, 6)
            name = T("settings") if self.in_settings else self.item.title if self.item else T("app_name")
            text = title("")
            text.setWordWrap(False)
            text.setText(text.fontMetrics().elidedText(name, Qt.TextElideMode.ElideRight, 260))
            text.setToolTip(name)
            start = QHBoxLayout()
            if self.item is not None or self.in_settings:
                start.addWidget(button("‹ " + T("back"), "link", self.home))
            put(start, text, stretch=True)
            box.addLayout(start, 1)
            self.steps = QHBoxLayout()
            self.steps.setSpacing(4)
            end = QHBoxLayout()
            end.addStretch()
            if not self.in_settings:
                self.show_steps()
                box.addLayout(self.steps)
                end.addWidget(button(T("settings"), "link", self.settings))
            box.addLayout(end, 1)
            return frame

        def show_steps(self):
            if self.in_settings:
                return
            clear(self.steps)
            for k, step in enumerate(self.STEPS):
                here, past, open_ = step == self.step, k < self.STEPS.index(self.step), self.available(step)
                b = button(T(f"step_{step}"), "here" if here else "step", lambda step=step: self.go(step))
                b.setIcon(self.step_icon(k + 1, here, past, open_ or here))
                b.setIconSize(QSize(22, 22))
                if here or not open_:
                    b.setAttribute(Qt.WidgetAttribute.WA_TransparentForMouseEvents)
                    b.setFocusPolicy(Qt.FocusPolicy.NoFocus)
                self.steps.addWidget(b)

        def step_icon(self, number: int, here: bool, past: bool, clear_: bool) -> QIcon:
            ratio = self.devicePixelRatioF()
            icon = QPixmap(int(22 * ratio), int(22 * ratio))
            icon.setDevicePixelRatio(ratio)
            icon.fill(Qt.GlobalColor.transparent)
            p = QPainter(icon)
            p.setRenderHint(QPainter.RenderHint.Antialiasing)
            p.setOpacity(1 if clear_ else 0.5)
            p.setPen(QColor(color("accent" if here else "line")))
            p.setBrush(QColor(color("accent" if here else "soft" if past else "card")))
            p.drawEllipse(1, 1, 20, 20)
            font = self.font()
            font.setPixelSize(12)
            font.setBold(True)
            p.setFont(font)
            p.setPen(QColor(color("on" if here else "accent" if past else "muted")))
            p.drawText(QRect(0, 0, 22, 22), Qt.AlignmentFlag.AlignCenter, T("number", number))
            p.end()
            return QIcon(icon)

        def available(self, step: str) -> bool:
            if step == "open":
                return True
            if isinstance(self.item, Document):
                return step == "read" or bool(self.item.lines)
            if isinstance(self.item, Conversion):
                return step != "check" or bool(self.item.check_pages())
            return self.item is not None and step == "read"

        def go(self, step: str):
            if step == "open":
                self.home()
                return
            self.step = step
            self.build()

        def show_item(self, item, step: str, message: str = ""):
            if isinstance(self.item, Document) and item is not self.item and not self.item.busy:
                self.item.image = self.item.gray = None  # read again from its folder when it is opened
            self.item, self.step, self.in_settings, self.message = item, step, False, message
            self.build()

        def home(self, message: str = ""):
            self.show_item(None, "open", message)

        def settings(self):
            self.in_settings = True
            self.build()

        def set_language(self, language: str):
            global FA
            FA = language == "fa"
            settings().setValue("language", language)
            QTimer.singleShot(0, self, self.build)  # not while its own button is being clicked

        def set_theme(self, theme: str):
            settings().setValue("theme", theme)
            self.repaint_theme()

        def repaint_theme(self):
            paint_app()
            self.show_steps()

        # opening

        def dragEnterEvent(self, e):
            if e.mimeData().hasUrls():
                e.acceptProposedAction()

        def dropEvent(self, e):
            files = [u.toLocalFile() for u in e.mimeData().urls() if u.isLocalFile()]
            if files:
                self.open_file(files[0])

        def pick(self, pdf: bool):
            kinds = "PDF (*.pdf)" if pdf else "Images (*.png *.jpg *.jpeg *.bmp *.tif *.tiff *.webp)"
            path, _ = QFileDialog.getOpenFileName(self, "", "", kinds)
            if path:
                self.open_file(path)

        def paste_unless_typing(self):
            typing = QApplication.focusWidget()
            if isinstance(typing, (QLineEdit, QPlainTextEdit)):
                typing.paste()
            else:
                self.paste()

        def paste(self):
            clip = QApplication.clipboard()
            urls = [u.toLocalFile() for u in clip.mimeData().urls() if u.isLocalFile()]
            if urls:
                self.open_file(urls[0])
                return
            image = clip.image()
            if not image.isNull():
                buffer = QBuffer()
                buffer.open(QBuffer.OpenModeFlag.ReadWrite)
                image.save(buffer, "PNG")
                self.open_image(bytes(buffer.data()), T("screenshot"))

        def open_file(self, path: str):
            """An image or a PDF file."""
            pdf = path.lower().endswith(".pdf")
            try:
                if pdf:
                    self.show_item(PdfChoice(path, pdf_page_count(path), Path(path).stem), "read")
                else:
                    self.open_image(Path(path).read_bytes(), Path(path).stem)
            except Exception:
                self.home("error_pdf" if pdf else "error_open")

        def open_image(self, data: bytes, name: str):
            try:
                d = Document.create(data, name)
            except Exception:
                self.home("error_open")
                return
            self.documents.all.insert(0, d)
            self.open(d)

        def open(self, x):
            """Where the user left it: to read, to check, or to export."""
            if isinstance(x, Document):
                try:
                    x.load_image()
                except Exception:
                    self.home("error_open")
                    return
                unread = not x.lines
            else:
                unread = x.state != "read"
            self.show_item(x, "read" if unread else "export" if x.finished else "check" if left_in_all(x) else "export")

        def new_folder(self, name: str) -> Path:
            """For a book's files, in the user's Documents."""
            safe = "".join("_" if c in '<>:"/\\|?*' else c for c in name).strip() or "book"
            taken = {c.out for c in self.conversions.all}
            folder, n = OUTPUT / safe, 2
            while folder.exists() or str(folder) in taken:
                folder, n = OUTPUT / f"{safe} ({n})", n + 1
            return folder

        # updates of the app

        def check_for_app(self, status: QLabel | None) -> None:
            """Asked from Settings (``status`` shows the answer) or by the weekly check (says something only when
            there is a newer version)."""

            def answer(text: str):
                if status is not None and isValid(status):
                    status.setText(text)
                    status.show()

            def found(update):
                settings().setValue("app_checked", time.time())
                self.offer = update
                if update is None:
                    answer(T("app_current"))
                elif self.in_settings or self.item is None:  # both show it
                    self.build()

            answer(T("app_checking"))
            run_task(self, lambda _: check_app(), found, lambda _: answer(T("app_no_network")))

        def app_offer(self) -> QFrame | None:
            """The new version, on the first screen and in Settings, until the user takes it or says later."""
            u = self.offer
            if u is None:
                return None

            def later():
                self.offer = None
                self.build()

            news = u.news.get("fa" if FA else "en", "")
            return card(
                label(T("app_offer", u.version, max(0.1, u.size / 1e6)), bold=True),
                *([label(news)] if news else []),
                label(T("app_offer_note", Path(__file__).name), tone="muted"),
                row(
                    button(T("app_get"), "accent", lambda: webbrowser.open(u.url)),
                    button(T("app_later"), "", later),
                ),
            )

        # updates of the models

        def check_for_models(self, status: QLabel | None) -> None:
            """Asked from Settings (``status`` shows the answer) or by the weekly check (says something only when there is
            a newer model)."""

            def answer(text: str):
                if status is not None and isValid(status):
                    status.setText(text)
                    status.show()

            def look(report):
                try:
                    return check_models()
                except Exception:
                    return "no_network"

            def found(result):
                settings().setValue("models_checked", time.time())
                if isinstance(result, Offer):
                    self.offer_models(result)
                else:
                    answer(T(f"models_{result}"))

            answer(T("models_checking"))
            self.models_task = Task(look, self)
            self.models_task.done.connect(found)
            self.models_task.start()

        def offer_models(self, offer: Offer) -> None:
            m = offer.models
            mb = max(1, round(offer.size / 1e6))
            answer = QMessageBox.question(self, T("models_title"), T("models_offer", m.reader_name, m.tag, mb))
            if answer != QMessageBox.StandardButton.Yes:
                return
            dialog = QMessageBox(
                QMessageBox.Icon.Information, T("models_title"), T("models_downloading", 0, mb), parent=self
            )
            dialog.setStandardButtons(QMessageBox.StandardButton.Cancel)
            stop = threading.Event()
            dialog.rejected.connect(stop.set)

            def progress(p):
                kind, done, total = p
                if kind == "download":
                    dialog.setText(T("models_downloading", round(done / 1e6), max(1, round(total / 1e6))))
                else:
                    dialog.setText(T("models_testing"))
                    dialog.setStandardButtons(QMessageBox.StandardButton.NoButton)

            def done(_):
                dialog.done(0)
                self.conversions.models = None
                QMessageBox.information(self, T("models_title"), T("models_done", m.reader_name, m.tag))
                self.build()

            def failed(error):
                cancelled = stop.is_set()  # closing the dialog below sets it too
                dialog.done(0)
                if not cancelled:
                    QMessageBox.warning(self, T("models_title"), T("models_failed", error))

            self.install_task = Task(lambda report: install_update(offer, report, stop), self)
            self.install_task.progress.connect(progress)
            self.install_task.done.connect(done)
            self.install_task.failed.connect(failed)
            self.install_task.start()
            dialog.show()

        def use_builtin_models(self) -> None:
            use_pinned()
            self.conversions.models = None
            self.build()

    def make_app(argv: list[str]) -> QApplication:
        global FA
        app = QApplication.instance() or QApplication(argv)
        app.setApplicationName("Ketab OCR")
        app.setStyle("Fusion")  # the same on every system, and in both themes
        paint_app()
        FA = setting("language", "en") == "fa"
        return app

    def main() -> None:
        app = make_app(sys.argv)
        path = next((a for a in sys.argv[1:] if Path(a).is_file()), None)  # "Open with"
        crash_log_start()
        check_update_crashes(crash_log_start.last_run_crashed)  # type: ignore[attr-defined]
        window = Window(path)
        window.show()
        code = app.exec()
        crash_stop()
        sys.exit(code)


if __name__ == "__main__":
    main()
