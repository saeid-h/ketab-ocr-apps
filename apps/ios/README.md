# Ketab OCR for iOS

A SwiftUI app for iPhone and iPad (iOS 17+): read printed Persian text from photos, screenshots and PDF pages, and
convert PDF books to a searchable PDF, Word, EPUB, Markdown and plain text. Released as an unsigned `.ipa` for
sideloading, with tags `ios-v*`. How to use it: the [user manual](../../docs/manuals/ios/en.md) ·
[راهنمای فارسی](../../docs/manuals/ios/fa.md).

## Layout

```
project.yml              the Xcode project (XcodeGen); KetabOCR.xcodeproj is generated, not kept in git
Sources/KetabOCR         the app: Read (camera, Photos, Files, paste), Books, Help and about; storage; strings
Resources/               the asset catalog (app icon)
Modules/                 module maps for ONNX Runtime's and PDFium's C APIs
tools/                   fetch_native.py · prepare.sh · make_ipa.sh
VERSION                  the app version (the release tag must match)
```

The pipeline is the macOS app's `KetabCore` ([apps/macos/Sources/KetabCore](../macos/Sources/KetabCore)), built here
as a static framework, with three files of the Mac app (`Shared.swift`, `ModelPack.swift`, `Conversions.swift`). Why:
[ADR 0009](../../docs/decisions/0009-ios-sideloaded-ipa.md).

## Build and run

Needs Xcode with the iOS platform, [XcodeGen](https://github.com/yonaskolb/XcodeGen) and
[uv](https://docs.astral.sh/uv/).

```bash
apps/ios/tools/prepare.sh            # libraries (sha256-pinned), the bundled models, KetabOCR.xcodeproj
open apps/ios/KetabOCR.xcodeproj     # run on a Simulator, or on your phone after choosing your team
apps/ios/tools/make_ipa.sh           # dist/KetabOCR-<version>-ios.ipa, unsigned
```

The tests are the macOS package's (`swift test --package-path apps/macos`): the same sources.
