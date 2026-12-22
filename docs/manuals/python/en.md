# Ketab OCR desktop (Python): user manual

[فارسی](fa.md) · Version 0.3 · Windows, macOS and Linux

Ketab OCR reads printed Persian text from images, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB, Markdown and HTML. Everything runs on your computer: your images, books and
text are never uploaded. The internet is used only to download the models and to check for updates, when you ask.

<p align="center"><img src="images/en/demo.gif" width="720" alt="Demo: a page of the test book is opened and read, a line the reader was not sure of is corrected, and the text is ready to copy"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)). This app is a window around his Python package: it runs his code as it is. See
[credits](../../credits.md).

## Contents

1. [Install and start](#1-install-and-start)
2. [The app at a glance](#2-the-app-at-a-glance)
3. [Open: start here](#3-open-start-here)
4. [Read](#4-read)
5. [Check](#5-check)
6. [Export](#6-export)
7. [Whole books](#7-whole-books)
8. [Settings and updates](#8-settings-and-updates)
9. [Tips for good results](#9-tips-for-good-results)
10. [Limits](#10-limits)
11. [Privacy](#11-privacy)
12. [FAQ and troubleshooting](#12-faq-and-troubleshooting)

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

From 0.3 on, the app can tell you about a new version ([App updates](#app-updates)). To update by hand, run the newer `ketab_gui.py`. Your settings, models and books are kept.

## 2. The app at a glance

<img src="images/en/01-home.png" width="640" alt="The first screen: the buttons to open something, and the lists of unfinished and finished work">

Everything goes through the same four steps, shown at the top of the window:

1. **Open** a photo, a screenshot or a PDF.
2. **Read** the page, a part of it, or a whole book.
3. **Check** the lines the reader was not sure of, each next to its print.
4. **Export:** copy or save the text, or make a Word document, an EPUB or a searchable PDF of a book.

Click a step to go back to it. One colour has one meaning everywhere: **yellow** marks what is still to be checked.

The gear or **Settings** at the top holds the language, the theme, updates, help and licences.

## 3. Open: start here

- **Choose image:** a PNG, JPEG, BMP, TIFF or WebP file. **Open PDF:** a PDF.
- **Paste** or **Ctrl+V** (**⌘V** on a Mac): a screenshot or an image you copied. Copy a part of the screen with
  **Win+Shift+S** on Windows or **⌃⇧⌘4** on a Mac, then paste it in the app.
- **Drop** an image or a PDF file on the window.

What you open is listed here, so you can stop and come back:

- **Unfinished:** pages not read yet, lines still to check, books being read. Click one to go on where you were.
- **Finished:** what you copied, saved or made files of. Open it again to make another format.

**Delete** on an entry removes it with its text and corrections. Book files already made stay in Documents.

## 4. Read

<img src="images/en/02-read.png" width="640" alt="A book page opened at the Read step">

- **Read page** reads the whole page line by line, in reading order: columns from right to left, footnotes last.
- Or **drag over the page** to select the lines you want, and click **Read selection**. A few lines to a paragraph works best.

The first time you read, the app downloads the reader (28 MB, once) from Hugging Face. After that, reading works
without the internet.

If the reader was sure of every line you go straight to Export. If not, you go to Check.

### A PDF

<img src="images/en/05-pdf.png" width="640" alt="A PDF just opened, with the question What should be read?">

For a PDF the app first asks **What should be read?**

- **The whole book:** every page, with its headings, poems, footnotes, tables and pictures. See [Whole books](#7-whole-books).
- **Some pages:** the same for the pages you write, such as `1-20, 25`. Persian digits work too.
- **Only this page:** one page, read like an image. This needs no extra models.

## 5. Check

<img src="images/en/03-check.png" width="640" alt="The Check step: the page, the print of one line, and its text to confirm or correct">

The reader knows how sure it is of each line. The lines it was less sure of are yellow on the page, and the app goes through
them one by one: **Does this match?** Above is the line as it is printed, below it the text that was read.

- **It's right** keeps the line and goes to the next one.
- **Fix** lets you correct the text; the button then becomes **Save the correction**.
- The arrows go to the next and the previous line, without an answer.
- **Skip checking** goes straight to Export. The lines stay yellow, and you can come back at any time.

On the keyboard, **Enter** keeps the line and goes to the next one, and **Tab** puts the cursor in the text to edit it.
A long list goes quickly this way.

**You can correct any line**, also one that isn't yellow: click it on the page. This matters, because the reader is sometimes
wrong and sure of it, above all on blurred or worn print. When every word counts, compare the whole text with the page.

## 6. Export

<img src="images/en/04-export.png" width="640" alt="The Export step: the text of the page, with the button Copy">

The text comes with your corrections, one line per printed line. You can still edit it here.

- **Copy** puts all of it on the clipboard.
- **Save** writes it to a `.txt` file (UTF-8).
- Click a line on the page to copy just that line.

Below you see how many lines were read, the reader's average confidence and the time it took. If lines were left unchecked,
a yellow note says how many. The text is as the page prints it: old spellings, half-spaces and vowel marks are kept.

A whole book has other formats: see [Make the files](#make-the-files).

## 7. Whole books

A book, or some pages of one, goes through the same steps. Choose **The whole book** or **Some pages** when you open the PDF,
check the **Book title** (it goes into the files), and click **Start reading**.

### The book models (once)

Reading a book with its headings, poems and tables needs extra models (195 MB). The app asks for them the first time, on the
same screen. Click **Download**: they come from
their home on [Hugging Face](https://huggingface.co/iw4p/ketab-ocr). Every file is checked before it is used.

### While it is read

<img src="images/en/06-book-read.png" width="640" alt="A book being read: the progress, and a tile for each page">

You see the page it is on and about how long is left. Each page has a tile: blue is read, **yellow** has lines to check.

- **Check now** starts checking the pages read so far, while the rest is being read.
- **Stop** stops after the current page. **Continue** goes on from there, also after you close the app or restart the
  computer.

You can open and read other pages meanwhile. A second book waits until the first is read.

### Check a book

<img src="images/en/07-book-check.png" width="640" alt="Checking a book: page tiles, the page, and one line to confirm">

Checking works as for one page, with the page tiles beside the page. Click a tile to go to that page. You don't have to do it in one go:
your answers are saved at once.

### Make the files

<img src="images/en/08-book-export.png" width="640" alt="The files of a book: formats to tick, and the files made">

Tick the formats you want and click **Make … files**:

| format | file | for |
|---|---|---|
| Word document | `book.docx` | editing, in Word or LibreOffice |
| EPUB e-book | `book.epub` | e-book readers, with a table of contents |
| Searchable PDF | `searchable.pdf` | the pages as they are, with the text behind them to search and copy |
| Markdown | `book.md` | notes and web pages |
| HTML | `book.html` | web pages |

Your corrections go into every file. Headings, couplets, footnotes, tables and pictures are kept where the format allows; page
headers and page numbers are left out.

**Open folder** shows the files, in `Documents/Ketab OCR/<title>`. Beside them are `pages/` (each page as Ketab OCR analysed it, and your
corrections) and `assets/` (the pictures). Deleting the book in the app removes the saved pages; the files made stay.

You can come back later, correct more lines or tick another format, and make the files again. Making a file again replaces
the earlier one, so save a file you edited yourself under another name.

## 8. Settings and updates

<img src="images/en/09-settings.png" width="640" alt="Settings, with App updates and Model updates">

- **Language:** Farsi or English.
- **Theme:** the same as the computer (**System**), light or dark.
- **Keep recent documents:** images you read stay on this device so you can come back to them. When off, they are deleted
  when the app closes.
- **Book models:** download them or delete them.
- **Help:** short instructions, a link to this manual and, if the app ever closed by itself, a crash report to copy.
- **About and licences:** the credits, the versions and the open-source licences.

<img src="images/en/11-dark.png" width="640" alt="The Check step in the dark theme">

### App updates

The app can tell you when a new version is out:

1. In **Settings → App updates**, click **Check for a new version**. Or turn on **Check once a week**, and the app looks by
   itself and shows a new version on the first screen (this is off at first).
2. If there is a new version, the app shows what is new and its size. **Download** gets it with your browser.
3. Close the app, put the new `ketab_gui.py` in the place of the old one, and run it as before. If you start the app with
   the release link, you get the newest version anyway. Your books, models and settings stay.

The app asks this project's release page on GitHub, and sends nothing about you or your files. Versions before 0.3 did not have
this, so the step to 0.3 is made [by hand](#1-install-and-start).

### Model updates

The app reads with the models of the Ketab OCR release it was made for. When Nima Akbarzadeh publishes a better reader, the app
can move to it without a new app version:

1. In **Settings → Model updates**, click **Check for model updates**. The app downloads a short list from this app's releases
   on GitHub (or, if that fails, from Hugging Face).
2. If there is a newer model, the app says which one and how many MB it is, and asks.
3. The new files are downloaded and checked, and the new reader is tested on a few sample lines. Only if it passes does the app
   switch to it. If anything goes wrong, the current model stays.

**Check once a week** makes the app look by itself (off at first). **Use the built-in model** goes back to the models the app came
with. If an updated model ever fails to load, or the app closes unexpectedly twice in a row with it, the app goes back by itself
and says so here.

## 9. Tips for good results

- **Select only the text.** Pictures, rules, page edges and the next column can confuse the reader.
- **Screenshots and scans** read very well, white text on a dark background included. Zoom in before taking a
  screenshot of small text.
- **Photos:** take them straight on, with the page flat, even light and sharp letters.
- If one line comes out wrong, select just that line and read it again.
- **For books,** a PDF made from a good scan (200–300 dpi) gives the best result. Try a few pages first (for example
  `1-10`) to see how the book comes out before converting all of it.

## 10. Limits

- Printed text only. Handwriting and calligraphy (nastaliq) are not supported.
- In books, formulas come out as pictures, and text inside pictures is not read. Tables printed over a photo or a large
  watermark can split cells wrongly.
- The reader is sometimes wrong and sure of it, so checking the yellow lines does not catch every mistake.
- PDF pages are drawn at 200 dpi, at most 2200 pixels on the longest side.
- PDFs protected with a password can't be opened.
- Needs uv, and about 1 GB of disk for Python, the packages and the models.

## 11. Privacy

- Reading, checking and making files run on your computer. Nothing you open, read or correct is uploaded.
- The app uses the internet only when you ask: to download the reader and the book models from Hugging Face, and to
  check for updates. That check gets the list of versions and models from GitHub, and a new model from Hugging Face. If you
  turn on a weekly check, it does this by itself once a week. Nothing about you or your files is sent. (uv downloads Python and the
  packages on the first start.)
- The app keeps your recent images with their text, books with your corrections, settings and models in `%LOCALAPPDATA%\KetabOCR` on Windows,
  `~/Library/Application Support/KetabOCR` on a Mac and `~/.local/share/KetabOCR` on Linux.
  The files made of books go to `Documents/Ketab OCR`. To stop keeping images, turn off **Keep recent documents**.

## 12. FAQ and troubleshooting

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
[tips](#9-tips-for-good-results)). If a clear printed line still reads wrong, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose) with the image. Bad readings help the model's
author improve it.

**Paste does nothing.** The clipboard holds no image. Copy the screenshot again, or copy the image itself rather than
its link.

**The reader or the model download fails.** Check the internet connection and try again: downloads go on where they
stopped.

**Reading a book failed.** Click **Continue**: it goes on from the last page. If it fails again on the same book, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose); the terminal where the app runs shows what
went wrong.

**How do I uninstall?** Delete `ketab_gui.py` and the app's folder (see [Privacy](#11-privacy)) to remove the models,
recent images and the books in the app. `uv cache clean` removes the packages uv downloaded. The files made of your books in
`Documents/Ketab OCR` are yours to keep or delete.

**The app closed by itself.** Start it again and open **Settings → Help**: under **If the app closes unexpectedly**, click **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. The report is also a file, `crash.log` in the app's data folder (on Windows `%LOCALAPPDATA%\KetabOCR`, on macOS `~/Library/Application Support/KetabOCR`, on Linux `~/.local/share/KetabOCR`).

## Credits and licence

The Ketab OCR models and code are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under Apache-2.0:
[project](https://github.com/iw4p/ketab-ocr) · [models](https://huggingface.co/iw4p/ketab-ocr) ·
[package](https://pypi.org/project/ketab-ocr/) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). Third-party
licences are listed in Settings → About and licences and in [NOTICE](../../../NOTICE).
