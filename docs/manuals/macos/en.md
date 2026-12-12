# Ketab OCR for macOS: user manual

[فارسی](fa.md) · Version 0.1 · Macs with Apple silicon (M1 or newer), macOS 14 Sonoma or newer

Ketab OCR reads printed Persian text from images, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB, Markdown and plain text. Everything runs on your Mac: your images, books and
text are never uploaded. The internet is used only to download the book models and model updates, when you ask.

<p align="center"><img src="images/en/demo.gif" width="720" alt="Demo: a page of the test book opened and read, every line boxed and the text beside it"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)); this app is a native Mac version of his pipeline. See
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

The reader and the line finder are inside the app (about 28 MB), so reading works offline from the start. To update,
drag the newer version to Applications and replace the old one: your settings, book models and conversions are kept.

## 2. The app at a glance

<img src="images/en/01-home.png" width="720" alt="The Read tab of Ketab OCR, empty">

The window has three tabs:

- **Read:** open an image or a PDF, paste a screenshot or drop a file, then read all of it or the part you select.
- **Books:** convert a whole PDF book, with its headings, poems and footnotes.
- **Help and about:** a short guide, credits, privacy and licences.

The button at the top right switches the interface between English and **فارسی** (Farsi, right to left).

## 3. Read text from an image

Open a picture in one of these ways:

- **Open image** and choose a PNG, JPEG, TIFF, HEIC or other image file;
- copy an image or a screenshot (for example with ⌘⇧⌃4, which copies a part of the screen), then click **Paste** or
  press **⌘V** while the page is shown;
- drag an image file from Finder onto the window.

Then:

- **Read page** reads the whole image line by line, in reading order: columns from right to left, each from top to
  bottom.
- Or **drag over the page** to select the lines or paragraph you want and click **Read selection**. A selection works
  best for a few lines to a paragraph of text without pictures. Click outside the lines to clear the selection.

<img src="images/en/02-result.png" width="720" alt="A book page read: every line outlined, the text on the right">

Each line read is outlined on the page. A **red** outline means the reader is not sure about that line: check it
against the page. **Click a line** on the page to copy just that line.

## 4. The text

The text appears on the right, one line per line read. You can correct it there before you use it.

- **Copy** puts all the text on the clipboard.
- **Save** writes it to a `.txt` file (UTF-8).

Below the text you see how many lines were read, the reader's average confidence and the time it took. When some
lines may have mistakes, a red note says so.

The text comes out as the page prints it: half-spaces (ZWNJ), vowel marks, Persian digits and English words inside
Persian are kept.

## 5. PDFs

**Open PDF** (or drop a PDF on the window) shows its first page. Choose another page with the arrows next to
**Page**, then read the page or a selection as with an image. PDF pages are drawn at 200 dpi.

<img src="images/en/03-pdf.png" width="720" alt="Page 2 of a PDF read">

The Read tab reads one page at a time. To convert a whole book, use the Books tab.

## 6. Convert a book

The Books tab turns a PDF book, or chosen pages of it, into:

| format | file | for |
|---|---|---|
| Searchable PDF | `searchable.pdf` | the original pages, with the text you can search and copy |
| Word document | `book.docx` | editing in Word, Pages or LibreOffice |
| EPUB e-book | `book.epub` | Apple Books and other e-book readers, with a table of contents |
| Markdown | `book.md` | text with headings, for notes and the web |
| Plain text | `book.txt` | just the text |

Headings, two-column poems (each couplet as a pair of hemistichs), footnotes, tables and pictures are kept, and
running headers and page numbers are left out.

**The book models.** Book mode needs four more models (195 MB): the page layout, poems, English lines and tables.
The first time, the Books tab offers to download them:

<img src="images/en/04-models.png" width="720" alt="The Books tab before the book models are downloaded">

Click **Download**. They come from this app's release page on GitHub or, if that fails, from the models' home on
Hugging Face, and every file is checked before it is used. You can also download the pack
(`ketab-book-models-….zip`, linked on the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases)) in a
browser or copy it from another Mac and install it with **From a file…**. **Delete models** frees the space again.

**A conversion.**

1. Click **Choose a PDF book…** and pick the PDF.
2. Check the **title** (used for the files and the e-book), and write the **pages** to convert, such as `1-20, 25`,
   or leave it empty for all pages.
3. Tick the formats you want and click **Start**.

The conversion runs on your Mac, about a few seconds per page. The list shows the page it is on and about how long is
left. You can keep reading in the Read tab meanwhile. **Stop** pauses it; **Continue** goes on from the last page
done, also after you quit the app. When it is done, **Open folder** shows the files, in
`Documents/Ketab OCR/<title>`.

<img src="images/en/05-book.png" width="720" alt="A finished conversion in the Books tab">

## 7. Help and about, language

The **Help and about** tab has a short guide, the credits to Ketab OCR and its author, the versions of the app, the
reader and the models, the privacy note and the open-source licences. **Help → Ketab OCR Help** in the menu bar opens
this manual. If the app has ever closed by itself, **If the app closes unexpectedly** there has a crash report to copy ([FAQ](#11-faq-and-troubleshooting)).

<img src="images/en/06-help.png" width="720" alt="The Help and about tab">

The language button (top right) switches between English and Farsi; the app remembers your choice.

### Model updates

The app reads with the models of the Ketab OCR release it was made for. When Nima Akbarzadeh publishes a better reader,
the app can move to it without a new app version:

1. In **Help and about → Model updates**, click **Check for model updates**. The app downloads a short list from this
   app's releases on GitHub (or, if that fails, from Hugging Face).
2. If there is a newer model, the app says which one and how many MB it is, and asks. Click **Download**.
3. The new files are downloaded and checked, and the new reader is tested on a few sample lines. Only if it passes does
   the app switch to it. If anything goes wrong, the current model stays.

**Check once a week** makes the app look by itself when it starts (it is off at first). **Use the built-in model** goes
back to the models the app came with. If an updated model ever fails to load, or the app closes unexpectedly twice in a
row with it, the app goes back to the built-in model by itself and says so in this section. If the update changed a
book model and you download the book models later, the changed one comes from Hugging Face with them.

## 8. Tips for good results

- Select only the text: a few lines to a paragraph works best. Pictures and page edges in a selection can confuse the
  reader. A whole page with columns and pictures reads best with **Read page**.
- Scans and screenshots work very well. For photos, keep the page flat, evenly lit and sharp, and photograph it
  straight on.
- White text on a dark background is fine too.
- A line in red: select just that line or paragraph and read again, or correct it by hand.

## 9. Limits

- Printed text only: no handwriting or calligraphy (nastaliq headlines may be misread).
- The Read tab reads one image or one PDF page at a time; the Books tab converts PDFs only (for images, make a PDF of
  them first, for example in Preview).
- In books, formulas come out as pictures, and text inside pictures is not read.
- Apple silicon Macs only (M1 or newer).

## 10. Privacy

Everything runs on your Mac. Images, PDFs, books and text never leave it, and the app collects nothing. It uses the
internet only to download the book models, when you click **Download**: a plain download from GitHub or Hugging
Face, sending nothing of yours; and, when you check for model updates, the list of models from GitHub (or Hugging Face) and the new model from Hugging Face.

The app keeps its settings, the book models, an updated model and conversions in progress in
`~/Library/Application Support/KetabOCR`; finished books go to `~/Documents/Ketab OCR`.

## 11. FAQ and troubleshooting

**macOS says the app "can't be opened" or "is damaged".** It isn't notarized by Apple; see
[the first start](#1-install-and-start). Use **Open Anyway** in **System Settings → Privacy & Security**.

**"No text was found."** Select a smaller part around the text, or use a sharper image. Very small text (below about
10 pixels high) or handwriting is not read.

**The download of the book models failed.** Check the internet connection and click **Download** again. If GitHub
and Hugging Face are blocked where you are, download the pack in a browser (with a VPN, for example) and use
**From a file…**.

**A conversion failed.** Click **Continue**: it goes on from the last page done. If it fails at the same page again,
convert the pages after it (for example `31-200`).

**Can I convert scanned images rather than a PDF?** Put them into one PDF first (in Preview: select the images,
**File → Print → PDF → Save as PDF**).

**Will there be a version for Intel Macs?** Not for now; the Python app (see the [Python manual](../python/en.md))
runs on Intel Macs.

**Where do I report a problem?** On the project's
[issues page](https://github.com/saeid-h/ketab-ocr-apps/issues). Please don't attach private documents.

**How do I uninstall it?** Drag **Ketab OCR** from Applications to the Bin, and delete
`~/Library/Application Support/KetabOCR` (in Finder: **Go → Go to Folder…**) to remove the book models and the list
of conversions. Your finished books in `Documents/Ketab OCR` are yours to keep or delete.

**The app closed by itself.** Start it again and open the **Help and about** tab: under **If the app closes unexpectedly**, tap or click **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. The report is also a file: `~/Library/Application Support/KetabOCR/crash.log` (**Show in Finder** opens it).

## Credits and licence

The Ketab OCR models and code are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under Apache-2.0:
[project](https://github.com/iw4p/ketab-ocr) · [models](https://huggingface.co/iw4p/ketab-ocr) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). It uses
ONNX Runtime (MIT) and PDFium (Apache-2.0 / BSD); its image routines are rewritten from OpenCV (Apache-2.0). Third-party
licences are listed in the Help and about tab, inside the app (`Contents/Resources/licenses`) and in
[NOTICE](../../../NOTICE).
