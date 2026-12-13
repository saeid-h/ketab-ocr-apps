# Ketab OCR desktop (Python): user manual

[فارسی](fa.md) · Version 0.2 · Windows, macOS and Linux

Ketab OCR reads printed Persian text from images, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB, Markdown and HTML. Everything runs on your computer: your images, books and
text are never uploaded. The internet is used only to download the models, from their home on Hugging Face.

<p align="center"><img src="images/en/demo.gif" width="720" alt="Demo: a page of the test book opened, a paragraph selected and read, then the whole page"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)). This app is a window around his Python package: it runs his code as it is. See
[credits](../../credits.md).

## Contents

1. [Install and start](#1-install-and-start)
2. [The app at a glance](#2-the-app-at-a-glance)
3. [Read text from an image](#3-read-text-from-an-image)
4. [The text](#4-the-text)
5. [PDFs](#5-pdfs)
6. [Convert a book](#6-convert-a-book)
7. [Help and about, language](#7-help-and-about-language)
8. [Tips for good results](#8-tips-for-good-results)
9. [Limits](#9-limits)
10. [Privacy](#10-privacy)
11. [FAQ and troubleshooting](#11-faq-and-troubleshooting)

## 1. Install and start

The app is one file, `ketab_gui.py`. It is run by [uv](https://docs.astral.sh/uv/), a small program that brings the
right Python and the packages the app needs, without touching the rest of your computer.

1. **Install uv** once ([its install page](https://docs.astral.sh/uv/getting-started/installation/)):
   - Windows, in PowerShell: `powershell -ExecutionPolicy ByPass -c "irm https://astral.sh/uv/install.ps1 | iex"`
   - macOS and Linux, in a terminal: `curl -LsSf https://astral.sh/uv/install.sh | sh`

   Then open a new terminal window.
2. **Start the app** straight from its release:

   ```bash
   uv run https://github.com/saeid-h/ketab-ocr-apps/releases/latest/download/ketab_gui.py
   ```

   (the link always gives the newest version). Or download `ketab_gui.py` from the
   [latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest), and in the folder where you saved it run `uv run ketab_gui.py`.

The first start takes a minute or two: uv downloads Python, Qt and the reader's packages (a few hundred MB, kept for
next time). Later starts take a few seconds.

To open an image or a PDF right away, add its path: `uv run ketab_gui.py page.png`.

To update, run the newer `ketab_gui.py`. Your settings, models and conversions are kept.

## 2. The app at a glance

<img src="images/en/01-home.png" width="640" alt="The Read tab of Ketab OCR, empty">

The window has three tabs:

- **Read:** open an image or a PDF, paste a screenshot or drop a file, then read all of it or the part you select.
- **Books:** convert a whole PDF book, with its headings, poems, footnotes, tables and pictures.
- **Help and about:** short instructions, credits, privacy, versions and licences.

The button at the top corner switches between **فارسی** and **English**.

## 3. Read text from an image

There are three ways to bring in an image:

- **Open image:** a PNG, JPEG, BMP, TIFF or WebP file.
- **Paste** or **Ctrl+V** (**⌘V** on a Mac): a screenshot or an image you copied. Copy a part of the screen with
  **Win+Shift+S** on Windows or **⌃⇧⌘4** on a Mac, then paste it in the app.
- **Drop** an image or a PDF file on the window.

<img src="images/en/02-select.png" width="640" alt="A book page with a paragraph selected">

Then either:

- **Drag over the page** to select the lines you want, and click **Read selection**. A few lines to a paragraph works
  best. Click the page outside the lines to clear the selection.
- Or click **Read page** to read the whole page, line by line, in reading order: columns right to left.

The first time you read, the app downloads the reader (28 MB, once) from Hugging Face. After that, reading works
without the internet.

<img src="images/en/03-result.png" width="640" alt="The selected paragraph read: six lines and their text">

Above the text you see the number of lines, the reader's confidence and the time it took. If some lines may have
mistakes, a red note says so.

<img src="images/en/04-page.png" width="640" alt="A whole book page read, every line outlined">

After **Read page**, each line read is outlined on the page. **Red** outlines mark lines the reader was not sure of:
check them.

## 4. The text

- The text appears on the right, one line per line read. You can **correct** it there.
- **Copy** copies all of it; **Save** saves it as a `.txt` file (UTF-8).
- After **Read page**, **click a line** on the page to copy just that line.

## 5. PDFs

<img src="images/en/05-pdf.png" width="640" alt="A PDF page read">

**Open PDF** (or drop a PDF on the window) shows its first page. Choose the page in the **Page** box, then select and
read as with an image. To read many pages, convert the PDF as a book instead.

## 6. Convert a book

The **Books** tab turns a PDF book, or chosen pages of it, into any of:

| format | file | for |
|---|---|---|
| Searchable PDF | `searchable.pdf` | the scanned pages as they are, with the text behind them: search, select and copy in any PDF reader (made when the PDF has scanned pages) |
| Word document | `book.docx` | editing, in Word or LibreOffice |
| EPUB e-book | `book.epub` | e-book readers |
| Markdown | `book.md` | notes and web pages |
| HTML | `book.html` | a web browser |

Headings, couplets (two halves side by side), footnotes, tables and pictures are kept where the format allows; page
headers and page numbers are left out. These are the files Ketab OCR's own book mode writes.

### The book models (once)

<img src="images/en/06-models.png" width="640" alt="The Books tab before the book models are downloaded">

Book conversion needs extra models (195 MB; 28 MB more if you haven't read anything on the Read tab yet, for
the reader). Click **Download**: they come from the models' home on
[Hugging Face](https://huggingface.co/iw4p/ketab-ocr), at the version this app was tested with, and every file is
checked before it is used. You can go on reading images on the Read tab meanwhile.

<img src="images/en/07-download.png" width="640" alt="The book models downloading">

**Cancel** stops the download; files already downloaded are kept. **Delete models** frees the space; you can download
them again later.

### Start a conversion

<img src="images/en/08-setup.png" width="640" alt="A new conversion: title, pages and formats">

1. Click **Choose a PDF book…** and pick the PDF.
2. Check the **Book title**. It is used for the folder and inside the files.
3. **Pages:** leave it empty for the whole book, or write the pages you want, such as `1-20, 25`. Persian digits work
   too.
4. Under **Make**, tick the formats you want (searchable PDF and Word are ticked at first).
5. Click **Start**. Where the files will go is shown above the button: `Documents/Ketab OCR/<title>`.

### While it runs

<img src="images/en/09-running.png" width="640" alt="A book being converted, with the page it is on and the time left">

The book's card shows the page it is on and about how long is left. A page takes one to a few seconds, depending on
the computer.

- **Stop** stops after the current page. Every page read so far is kept.
- **Continue** goes on from where it stopped, also after you close the app or restart the computer.
- If you start another book, it waits until the one before it is done.

### The finished book

<img src="images/en/10-done.png" width="640" alt="A finished book">

**Open folder** opens `Documents/Ketab OCR/<title>` with the files. Besides the book files, the folder holds `pages/`
(each page as Ketab OCR analysed it) and `assets/` (the pictures). **Delete** removes the book from the list; its
folder in Documents stays.

## 7. Help and about, language

<img src="images/en/11-help.png" width="640" alt="Help and about">

The **Help and about** tab has short instructions and tips, a link to this manual, the credits to Ketab OCR, the
privacy note, the versions of the app, ketab-ocr, the models, Python and Qt, and the open-source licences. If the app has ever closed by itself, **If the app closes unexpectedly** there has a crash report to copy ([FAQ](#11-faq-and-troubleshooting)).

<img src="images/en/12-about.png" width="640" alt="Credits, privacy and licences">

The **فارسی / English** button at the top switches the language; the app remembers it.

### Model updates

The app reads with the models of the Ketab OCR release it was made for. When Nima Akbarzadeh publishes a better reader,
the app can move to it without a new app version:

1. In **Help and about → Model updates**, click **Check for model updates**. The app downloads a short list from this
   app's releases on GitHub (or, if that fails, from Hugging Face).
2. If there is a newer model, the app says which one and how many MB it is, and asks. Click **Yes**.
3. The new files are downloaded and checked, and the new reader is tested on a few sample lines. Only if it passes does
   the app switch to it. If anything goes wrong, the current model stays.

**Check once a week** makes the app look by itself (it is off at first). **Use the built-in model** goes back to the
models the app came with. If an updated model ever fails to load, or the app closes unexpectedly twice in a row with it,
the app goes back to the built-in model by itself and says so in this section.

## 8. Tips for good results

- **Select only the text.** Pictures, rules, page edges and the next column can confuse the reader.
- **Screenshots and scans** read very well, white text on a dark background included. Zoom in before taking a
  screenshot of small text.
- **Photos:** take them straight on, with the page flat, even light and sharp letters.
- If one line comes out wrong, select just that line and read it again.
- **For books,** a PDF made from a good scan (200–300 dpi) gives the best result. Try a few pages first (for example
  `1-10`) to see how the book comes out before converting all of it.

## 9. Limits

- Printed text only. Handwriting and calligraphy (nastaliq) are not supported.
- In books, formulas come out as pictures, and text inside pictures is not read. Tables printed over a photo or a large
  watermark can split cells wrongly.
- On the Read tab, a PDF is read one page at a time. Use the Books tab for many pages.
- PDF pages are drawn at 200 dpi, at most 2200 pixels on the longest side.
- PDFs protected with a password can't be opened.
- Needs uv, and about 1 GB of disk for Python, the packages and the models.

## 10. Privacy

- Reading and converting run on your computer. Nothing you open, read or convert is uploaded.
- The app uses the internet only to download the models from Hugging Face: the reader the first time you read, the book
  models when you click **Download**, and a newer model when you accept one. Checking for model updates (only when you
  ask, or weekly if you turn that on) downloads a short list from GitHub. (uv uses the internet to download Python and
  the packages on the first start.) Nothing about you or your files is sent.
- The app keeps its models and the list of conversions in `%LOCALAPPDATA%\KetabOCR` on Windows,
  `~/Library/Application Support/KetabOCR` on a Mac and `~/.local/share/KetabOCR` on Linux; the language setting is
  kept where Qt keeps settings; finished books go to `Documents/Ketab OCR`. Nothing else is stored.

## 11. FAQ and troubleshooting

**Does the app need the internet?** On the first start (for uv), the first time you read (the reader) and to download
the book models. After that, reading and converting work offline.

**`uv` is not found.** Open a new terminal window after installing uv, so it sees the new program. Check with
`uv --version`.

**The window doesn't open on Linux.** Qt needs a few system libraries; on Debian or Ubuntu:
`sudo apt install libegl1 libxkbcommon-x11-0 libxcb-cursor0`.

**"This image could not be opened."** The file may not be an image Ketab OCR knows. Open it in another program and
save it as PNG or JPEG.

**"This PDF could not be opened."** The file may be damaged or protected with a password. Check that it opens in a PDF
reader; a protected PDF has to be saved without its password first.

**"No text was found."** Select a smaller part around the text, or use a sharper image.

**The text has mistakes.** Select a smaller area that holds only text, or use a sharper, straighter image (see
[tips](#8-tips-for-good-results)). If a clear printed line still reads wrong, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose) with the image. Bad readings help the model's
author improve it.

**Paste does nothing.** The clipboard holds no image. Copy the screenshot again, or copy the image itself rather than
its link.

**The reader or the model download fails.** Check the internet connection and try again: downloads go on where they
stopped.

**A conversion failed.** Click **Continue**: it goes on from the last page. If it fails again on the same book, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose); the terminal where the app runs shows what
went wrong.

**How do I uninstall?** Delete `ketab_gui.py` and the app's folder (see [Privacy](#10-privacy)) to remove the models
and the list of conversions. `uv cache clean` removes the packages uv downloaded. Your finished books in
`Documents/Ketab OCR` are yours to keep or delete.

**The app closed by itself.** Start it again and open the **Help and about** tab: under **If the app closes unexpectedly**, tap or click **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. The report is also a file, `crash.log` in the app's data folder (on Windows `%LOCALAPPDATA%\KetabOCR`, on macOS `~/Library/Application Support/KetabOCR`, on Linux `~/.local/share/KetabOCR`).

## Credits and licence

The Ketab OCR models and code are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under Apache-2.0:
[project](https://github.com/iw4p/ketab-ocr) · [models](https://huggingface.co/iw4p/ketab-ocr) ·
[package](https://pypi.org/project/ketab-ocr/) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). Third-party
licences are listed on the About screen and in [NOTICE](../../../NOTICE).
