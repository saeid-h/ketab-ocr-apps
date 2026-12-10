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
| 2 | Windows | Avalonia app (C#/.NET + ONNX Runtime + OpenCvSharp + PDFium; [ADR 0007](docs/decisions/0007-avalonia-for-windows.md)): image, page and book mode; `.exe` release | in progress: `windows-v0.1.0` waits for testing on Windows |
| 3 | Python | one-file PySide6 app run with `uv run`, on top of the `ketab-ocr` package; all modes | planned |
| 4 | macOS | SwiftUI app with the Core ML models; `.dmg` release | planned |
| 5 | iOS | SwiftUI app with the Core ML models; TestFlight / `.ipa` | planned |

## Open questions for later phases

- **Book mode on phones.** Decided in [ADR 0006](docs/decisions/0006-book-model-pack-on-release.md): the book models
  are a pack attached to the release and downloaded by the app after a notice.
- **Distribution.** Google Play, F-Droid, Microsoft Store and the App Store need accounts and reviews; until then
  releases are on GitHub.
- **Signing.** Android releases need a release key kept outside the repository (GitHub Actions secrets); Windows and
  Apple builds need certificates for a warning-free install.
