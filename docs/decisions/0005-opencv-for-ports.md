# 0005 – Ports use OpenCV, the same version as the reference

Status: accepted, 2026-12-09

## Context

ketab-ocr's pre-processing uses OpenCV (large elliptic closing, box blur, median blur, Otsu, connected components,
INTER_AREA and INTER_CUBIC resizing, contours, rotated rectangles). Rewriting these in plain Kotlin or Swift would
drift from the reference in pixel details and be slow for large kernels.

## Decision

Ports call OpenCV itself (Android: `org.opencv:opencv`; Windows: OpenCvSharp; Apple: OpenCV or a careful
reimplementation checked by the same golden tests), at the version the reference uses (5.1 now). The only piece
rewritten by hand is Clipper's polygon offset (`pyclipper`), 60 lines. Pure logic (bidi, CTC, band finding) is ported
as plain code with unit tests.

## Consequences

- The Android port matches the reference pixel for pixel on every sample.
- OpenCV adds about 13 MB (compressed, arm64) to the APK.
- OpenCV 5 moved `minAreaRect`, `boxPoints`, `contourArea` and `arcLength` to its `geometry` module.
