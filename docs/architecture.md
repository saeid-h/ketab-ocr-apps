# Architecture

## The repository

```
ketab-ocr-apps/
├─ upstream/ketab-ocr      the original project, a git submodule pinned to a release tag (v1.8.1)
├─ models/
│  ├─ models.lock.json     Hugging Face repo + commit, the files apps use, their sizes and sha256
│  └─ .cache/              the downloaded files (git-ignored), filled by scripts/fetch_models.py
├─ samples/                shared test images, ground truth, the reference's outputs (MANIFEST.md)
├─ scripts/                fetch_models.py · make_golden.py (+ .lock) · bump_upstream.py · render_synthetic.swift
├─ apps/
│  ├─ android/             Phase 1: Gradle project (modules ocr-core, app)
│  ├─ windows/             Phase 2
│  ├─ python/              Phase 3
│  ├─ macos/               Phase 4
│  └─ ios/                 Phase 5
├─ docs/                   this documentation, ADRs and the user manuals
└─ .github/                CI and release workflows per app, issue and PR templates
```

Apps never share code with each other: each is native to its platform. What they share is a **contract**:

1. the same model files (`models.lock.json`),
2. the same algorithm ([pipeline-spec.md](pipeline-spec.md)),
3. the same samples and expected results at every step ([testing.md](testing.md)).

The Python package `ketab-ocr`, pinned in `scripts/make_golden.py` and its lock file, produces the expected results.
When upstream releases, one script moves all three ([upstream-updates.md](upstream-updates.md)).

```
            ketab-ocr (PyPI, pinned)          Hugging Face iw4p/ketab-ocr (pinned revision)
                     │                                      │
     scripts/make_golden.py                    scripts/fetch_models.py
                     │                                      │
          samples/expected + golden  ◄──── compared ────►  apps/* (bundle the models)
```

## Android app (`apps/android`)

| module | what | tests |
|---|---|---|
| `ocr-core` | Android library: the Kotlin port of the pipeline. `KetabOcr` (reader, batching, CTC), `LineFinder` (DBNet + Clipper offset), `Preprocess` (OpenCV steps), `Lines` (bands, rows), `Bidi`, `Ctc` | JVM unit tests (`src/test`: bidi against every reference string, bands, CTC, Clipper); device tests (`src/androidTest/GoldenTest`: every step of every sample) |
| `app` | Jetpack Compose UI: Open, Read, Check, Export ([ADR 0012](decisions/0012-proofread-design.md)); pick / photograph / receive a shared image or PDF, drag to select; documents; books read in the background; settings, help, model and app updates; English and Farsi | built in CI; manual screenshots |

- **Runtime**: ONNX Runtime for Android and OpenCV for Android, the same versions as the Python reference uses
  (ONNX Runtime 1.32.0, OpenCV 5.1.0) so the golden tests can compare pixels.
- **Models**: the Gradle task `copyModels` copies `models/v10.onnx` and `book/lines.onnx` from `models/.cache` into the
  APK's assets. They are loaded once, in the background, when the app starts.
- **Threads**: decoding on `Dispatchers.IO`, reading on `Dispatchers.Default`; the UI shows progress.
- **Images**: decoded with `ImageDecoder` (EXIF rotation applied), scaled to at most 2400 px on the long side.
- **Privacy**: the internet permission is used only when the user asks, for the book model pack
  ([ADR 0006](decisions/0006-book-model-pack-on-release.md)) and for model and app updates
  ([0011](decisions/0011-model-updates.md), [0013](decisions/0013-app-updates.md)). Camera photos go to the app's cache through a `FileProvider`.
- **Books**: `ocr-core/book` is the Kotlin port of ketab-ocr's book pipeline, checked against the Python output by
  `BookGoldenTest`. Conversions run one at a time in a WorkManager worker with a foreground notification; every
  analysed page is saved, with the reader's confidence in each line, so a stopped or killed conversion goes on from its last page.
  Corrections are saved beside it, and the files are made from the saved pages whenever the user asks. ONNX Runtime sessions run
  without the memory arena and pre-packing, which halves the memory a conversion needs.
- **APKs**: one per ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`), R8-shrunk, native libraries compressed; about 55 MB
  for arm64, of which 28 MB are the models.

## Windows app

| part | what |
|---|---|
| `apps/windows/src/Ketab.Core` | the port: reader, line finder, bidi, page reading and book mode (layout, rules, footnotes, couplets, tables, exports), C# / .NET 10 with `Microsoft.ML.OnnxRuntime`, OpenCvSharp5 (OpenCV 5.1, [ADR 0005](decisions/0005-opencv-for-ports.md)) and PDFium for PDF pages (as pypdfium2 renders them) |
| `apps/windows/src/Ketab.App` | the interface: Avalonia ([ADR 0007](decisions/0007-avalonia-for-windows.md)), the four steps ([ADR 0012](decisions/0012-proofread-design.md)), settings, English and Farsi |
| `apps/windows/tests` | golden tests against the Python reference: contrast, line boxes, crops, text, the book golden test |
| `apps/windows/tools` | the bidi table generator, the icon, the manual's screenshots (headless) |

The reader and the line finder are bundled next to the program; the book models are the pack of
[ADR 0006](decisions/0006-book-model-pack-on-release.md), downloaded in the app.

## Python, macOS and iOS apps

| app | stack | models | pipeline |
|---|---|---|---|
| Python | one file, PySide6, run with `uv run`; imports `ketab-ocr` | downloaded and cached by `ketab-ocr` from Hugging Face, pinned revision | the package itself: no port |
| macOS | Swift, SwiftUI, ONNX Runtime (C API), PDFium; see [apps/macos](../apps/macos/README.md) and [ADR 0008](decisions/0008-macos-swift-port-onnx.md) | ONNX, the reader and line finder bundled, the book models as a download | port in the `KetabCore` package; OpenCV's routines rewritten in Swift |
| iOS | Swift, SwiftUI, the macOS app's `KetabCore` sources and most of its views; see [apps/ios](../apps/ios/README.md) and [ADR 0009](decisions/0009-ios-sideloaded-ipa.md) | ONNX, the reader and line finder bundled, the book models as a download | the macOS port |

Each new app gets its own folder, CI workflow filtered to that folder, tag prefix and manual. See
[decisions/](decisions/) for why.
