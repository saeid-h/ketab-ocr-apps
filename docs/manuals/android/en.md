# Ketab OCR for Android: user manual

[فارسی](fa.md) · Version 0.1 · Android 9 or newer

Ketab OCR reads printed Persian text from photos, scans and screenshots and turns it into text you can copy, edit and
share. Everything runs on your phone. The app has no internet permission, so your images and text never leave the
device.

The text reader is [Ketab OCR](https://github.com/iw4p/ketab-ocr) by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)). This app is a native Android port of his pipeline and gives the same text as his
Python package. See [credits](../../credits.md).

## Contents

1. [Install](#1-install)
2. [Read text from an image](#2-read-text-from-an-image)
3. [Select part of the image](#3-select-part-of-the-image)
4. [The result](#4-the-result)
5. [PDFs and other ways to open an image](#5-pdfs-and-other-ways-to-open-an-image)
6. [Language, help and about](#6-language-help-and-about)
7. [Tips for good results](#7-tips-for-good-results)
8. [Limits](#8-limits)
9. [FAQ and troubleshooting](#9-faq-and-troubleshooting)

## 1. Install

The app is not in Google Play yet. Install it from GitHub:

1. On your phone, open the [releases page](https://github.com/saeid-h/ketab-apps/releases) and find the newest
   **Android** release (its tag starts with `android-v`).
2. Download the APK that matches your phone:

   | File | Phones |
   |---|---|
   | `ketab-ocr-android-<version>-arm64-v8a.apk` | Almost every phone from 2017 on. **Pick this one if you are unsure.** |
   | `ketab-ocr-android-<version>-armeabi-v7a.apk` | Older 32-bit phones |
   | `ketab-ocr-android-<version>-x86_64.apk` | Emulators and some Chromebooks |

3. Open the downloaded file. Android asks you to allow installs from this source (your browser or file manager):
   tap **Settings**, turn on **Allow from this source**, go back and tap **Install**.
4. Open **Ketab OCR** from your app list.

To check the download, compare its SHA-256 with `SHA256SUMS.txt` in the same release.

To update, install the newer APK over the old one. Uninstalling isn't needed.

## 2. Read text from an image

<img src="images/en/01-home.png" width="260" align="right" alt="Home screen with Choose image and Take photo buttons">

1. Tap **Choose image**.
2. The system photo picker opens. Pick a photo, scan or screenshot that has Persian text.

The app doesn't ask for access to all your photos. The system picker gives it only the one image you choose.

<br clear="right">

<img src="images/en/02-picker.png" width="260" align="right" alt="The system photo picker">

The image opens on the main screen. You can now read all of it, or select a part first (next section).

- **Read** reads the selection, or the whole image if nothing is selected.
- **Whole image** always reads the whole image and ignores the selection.
- **New image** and **Take photo** replace the image.

<br clear="right">

## 3. Select part of the image

<img src="images/en/03-select.png" width="260" align="right" alt="A paragraph selected on a newspaper page">

Most photos contain more than the text you want: pictures, page edges, a second column. You get the best result
when you select only the text:

1. Put your finger at one corner of the text.
2. Drag to the opposite corner. A box shows the selection and the rest of the image is dimmed.
3. Tap **Read**.

To start again, drag a new box. To clear the selection, tap the image once.

A selection from a few lines up to a paragraph works best. On a page with two columns, select one column at a time.

<br clear="right">

## 4. The result

<img src="images/en/04-result.png" width="260" align="right" alt="The text read from the selected paragraph">

The text appears under the image. The screen scrolls down to it for you.

- **Confidence** shows how sure the reader is, on average. At 90% or more the text is usually exact. When it falls below
  85%, the app shows a warning: check the text, or select a smaller and sharper part.
- **Lines** is the number of text lines found.
- The time is how long the reading took on your phone.

The text is right-to-left, one line per printed line. Press and hold it to select part of the text.

- **Copy** puts all of the text on the clipboard.
- **Share** sends it to another app (notes, messages, email …).

The reader copies the page as it is printed. Old spelling stays the way it was printed (for example `میدادم` without a
half-space), and so do vowel marks such as `حقّ`.

<br clear="right">

## 5. PDFs and other ways to open an image

<img src="images/en/07-pdf.png" width="240" align="right" alt="A PDF page with the page bar">

- **Open PDF:** opens the system file picker. Pick a PDF; if the list is empty, tap **☰** at the top left and choose
  **Downloads** or another folder or cloud drive. The PDF opens on page 1. Use the page bar above the page (the arrows
  or the slider) to go to the page you want, then select and read it as you would a photo. **Whole image** reads the
  whole page.
- **Take photo:** opens the camera. The photo goes straight to Ketab OCR and isn't saved in your gallery.
- **Share or "Open with":** in your gallery, a file manager, a PDF reader, a messaging app or a browser, share an image
  or a PDF and choose **Ketab OCR**, or choose **Open with → Ketab OCR**. It opens in the app, ready to read.

The app reads only the file you pick or share; it has no access to your other files.

<br clear="right">

## 6. Language, help and about

<img src="images/en/05-help.png" width="200" align="right" alt="Help screen">
<img src="images/en/06-about.png" width="200" align="right" alt="About screen">

The three buttons at the top:

- **Language (文A)** switches the app between Persian and English. The app starts in Persian; the language you
  choose is kept. On Android 13 and later, you can also set it under
  *Settings → Apps → Ketab OCR → Language*.
- **Help (?)** gives short instructions and a link to this manual.
- **About (i)** shows the credits, the privacy note, the versions of the app and the model, and the open-source licences.

<br clear="right">

## 7. Tips for good results

- **Select only the text.** Pictures, rules, page edges and the next column can confuse the reader.
- **Photograph straight on.** Hold the phone parallel to the page, with the text level. Tilted lines read worse.
- **Light and focus.** Use even light without shadow or glare. Tap the camera screen to focus, and make sure the
  letters are sharp.
- **Get close enough.** Text should fill most of the photo's width. Small text in a large photo loses detail.
- **Screenshots and scans** read very well, white text on a dark background included.
- If one line comes out wrong, select just that line and read it again.

## 8. Limits

- Printed text only. Handwriting and calligraphy (nastaliq) are not supported.
- This version reads lines and paragraphs, and a PDF one page at a time. It doesn't work out the layout of a full page
  (columns, headings, tables) and doesn't convert whole PDF books. Both are planned: see the
  [roadmap](../../../ROADMAP.md).
- Large images are scaled down to 2400 pixels on the longest side before reading. PDF pages are drawn at 200 dpi, at
  most 2200 pixels on the longest side.
- PDFs protected with a password can't be opened.

## 9. FAQ and troubleshooting

**Does the app need the internet?** No. The models are inside the app, and the app has no internet permission.

**Is my data sent anywhere?** No. Images and text stay on your phone, and the app keeps no history.

**"This image could not be opened."** The file may not be an image, or the app that shared it didn't give access.
Save the image to your gallery first and use **Choose image**.

**"This PDF could not be opened."** The file may be damaged or protected with a password. Check that it opens in a PDF
reader; a protected PDF has to be saved without its password first.

**The text has mistakes.** Select a smaller area that holds only text, or take a sharper, straighter photo (see
[tips](#7-tips-for-good-results)). If a clear printed line still reads wrong, please
[report it](https://github.com/saeid-h/ketab-apps/issues/new/choose) with the image. Bad readings help the model's
author improve it.

**The lines come out in the wrong order or merged.** Select one column at a time. On a tightly set page, select fewer
lines.

**Android blocks the install.** Allow installs from the app you used to open the APK (step 3 of
[Install](#1-install)). If you see *App not installed*, you may have the wrong APK for your phone: try `arm64-v8a`, or
`armeabi-v7a` on an old phone.

**How do I uninstall?** Press and hold the app icon → **Uninstall**.

## Credits and licence

The Ketab OCR models and the original pipeline are by Nima Akbarzadeh ([@iw4p](https://github.com/iw4p)) under
Apache-2.0: [project](https://github.com/iw4p/ketab-ocr) ·
[models](https://huggingface.co/iw4p/ketab-ocr) ·
[article](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7). Thank you for making them and
sharing them.

This app is MIT licensed: [github.com/saeid-h/ketab-apps](https://github.com/saeid-h/ketab-apps). Third-party
licences are listed on the About screen and in [NOTICE](../../../NOTICE).
