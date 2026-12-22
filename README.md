# Ketab OCR apps – Persian OCR on every device

[![Release](https://img.shields.io/github/v/release/saeid-h/ketab-ocr-apps?filter=release-*&label=release)](https://github.com/saeid-h/ketab-ocr-apps/releases/latest)
[![Android CI](https://github.com/saeid-h/ketab-ocr-apps/actions/workflows/android.yml/badge.svg)](https://github.com/saeid-h/ketab-ocr-apps/actions/workflows/android.yml)
[![macOS CI](https://github.com/saeid-h/ketab-ocr-apps/actions/workflows/macos.yml/badge.svg)](https://github.com/saeid-h/ketab-ocr-apps/actions/workflows/macos.yml)
[![iOS CI](https://github.com/saeid-h/ketab-ocr-apps/actions/workflows/ios.yml/badge.svg)](https://github.com/saeid-h/ketab-ocr-apps/actions/workflows/ios.yml)
[![Samples CI](https://github.com/saeid-h/ketab-ocr-apps/actions/workflows/samples.yml/badge.svg)](https://github.com/saeid-h/ketab-ocr-apps/actions/workflows/samples.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
[![Ketab OCR](https://img.shields.io/badge/built%20on-Ketab%20OCR-brightgreen)](https://github.com/iw4p/ketab-ocr)
[![Hugging Face](https://img.shields.io/badge/%F0%9F%A4%97-models-yellow)](https://huggingface.co/iw4p/ketab-ocr)

> **Built on [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)).**
> The models, the accuracy and the hard work of reading Persian as it is printed are his: these apps only bring
> them to phones and desktops. Read his article
> [*I Solved Persian OCR (Here’s the Proof)*](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7),
> the [models and benchmarks](https://huggingface.co/iw4p/ketab-ocr), and star [the original project](https://github.com/iw4p/ketab-ocr). Thank you, Nima. 🙏

**Read printed Persian text from photos, screenshots and scans, and turn whole PDF books into searchable PDF, Word and EPUB, on your own device.** One collection of
apps, one model, one set of tests: an Android app, a Windows app, a desktop Python app for any OS, a Mac app and an
iPhone app.

<p align="center"><img src="docs/manuals/windows/images/en/demo.gif" width="720" alt="Ketab OCR on Windows: a page is read, two lines the reader was not sure of are corrected next to their print, and the text is ready to copy"></p>

- **On the device:** the 5.6 M-parameter Ketab OCR reader runs on the phone or laptop CPU. Images, books and text
  never leave it; the apps use the internet only to download the book models and updates, when you ask (the
  Python app also downloads the reader the first time you read).
- **Open, read, check, export:** the same four steps for a photo and a whole book. The app shows you each line it was not
  sure of next to its print, so you can correct it before you copy the text or make the files.
- **As printed:** half-spaces, vowel marks, digits and English words inside Persian come out as the page prints them.
- **Tells you about new versions, if you want:** Settings → *Check for a new version* (weekly, if you turn that on). On Android
  the app also downloads and checks the update; Android asks you before it is installed.
- **New models without a new app:** Settings → *Check for model updates* moves to a newer Ketab OCR model, after
  checking its files and testing it on sample lines; *Use the built-in model* goes back.
- **The same everywhere:** every app is tested step by step against the Python reference on the same
  [samples](samples/MANIFEST.md), so a photo reads the same on every platform.

## Apps

| platform | status | download | manual |
|---|---|---|---|
| **Android** 9+ | ✅ 0.3: photos, screenshots and PDF pages; whole PDF books, checked and corrected, to searchable PDF, Word, EPUB, Markdown and text | [APK](https://github.com/saeid-h/ketab-ocr-apps/releases/latest) | [English](docs/manuals/android/en.md) · [فارسی](docs/manuals/android/fa.md) |
| **Windows** 10/11 | ✅ 0.3: images, screenshots and PDF pages; whole PDF books, checked and corrected, to searchable PDF, Word, EPUB, Markdown and text | [`.exe`](https://github.com/saeid-h/ketab-ocr-apps/releases/latest), nothing to install | [English](docs/manuals/windows/en.md) · [فارسی](docs/manuals/windows/fa.md) |
| **Python** (Windows, macOS, Linux) | ✅ 0.3: images, screenshots and PDF pages; whole PDF books, checked and corrected, to searchable PDF, Word, EPUB, Markdown and HTML | [`ketab_gui.py`](https://github.com/saeid-h/ketab-ocr-apps/releases/latest), run with `uv run` | [English](docs/manuals/python/en.md) · [فارسی](docs/manuals/python/fa.md) |
| **macOS** 14+ (Apple silicon) | ✅ 0.3: images, screenshots and PDF pages; whole PDF books, checked and corrected, to searchable PDF, Word, EPUB, Markdown and text | [`.dmg`](https://github.com/saeid-h/ketab-ocr-apps/releases/latest) | [English](docs/manuals/macos/en.md) · [فارسی](docs/manuals/macos/fa.md) |
| **iPhone / iPad** iOS 17+ | ✅ 0.3: photos, screenshots and PDF pages; whole PDF books, checked and corrected, to searchable PDF, Word, EPUB, Markdown and text | [`.ipa`](https://github.com/saeid-h/ketab-ocr-apps/releases/latest), sideloaded | [English](docs/manuals/ios/en.md) · [فارسی](docs/manuals/ios/fa.md) |

Every app reads images and converts whole books; the [roadmap](ROADMAP.md) shows what comes next.

### Android

Download `ketab-ocr-android-<version>-arm64-v8a.apk` from the [latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest)
and open it on the phone (allow *install unknown apps* for your browser or file manager once).
Then: **Take photo**, **Choose image** or **Open PDF** → **Read page** (or drag over a part) → check the yellow lines → copy,
share or save. You can also share an image or PDF to *Ketab OCR* from the gallery or any chat app. For a whole book, open its
PDF and download the book models once (195 MB).

<p align="center">
  <img src="docs/manuals/android/images/en/03-check.png" width="260" alt="Ketab OCR on Android: a line the reader was not sure of, next to its print">
  &nbsp;
  <img src="docs/manuals/android/images/fa/08-book-export.png" width="260" alt="Ketab OCR روی اندروید: فایل‌های یک کتاب در رابطِ فارسی">
</p>

### Windows

Download `KetabOCR-<version>-windows-x64.exe` from the [latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest)
and run it: it is one file, nothing to install (Windows 10 or 11, 64-bit). The app isn't code-signed, so the first time
Windows may show *Windows protected your PC*: click **More info → Run anyway**. Then open an image or PDF, paste a
screenshot (Ctrl+V) or drop a file, click **Read page** (or drag over a part), check the yellow lines, and copy or save. Whole
PDF books need a one-time download of the book models (195 MB).

<p align="center">
  <img src="docs/manuals/windows/images/en/07-book-check.png" width="640" alt="Ketab OCR on Windows: checking a book, one line next to its print">
</p>

### Python (Windows, macOS, Linux)

Install [uv](https://docs.astral.sh/uv/getting-started/installation/) once, then start the app straight from its
release (it brings its own Python and packages; the first start takes a minute or two):

```bash
uv run https://github.com/saeid-h/ketab-ocr-apps/releases/latest/download/ketab_gui.py
```

It runs the `ketab-ocr` package itself, so it reads exactly as the reference does. The reader (28 MB) is downloaded
on first use and the book models (195 MB) when you ask.

<p align="center">
  <img src="docs/manuals/python/images/en/08-book-export.png" width="640" alt="Ketab OCR in Python: the files made of a book">
</p>

### macOS

Download `KetabOCR-<version>-macos-arm64.dmg` from the [latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest),
open it and drag **Ketab OCR** to Applications (a Mac with Apple silicon, macOS 14 or newer). The app isn't notarized
by Apple: the first time, allow it in **System Settings → Privacy & Security → Open Anyway**
([how](docs/manuals/macos/en.md#1-install-and-start)). Then open an image or PDF, paste a screenshot (⌘V) or drop a
file, click **Read page** (or drag over a part), check the yellow lines, and copy or save. Whole PDF books need a one-time
download of the book models (195 MB).

<p align="center">
  <img src="docs/manuals/macos/images/en/03-check.png" width="640" alt="Ketab OCR on macOS: a line the reader was not sure of, next to its print">
</p>

### iPhone and iPad

The app isn't on the App Store: download `KetabOCR-<version>-ios.ipa` from the
[latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest) and install it from a Windows PC or a Mac
with [Sideloadly](https://sideloadly.io) or [AltStore](https://altstore.io), signed with your own Apple ID (iOS 17 or
newer; with a free Apple ID it has to be refreshed every 7 days). The [manual](docs/manuals/ios/en.md#1-install) has
the steps. Then take a photo of a page, choose a picture or a PDF, or paste a screenshot, tap **Read page** (or drag over a
part), check the yellow lines, and copy, share or save. Whole PDF books need a one-time download of the book models (195 MB).

<p align="center">
  <img src="docs/manuals/ios/images/en/03-check.png" width="300" alt="Ketab OCR on iPhone: a line the reader was not sure of, next to its print">
</p>

## How it works

```
image ──► gray, contrast evened out ──► line finder (PP-OCRv5 DBNet) ──► one crop per line ──► Ketab OCR reader ──► text
              (OpenCV, as in ketab-ocr)       book/lines.onnx                (ketab-ocr's rules)      models/v10.onnx (CTC)   (bidi order)
```

| part | what | where |
|---|---|---|
| models | Ketab OCR reader `v10` and the line finder, bundled in each app; the book models (layout, couplets, English lines, tables) as a download; all pinned to one Hugging Face revision | [models/models.lock.json](models/models.lock.json) |
| reference | the [`ketab-ocr`](https://pypi.org/project/ketab-ocr/) Python package and its source as a submodule | [upstream/ketab-ocr](upstream/) |
| ports | the pre- and post-processing of `ketab-ocr`, rewritten for each platform, step for step | [docs/pipeline-spec.md](docs/pipeline-spec.md) |
| tests | shared samples and the reference's output at every step; each app must match | [docs/testing.md](docs/testing.md) |

## Accuracy

The reader is Ketab OCR's; its accuracy is measured and published by its author on the
[model page](https://huggingface.co/iw4p/ketab-ocr#benchmarks) (for example 0.68% character error on scanned books,
on a laptop CPU). What these apps add is checked here: on our [16 samples](samples/MANIFEST.md) the Android and macOS ports read
exactly what the Python reference reads, at every step (contrast, line boxes, crops and text), and the reference
reads all 13 samples with a known text without a single wrong character.

## Repository

```
apps/android   apps/windows   apps/python   apps/macos   apps/ios     one folder per app, built in this order
upstream/ketab-ocr                                                    the original project (git submodule)
models/        the pinned model files (downloaded into models/.cache)
samples/       shared test images, ground truth and the reference's golden outputs
scripts/       fetch_models.py · make_golden.py · bump_upstream.py · render_synthetic.swift
docs/          architecture, porting spec, testing, releasing, decisions and the user manuals
```

```bash
git clone --recurse-submodules https://github.com/saeid-h/ketab-ocr-apps && cd ketab-ocr-apps
uv run scripts/fetch_models.py           # the pinned models, sha256-checked
uv run scripts/make_golden.py            # the Python reference on samples/ (optional: the results are committed)
(cd apps/android && ./gradlew assembleDebug)                # Android
uv run apps/macos/tools/fetch_native.py && swift run --package-path apps/macos KetabOCR   # macOS
apps/ios/tools/prepare.sh && open apps/ios/KetabOCR.xcodeproj    # iOS (Xcode, xcodegen)
```

Start with [docs/README.md](docs/README.md); to help, read [CONTRIBUTING.md](CONTRIBUTING.md).

## License

The apps and the code written for them: [MIT](LICENSE). Ketab OCR's models and the files ported from its code stay
under [Apache-2.0](LICENSES/Apache-2.0.txt), as listed in [NOTICE](NOTICE); see [docs/credits.md](docs/credits.md).
