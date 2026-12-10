# Ketab OCR for Android

Reads printed Persian text from photos, scans and screenshots, offline, on the phone. Kotlin + Jetpack Compose, with
ONNX Runtime and OpenCV running the [Ketab OCR](https://github.com/iw4p/ketab-ocr) models by Nima Akbarzadeh
([@iw4p](https://github.com/iw4p)).

<p align="center">
  <img src="../../docs/manuals/android/images/en/03-select.png" width="220" alt="Selecting a paragraph">
  <img src="../../docs/manuals/android/images/en/04-result.png" width="220" alt="The text read from it">
  <img src="../../docs/manuals/android/images/fa/04-result.png" width="220" alt="The same in the Farsi interface">
</p>

- **Use it:** download the APK from [Releases](https://github.com/saeid-h/ketab-apps/releases) (tags `android-v*`)
  and follow the manual: [English](../../docs/manuals/android/en.md) · [فارسی](../../docs/manuals/android/fa.md).
- **Android 9 (API 28) or newer.** About 55 MB per ABI; the models are 28 MB of that.
- No internet permission: images and text never leave the phone.

## Modules

| module | what |
|---|---|
| `ocr-core` | Android library: the Kotlin port of ketab-ocr's reader pipeline (gray, contrast, line finder, crops, batching, CTC, bidi). Spec: [pipeline-spec.md](../../docs/pipeline-spec.md) |
| `app` | the Compose app: picker, camera, share target, selection, result, Help/About, English/Farsi |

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
