# Ketab OCR for iPhone and iPad: user manual

[فارسی](fa.md) · Version 0.3 · iPhone and iPad with iOS / iPadOS 17 or newer

Ketab OCR reads printed Persian text from photos, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB, Markdown and plain text. Everything runs on your iPhone or iPad: your
photos, books and text are never uploaded. The internet is used only to download the book models and updates, when you ask.

<p align="center"><img src="images/en/demo.gif" width="300" alt="Demo: a page of the test book is read, the app shows a line it was not sure of next to its print, and then the text"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)); this app is a native iPhone version of his pipeline. See
[credits](../../credits.md).

## Contents

1. [Install](#1-install)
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

The reader and the line finder are inside the app (about 28 MB), so reading works offline from the start. From 0.3 on, the app can tell you about a new version ([App updates](#app-updates)). To update by hand, install the newer `.ipa` the same way: it replaces the old one and keeps your data.

## 2. The app at a glance

<img src="images/en/01-home.png" width="260" alt="The first screen: the buttons to open something, and the lists of unfinished and finished work">

Everything goes through the same four steps, shown at the top of the screen:

1. **Open** a photo, a screenshot or a PDF.
2. **Read** the page, a part of it, or a whole book.
3. **Check** the lines the reader was not sure of, each next to its print.
4. **Export:** copy, share or save the text, or make a Word document, an EPUB or a searchable PDF of a book.

Tap a step to go back to it. One colour has one meaning everywhere: **yellow** marks what is still to be checked.

The gear or **Settings** at the top holds the language, the theme, updates, help and licences.

## 3. Open: start here

- **Take photo** opens the camera (on a device that has one).
- **Choose image** picks a picture or a screenshot from Photos.
- **Open PDF** picks a PDF from the Files app, and **Open from Files** an image or a PDF (iCloud Drive, On My iPhone, …).
- **Paste** takes an image or a screenshot you copied.
- From another app: in Files, touch and hold an image or a PDF, then **Share → Ketab OCR**.

What you open is listed here, so you can stop and come back:

- **Unfinished:** pages not read yet, lines still to check, books being read. Tap one to go on where you were.
- **Finished:** what you copied, saved or made files of. Open it again to make another format.

The **…** menu beside an entry deletes it with its text and corrections. Book files already made stay in the Files app.

## 4. Read

<img src="images/en/02-read.png" width="260" alt="A book page opened at the Read step">

- **Read page** reads the whole page line by line, in reading order: columns from right to left, footnotes last.
- Or **drag over the page** to select the lines you want, and tap **Read selection**. A few lines to a paragraph works best.

If the reader was sure of every line you go straight to Export. If not, you go to Check.

### A PDF

<img src="images/en/05-pdf.png" width="260" alt="A PDF just opened, with the question What should be read?">

For a PDF the app first asks **What should be read?**

- **The whole book:** every page, with its headings, poems, footnotes, tables and pictures. See [Whole books](#7-whole-books).
- **Some pages:** the same for the pages you write, such as `1-20, 25`. Persian digits work too.
- **Only this page:** one page, read like an image. This needs no extra models.

## 5. Check

<img src="images/en/03-check.png" width="260" alt="The Check step: the page, the print of one line, and its text to confirm or correct">

The reader knows how sure it is of each line. The lines it was less sure of are yellow on the page, and the app goes through
them one by one: **Does this match?** Above is the line as it is printed, below it the text that was read.

- **It's right** keeps the line and goes to the next one.
- **Fix** lets you correct the text; the button then becomes **Save the correction**.
- The arrows go to the next and the previous line, without an answer.
- **Skip checking** goes straight to Export. The lines stay yellow, and you can come back at any time.

**You can correct any line**, also one that isn't yellow: tap it on the page. This matters, because the reader is sometimes
wrong and sure of it, above all on blurred or worn print. When every word counts, compare the whole text with the page.

## 6. Export

<img src="images/en/04-export.png" width="260" alt="The Export step: the text of the page, with the button Copy">

The text comes with your corrections, one line per printed line. You can still edit it here.

- **Copy** puts all of it on the clipboard.
- **Share** sends it to another app.
- **Save** writes it to a `.txt` file (UTF-8).
- On a tablet or a phone held sideways, the page is beside the text: tap a line on it to copy just that line.

Below you see how many lines were read, the reader's average confidence and the time it took. If lines were left unchecked,
a yellow note says how many. The text is as the page prints it: old spellings, half-spaces and vowel marks are kept.

A whole book has other formats: see [Make the files](#make-the-files).

## 7. Whole books

A book, or some pages of one, goes through the same steps. Choose **The whole book** or **Some pages** when you open the PDF,
check the **Book title** (it goes into the files), and tap **Start reading**.

### The book models (once)

Reading a book with its headings, poems and tables needs extra models (195 MB). The app asks for them the first time, on the
same screen. Tap **Download**: they come from this app's
[releases page](https://github.com/saeid-h/ketab-ocr-apps/releases) on GitHub or, if that fails, from the models' home on
[Hugging Face](https://huggingface.co/iw4p/ketab-ocr). Every file is checked before it is used.

No internet on this device? Download `ketab-book-models-….zip` from the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases)
on another one, copy it over and tap **From a file…**. **Delete models** in Settings frees the space; you can download them again
later.

### While it is read

<img src="images/en/06-book-read.png" width="260" alt="A book being read: the progress, and a tile for each page">

You see the page it is on and about how long is left. Each page has a tile: blue is read, **yellow** has lines to check.

- **Check now** starts checking the pages read so far, while the rest is being read.
- **Stop** stops after the current page. **Continue** goes on from there, also after you close the app or restart the
  device.

Keep the app open while a book is read: iOS pauses it in the background, and it goes on when you come back.

### Check a book

<img src="images/en/07-book-check.png" width="260" alt="Checking a book: page tiles, the page, and one line to confirm">

Checking works as for one page, with the page tiles at the top. Tap a tile to go to that page. You don't have to do it in one go:
your answers are saved at once.

### Make the files

<img src="images/en/08-book-export.png" width="260" alt="The files of a book: formats to tick, and the files made">

Tick the formats you want and tap **Make … files**:

| format | file | for |
|---|---|---|
| Word document | `book.docx` | editing, in Word or Pages |
| EPUB e-book | `book.epub` | e-book readers, with a table of contents |
| Searchable PDF | `searchable.pdf` | the pages as they are, with the text behind them to search and copy |
| Markdown | `book.md` | notes and web pages |
| Plain text | `book.txt` | anything else |

Your corrections go into every file. Headings, couplets, footnotes, tables and pictures are kept where the format allows; page
headers and page numbers are left out.

Tap a file to share it or save it elsewhere, or **Share files** for all of them. They are also in the Files app, in
**On My iPhone → Ketab OCR → \<title>**.

You can come back later, correct more lines or tick another format, and make the files again. Making a file again replaces
the earlier one, so save a file you edited yourself under another name.

## 8. Settings and updates

<img src="images/en/09-settings.png" width="260" alt="Settings, with App updates and Model updates">

- **Language:** Farsi or English.
- **Theme:** the same as the device (**System**), light or dark.
- **Keep recent documents:** images you read stay on this device so you can come back to them. When off, they are deleted
  when the app closes.
- **Book models:** download them, install them from a file, or delete them.
- **Help:** short instructions, a link to this manual and, if the app ever closed by itself, a crash report to copy.
- **About and licences:** the credits, the versions and the open-source licences.

<img src="images/en/11-dark.png" width="260" alt="The Check step in the dark theme">

### App updates

The app can tell you when a new version is out:

1. In **Settings → App updates**, tap **Check for a new version**. Or turn on **Check once a week**, and the app looks by
   itself and shows a new version on the first screen (this is off at first).
2. If there is a new version, the app shows what is new and its size. **Open the release page** opens it in the browser.
3. Download the new `.ipa` there and install it over this one with Sideloadly or AltStore, as you
   [installed the app](#1-install). An app outside the App Store can't install its own update. Your books and settings stay.

The app asks this project's release page on GitHub, and sends nothing about you or your files. Versions before 0.3 did not have
this, so the step to 0.3 is made [by hand](#1-install).

### Model updates

The app reads with the models of the Ketab OCR release it was made for. When Nima Akbarzadeh publishes a better reader, the app
can move to it without a new app version:

1. In **Settings → Model updates**, tap **Check for model updates**. The app downloads a short list from this app's releases
   on GitHub (or, if that fails, from Hugging Face).
2. If there is a newer model, the app says which one and how many MB it is, and asks.
3. The new files are downloaded and checked, and the new reader is tested on a few sample lines. Only if it passes does the app
   switch to it. If anything goes wrong, the current model stays.

**Check once a week** makes the app look by itself (off at first). **Use the built-in model** goes back to the models the app came
with. If an updated model ever fails to load, or the app closes unexpectedly twice in a row with it, the app goes back by itself
and says so here.

## 9. Tips for good results

- Select only the text: a few lines to a paragraph works best. Pictures and page edges in a selection can confuse the
  reader. A whole page with columns and pictures reads best with **Read page**.
- Scans and screenshots work very well. For photos, hold the phone straight over the page, keep the page flat and
  evenly lit (no shadow of the phone), and hold still. Zoom is not needed: get close enough that the text fills the
  picture.
- White text on a dark background is fine too.
- A yellow line: correct it at the Check step, or go back to Read, select just that line and read it again.

## 10. Limits

- Printed text only: no handwriting or calligraphy (nastaliq headlines may be misread).
- The reader is sometimes wrong and sure of it, so checking the yellow lines does not catch every mistake.
- Images are read one at a time; a whole book has to be a PDF (for photos of pages,
  make a PDF first, for example with **Scan Documents** in the Notes or Files app).
- In books, formulas come out as pictures, and text inside pictures is not read.
- A book is read only while the app is open (see [Whole books](#7-whole-books)).
- Phones with 3 GB of memory or less may be slow with large pages, and may stop reading a book; it can then be
  continued.

## 11. Privacy

- Reading, checking and making files run on your device. Nothing you open, read or correct is uploaded.
- The app uses the internet only when you ask: to download the book models (from GitHub, or from Hugging Face if GitHub fails), and to
  check for updates. That check gets the list of versions and models from GitHub (or Hugging Face), and a new model from Hugging Face. If you
  turn on a weekly check, it does this by itself once a week. Nothing about you or your files is sent.
- The camera is used only when you tap **Take photo**.
- Images, books, corrections, settings and models are kept in the app's own private storage; the files made of books go to
  its folder in Files (**On My iPhone → Ketab OCR**).

## 12. FAQ and troubleshooting

**The app doesn't open any more / "Ketab OCR is no longer available".** Its 7-day signature has run out: refresh it
in AltStore, or install the `.ipa` again with Sideloadly. See [Install](#1-install).

**"Untrusted Developer" when I open it.** Trust your Apple ID in **Settings → General → VPN & Device Management**.

**"No text was found."** Select a smaller part around the text, or take a sharper photo closer to the page. Very
small text or handwriting is not read.

**The download of the book models failed.** Check the internet connection and tap **Download** again. If GitHub and
Hugging Face are blocked where you are, download the pack in a browser (with a VPN, for example) and use
**From a file…**.

**Reading a book stopped or failed.** Open the app and tap **Continue**: it goes on from the last page done. If it fails
at the same page again, read the pages after it as a new book (for example `31-200`).

**Can I read a book from photos of its pages rather than a PDF?** Make a PDF first: in Notes or Files, **Scan Documents** turns
photos of pages into one PDF.

**Will it be on the App Store?** Not for now.

**Where do I report a problem?** On the project's
[issues page](https://github.com/saeid-h/ketab-ocr-apps/issues). Please don't attach private documents.

**How do I uninstall it?** Touch and hold its icon, then **Remove App → Delete App**. This also deletes the book
models and the books in its Files folder, so move any books you want to keep first.

**The app closed by itself.** Start it again and open **Settings → Help**: under **If the app closes unexpectedly**, tap **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. On iPhone this also notes when the system closed the app for using too much memory, for example during a long book.

## Credits and licence

The Ketab OCR models and code are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under Apache-2.0:
[project](https://github.com/iw4p/ketab-ocr) · [models](https://huggingface.co/iw4p/ketab-ocr) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). It uses
ONNX Runtime (MIT) and PDFium (Apache-2.0 / BSD); its image routines are rewritten from OpenCV (Apache-2.0). Third-party
licences are listed in Settings → About and licences and in [NOTICE](../../../NOTICE).
