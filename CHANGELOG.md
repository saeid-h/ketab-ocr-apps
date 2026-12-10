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
- Book conversion (Books tab): turn a PDF book, or chosen pages of it, into a searchable PDF, a Word document, an
  EPUB, Markdown or plain text, with headings, poems, footnotes, tables and pictures. It runs in the background with a
  notification and can be stopped and continued; open, share or save the finished files. The book models (195 MB)
  are downloaded once on request, from GitHub or Hugging Face, or installed from a file. The results match the
  Python ketab-ocr book mode on the test book.
- "Read page" (nothing selected) reads a whole page line by line in reading order, columns right to left, as book
  mode does; it found no text on pages with columns, pictures or a dark border.
- Book conversion needs about half the memory (ONNX Runtime without its memory arena and pre-packing), so it isn't
  stopped on phones with 2 GB of memory.
- Farsi and English interface (Farsi by default), Help and About screens with credits to Ketab OCR.
- Ketab OCR reader `v9` and the PP-OCRv5 line finder (ketab-ocr 1.6.1), bundled: works offline.

## Windows

### [0.1.0] – unreleased

- First release: one `KetabOCR.exe` for Windows 10/11 (64-bit), nothing to install.
- Read printed Persian text from an image, a screenshot pasted with Ctrl+V, a dropped file or a PDF page: drag over
  the lines to read, or read the whole page in reading order (columns right to left). Lines are outlined on the page
  (red: check), a click copies one line; the text can be corrected, copied or saved as .txt.
- Book conversion (Books tab): a PDF book, or chosen pages of it, to a searchable PDF, a Word document, an EPUB,
  Markdown or plain text, with headings, poems, footnotes, tables and pictures. Conversions run one at a time, can be
  stopped and continued (also after closing the app) and are written to Documents\Ketab OCR. The book models
  (195 MB) are downloaded once on request, from GitHub or Hugging Face, or installed from a file.
- The C# port matches the Python reference: contrast, line boxes, crops and text on every sample, and the book golden
  test (84/84 lines, roles, order and the same Markdown).
- English and Farsi interface, Help and About with credits to Ketab OCR; the Vazirmatn typeface; light and dark
  follow Windows.
- Ketab OCR reader `v9` and the PP-OCRv5 line finder (ketab-ocr 1.6.1), bundled: works offline.

## Repository

### 2026-12-09

- Repository set up: ketab-ocr v1.6.1 as a submodule, pinned models, shared samples with golden outputs, docs and CI.
