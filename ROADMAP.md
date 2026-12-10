# Roadmap

Apps are built in this order. Each phase ends with a release that has its files attached, a user manual in English
and Farsi with screenshots, and tests that match the Python reference on [samples/](samples/MANIFEST.md).
Each phase is a GitHub milestone; its parts are issues.

| phase | app | scope | status |
|---|---|---|---|
| 0 | all | repository, submodule, pinned models, samples and golden outputs, docs, CI | ✅ done |
| 1a | Android | image OCR: lines and paragraphs, line finder, crop selection, share sheet, camera, English/Farsi UI | 🚧 `android-v0.1.0` in progress |
| 1b | Android | page mode: a whole page in reading order (layout regions, columns, footnotes) | 🚧 in progress |
| 1c | Android | book mode: PDF and page images → EPUB, Word, Markdown, searchable PDF (the user picks which) | 🚧 in progress |
| 2 | Windows | WinUI 3 app (C#/.NET + ONNX Runtime + OpenCvSharp): image, page and book mode; `.exe` release | planned |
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
