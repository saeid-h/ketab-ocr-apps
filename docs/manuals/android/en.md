# Ketab OCR for Android: user manual

[فارسی](fa.md) · Version 0.3 · Android 9 or newer

Ketab OCR reads printed Persian text from photos, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB or text. Everything runs on your phone: your images, books and text are never
uploaded. The internet is used only to download the book models and updates, and only when you ask.

<p align="center"><img src="images/en/demo.gif" width="300" alt="Demo: a page of the test book is opened and read, a line the reader was not sure of is corrected, and the text is ready to copy"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)). This app is a native Android port of his pipeline and gives the same results as his
Python package. See [credits](../../credits.md).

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

The app is not in Google Play yet. Install it from GitHub:

1. On your phone, open the [latest release](https://github.com/saeid-h/ketab-ocr-apps/releases/latest) (one release carries every app; its tag starts with
   `release-`).
2. Download the APK that matches your phone:

   | File | Phones |
   |---|---|
   | `ketab-ocr-android-<version>-arm64-v8a.apk` | Almost every phone from 2017 on. **Pick this one if you are unsure.** |
   | `ketab-ocr-android-<version>-armeabi-v7a.apk` | Older 32-bit phones |
   | `ketab-ocr-android-<version>-x86_64.apk` | Emulators and some Chromebooks |

   You don't need `ketab-book-models-….zip`: the app downloads it when you first read a book.
3. Open the downloaded file. Android asks you to allow installs from this source (your browser or file manager):
   tap **Settings**, turn on **Allow from this source**, go back and tap **Install**.
4. Open **Ketab OCR** from your app list. A short introduction shows on the first start.

To check the download, compare its SHA-256 with `SHA256SUMS.txt` in the same release.

From 0.3 on, the app can tell you about a new version ([App updates](#app-updates)). To update by hand, install the newer APK over the old one. Your documents, books and models are kept.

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

- **Take photo** opens the camera. The photo goes straight to Ketab OCR and isn't saved in your gallery.
- **Choose image** opens the system photo picker. The app sees only the image you pick, not your other photos.
- **Open PDF** opens the system file picker. If the list is empty, tap **☰** at the top left and choose **Downloads** or
  another folder or cloud drive.
- From another app: share an image or a PDF to **Ketab OCR**, or choose **Open with → Ketab OCR**.

What you open is listed here, so you can stop and come back:

- **Unfinished:** pages not read yet, lines still to check, books being read. Tap one to go on where you were.
- **Finished:** what you copied, saved or made files of. Open it again to make another format.

The bin beside an entry deletes it: a photo with its text, a book with the files kept inside the app. Files you saved
or shared elsewhere stay.

## 4. Read

<img src="images/en/02-read.png" width="260" alt="A book page opened at the Read step">

- **Read page** reads the whole page line by line, in reading order: columns from right to left, footnotes last.
- Or **drag over the page** to select the lines you want, and tap **Read selection**. A few lines to a paragraph works best.

Pinch with two fingers to zoom and move the page; drag with one finger to select. Drag a corner of the box to adjust it.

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

No internet on this phone? Download `ketab-book-models-….zip` from the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases)
on another one, copy it over and tap **From a file**. **Delete models** in Settings frees the space; you can download them again
later.

### While it is read

<img src="images/en/06-book-read.png" width="260" alt="A book being read: the progress, and a tile for each page">

You see the page it is on and about how long is left. Each page has a tile: blue is read, **yellow** has lines to check.

- **Check now** starts checking the pages read so far, while the rest is being read.
- **Stop** stops after the current page. **Continue** goes on from there, also after you close the app or restart the
  phone.

The book is read in the background, with its progress in a notification: you can use other apps or turn the screen off.
The app asks once to show notifications.

### Check a book

<img src="images/en/07-book-check.png" width="260" alt="Checking a book: page tiles, the page, and one line to confirm">

Checking works as for one page, with the page tiles at the top. Tap a tile to go to that page. You don't have to do it in one go:
your answers are saved at once.

### Make the files

<img src="images/en/08-book-export.png" width="260" alt="The files of a book: formats to tick, and the files made">

Tick the formats you want and tap **Make … files**:

| format | file | for |
|---|---|---|
| Word document | `book.docx` | editing, in Word or LibreOffice |
| EPUB e-book | `book.epub` | e-book readers, with a table of contents |
| Searchable PDF | `searchable.pdf` | the pages as they are, with the text behind them to search and copy |
| Markdown | `book.md` | notes and web pages |
| Plain text | `book.txt` | anything else |

Your corrections go into every file. Headings, couplets, footnotes, tables and pictures are kept where the format allows; page
headers and page numbers are left out.

Each file has three buttons: **open** it in another app, **share** it, or **save** it to a folder you choose. The files
stay inside the app until you save them or delete the book.

You can come back later, correct more lines or tick another format, and make the files again. Making a file again replaces
the earlier one, so save a file you edited yourself under another name.

## 8. Settings and updates

<img src="images/en/09-settings.png" width="260" alt="Settings, with App updates and Model updates">

- **Language:** Farsi or English. On Android 13 and later you can also set it under *Settings → Apps → Ketab OCR → Language*.
- **Theme:** the same as the phone (**System**), light or dark. **Wallpaper colours** (Android 12 and later) uses your
  wallpaper's colours instead of Ketab's blue.
- **Keep recent documents:** what you open stays on the phone so you can come back to it. When off, a document is removed
  when you close it. **Delete all recent documents** frees the space they use.
- **Book models:** download them, install them from a file, or delete them.
- **Help:** short instructions, a link to this manual and, if the app ever closed by itself, a crash report to copy.
- **About and licences:** the credits, the versions and the open-source licences.

<img src="images/en/11-dark.png" width="260" alt="The Check step in the dark theme">

### App updates

The app can tell you when a new version is out:

1. In **Settings → App updates**, tap **Check for a new version**. Or turn on **Check once a week**, and the app looks by
   itself and shows a new version on the first screen (this is off at first).
2. If there is a new version, the app shows what is new and its size. **Download** gets it; **Later** hides the offer.
3. The app checks the file (its size and SHA-256, and that it is signed with the same key), then tap **Install**. Android
   asks for your permission; the first time it also asks you to allow installs from Ketab OCR.
4. Your documents, books, models and settings stay.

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

- **Select only the text.** Pictures, rules, page edges and the next column can confuse the reader.
- **Photograph straight on.** Hold the phone parallel to the page, with the text level. Tilted lines read worse.
- **Light and focus.** Use even light without shadow or glare. Tap the camera screen to focus, and make sure the
  letters are sharp.
- **Get close enough.** Text should fill most of the photo's width. Small text in a large photo loses detail.
- **Screenshots and scans** read very well, white text on a dark background included.
- If one line comes out wrong, select just that line and read it again.
- **For books,** a PDF made from a good scan (200–300 dpi) gives the best result. Try a few pages first (for example
  `1-10`) to see how the book comes out before converting all of it.

## 10. Limits

- Printed text only. Handwriting and calligraphy (nastaliq) are not supported.
- In books, formulas come out as pictures, and text inside pictures is not read (except pictures made mostly of text
  lines, such as charts of labelled boxes). Tables printed over a photo or a large watermark can split cells wrongly.
- The reader is sometimes wrong and sure of it, so checking the yellow lines does not catch every mistake.
- Large images are scaled down to 2400 pixels on the longest side before reading. PDF pages are drawn at 200 dpi, at
  most 2200 pixels on the longest side; the searchable PDF keeps the pages at that resolution.
- Reading a book needs memory: on phones with little memory, close other apps while a book is read.
- PDFs protected with a password can't be opened.

## 11. Privacy

- Reading, checking and making files run on your phone. Nothing you open, read or correct is uploaded.
- The app uses the internet only when you ask: to download the book models (from GitHub, or from Hugging Face if GitHub fails), and to
  check for updates. That check gets the list of versions and models from GitHub (or Hugging Face), and a new model from Hugging Face. If you
  turn on a weekly check, it does this by itself once a week. Nothing about you or your files is sent.
- The app sees only the files you pick or share with it. Photos taken in the app are not saved in your gallery.
- Documents, books and corrections are stored inside the app on your phone. Delete them in the app, or uninstall the app to
  remove everything.

## 12. FAQ and troubleshooting

**Does the app need the internet?** Only to download the book models, once, and to check for updates\. Reading photos and
single PDF pages works offline from the first start, and so does reading books once the models are installed.

**"This image could not be opened."** The file may not be an image, or the app that shared it didn't give access.
Save the image to your gallery first and use **Choose image**.

**"This PDF could not be opened."** or **"This file could not be opened as a PDF."** The file may be damaged or
protected with a password. Check that it opens in a PDF reader; a protected PDF has to be saved without its password
first.

**"No text was found."** Select a smaller part around the text, or take a sharper photo.

**The text has mistakes.** Select a smaller area that holds only text, or take a sharper, straighter photo (see
[tips](#9-tips-for-good-results)). If a clear printed line still reads wrong, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose) with the image. Bad readings help the model's
author improve it.

**The lines come out in the wrong order or merged.** Select one column at a time. On a tightly set page, select fewer
lines.

**The model download fails.** Check the internet connection and tap **Try again**. If it keeps failing, download
`ketab-book-models-….zip` from the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases) on any device,
copy it to the phone and use **From a file**.

**Reading a book failed.** Tap **Continue**: it goes on from the last page. If it fails again on the same book, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose).

**Reading a book is slow or stops when the screen is off.** Allow notifications for the app, and on some phones turn
off battery optimisation for Ketab OCR (*Settings → Apps → Ketab OCR → Battery*). A stopped book goes on from
its last page when you tap **Continue**.

**Open says no app can open the file.** Install a reader for that format (an e-book reader for EPUB, a word
processor for Word), or use **Save** or **Share** instead.

**Android blocks the install.** Allow installs from the app you used to open the APK (step 3 of
[Install](#1-install)). If you see *App not installed*, you may have the wrong APK for your phone: try `arm64-v8a`, or
`armeabi-v7a` on an old phone.

**How do I uninstall?** Press and hold the app icon → **Uninstall**. This removes the app, its documents,
books and models.

**The app closed by itself.** Start it again and open **Settings → Help**: under **If the app closes unexpectedly**, tap **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. On Android 11 and later the report also says why the system ended the app, for example too little memory during a long book.

## Credits and licence

The Ketab OCR models and the original pipeline are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under
Apache-2.0: [project](https://github.com/iw4p/ketab-ocr) ·
[models](https://huggingface.co/iw4p/ketab-ocr) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). Third-party
licences are listed in Settings → About and licences and in [NOTICE](../../../NOTICE).
