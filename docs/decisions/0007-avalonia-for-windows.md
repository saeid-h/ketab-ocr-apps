# 0007 – The Windows app's interface is Avalonia, not WinUI 3

Status: accepted, 2026-12-10

## Context

The plan for phase 2 was a WinUI 3 app (C#/.NET, ONNX Runtime, OpenCvSharp). WinUI 3 builds and runs only on
Windows, but most of the project is developed on a Mac. With WinUI 3, nobody could run the app, check a change or take
the manual's screenshots without a Windows PC. The core (reader, line finder, book mode) is plain .NET and runs
anywhere.

## Decision

- The Windows app's interface is **[Avalonia](https://avaloniaui.net/)** (MIT), a .NET interface toolkit that draws
  the same window on Windows, macOS and Linux.
- The OCR and book code is a separate library, `Ketab.Core`, with no interface code. Its golden tests run on every
  platform, including GitHub's Windows machines.
- Releases are one self-contained `KetabOCR.exe` for Windows 10/11 x64, built on Windows by the release workflow.
  The user tests it on Windows before each release.
- The manual's screenshots are rendered from the real app with Avalonia's headless mode (`apps/windows/tools/Screenshots`).

## Consequences

- The app can be run, tested and screenshotted on a Mac; Windows is still the release target and the only platform
  tested by hand before a release.
- The window follows Fluent styling but is not a native WinUI window: no Mica backdrop, and Windows' own controls are
  imitated, not used.
- The same app could later serve macOS or Linux desktops. The plan still has a native SwiftUI app for macOS
  ([0001](0001-native-app-per-platform.md)); that choice is not changed here.
