# 0007 – macOS: a Swift port on ONNX Runtime, with OpenCV's routines rewritten in Swift

Status: accepted, 2026-12-10. Changes the Apple part of [0001](0001-native-app-per-platform.md) (Core ML) and of
[0005](0005-opencv-for-ports.md) (OpenCV).

## Context

0001 planned Swift, SwiftUI and the Core ML builds of the models for macOS and iOS. The Android and Windows ports
showed that the tests can only demand the reference's exact text if the models run as the reference runs them: the
ONNX files through ONNX Runtime. The Core ML conversions on the Hub cover the reader, not the book models, and run in
float16 on the Neural Engine, so their output can differ from the reference's. OpenCV has no Swift package; its
prebuilt Apple framework is large and would have to be pinned to 5.1, built for every Apple platform, and wrapped
in Objective-C++.

## Decision

- The macOS app (and later the iOS app) is SwiftUI with the pipeline ported to Swift in a package, `KetabCore`, that
  has no UI code, so iOS can use it as it is.
- Models run with the ONNX Runtime C library (the same version as the other apps); PDF pages are drawn with PDFium (the
  same build family as Windows and as pypdfium2, which the reference uses). Both are pinned by sha256 in
  `apps/macos/tools/fetch_native.py`.
- The OpenCV operations the pipeline uses (resize: area, linear, cubic; box and median blur; Otsu; elliptic closing;
  connected components; contours, convex hull, minimum-area rectangle) are rewritten in Swift, line for line from
  OpenCV 5.1's own code where results depend on it (fixed-point rounding, accumulation order, the rotating-calipers
  start point). `Tests/KetabCoreTests/OpenCvTests.swift` checks each one against cv2's output
  (`tools/opencv_fixtures.py`).

## Consequences

- The same golden tests as Android and Windows pass: contrast, line boxes (±3 px), crops, exact text, and the book test
  (every line, role and reading-order step of the test book, and the Markdown byte for byte).
- One known difference: cv2 on Apple silicon resizes 8-bit images with the Carotene HAL, which rounds linear
  resizing up to 1 grey level away from OpenCV's portable code; the Swift port follows the portable code, and the
  test allows that difference. No text changes.
- The app is about 83 MB (ONNX Runtime 48 MB, the reader and line finder 28 MB, PDFium 8 MB); the dmg is 45 MB.
- No Neural Engine: reading runs on the CPU, a newspaper page of about 100 lines in under 2 s on an M4 (release build).
- Bundled C libraries mean an unsigned app is blocked by Gatekeeper on first start until the user allows it; signing
  and notarization need a paid Apple developer account (see [ROADMAP](../../ROADMAP.md)).
