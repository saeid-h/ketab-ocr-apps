# Ketab OCR for Android: user manual

[فارسی](fa.md) · Version 0.2 · Android 9 or newer

Ketab OCR reads printed Persian text from photos, scans, screenshots and PDFs, and converts whole PDF books into a
searchable PDF, a Word document, an EPUB or text. Everything runs on your phone: your images, books and text are never
uploaded. The internet is used only to download the book models and model updates, and only when you ask.

<p align="center"><img src="images/en/demo.gif" width="300" alt="Demo: a page of the test book opened, a paragraph selected and read, then the whole page"></p>

The text reader and the book pipeline are [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)). This app is a native Android port of his pipeline and gives the same results as his
Python package. See [credits](../../credits.md).

## Contents

1. [Install](#1-install)
2. [The app at a glance](#2-the-app-at-a-glance)
3. [Read text from a photo or image](#3-read-text-from-a-photo-or-image)
4. [The text](#4-the-text)
5. [PDFs](#5-pdfs)
6. [Recent documents](#6-recent-documents)
7. [Convert a book](#7-convert-a-book)
8. [Settings](#8-settings)
9. [Help and About](#9-help-and-about)
10. [Tips for good results](#10-tips-for-good-results)
11. [Limits](#11-limits)
12. [Privacy](#12-privacy)
13. [FAQ and troubleshooting](#13-faq-and-troubleshooting)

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

   You don't need `ketab-book-models-….zip`: the app downloads it when you first convert a book.
3. Open the downloaded file. Android asks you to allow installs from this source (your browser or file manager):
   tap **Settings**, turn on **Allow from this source**, go back and tap **Install**.
4. Open **Ketab OCR** from your app list. A short introduction shows on the first start.

To check the download, compare its SHA-256 with `SHA256SUMS.txt` in the same release.

To update, install the newer APK over the old one. Your documents, books and models are kept.

## 2. The app at a glance

The app has three tabs at the bottom:

- **Read:** take a photo, choose an image or open a PDF, then read all of it or the part you select.
- **Books:** convert a whole PDF book, with its headings, poems, footnotes, tables and pictures.
- **Settings:** language, theme, privacy and storage, the book models, help and about.

The **?** at the top right opens the help screen from every tab.

## 3. Read text from a photo or image

<img src="images/en/01-home.png" width="260" align="right" alt="The Read tab with Take photo, Choose image and Open PDF, and the Recent list">

On the **Read** tab:

- **Take photo** opens the camera. The photo goes straight to Ketab OCR and isn't saved in your gallery.
- **Choose image** opens the system photo picker. The app sees only the image you pick, not your other photos.
- **Open PDF** opens a PDF (see [PDFs](#5-pdfs)).

You can also share an image or a PDF to **Ketab OCR** from your gallery, a file manager, a browser or a messaging app,
or choose **Open with → Ketab OCR**.

<br clear="right">

<img src="images/en/02-select.png" width="260" align="right" alt="A paragraph selected on a book page">

The image opens on its own screen.

- **Pinch** with two fingers to zoom, and move the image with two fingers.
- **Drag with one finger** to select the text you want: a box shows the selection and the rest is dimmed. Drag a
  corner of the box to adjust it.
- **Read selection** reads what is in the box, as one paragraph.
- **Whole page** (or **Read page** when nothing is selected) reads the whole image line by line, in reading order:
  columns from right to left.

A selection from a few lines up to a paragraph gives the most exact text. On a page with columns, select one column
at a time, or use **Whole page**.

<br clear="right">

<img src="images/en/03-result.png" width="260" align="right" alt="The page after reading, with the text card under it">

After reading:

- Each line read is outlined on the page. **Red** lines are ones the reader is less sure of (under 85%): check them.
- **Tap a line** on the page to copy just that line.
- The card under the page shows the start of the text, the number of lines, the average confidence and the time it
  took. Tap **Text** to open all of it.
- **Copy** and **Share** at the top act on all of the text.

<br clear="right">

## 4. The text

<img src="images/en/04-text.png" width="260" align="right" alt="The text sheet with Copy, Share and Save">

**Text** opens the full text, right to left, one line per printed line.

- You can **correct** the text right there. Your changes are kept with the page.
- **Copy** puts it on the clipboard, **Share** sends it to another app, **Save** writes it to a `.txt` file wherever
  you choose.
- **Confidence** is how sure the reader is, on average. At 90% or more the text is usually exact.

The reader copies the page as it is printed: old spellings stay as printed (for example `میدادم` without a half-space),
and so do vowel marks such as `حقّ`.

<br clear="right">

## 5. PDFs

<img src="images/en/05-pdf.png" width="260" align="right" alt="A PDF page with the strip of pages under it">

**Open PDF** opens the system file picker. Pick a PDF; if the list is empty, tap **☰** at the top left and choose
**Downloads** or another folder or cloud drive.

- The title bar shows the page you are on. Tap a page in the **strip** under the page to go to it.
- Select and read a page as you would a photo. **Read page** reads the whole page line by line, in reading order.
- The text read on each page is kept with that page.

To convert many pages, or a whole book, into one document, use the **Books** tab instead.

<br clear="right">

## 6. Recent documents

The images and PDFs you open are listed under **Recent** on the Read tab, newest first, with the start of their text.
Tap one to open it again with its text; the **⋮** menu deletes it.

Recent documents stay on your phone only. To stop keeping them, or to delete all of them, see [Settings](#8-settings).

## 7. Convert a book

The **Books** tab converts a PDF book, or chosen pages of it, into the formats you pick:

| Format | What you get |
|---|---|
| Searchable PDF | The page images with an invisible text layer: search, select and copy text in any PDF reader. |
| Word document | A `.docx` with right-to-left paragraphs, headings (Word's navigation pane), tables, poems and pictures. |
| EPUB e-book | An e-book with a table of contents, for e-book readers. |
| Markdown | Text with headings, tables and footnotes marked up. |
| Plain text | Just the text. |

The book reader finds the page's layout: headings, body text, poems (couplets side by side), footnotes, tables,
pictures and their captions, running headers and page numbers. It puts the lines in reading order and builds a table
of contents from the headings.

### The book models

<img src="images/en/06-models.png" width="260" align="right" alt="The Books tab before the book models are installed">

Book mode needs extra models (195 MB). They are not inside the app, to keep the app small.

- **Download** shows a note first, then downloads them from this app's GitHub release page. If that fails, the app
  downloads the same files from the models' home on Hugging Face (`huggingface.co/iw4p/ketab-ocr`). Wi-Fi is
  recommended. You can cancel and download again later.
- **From a file** installs them from `ketab-book-models-….zip`, if you downloaded it from the release page yourself
  (for example on a computer) and copied it to the phone.

Every file is checked before it is used. A damaged or incomplete download is refused, so you can simply try again.
You can delete the models with **Delete models**, here or in Settings.

<br clear="right">

### Start a conversion

<img src="images/en/07-setup.png" width="260" align="right" alt="Setting up a conversion: title, pages and formats">

1. Tap **Choose a PDF book** and pick the PDF.
2. Check the **Book title**. It is used for the files and inside them.
3. **Pages:** leave it empty for the whole book, or write the pages you want, such as `1-20, 25`. Persian digits work
   too. Under the box you see how many pages that is.
4. Under **Make**, tick the formats you want.
5. Tap **Start**.

The first time, Android 13 and later ask whether the app may show notifications. Allow it to see the progress outside
the app; the conversion also works without it.

<br clear="right">

### While it runs

<img src="images/en/08-running.png" width="260" align="right" alt="A book being converted, with the page it is on and the time left">

The book's card shows the page it is on and about how long is left. The conversion goes on in the background with a
notification, also when you leave the app or turn off the screen. A page takes a few seconds, depending on the phone:
a 300-page book can take 15 minutes or more.

- **Stop** stops after the current page. Every page read so far is kept.
- **Continue** goes on from where it stopped. If the phone restarts or the app is closed, the conversion goes on from
  its last page too.
- If you start another book, it waits until the one before it is done.

<br clear="right">

### The finished book

<img src="images/en/09-done.png" width="260" align="right" alt="A finished book with its files">

Each format you chose has three buttons:

- **Open** opens the file in an app that reads it (a PDF reader, Word, an e-book reader).
- **Share** sends it to another app.
- **Save** copies it to a folder you choose, such as Downloads or a cloud drive.

The 🗑 button deletes the book and its files from the app. Save the files you want to keep first.

<br clear="right">

## 8. Settings

<img src="images/en/10-settings.png" width="260" align="right" alt="The Settings tab">

- **Language:** Persian or English. The app starts in Persian. On Android 13 and later you can also set it under
  *Settings → Apps → Ketab OCR → Language*.
- **Theme:** light, dark, or the same as the phone (**System**).
- **Wallpaper colours** (Android 12 and later): use your wallpaper's colours instead of Ketab's teal and amber.
- **Keep recent documents:** when off, a document is removed when you close it.
- **Delete all recent documents** frees the space they use (shown on the button).
- **Book models:** the same card as on the Books tab: download, install from a file, or delete.
- **Help** and **About**.

<br clear="right">

## 9. Help and About

<img src="images/en/11-help.png" width="200" align="right" alt="Help screen">
<img src="images/en/12-about.png" width="200" align="right" alt="About screen">

- **Help** gives short instructions and tips, a link to this manual and, if the app has ever closed by itself, a
  crash report to copy ([FAQ](#13-faq-and-troubleshooting)).
- **About** shows the credits, the privacy note, the versions of the app, the reader and the models, and the
  open-source licences.

<br clear="right">

### Model updates

The app reads with the models of the Ketab OCR release it was made for. When Nima Akbarzadeh publishes a better reader,
the app can move to it without a new app version:

1. In **Help → Model updates**, tap **Check for model updates**. The app downloads a short list from this app's
   releases on GitHub (or, if that fails, from Hugging Face).
2. If there is a newer model, the app says which one and how many MB it is, and asks. Tap **Download**.
3. The new files are downloaded and checked, and the new reader is tested on a few sample lines. Only if it passes does
   the app switch to it. If anything goes wrong, the current model stays.

**Check once a week** makes the app look by itself when you open it (it is off at first). **Use the built-in model**
goes back to the models the app came with. If an updated model ever fails to load, or the app crashes twice in a row
with it, the app goes back to the built-in model by itself and says so in this section. If the update changed a book
model and you download the book models later, the changed one comes from Hugging Face with them.

## 10. Tips for good results

- **Select only the text.** Pictures, rules, page edges and the next column can confuse the reader.
- **Photograph straight on.** Hold the phone parallel to the page, with the text level. Tilted lines read worse.
- **Light and focus.** Use even light without shadow or glare. Tap the camera screen to focus, and make sure the
  letters are sharp.
- **Get close enough.** Text should fill most of the photo's width. Small text in a large photo loses detail.
- **Screenshots and scans** read very well, white text on a dark background included.
- If one line comes out wrong, select just that line and read it again.
- **For books,** a PDF made from a good scan (200–300 dpi) gives the best result. Try a few pages first (for example
  `1-10`) to see how the book comes out before converting all of it.

## 11. Limits

- Printed text only. Handwriting and calligraphy (nastaliq) are not supported.
- In books, formulas come out as pictures, and text inside pictures is not read (except pictures made mostly of text
  lines, such as charts of labelled boxes). Tables printed over a photo or a large watermark can split cells wrongly.
- On the Read tab, a PDF is read one page at a time. Use the Books tab for many pages.
- Large images are scaled down to 2400 pixels on the longest side before reading. PDF pages are drawn at 200 dpi, at
  most 2200 pixels on the longest side; the searchable PDF keeps the pages at that resolution.
- Book conversion needs memory: on phones with little memory, close other apps while a book converts.
- PDFs protected with a password can't be opened.

## 12. Privacy

- Reading and converting run on your phone. Nothing you open, read or convert is uploaded.
- The app uses the internet only to download the book models, when you tap **Download**: from GitHub, or from Hugging
  Face if GitHub fails; and, when you check for model updates, the list of models from GitHub (or Hugging Face) and the
  new model from Hugging Face. Nothing about you or your files is sent.
- The app sees only the files you pick or share with it. Photos taken in the app are not saved in your gallery.
- Recent documents and converted books are stored inside the app on your phone. Delete them in the app, or uninstall
  the app to remove everything.

## 13. FAQ and troubleshooting

**Does the app need the internet?** Only to download the book models, once, and model updates if you check for them. Reading photos and PDFs works offline
from the first start, and so does converting books once the models are installed.

**"This image could not be opened."** The file may not be an image, or the app that shared it didn't give access.
Save the image to your gallery first and use **Choose image**.

**"This PDF could not be opened."** or **"This file could not be opened as a PDF."** The file may be damaged or
protected with a password. Check that it opens in a PDF reader; a protected PDF has to be saved without its password
first.

**"No text was found."** Select a smaller part around the text, or take a sharper photo.

**The text has mistakes.** Select a smaller area that holds only text, or take a sharper, straighter photo (see
[tips](#10-tips-for-good-results)). If a clear printed line still reads wrong, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose) with the image. Bad readings help the model's
author improve it.

**The lines come out in the wrong order or merged.** Select one column at a time. On a tightly set page, select fewer
lines.

**The model download fails.** Check the internet connection and tap **Try again**. If it keeps failing, download
`ketab-book-models-….zip` from the [releases page](https://github.com/saeid-h/ketab-ocr-apps/releases) on any device,
copy it to the phone and use **From a file**.

**A conversion failed.** Tap **Continue**: it goes on from the last page. If it fails again on the same book, please
[report it](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose).

**The conversion is slow or stops when the screen is off.** Allow notifications for the app, and on some phones turn
off battery optimisation for Ketab OCR (*Settings → Apps → Ketab OCR → Battery*). A stopped conversion goes on from
its last page when you tap **Continue**.

**Open says no app can open the file.** Install a reader for that format (an e-book reader for EPUB, a word
processor for Word), or use **Save** or **Share** instead.

**Android blocks the install.** Allow installs from the app you used to open the APK (step 3 of
[Install](#1-install)). If you see *App not installed*, you may have the wrong APK for your phone: try `arm64-v8a`, or
`armeabi-v7a` on an old phone.

**How do I uninstall?** Press and hold the app icon → **Uninstall**. This removes the app, its recent documents,
converted books and models.

**The app closed by itself.** Start it again and open **Help** (the **?** at the top of the Read tab): under **If the app closes unexpectedly**, tap or click **Copy crash report** and paste it into a [new issue](https://github.com/saeid-h/ketab-ocr-apps/issues/new/choose), with what you were doing (for example, which page of how long a book). The report holds no text or images you read. On Android 11 and later the report also says why the system ended the app, for example too little memory during a long book.

## Credits and licence

The Ketab OCR models and the original pipeline are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under
Apache-2.0: [project](https://github.com/iw4p/ketab-ocr) ·
[models](https://huggingface.co/iw4p/ketab-ocr) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-ocr-apps](https://github.com/saeid-h/ketab-ocr-apps). Third-party
licences are listed on the About screen and in [NOTICE](../../../NOTICE).
