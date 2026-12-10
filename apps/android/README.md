# Ketab OCR for Android

Reads printed Persian text from photos, scans, screenshots and PDFs, and converts whole PDF books to searchable PDF, Word, EPUB, Markdown and text, on the phone. Kotlin + Jetpack Compose, with
ONNX Runtime and OpenCV running the [Ketab OCR](https://github.com/iw4p/ketab-ocr) models by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)).

<p align="center">
  <img src="../../docs/manuals/android/images/en/02-select.png" width="220" alt="Selecting a paragraph">
  <img src="../../docs/manuals/android/images/en/03-result.png" width="220" alt="The text read from it">
  <img src="../../docs/manuals/android/images/fa/09-done.png" width="220" alt="A converted book in the Farsi interface">
</p>

- **Use it:** download the APK from [Releases](https://github.com/saeid-h/ketab-ocr-apps/releases) (tags `android-v*`)
  and follow the manual: [English](../../docs/manuals/android/en.md) · [فارسی](../../docs/manuals/android/fa.md).
- **Android 9 (API 28) or newer.** About 55 MB per ABI; the models are 28 MB of that.
- Images, books and text never leave the phone. The internet is used only to download the book models (195 MB),
  when the user asks: from the GitHub release, or from Hugging Face if that fails ([ADR 0006](../../docs/decisions/0006-book-model-pack-on-release.md)).

## Modules

| module | what |
|---|---|
| `ocr-core` | Android library: the Kotlin port of ketab-ocr's reader pipeline (gray, contrast, line finder, crops, batching, CTC, bidi; spec: [pipeline-spec.md](../../docs/pipeline-spec.md)) and of its book pipeline (`core/book`: layout, roles, reading order, couplets, tables, book rules, and the EPUB, Word, Markdown and searchable-PDF writers) |
| `app` | the Compose app: Read, Books and Settings tabs; picker, camera, share target, PDFs, selection, recent documents; the book-model download and the background book conversion (WorkManager); Help/About; English/Farsi |

The pinned models (`models/models.lock.json`) are copied from `models/.cache` into the APK's assets at build time.

## Build and test

```bash
uv run scripts/fetch_models.py                 # from the repository root, once
cd apps/android
./gradlew :ocr-core:testDebugUnitTest          # JVM unit tests
./gradlew :ocr-core:connectedDebugAndroidTest  # golden tests vs. the Python reference (phone or emulator)
./gradlew :app:installDebug
```

Details: [development](../../docs/development.md) · [testing](../../docs/testing.md) ·
[releasing](../../docs/releasing.md) · [architecture](../../docs/architecture.md).
