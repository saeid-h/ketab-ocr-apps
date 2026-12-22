# Ketab OCR for macOS: user manual

[فارسی](fa.md) · Version 0.3 · Macs with Apple silicon (M1 or newer), macOS 14 Sonoma or newer

Ketab OCR reads printed Persian text from images, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB, Markdown and plain text. Everything runs on your Mac: your images, books and
text are never uploaded. The internet is used only to download the book models and updates, when you ask.

<p align="center"><img src="images/en/demo.gif" width="720" alt="Demo: a page of the test book is opened and read, a line the reader was not sure of is corrected, and the text is ready to copy"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)); this app is a native Mac version of his pipeline. See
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

1. Download `KetabOCR-<version>-macos-arm64.dmg` from the
   [latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest) (one release carries every app; its tag starts with `release-`).
2. Open the `.dmg` and drag **Ketab OCR** onto **Applications**.
3. Open **Ketab OCR** from Applications or Launchpad.

**The first start.** The app is free and open source, but it is not notarized by Apple (that needs a paid developer
account), so the first time macOS says it can't check the app and won't open it. To open it anyway:

1. Click **Done** (or **OK**) in that message.
2. Open **System Settings → Privacy & Security**, scroll down to the message about *Ketab OCR*, and click
   **Open Anyway**. Confirm with your password or Touch ID.

You only do this once. (If you prefer the Terminal: `xattr -dr com.apple.quarantine "/Applications/Ketab OCR.app"`.)

The reader and the line finder are inside the app (about 28 MB), so reading works offline from the start. From 0.3 on, the app can tell you about a new version ([App updates](#app-updates)). To update by hand, drag the newer version to Applications and replace the old one: your settings, book models and books are kept.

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

- **Choose image:** a PNG, JPEG, TIFF, HEIC or other image file. **Open PDF:** a PDF.
- **Paste** or **⌘V:** a screenshot or an image you copied (⌃⇧⌘4 copies a part of the screen).
- **Drop** an image or a PDF file from Finder on the window.

What you open is listed here, so you can stop and come back:

- **Unfinished:** pages not read yet, lines still to check, books being read. Click one to go on where you were.
- **Finished:** what you copied, saved or made files of. Open it again to make another format.

The **…** menu beside an entry deletes it with its text and corrections. Book files already made stay in Documents.

## 4. Read

<img src="images/en/02-read.png" width="640" alt="A book page opened at the Read step">

- **Read page** reads the whole page line by line, in reading order: columns from right to left, footnotes last.
- Or **drag over the page** to select the lines you want, and click **Read selection**. A few lines to a paragraph works best.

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
same screen. Click **Download**: they come from this app's
[releases page](https://github.com/saeid-h/ketab-ocr-apps/releases) on GitHub or, if that fails, from the models' home on
[Hugging Face](https://huggingface.co/iw4p/ketab-ocr). Every file is checked before it is used.

No internet on this Mac? Download `ketab-book-models-….zip` from the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases)
on another one, copy it over and click **From a file…**. **Delete models** in Settings frees the space; you can download them again
later.

### While it is read

<img src="images/en/06-book-read.png" width="640" alt="A book being read: the progress, and a tile for each page">

You see the page it is on and about how long is left. Each page has a tile: blue is read, **yellow** has lines to check.

- **Check now** starts checking the pages read so far, while the rest is being read.
- **Stop** stops after the current page. **Continue** goes on from there, also after you close the app or restart the
  Mac.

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
| Word document | `book.docx` | editing, in Word or Pages |
| EPUB e-book | `book.epub` | e-book readers, with a table of contents |
| Searchable PDF | `searchable.pdf` | the pages as they are, with the text behind them to search and copy |
| Markdown | `book.md` | notes and web pages |
| Plain text | `book.txt` | anything else |

Your corrections go into every file. Headings, couplets, footnotes, tables and pictures are kept where the format allows; page
headers and page numbers are left out.

**Open folder** shows the files, in `Documents/Ketab OCR/<title>`. Click a file to open it.

You can come back later, correct more lines or tick another format, and make the files again. Making a file again replaces
the earlier one, so save a file you edited yourself under another name.

## 8. Settings and updates

<img src="images/en/09-settings.png" width="640" alt="Settings, with App updates and Model updates">

- **Language:** Farsi or English.
- **Theme:** the same as the Mac (**System**), light or dark.
- **Keep recent documents:** images you read stay on this device so you can come back to them. When off, they are deleted
  when the app closes.
- **Book models:** download them, install them from a file, or delete them.
- **Help:** short instructions, a link to this manual and, if the app ever closed by itself, a crash report to copy.
- **About and licences:** the credits, the versions and the open-source licences.

<img src="images/en/11-dark.png" width="640" alt="The Check step in the dark theme">

### App updates

The app can tell you when a new version is out:

1. In **Settings → App updates**, click **Check for a new version**. Or turn on **Check once a week**, and the app looks by
   itself and shows a new version on the first screen (this is off at first).
2. If there is a new version, the app shows what is new and its size. **Download** gets it with your browser.
3. Quit the app, open the new `.dmg` and drag **Ketab OCR** over the old one in Applications. macOS may ask you to allow it
   again ([the first start](#1-install-and-start)). Your books, models and settings stay.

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

- Select only the text: a few lines to a paragraph works best. Pictures and page edges in a selection can confuse the
  reader. A whole page with columns and pictures reads best with **Read page**.
- Scans and screenshots work very well. For photos, keep the page flat, evenly lit and sharp, and photograph it
  straight on.
- White text on a dark background is fine too.
- A yellow line: correct it at the Check step, or go back to Read, select just that line and read it again.

## 10. Limits

- Printed text only: no handwriting or calligraphy (nastaliq headlines may be misread).
- The reader is sometimes wrong and sure of it, so checking the yellow lines does not catch every mistake.
- Images are read one at a time; a whole book has to be a PDF (for images, make a PDF of
  them first, for example in Preview).
- In books, formulas come out as pictures, and text inside pictures is not read.
- Apple silicon Macs only (M1 or newer).

## 11. Privacy

- Reading, checking and making files run on your Mac. Nothing you open, read or correct is uploaded.
- The app uses the internet only when you ask: to download the book models (from GitHub, or from Hugging Face if GitHub fails), and to
  check for updates. That check gets the list of versions and models from GitHub (or Hugging Face), and a new model from Hugging Face. If you
  turn on a weekly check, it does this by itself once a week. Nothing about you or your files is sent.
- The app keeps your recent images with their text, books with your corrections, settings and models in `~/Library/Application Support/KetabOCR`.
  The files made of books go to `Documents/Ketab OCR`. To stop keeping images, turn off **Keep recent documents**.

## 12. FAQ and troubleshooting

**macOS says the app "can't be opened" or "is damaged".** It isn't notarized by Apple; see
[the first start](#1-install-and-start). Use **Open Anyway** in **System Settings → Privacy & Security**.

**"No text was found."** Select a smaller part around the text, or use a sharper image. Very small text (below about
10 pixels high) or handwriting is not read.

**The download of the book models failed.** Check the internet connection and click **Download** again. If GitHub
and Hugging Face are blocked where you are, download the pack in a browser (with a VPN, for example) and use
**From a file…**.

**Reading a book failed.** Click **Continue**: it goes on from the last page done. If it fails at the same page again,
read the pages after it as a new book (for example `31-200`).

**Can I read a book from scanned images rather than a PDF?** Put them into one PDF first (in Preview: select the images,
**File → Print → PDF → Save as PDF**).

**Will there be a version for Intel Macs?** Not for now; the Python app (see the [Python manual](../python/en.md))
runs on Intel Macs.

**Where do I report a problem?** On the project's
[issues page](https://github.com/saeid-h/ketab-ocr-apps/issues). Please don't attach private documents.

**How do I uninstall it?** Drag **Ketab OCR** from Applications to the Bin, and delete
`~/Library/Application Support/KetabOCR` (in Finder: **Go → Go to Folder…**) to remove the book models, recent images
and the books in the app. The files made of your books in `Documents/Ketab OCR` are yours to keep or delete.

**The app closed by itself.** Start it again and open **Settings → Help**: under **If the app closes unexpectedly**, click **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. The report is also a file: `~/Library/Application Support/KetabOCR/crash.log` (**Show in Finder** opens it).

## Credits and licence

The Ketab OCR models and code are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under Apache-2.0:
[project](https://github.com/iw4p/ketab-ocr) · [models](https://huggingface.co/iw4p/ketab-ocr) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). It uses
ONNX Runtime (MIT) and PDFium (Apache-2.0 / BSD); its image routines are rewritten from OpenCV (Apache-2.0). Third-party
licences are listed in Settings → About and licences, inside the app (`Contents/Resources/licenses`) and in
[NOTICE](../../../NOTICE).
