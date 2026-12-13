# Ketab OCR for Windows: user manual

[فارسی](fa.md) · Version 0.2 · Windows 10 or 11, 64-bit

Ketab OCR reads printed Persian text from images, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB or text. Everything runs on your computer: your images, books and text are
never uploaded. The internet is used only to download the book models and model updates, and only when you ask.

<p align="center"><img src="images/en/demo.gif" width="720" alt="Demo: a page of the test book opened, a paragraph selected and read, then the whole page"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)). This app is a port of his pipeline to C# and gives the same results as his Python
package. See [credits](../../credits.md).

## Contents

1. [Install](#1-install)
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

## 1. Install

There is nothing to install: the app is one file.

1. Open the [latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest) (one release carries every app; its tag starts with
   `release-`).
2. Download `KetabOCR-<version>-windows-x64.exe` and put it where you like, for example on the desktop.
3. Double-click it. The app is not code-signed yet, so Windows may show *Windows protected your PC*: click
   **More info**, then **Run anyway**. Windows asks this only the first time.

The first start takes a few seconds longer: the app unpacks itself. To check the download, compare its SHA-256 with
`SHA256SUMS.txt` in the same release (in PowerShell: `Get-FileHash .\KetabOCR-<version>-windows-x64.exe`).

To update, download the newer `.exe` and delete the old one. Your book models and conversions are kept.

## 2. The app at a glance

<img src="images/en/01-home.png" width="640" alt="The Read tab of Ketab OCR, empty">

The window has three tabs:

- **Read:** open an image or a PDF, paste a screenshot or drop a file, then read all of it or the part you select.
- **Books:** convert a whole PDF book, with its headings, poems, footnotes, tables and pictures.
- **Help and about:** short instructions, credits, privacy, versions and licences.

The button at the top corner switches between **فارسی** and **English**. Light or dark follows your Windows setting.

## 3. Read text from an image

There are four ways to bring in an image:

- **Open image:** a PNG, JPEG, BMP, TIFF or WebP file.
- **Paste** or **Ctrl+V:** a screenshot or an image you copied. Take a screenshot of part of the screen with
  **Win+Shift+S**, then press Ctrl+V in the app.
- **Drop** an image or a PDF file on the window.
- **Open with:** right-click an image in File Explorer → *Open with* → choose `KetabOCR.exe`.

<img src="images/en/02-select.png" width="640" alt="A book page with a paragraph selected">

Then either:

- **Drag over the page** to select the lines you want, and click **Read selection**. A few lines to a paragraph works
  best. Click the page outside the lines to clear the selection.
- Or click **Read page** to read the whole page, line by line, in reading order: columns right to left, footnotes last.

<img src="images/en/03-result.png" width="640" alt="The selected paragraph read: six lines and their text">

Each line read is outlined on the page. **Red** outlines mark lines the reader was not sure of: check them. Above the
text you see the number of lines, the reader's confidence and the time it took.

<img src="images/en/04-page.png" width="640" alt="A whole book page read, every line outlined">

## 4. The text

- The text appears on the right, one line per line read. You can **correct** it there.
- **Copy** copies all of it; **Save** saves it as a `.txt` file (UTF-8).
- **Click a line** on the page to copy just that line.

## 5. PDFs

<img src="images/en/05-pdf.png" width="640" alt="A PDF page read">

**Open PDF** (or drop a PDF on the window) shows its first page. Choose the page in the **Page** box, then select and
read as with an image. To read many pages, convert the PDF as a book instead.

## 6. Convert a book

The **Books** tab turns a PDF book, or chosen pages of it, into:

| format | file | for |
|---|---|---|
| Searchable PDF | `searchable.pdf` | the pages as they are, with the text behind them: search, select and copy in any PDF reader |
| Word document | `book.docx` | editing, in Word or LibreOffice |
| EPUB e-book | `book.epub` | e-book readers |
| Markdown | `book.md` | notes and web pages |
| Plain text | `book.txt` | anything else |

Headings, couplets (two halves side by side), footnotes, tables and pictures are kept where the format allows; page
headers and page numbers are left out.

### The book models (once)

<img src="images/en/06-models.png" width="640" alt="The Books tab before the book models are downloaded">

Book conversion needs extra models (195 MB). Click **Download**: they come from this app's
[releases page](https://github.com/saeid-h/ketab-ocr-apps/releases) on GitHub or, if that fails, from the models' home
on [Hugging Face](https://huggingface.co/iw4p/ketab-ocr). Every file is checked before it is used. You can go on
reading images on the Read tab meanwhile.

<img src="images/en/07-download.png" width="640" alt="The book models downloading">

No internet on this computer? Download `ketab-book-models-….zip` from the releases page on another one, copy it over
and click **From a file…**. **Delete models** frees the space; you can download them again later.

### Start a conversion

<img src="images/en/08-setup.png" width="640" alt="A new conversion: title, pages and formats">

1. Click **Choose a PDF book…** and pick the PDF.
2. Check the **Book title**. It is used for the folder and inside the files.
3. **Pages:** leave it empty for the whole book, or write the pages you want, such as `1-20, 25`. Persian digits work
   too.
4. Under **Make**, tick the formats you want.
5. Click **Start**. Where the files will go is shown above the button: `Documents\Ketab OCR\<title>`.

### While it runs

<img src="images/en/09-running.png" width="640" alt="A book being converted, with the page it is on and the time left">

The book's card shows the page it is on and about how long is left. A page takes one to a few seconds, depending on
the computer.

- **Stop** stops after the current page. Every page read so far is kept.
- **Continue** goes on from where it stopped, also after you close the app or restart the computer.
- If you start another book, it waits until the one before it is done.

### The finished book

<img src="images/en/10-done.png" width="640" alt="A finished book">

**Open folder** opens `Documents\Ketab OCR\<title>` with the files. **Delete** removes the conversion from the list
and its working files; the finished files in Documents stay.

## 7. Help and about, language

<img src="images/en/11-help.png" width="640" alt="Help and about">

The **Help and about** tab has short instructions and tips, a link to this manual, the credits to Ketab OCR, the
privacy note, the versions of the app, the reader and the models, and the open-source licences. If the app has ever closed by itself, **If the app closes unexpectedly** there has a crash report to copy ([FAQ](#11-faq-and-troubleshooting)).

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
the app goes back to the built-in model by itself and says so in this section. If the update changed a book model and
you download the book models later, the changed one comes from Hugging Face with them.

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
- In books, formulas come out as pictures, and text inside pictures is not read (except pictures made mostly of text
  lines, such as charts of labelled boxes). Tables printed over a photo or a large watermark can split cells wrongly.
- On the Read tab, a PDF is read one page at a time. Use the Books tab for many pages.
- PDF pages are drawn at 200 dpi, at most 2200 pixels on the longest side; the searchable PDF keeps the pages at that
  resolution.
- PDFs protected with a password can't be opened.
- Windows 10 or 11, 64-bit (x64). Windows on Arm runs it through its x64 emulation.

## 10. Privacy

- Reading and converting run on your computer. Nothing you open, read or convert is uploaded.
- The app uses the internet only to download the book models, when you click **Download**: from GitHub, or from
  Hugging Face if GitHub fails; and, when you check for model updates, the list of models from GitHub (or Hugging
  Face) and the new model from Hugging Face. Nothing about you or your files is sent.
- The app keeps its settings, the book models, an updated model and conversions in progress in `%LOCALAPPDATA%\KetabOCR`; finished
  books go to `Documents\Ketab OCR`. Nothing else is stored.

## 11. FAQ and troubleshooting

**Does the app need the internet?** Only to download the book models, once, and model updates if you check for them. Reading images and PDFs works offline
from the first start, and so does converting books once the models are installed.

**Windows says the app is from an unknown publisher.** The app is not code-signed yet. Click **More info → Run
anyway**. Download it only from the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases), and check
the SHA-256 if you want to be sure.

**"This image could not be opened."** The file may not be an image Ketab OCR knows. Open it in another program and
save it as PNG or JPEG.

**"This PDF could not be opened."** The file may be damaged or protected with a password. Check that it opens in a PDF
reader; a protected PDF has to be saved without its password first.

**"No text was found."** Select a smaller part around the text, or use a sharper image.

**The text has mistakes.** Select a smaller area that holds only text, or use a sharper, straighter image (see
[tips](#8-tips-for-good-results)). If a clear printed line still reads wrong, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose) with the image. Bad readings help the model's
author improve it.

**Paste does nothing.** The clipboard holds no image. Take the screenshot again with Win+Shift+S, or copy the image
itself rather than its link.

**The model download fails.** Check the internet connection and click **Download** again. If it keeps failing,
download `ketab-book-models-….zip` from the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases) in your
browser and use **From a file…**.

**A conversion failed.** Click **Continue**: it goes on from the last page. If it fails again on the same book, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose).

**How do I uninstall?** Delete `KetabOCR-<version>-windows-x64.exe`, and the folder `%LOCALAPPDATA%\KetabOCR` (paste
this into File Explorer's address bar) to remove the book models and conversions. Your finished books in
`Documents\Ketab OCR` are yours to keep or delete.

**The app closed by itself.** Start it again and open the **Help and about** tab: under **If the app closes unexpectedly**, tap or click **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. The report is also a file: `%LOCALAPPDATA%\KetabOCR\crash.log`.

## Credits and licence

The Ketab OCR models and the original pipeline are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under
Apache-2.0: [project](https://github.com/iw4p/ketab-ocr) ·
[models](https://huggingface.co/iw4p/ketab-ocr) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). Third-party
licences are listed on the About screen and in [NOTICE](../../../NOTICE).
