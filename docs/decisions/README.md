# Decisions (ADRs)

Short records of choices that shaped the project: the context, the decision and its consequences. Add one with the
next number when a choice would surprise a new contributor; never rewrite an accepted record, supersede it.

| # | decision |
|---|---|
| [0001](0001-native-app-per-platform.md) | a native app per platform, sharing a tested contract instead of code |
| [0002](0002-pinned-bundled-models.md) | models pinned to one Hub revision and bundled in the apps |
| [0003](0003-python-app-single-file-uv.md) | the Python app is one file run with uv, on the ketab-ocr package |
| [0004](0004-mit-license-with-apache-parts.md) | MIT for our code, Apache-2.0 kept for Ketab OCR's parts |
| [0005](0005-opencv-for-ports.md) | ports use OpenCV, the same version as the reference |
| [0006](0006-book-model-pack-on-release.md) | book models as a pack on the release page, downloaded by the app after a notice |
| [0007](0007-avalonia-for-windows.md) | the Windows app's interface is Avalonia, not WinUI 3, so it can be run and checked on any OS |
| [0008](0008-macos-swift-port-onnx.md) | macOS: a Swift port on ONNX Runtime and PDFium, OpenCV's routines rewritten in Swift |
| [0009](0009-ios-sideloaded-ipa.md) | iOS: the macOS app's KetabCore, released as an unsigned `.ipa` for sideloading |
| [0010](0010-one-release-for-all-apps.md) | one release (`release-YYYY.MM.DD`) carries every app's files and the book model pack |
| [0011](0011-model-updates.md) | the apps update their models when the user asks: `models.json` on the release, sha256 and a self-test before the switch |
| [0012](0012-proofread-design.md) | one design for all apps: open, read, check, export; unsure lines are checked next to their print |
| [0013](0013-app-updates.md) | the apps look for their own new versions when the user asks: `apps.json` on the release |
