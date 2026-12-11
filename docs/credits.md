# Credits and licences

## Ketab OCR – thank you, Nima

Everything these apps can read, they read with **[Ketab OCR](https://github.com/iw4p/ketab-ocr)**, made by
**Nima Akbarzadeh ([@iw4p](https://github.com/iw4p))** and shared as open source under Apache-2.0: the reader models
(a 5.6 M-parameter CNN + transformer trained on millions of synthetic lines in 155 fonts and on real scanned books
paired with their digital editions), the line, layout, couplet and table models, the book pipeline, the benchmarks
scored against the printed page, and the Python package these apps are tested against.

- Code: <https://github.com/iw4p/ketab-ocr>
- Models and benchmarks: <https://huggingface.co/iw4p/ketab-ocr>
- Package: <https://pypi.org/project/ketab-ocr/>
- Article: [*I Solved Persian OCR (Here’s the Proof)*](https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7)

If Ketab OCR is useful to you, star the original repository and report pages it reads badly
[upstream](https://github.com/iw4p/ketab-ocr/issues): the author says those failures are the most useful thing
anyone can send. When you cite it, cite Ketab OCR ([CITATION.cff](../CITATION.cff)).

Every app shows this credit on its About screen; every release note and user manual repeats it.

## The models' own sources (from Ketab OCR's model card)

| model | origin | licence |
|---|---|---|
| reader (`models/v*.onnx`) | Ketab OCR | Apache-2.0 |
| line finder (`book/lines.onnx`) | PaddleOCR PP-OCRv5 mobile detector (DBNet), PaddlePaddle | Apache-2.0 |
| layout (`book/layout.onnx`) | Ketab OCR's fine-tune of Docling's Heron (RT-DETRv2) | Apache-2.0 |
| English lines (`book/english.onnx`) | PaddleOCR PP-OCRv5 English recognizer | Apache-2.0 |
| tables (`book/tables.onnx`) | PaddleOCR SLANet+ (ONNX export from RapidAI's rapid-table) | Apache-2.0 |
| couplets (`book/couplets.onnx`) | Ketab OCR | Apache-2.0 |

## Licences in this repository

| what | licence |
|---|---|
| the apps and everything written for them | [MIT](../LICENSE) |
| files ported from ketab-ocr's code (they carry an `SPDX-License-Identifier: Apache-2.0` header) | [Apache-2.0](../LICENSES/Apache-2.0.txt) |
| the bundled model files, the submodule, the upstream sample images | [Apache-2.0](../LICENSES/Apache-2.0.txt) |
| the Kaveh 1921 scans | public domain |

MIT is the most permissive widely used licence, and it is compatible with Apache-2.0: Apache-2.0 only asks that
redistributions keep its licence text and the NOTICE, keep the authors' notices on derived files and mark changed
files as changed, which [NOTICE](../NOTICE) and the file headers do. Every app ships the licence texts and shows the
third-party licences on its About screen.

## Libraries the apps use

| library | used by | licence |
|---|---|---|
| ONNX Runtime | Android, Windows, macOS, iOS | MIT |
| OpenCV | Android (Windows: OpenCvSharp, Apache-2.0); macOS and iOS: the routines used, rewritten in Swift | Apache-2.0 |
| AndroidX, Jetpack Compose | Android | Apache-2.0 |
| .NET, Avalonia | Windows | MIT |
| PDFium ([bblanchon/pdfium-binaries](https://github.com/bblanchon/pdfium-binaries)) | Windows, macOS, iOS | Apache-2.0 / BSD-3-Clause |
| PySide6 (Qt for Python) | Python app | LGPL-3.0 (used as a library, unmodified) |

## Samples

See [samples/MANIFEST.md](../samples/MANIFEST.md): ketab-ocr's own test images (Apache-2.0), pages of the newspaper
*Kaveh* (Berlin, 1921, public domain, from Wikimedia Commons) and lines rendered with the open fonts Vazirmatn and
Noto Naskh Arabic (SIL OFL 1.1).
