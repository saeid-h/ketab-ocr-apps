# Ketab OCR for macOS

A SwiftUI app for Macs with Apple silicon (macOS 14+): read printed Persian text from images, screenshots and PDF
pages, and convert PDF books to a searchable PDF, Word, EPUB, Markdown and plain text. Released as a `.dmg` with tags
`macos-v*`. How to use it: the [user manual](../../docs/manuals/macos/en.md) · [راهنمای فارسی](../../docs/manuals/macos/fa.md).

## Layout

```
Package.swift
Sources/KetabCore        the pipeline in Swift, no UI (for macOS and, later, iOS)
  Gray.swift             OpenCV's routines the pipeline uses, rewritten (resize, blur, Otsu, closing, contours, …)
  Preprocess.swift       contrast, line bands, crops          ┐ ports of ketab-ocr's ocr.py,
  LineFinder.swift       the PP-OCRv5 line finder              │ lines.py and bidi.py
  KetabOcr.swift         the reader: batches, CTC, bidi order  ┘
  Book/                  book mode: layout, reading order, couplets, footnotes, tables, exporters, PDFium, the job
  Onnx.swift             ONNX Runtime's C API
Sources/KetabOCR         the app (SwiftUI): Read, Books, Help and about; model pack download; conversion queue
Sources/COnnxRuntime, CPdfium   C modules for the vendored libraries
Tests/KetabCoreTests     OpenCV routines against cv2, golden tests and the book golden test
tools/                   fetch_native.py · make_app.sh · screenshots.sh · make_bidi_table.py · opencv_fixtures.py
VERSION                  the app version (the release tag must match)
```

Why a Swift port on ONNX Runtime rather than Core ML or OpenCV: [ADR 0007](../../docs/decisions/0007-macos-swift-port-onnx.md).

## Build, test, run

Needs the Swift 6 toolchain (Xcode, or only the Command Line Tools) and [uv](https://docs.astral.sh/uv/).

```bash
uv run scripts/fetch_models.py                 # from the repository root: the models (tests need the book models too)
uv run apps/macos/tools/fetch_native.py        # ONNX Runtime 1.32.0 and PDFium into apps/macos/vendor
cd apps/macos
swift test                                     # OpenCV routines, golden and book golden tests (about 2 min)
swift run KetabOCR                             # the app, from the build folder (models from models/.cache)
tools/make_app.sh                              # dist/Ketab OCR.app and dist/KetabOCR-<version>-macos-arm64.dmg
```

With only the Command Line Tools (no Xcode), give the tests the Swift Testing plugin folder:
`swift test -Xswiftc -plugin-path -Xswiftc /Library/Developer/CommandLineTools/usr/lib/swift/host/plugins/testing`.
For the same reason the app writes `@ViewState` (an alias of SwiftUI's `@State` property wrapper): the macOS 27 SDK
also declares a `State` macro whose plugin comes only with Xcode.

`KETAB_OCR_DATA=<folder>` moves everything the app keeps (settings, book models, conversions, `Documents/Ketab OCR`)
to that folder. `tools/screenshots.sh` uses it, with a few launch variables (`KETAB_OCR_OPEN`, `KETAB_OCR_READ`,
`KETAB_OCR_TAB`, `KETAB_OCR_CONVERT`; see `App.swift`), to take the manual's screenshots of the app's own window.
