# Ketab OCR desktop (Python)

One file, [`ketab_gui.py`](ketab_gui.py), with a PySide6 window on top of the
[`ketab-ocr`](https://pypi.org/project/ketab-ocr/) package from PyPI ([ADR 0003](../../docs/decisions/0003-python-app-single-file-uv.md)).
It runs anywhere with [uv](https://docs.astral.sh/uv/), which installs its dependencies (PEP 723 header):

```bash
uv run ketab_gui.py            # or: uv run ketab_gui.py page.png
```

- **Read:** images, screenshots (paste) and PDF pages; read a selection (`KetabOCR.recognize`) or a whole page (the
  line finder, each line read on its own, in the book rules' reading order).
- **Books:** ketab-ocr's book mode (`analyze_page` per page, saved as it goes so it can stop and continue, then
  `build_outputs`): searchable PDF, Word, EPUB, Markdown, HTML.
- The models are pinned to the revision in [models.lock.json](../../models/models.lock.json) and checked by sha256;
  the reader is downloaded on first use, the book models when asked.

User manual: [English](../../docs/manuals/python/en.md) · [فارسی](../../docs/manuals/python/fa.md).
Development: [docs/development.md](../../docs/development.md#python). Released with tags `python-v*`
([releasing](../../docs/releasing.md#python-release-step-by-step)).
