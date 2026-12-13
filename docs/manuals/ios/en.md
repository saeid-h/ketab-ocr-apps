# Ketab OCR for iPhone and iPad: user manual

[فارسی](fa.md) · Version 0.2 · iPhone and iPad with iOS / iPadOS 17 or newer

Ketab OCR reads printed Persian text from photos, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB, Markdown and plain text. Everything runs on your iPhone or iPad: your
photos, books and text are never uploaded. The internet is used only to download the book models and model updates, when you ask.

<p align="center"><img src="images/en/demo.gif" width="300" alt="Demo: a page of the test book opened and read, the text in a panel below"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)); this app is a native iPhone version of his pipeline. See
[credits](../../credits.md).

## Contents

1. [Install](#1-install)
2. [The app at a glance](#2-the-app-at-a-glance)
3. [Read text from a photo or image](#3-read-text-from-a-photo-or-image)
4. [The text](#4-the-text)
5. [PDFs](#5-pdfs)
6. [Convert a book](#6-convert-a-book)
7. [Help and about, language](#7-help-and-about-language)
8. [Tips for good results](#8-tips-for-good-results)
9. [Limits](#9-limits)
10. [Privacy](#10-privacy)
11. [FAQ and troubleshooting](#11-faq-and-troubleshooting)

## 1. Install

Ketab OCR is not on the App Store (that needs a paid developer account). It is released as an `.ipa` file that you
install yourself ("sideloading"): a program on your computer signs it with **your own Apple ID** and puts it on your
phone. A free Apple ID works.

**What you need:** a Windows PC or a Mac, the phone's USB cable, and an Apple ID.

1. Download `KetabOCR-<version>-ios.ipa` from the
   [latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest) (one release carries every app; its tag starts with `release-`).
2. Install it with one of these (both are free; follow their own instructions for the first setup):
   - **[Sideloadly](https://sideloadly.io)** (Windows, Mac): connect the phone with the cable, drag the `.ipa` into
     Sideloadly, enter your Apple ID and click **Start**.
   - **[AltStore](https://altstore.io)** (Windows, Mac): install AltServer on the computer and AltStore on the phone
     as its site explains; then in AltStore on the phone, **My Apps → +** and choose the `.ipa` (save it to Files
     first, for example by AirDrop).
3. On the phone, allow the app to run:
   - **Settings → General → VPN & Device Management**: tap your Apple ID under *Developer App* and **Trust** it.
   - **Settings → Privacy & Security → Developer Mode**: turn it on and restart when asked (iOS 16 and newer; you do
     this once).
4. Open **Ketab OCR** from the Home Screen.

**Every 7 days.** With a free Apple ID, Apple lets a sideloaded app run for 7 days; then it won't open until it is
signed again. AltStore refreshes it by itself when the phone and the computer running AltServer are on the same
Wi-Fi; with Sideloadly, install the same `.ipa` again. Your settings, book models and books are kept. (A paid
developer account signs for a year.) A free Apple ID can have up to three sideloaded apps at a time.

The reader and the line finder are inside the app (about 28 MB), so reading works offline from the start. To update,
install the newer `.ipa` the same way: it replaces the old one and keeps your data.

## 2. The app at a glance

<img src="images/en/01-home.png" width="320" alt="The Read tab of Ketab OCR, empty">

The app has three tabs at the bottom:

- **Read:** take a photo of a page, choose a picture or a PDF, or paste a screenshot; then read all of it or the
  part you select.
- **Books:** convert a whole PDF book, with its headings, poems and footnotes.
- **Help and about:** the language, a short guide, credits, privacy and licences.

## 3. Read text from a photo or image

The buttons at the top of the Read tab open a page:

| button | what it does |
|---|---|
| camera | take a photo of a page |
| photo | choose a picture or a screenshot from Photos |
| folder | open an image or a PDF from the Files app (iCloud Drive, On My iPhone, …) |
| clipboard | paste an image or a screenshot you copied |

You can also open an image or a PDF *with* Ketab OCR from another app: in Files, touch and hold it, then
**Share → Ketab OCR**.

Then:

- **Read page** reads the whole image line by line, in reading order: columns from right to left, each from top to
  bottom.
- Or **drag over the page** with your finger to select the lines or paragraph you want and tap **Read selection**.
  A selection works best for a few lines to a paragraph of text without pictures. Tap outside the lines to clear it.

Each line read is outlined on the page. A **red** outline means the reader is not sure about that line: check it
against the page. **Tap a line** on the page to copy just that line.

## 4. The text

When the page is read, the text opens in a panel over the page, one line per line read. Drag the panel up to see
more of it, or down to see the page; **Show text** opens it again.

<img src="images/en/02-result.png" width="320" alt="A book page read, the text in a panel below">

You can correct the text there before you use it.

- **Copy** puts all the text on the clipboard.
- **Share** sends it to another app (Notes, Messages, Mail, …).
- **Save** writes it to a `.txt` file (UTF-8) in Files.

Below the text you see how many lines were read, the reader's average confidence and the time it took. When some
lines may have mistakes, a red note says so.

The text comes out as the page prints it: half-spaces (ZWNJ), vowel marks, Persian digits and English words inside
Persian are kept.

## 5. PDFs

Open a PDF from Files (the folder button) and its first page is shown. Choose another page with **−** and **+** next
to **Page**, then read the page or a selection as with an image. PDF pages are drawn at 200 dpi.

<img src="images/en/03-pdf.png" width="320" alt="Page 2 of a PDF read">

The Read tab reads one page at a time. To convert a whole book, use the Books tab.

## 6. Convert a book

The Books tab turns a PDF book, or chosen pages of it, into:

| format | file | for |
|---|---|---|
| Searchable PDF | `searchable.pdf` | the original pages, with the text you can search and copy |
| Word document | `book.docx` | editing in Word or Pages |
| EPUB e-book | `book.epub` | Apple Books and other e-book readers, with a table of contents |
| Markdown | `book.md` | text with headings, for notes and the web |
| Plain text | `book.txt` | just the text |

Headings, two-column poems (each couplet as a pair of hemistichs), footnotes, tables and pictures are kept, and
running headers and page numbers are left out.

**The book models.** Book mode needs four more models (195 MB): the page layout, poems, English lines and tables.
The first time, the Books tab offers to download them (Wi-Fi is best):

<img src="images/en/04-models.png" width="320" alt="The Books tab before the book models are downloaded">

Tap **Download**. They come from this app's release page on GitHub or, if that fails, from the models' home on
Hugging Face, and every file is checked before it is used. You can also download the pack
(`ketab-book-models-….zip`, linked on the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases)) in a
browser and install it with **From a file…**. **Delete models** frees the space again.

**A conversion.**

1. Tap **Choose a PDF book…** and pick the PDF in Files.
2. Check the **title** (used for the files and the e-book), and write the **pages** to convert, such as `1-20, 25`,
   or leave it empty for all pages.
3. Turn on the formats you want and tap **Start**.

The conversion runs on the phone, a few seconds per page on a recent iPhone. The list shows the page it is on and
about how long is left. **Keep Ketab OCR open** while it runs: iOS pauses apps in the background, so the conversion
waits while you are in another app and goes on when you come back. The screen stays on meanwhile; plugging the phone
in is a good idea for a long book. **Stop** pauses it; **Continue** goes on from the last page done, also after the
app was closed.

When it is done, **Share files** sends the files to another app (Books, Mail, Save to Files, …). They are also in
the Files app: **On My iPhone → Ketab OCR → *title***.

<img src="images/en/05-book.png" width="320" alt="A finished conversion in the Books tab">

## 7. Help and about, language

The **Help and about** tab has the language switch (**فارسی** / English; the app remembers your choice), a short guide, a link
to this manual, the credits to Ketab OCR and its author, the versions of the app, the reader and the models, the
privacy note and the open-source licences. If the app has ever closed by itself, **If the app closes unexpectedly** there has a crash report to copy ([FAQ](#11-faq-and-troubleshooting)).

<img src="images/en/06-help.png" width="320" alt="The Help and about tab">

### Model updates

The app reads with the models of the Ketab OCR release it was made for. When Nima Akbarzadeh publishes a better reader,
the app can move to it without a new app version:

1. In **Help and about → Model updates**, tap **Check for model updates**. The app downloads a short list from this
   app's releases on GitHub (or, if that fails, from Hugging Face).
2. If there is a newer model, the app says which one and how many MB it is, and asks. Tap **Download**.
3. The new files are downloaded and checked, and the new reader is tested on a few sample lines. Only if it passes does
   the app switch to it. If anything goes wrong, the current model stays.

**Check once a week** makes the app look by itself when it starts (it is off at first). **Use the built-in model** goes
back to the models the app came with. If an updated model ever fails to load, or the app closes unexpectedly twice in a
row with it, the app goes back to the built-in model by itself and says so in this section. If the update changed a
book model and you download the book models later, the changed one comes from Hugging Face with them.

## 8. Tips for good results

- Select only the text: a few lines to a paragraph works best. Pictures and page edges in a selection can confuse the
  reader. A whole page with columns and pictures reads best with **Read page**.
- Scans and screenshots work very well. For photos, hold the phone straight over the page, keep the page flat and
  evenly lit (no shadow of the phone), and hold still. Zoom is not needed: get close enough that the text fills the
  picture.
- White text on a dark background is fine too.
- A line in red: select just that line or paragraph and read again, or correct it by hand.

## 9. Limits

- Printed text only: no handwriting or calligraphy (nastaliq headlines may be misread).
- The Read tab reads one image or one PDF page at a time; the Books tab converts PDFs only (for photos of pages,
  make a PDF first, for example with **Scan Documents** in the Notes or Files app).
- In books, formulas come out as pictures, and text inside pictures is not read.
- A book converts only while the app is open (see [Convert a book](#6-convert-a-book)).
- Phones with 3 GB of memory or less may be slow with large pages, and may stop a book conversion; it can then be
  continued.

## 10. Privacy

Everything runs on your iPhone or iPad. Photos, PDFs, books and text never leave it, and the app collects nothing. It
uses the internet only to download the book models, when you tap **Download**: a plain download from GitHub or
Hugging Face, sending nothing of yours; and, when you check for model updates, the list of models from GitHub (or Hugging Face) and the new model from Hugging Face. The camera is used only when you tap the camera button.

The app keeps its settings, the book models, an updated model and conversions in progress in its own private storage; finished books go
to its folder in Files (**On My iPhone → Ketab OCR**).

## 11. FAQ and troubleshooting

**The app doesn't open any more / "Ketab OCR is no longer available".** Its 7-day signature has run out: refresh it
in AltStore, or install the `.ipa` again with Sideloadly. See [Install](#1-install).

**"Untrusted Developer" when I open it.** Trust your Apple ID in **Settings → General → VPN & Device Management**.

**"No text was found."** Select a smaller part around the text, or take a sharper photo closer to the page. Very
small text or handwriting is not read.

**The download of the book models failed.** Check the internet connection and tap **Download** again. If GitHub and
Hugging Face are blocked where you are, download the pack in a browser (with a VPN, for example) and use
**From a file…**.

**A conversion stopped or failed.** Open the app and tap **Continue**: it goes on from the last page done. If it fails
at the same page again, convert the pages after it (for example `31-200`).

**Can I convert photos of pages rather than a PDF?** Make a PDF first: in Notes or Files, **Scan Documents** turns
photos of pages into one PDF.

**Will it be on the App Store?** Not for now.

**Where do I report a problem?** On the project's
[issues page](https://github.com/saeid-h/ketab-ocr-apps/issues). Please don't attach private documents.

**How do I uninstall it?** Touch and hold its icon, then **Remove App → Delete App**. This also deletes the book
models and the books in its Files folder, so move any books you want to keep first.

**The app closed by itself.** Start it again and open the **Help and about** tab: under **If the app closes unexpectedly**, tap or click **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. On iPhone this also notes when the system closed the app for using too much memory, for example during a long book.

## Credits and licence

The Ketab OCR models and code are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under Apache-2.0:
[project](https://github.com/iw4p/ketab-ocr) · [models](https://huggingface.co/iw4p/ketab-ocr) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). It uses
ONNX Runtime (MIT) and PDFium (Apache-2.0 / BSD); its image routines are rewritten from OpenCV (Apache-2.0). Third-party
licences are listed in the Help and about tab and in [NOTICE](../../../NOTICE).
