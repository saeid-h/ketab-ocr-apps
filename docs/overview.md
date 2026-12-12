# Overview

## Ketab OCR in one page

*Ketab* is Persian for "book". [Ketab OCR](https://github.com/iw4p/ketab-ocr) reads printed Persian: single text
lines, or whole scanned books turned into EPUB, Word, Markdown and searchable PDF. Its author's article
([*I Solved Persian OCR*](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7)) explains why
Persian OCR stayed hard and what changed:

- **No good data**: few, small public datasets, many with labels that differ from the page (31 of 39 checked lines of
  a common benchmark). Ketab OCR trains on millions of synthetic lines in 155 fonts with scanner damage, real
  born-digital PDF lines (filtered: broken half-spaces, rewritten لا, reversed brackets) and real scanned lines
  matched to the book's digital edition.
- **A hard script**: joined letters, half-spaces (ZWNJ) one or two pixels wide, small dots, right-to-left text with
  left-to-right digits and English, optional vowel marks. Ketab OCR copies the page as printed and is scored against
  the printed page.
- **Many fonts**: some fonts are held out from training, and a release gate checks every new model against the last
  one on numbers, footnote marks, vowel marks, mixed English and the "zero that looks like a five" (۰ printed as a
  ring), which once reached 41% in one font and was trained back down.

The reader is a CNN + transformer with CTC loss, 5.6 M parameters, reading a 48-pixel-high line, running on a CPU,
exported to ONNX (and Core ML). On scanned books it makes 0.67% character errors (v10), against 1.91% for a
multi-billion-parameter vision-language model on a GPU; full tables are on the
[model page](https://huggingface.co/iw4p/ketab-ocr#benchmarks).

## What ketab-ocr-apps adds

The same reader, as native apps, offline:

- **Android** (Kotlin, Jetpack Compose, ONNX Runtime, OpenCV), then **Windows** (C#, WinUI 3), a **Python** desktop
  app for any OS (PySide6 on the `ketab-ocr` package), **macOS** and **iOS** (Swift, Core ML).
- One pinned model, one set of shared samples, and golden tests that make every app read exactly like the Python
  reference ([testing.md](testing.md)).

## Limits

From Ketab OCR: printed text only (no handwriting, calligraphy or decorative headings); formulas come out as pictures;
a ring-shaped zero is sometimes read as ۵. From these apps, for now: the Android app reads lines and paragraphs
(select them on the photo); whole-page layout and books come in Phases 1b and 1c ([ROADMAP](../ROADMAP.md)).
Large photos are scaled to 2400 px on the long side before reading.
