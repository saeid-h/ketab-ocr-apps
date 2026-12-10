# Changelog

Each app has its own versions and tags (`android-v0.1.0`, `windows-v…`, `python-v…`, `macos-v…`, `ios-v…`).
The format follows [Keep a Changelog](https://keepachangelog.com/).

## Android

### [0.1.0] – unreleased

- First release: read printed Persian text from a photo, a screenshot or an image shared from another app.
- Drag over the image to choose the lines to read; copy or share the text.
- Open a PDF and read it one page at a time: move between pages, then select and read as with a photo.
- Share an image or PDF to the app, or open it with the app ("Open with") from a file manager or PDF reader.
- A whole page reads about four times faster (the paper-shading estimate was computed twice, with a slow filter).
- New interface: Read, Books and Settings tabs; Recent documents (kept on the phone, can be turned off); a page view
  with pinch-zoom, adjustable selection, lines outlined after reading (red: check) and tap-a-line to copy; a PDF page
  strip; editable text with copy, share and save as .txt; Vazirmatn typeface in Persian; light/dark theme; new icon;
  a short introduction on first start.
- The line finder separates lines whose ink touches; light text on dark backgrounds and uneven light are handled.
- Farsi and English interface (Farsi by default), Help and About screens with credits to Ketab OCR.
- Ketab OCR reader `v9` and the PP-OCRv5 line finder (ketab-ocr 1.6.1), bundled: works offline.

## Repository

### 2026-12-09

- Repository set up: ketab-ocr v1.6.1 as a submodule, pinned models, shared samples with golden outputs, docs and CI.
