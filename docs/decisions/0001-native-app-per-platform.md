# 0001 – A native app per platform

Status: accepted, 2026-12-09

## Context

The project wants Ketab OCR on Android, Windows, any desktop through Python, macOS and iOS, with full image, page and
book modes everywhere. Ketab OCR's models are ONNX (and Core ML), but its pre- and post-processing exist only in
Python. A cross-platform framework (Flutter, for example) would share UI code but still needs the pipeline ported
and per-platform model runtimes.

## Decision

Build each app natively: Kotlin + Compose (Android), C# + WinUI 3 (Windows), Swift + SwiftUI + Core ML (macOS, iOS),
and a Python app that uses the `ketab-ocr` package directly. Apps share no code; they share a contract: pinned models,
a written pipeline spec, and golden tests on shared samples. Order: Android, Windows, Python, macOS, iOS.

## Consequences

- Each platform gets its natural UI, file handling, sharing and size.
- The pipeline is ported up to four times; the golden tests catch every difference, step by step.
- Each app has its own folder, CI, tags and manual, so contributors can work on one platform without the others.
