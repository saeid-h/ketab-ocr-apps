# Roadmap

Apps are built in this order. Each phase ends with a release that has its files attached, a user manual in English
and Farsi with screenshots, and tests that match the Python reference on [samples/](samples/MANIFEST.md).
Each phase is a GitHub milestone; its parts are issues.

| phase | app | scope | status |
|---|---|---|---|
| 0 | all | repository, submodule, pinned models, samples and golden outputs, docs, CI | ✅ done |
| 1a | Android | image OCR: lines and paragraphs, line finder, crop selection, share sheet, camera, English/Farsi UI | ✅ `android-v0.1.0` |
| 1b | Android | page mode: a whole page in reading order (columns, footnotes) | ✅ `android-v0.1.0` ("Read page": the book rules without the layout model; book mode uses the layout model too) |
| 1c | Android | book mode: PDF books → EPUB, Word, Markdown, text, searchable PDF (the user picks which) | ✅ `android-v0.1.0` |
| 2 | Windows | Avalonia app (C#/.NET + ONNX Runtime + OpenCvSharp + PDFium; [ADR 0007](docs/decisions/0007-avalonia-for-windows.md)): image, page and book mode; `.exe` release | ✅ `windows-v0.1.0` |
| 3 | Python | one-file PySide6 app run with `uv run`, on top of the `ketab-ocr` package; all modes | ✅ `python-v0.1.0` |
| 4 | macOS | SwiftUI app with a Swift port on ONNX Runtime and PDFium ([ADR 0008](docs/decisions/0008-macos-swift-port-onnx.md)): image, page and book mode; `.dmg` release | ✅ `macos-v0.1.0` |
| 5 | iOS | SwiftUI app for iPhone and iPad on the macOS app's `KetabCore` sources ([ADR 0009](docs/decisions/0009-ios-sideloaded-ipa.md)): image, page and book mode; unsigned `.ipa` for sideloading | ✅ `ios-v0.1.0` |
| 6 | all | 0.2 for every app in one release ([ADR 0010](docs/decisions/0010-one-release-for-all-apps.md)): Ketab OCR 1.8.0 and reader `v10`, verse order in books, crash reports, model updates ([ADR 0011](docs/decisions/0011-model-updates.md)), the Windows crash fix | ✅ `release-2026.12.13` |
| 7 | all | 0.3: one design for a photo and a book, open, read, check, export ([ADR 0012](docs/decisions/0012-proofread-design.md)); the apps look for their own new versions ([ADR 0013](docs/decisions/0013-app-updates.md)); Ketab OCR 1.8.1 | ✅ `release-2026.12.21` |

## Open questions for later phases

- **Book mode on phones.** Decided in [ADR 0006](docs/decisions/0006-book-model-pack-on-release.md): the book models
  are a pack attached to the release and downloaded by the app after a notice.
- **Distribution.** Google Play, F-Droid, Microsoft Store and the App Store need accounts and reviews; until then
  releases are on GitHub.
- **Self-update on Windows and macOS.** The apps find and offer a new version, but the user replaces the old one by hand. The signed
  list of versions that this needs is there since 0.3.
- **Signing.** Android releases need a release key kept outside the repository (GitHub Actions secrets); Windows and
  Apple builds need certificates for a warning-free install.
