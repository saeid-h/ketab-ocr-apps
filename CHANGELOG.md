# Changelog

Each app has its own versions. Since 0.2 they are released together: one tag `release-YYYY.MM.DD` carries every app
(the 0.1 releases had a tag per app: `android-v0.1.0`, `windows-v…`, `python-v…`, `macos-v…`, `ios-v…`).
The format follows [Keep a Changelog](https://keepachangelog.com/).

## Android

### [0.3.0] – 2026-12-21

- **New design.** The same four steps for a photo and a whole book, shown at the top: **Open, Read, Check, Export**. They
  replace the Read, Books and Settings tabs.
- **Check:** the app goes through the lines the reader was not sure of, each next to its print: keep it, or correct it.
  Any other line can be corrected too: tap it on the page.
- **Books can be checked,** also while the rest is still being read. Corrections go into every file made, and the files
  (Word, EPUB, searchable PDF, Markdown and plain text) are made after reading: come back later for another format, without
  reading the book again.
- The first screen lists unfinished and finished work, so you can stop and go on later.
- **App updates:** Settings → **Check for a new version** (or weekly, if you turn it on) shows what is new. The app downloads
  the new version, checks its sha256 and its signing key, and Android asks you before it is installed.
- Light, dark or the system's theme, in new colours. Yellow only ever means "check this".
- A wide layout for tablets and phones held sideways: the page beside the text.
- Ketab OCR 1.8.1: the reading order of pages in columns is fixed. The models are the same.

### [0.2.0] – 2026-12-13

- Ketab OCR 1.8.0 and the new reader `v10` from 1.7.0 (bundled; same size and speed as `v9`): fewer errors on text from screens,
  phones and small print.
- Verse pages in books read in the right order: couplets come out right half then left half, couplet halves
  that ran into each other are cut apart, half-lines split into pieces are joined, and stray specks between the
  halves are no longer read as letters. On the test book's verse pages the errors drop from 4.8% and 3.9% to
  0.1% and 0%.
- Books: small screenshot crops are read as plain text (a lone number is no longer taken for a page number).
- Crash report: if the app closes by itself, Help → **If the app closes unexpectedly** has a report to copy into an
  issue. On Android 11+ it includes the system's reason (crash in native code, low memory, not responding).
- Model updates: Help → **Check for model updates** moves to a newer Ketab OCR model without a new app version. Only
  when you ask (or weekly, if you turn it on); the new files are checked and the new reader is tested on sample lines
  before the switch; **Use the built-in model** goes back.

### [0.1.0] – 2026-12-10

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

### [0.3.0] – 2026-12-21

- **New design.** The same four steps for a photo and a whole book, shown at the top: **Open, Read, Check, Export**. They
  replace the Read, Books and Help tabs.
- **Check:** the app goes through the lines the reader was not sure of, each next to its print: keep it, or correct it.
  Any other line can be corrected too: click it on the page. Enter keeps a line, Tab edits it.
- **Books can be checked,** also while the rest is still being read. Corrections go into every file made, and the files
  (Word, EPUB, searchable PDF, Markdown and plain text) are made after reading: come back later for another format, without
  reading the book again.
- The first screen lists unfinished and finished work, so you can stop and go on later.
- **App updates:** Settings → **Check for a new version** (or weekly, if you turn it on) shows what is new and downloads the new
  version with your browser.
- Light, dark or the system's theme, in new colours. Yellow only ever means "check this".
- **Keep recent documents** (Settings): images you read stay on the device until you delete them; when off, they are deleted when
  the app closes.
- Ketab OCR 1.8.1: the reading order of pages in columns is fixed. The models are the same.

### [0.2.0] – 2026-12-13

- Ketab OCR 1.8.0 and the new reader `v10` from 1.7.0 (bundled; same size and speed as `v9`): fewer errors on text from screens,
  phones and small print.
- Verse pages in books read in the right order: couplets come out right half then left half, couplet halves
  that ran into each other are cut apart, half-lines split into pieces are joined, and stray specks between the
  halves are no longer read as letters. On the test book's verse pages the errors drop from 4.8% and 3.9% to
  0.1% and 0%.
- Books: small screenshot crops are read as plain text (a lone number is no longer taken for a page number).
- Crash report: if the app closes by itself, **Help and about → If the app closes unexpectedly** has a report to copy
  into an issue, with what the app was doing then (also as `%LOCALAPPDATA%\KetabOCR\crash.log`).
- Model updates: **Help and about → Check for model updates** moves to a newer Ketab OCR model without a new app
  version. Only when you ask (or weekly, if you turn it on); the new files are checked and the new reader is tested on
  sample lines before the switch; **Use the built-in model** goes back.
- The **Books** and **Help and about** tabs scroll again: on a small window their lower part could not be
  reached.
- Fixed a crash in native code while finding lines: the line finder's run options could be freed by .NET's garbage
  collector while ONNX Runtime still read them, most likely while a book was being converted. This was the crash in
  issue #7.

### [0.1.1] – 2026-12-10

- ONNX Runtime's usage telemetry is turned off: its Windows builds collect it unless the app opts out, and the
  app sends nothing.

### [0.1.0] – 2026-12-10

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

## Python

### [0.3.0] – 2026-12-21

- **New design.** The same four steps for a photo and a whole book, shown at the top: **Open, Read, Check, Export**. They
  replace the Read, Books and Help tabs.
- **Check:** the app goes through the lines the reader was not sure of, each next to its print: keep it, or correct it.
  Any other line can be corrected too: click it on the page. Enter keeps a line, Tab edits it.
- **Books can be checked,** also while the rest is still being read. Corrections go into every file made, and the files
  (Word, EPUB, searchable PDF, Markdown and HTML) are made after reading: come back later for another format, without
  reading the book again.
- The first screen lists unfinished and finished work, so you can stop and go on later.
- **App updates:** Settings → **Check for a new version** (or weekly, if you turn it on) shows what is new and downloads the new
  version with your browser.
- Light, dark or the system's theme, in new colours. Yellow only ever means "check this".
- **Keep recent documents** (Settings): images you read stay on the device until you delete them; when off, they are deleted when
  the app closes.
- The package's page files are kept as they are; the reader's confidence and your corrections are in a `.check` file beside
  each.
- Ketab OCR 1.8.1: the reading order of pages in columns is fixed. The models are the same.

### [0.2.0] – 2026-12-13

- Ketab OCR 1.8.0 and the new reader `v10` from 1.7.0 (bundled; same size and speed as `v9`): fewer errors on text from screens,
  phones and small print.
- Verse pages in books read in the right order: couplets come out right half then left half, couplet halves
  that ran into each other are cut apart, half-lines split into pieces are joined, and stray specks between the
  halves are no longer read as letters. On the test book's verse pages the errors drop from 4.8% and 3.9% to
  0.1% and 0%.
- Books: small screenshot crops are read as plain text (a lone number is no longer taken for a page number).
- Crash report: if the app closes by itself, **Help and about → If the app closes unexpectedly** has a report to copy
  into an issue, with what the app was doing then and, for crashes in native code, the stack (`crash.log` in the
  app's data folder).
- Model updates: **Help and about → Check for model updates** moves to a newer Ketab OCR model without a new app
  version. Only when you ask (or weekly, if you turn it on); the new files are checked and the new reader is tested on
  sample lines before the switch; **Use the built-in model** goes back.

### [0.1.0] – 2026-12-10

- First release: one file, `ketab_gui.py`, run with `uv run` on Windows, macOS and Linux. It runs the ketab-ocr
  1.6.1 package itself (no port), so it reads exactly as the reference does.
- Read tab: open an image or a PDF page, paste a screenshot (Ctrl+V) or drop a file; drag to select and read the
  selection, or read the whole page line by line in reading order; lines outlined (red: check), click a line to copy
  it; editable text with copy and save as .txt.
- Books tab: convert a PDF book, or chosen pages of it, to any of a searchable PDF, Word, EPUB, Markdown and HTML
  (ketab-ocr's book mode), one book at a time; stop and continue, also after closing the app.
- The reader (28 MB) is downloaded on first use and the book models (195 MB) on request, from Hugging Face at the pinned
  revision, each file checked against its sha256.
- English and Farsi interface (right to left), Help and About with credits to Ketab OCR.

## macOS

### [0.3.0] – 2026-12-21

- **New design.** The same four steps for a photo and a whole book, shown at the top: **Open, Read, Check, Export**. They
  replace the Read, Books and Help tabs.
- **Check:** the app goes through the lines the reader was not sure of, each next to its print: keep it, or correct it.
  Any other line can be corrected too: click it on the page. Enter keeps a line, Tab edits it.
- **Books can be checked,** also while the rest is still being read. Corrections go into every file made, and the files
  (Word, EPUB, searchable PDF, Markdown and plain text) are made after reading: come back later for another format, without
  reading the book again.
- The first screen lists unfinished and finished work, so you can stop and go on later.
- **App updates:** Settings → **Check for a new version** (or weekly, if you turn it on) shows what is new and downloads the new
  version with your browser.
- Light, dark or the system's theme, in new colours. Yellow only ever means "check this".
- **Keep recent documents** (Settings): images you read stay on the device until you delete them; when off, they are deleted when
  the app closes.
- Farsi text in text fields stands on the right.
- Ketab OCR 1.8.1: the reading order of pages in columns is fixed. The models are the same.

### [0.2.0] – 2026-12-13

- Ketab OCR 1.8.0 and the new reader `v10` from 1.7.0 (bundled; same size and speed as `v9`): fewer errors on text from screens,
  phones and small print.
- Verse pages in books read in the right order: couplets come out right half then left half, couplet halves
  that ran into each other are cut apart, half-lines split into pieces are joined, and stray specks between the
  halves are no longer read as letters. On the test book's verse pages the errors drop from 4.8% and 3.9% to
  0.1% and 0%.
- Books: small screenshot crops are read as plain text (a lone number is no longer taken for a page number).
- Crash report: if the app closes by itself, **Help and about → If the app closes unexpectedly** has a report to copy
  into an issue, with the stack of the crash and what the app was doing then.
- ONNX Runtime's telemetry is turned off (the app sends nothing), and the book models are unpacked by the app itself.
- Model updates: **Help and about → Check for model updates** moves to a newer Ketab OCR model without a new app
  version. Only when you ask (or weekly, if you turn it on); the new files are checked and the new reader is tested on
  sample lines before the switch; **Use the built-in model** goes back.

### [0.1.0] – 2026-12-10

- First release, for Macs with Apple silicon (macOS 14+): a SwiftUI app, `.dmg` download.
- Read tab: open an image or a PDF page, paste a screenshot (⌘V) or drop a file; drag to select and read the
  selection, or read the whole page line by line in reading order (columns right to left); lines outlined (red:
  check), click a line to copy it; editable text with copy and save as .txt. Photos taken sideways are turned upright.
- Books tab: convert a PDF book, or chosen pages of it, to any of a searchable PDF, Word, EPUB, Markdown and plain
  text, with headings, poems, footnotes, tables and pictures; one book at a time; stop and continue, also after
  quitting the app. The book models (195 MB) are downloaded once on request, from GitHub or Hugging Face, or installed
  from a file; every file is checked against its sha256.
- The pipeline is ported to Swift (`KetabCore`, reusable for iOS) on ONNX Runtime and PDFium, with OpenCV's routines
  rewritten in Swift and tested against cv2. It matches the Python reference on every sample (exact text) and on the
  test book (every line, role and reading-order step; the Markdown byte for byte).
- English and Farsi interface (right to left), Help and About with credits to Ketab OCR.
- Ketab OCR reader `v9` and the PP-OCRv5 line finder (ketab-ocr 1.6.1), bundled: reading works offline.

## iOS

### [0.3.0] – 2026-12-21

- **New design.** The same four steps for a photo and a whole book, shown at the top: **Open, Read, Check, Export**. They
  replace the Read, Books and Help tabs.
- **Check:** the app goes through the lines the reader was not sure of, each next to its print: keep it, or correct it.
  Any other line can be corrected too: tap it on the page.
- **Books can be checked,** also while the rest is still being read. Corrections go into every file made, and the files
  (Word, EPUB, searchable PDF, Markdown and plain text) are made after reading: come back later for another format, without
  reading the book again.
- The first screen lists unfinished and finished work, so you can stop and go on later.
- **App updates:** Settings → **Check for a new version** (or weekly, if you turn it on) shows what is new and opens the release
  page; the new `.ipa` is installed as before, with Sideloadly or AltStore.
- Light, dark or the system's theme, in new colours. Yellow only ever means "check this".
- **Keep recent documents** (Settings): images you read stay on the device until you delete them; when off, they are deleted when
  the app closes.
- A wide layout for iPad: the page beside the text.
- Ketab OCR 1.8.1: the reading order of pages in columns is fixed. The models are the same.

### [0.2.0] – 2026-12-13

- Ketab OCR 1.8.0 and the new reader `v10` from 1.7.0 (bundled; same size and speed as `v9`): fewer errors on text from screens,
  phones and small print.
- Verse pages in books read in the right order: couplets come out right half then left half, couplet halves
  that ran into each other are cut apart, half-lines split into pieces are joined, and stray specks between the
  halves are no longer read as letters. On the test book's verse pages the errors drop from 4.8% and 3.9% to
  0.1% and 0%.
- Books: small screenshot crops are read as plain text (a lone number is no longer taken for a page number).
- Crash report: if the app closes by itself, **Help and about → If the app closes unexpectedly** has a report to copy
  into an issue, with the stack of the crash, or a note that the system closed the app (for example for memory).
- Model updates: **Help and about → Check for model updates** moves to a newer Ketab OCR model without a new app
  version. Only when you ask (or weekly, if you turn it on); the new files are checked and the new reader is tested on
  sample lines before the switch; **Use the built-in model** goes back.

### [0.1.0] – 2026-12-10

- First release, for iPhone and iPad (iOS 17+): a SwiftUI app, released as an unsigned `.ipa` to install with
  Sideloadly or AltStore (not on the App Store).
- Read tab: take a photo, choose a picture from Photos, open an image or a PDF from Files, paste a screenshot, or open
  a file with the app from another app; drag to select and read the selection, or read the whole page in reading
  order; lines outlined (red: check), tap a line to copy it; the text in an editable panel with copy, share and save.
- Books tab: the macOS app's book conversion (searchable PDF, Word, EPUB, Markdown, text); finished books in Files
  (On My iPhone › Ketab OCR) and shared from the app; the screen stays on during a conversion, which pauses in the
  background and continues when the app is open again.
- Built on the macOS app's `KetabCore` Swift sources, with ONNX Runtime 1.32.0 (from Microsoft's NuGet package) and
  PDFium; sessions use less memory, as on Android, with the same results. The book models' zip is now unpacked in
  Swift (also in the macOS app).
- English and Farsi interface (right to left), Help and about with credits to Ketab OCR.

## Repository

### 2026-12-21

- `apps.json` in every release: each app's version, files, sizes and sha256, and what is new, for the apps' own update check
  ([ADR 0013](docs/decisions/0013-app-updates.md)). The text is in `whats-new.json`, written for each release.
  The list is signed with our own key, kept off GitHub; the apps refuse one that is not. Releases are now drafts until
  `scripts/sign_release.py` signs and publishes them.
- Worn versions of the Golestan samples (`golestan_worn`), with lines the reader is not sure of.
- New manuals, pictures and demos in English and Farsi.
- ketab-ocr 1.8.1; golden outputs made again.

### 2026-12-13

- One release for every app (`release-YYYY.MM.DD`), with the book model pack and one checksum file
  ([ADR 0010](docs/decisions/0010-one-release-for-all-apps.md)); the apps download the pack from the release they came from.
- `models.json` and its self-test lines in every release: the list the apps read when they check for model updates
  ([ADR 0011](docs/decisions/0011-model-updates.md)).
- Models pinned to upstream's Hub tag: the lock's commit is the one the Hub tag `v1.8.0` names; Samples CI and the
  release check that it still does (`fetch_models.py --check-tag`), and `bump_upstream.py` pins the new release's tag.

### 2026-12-09

- Repository set up: ketab-ocr v1.6.1 as a submodule, pinned models, shared samples with golden outputs, docs and CI.
