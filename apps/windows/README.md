# Ketab OCR for Windows

Read printed Persian from images, screenshots and PDFs, and convert whole PDF books to a searchable PDF, Word, EPUB,
Markdown or text, on your own computer. One `KetabOCR.exe` for Windows 10/11 (64-bit).
User manual: [English](../../docs/manuals/windows/en.md) · [فارسی](../../docs/manuals/windows/fa.md).

| folder | what |
|---|---|
| `src/Ketab.Core` | the port of ketab-ocr: reader, line finder, bidi, page reading, book mode and its exports |
| `src/Ketab.App` | the Avalonia interface: open, read, check, export ([ADR 0007](../../docs/decisions/0007-avalonia-for-windows.md)) |
| `tests/Ketab.Core.Tests` | golden tests against the Python reference, including the book golden test |
| `tools` | bidi table generator, icon, manual screenshots |

Build and test: see [docs/development.md](../../docs/development.md#windows). Releases: tags `release-*`
([docs/releasing.md](../../docs/releasing.md)).
