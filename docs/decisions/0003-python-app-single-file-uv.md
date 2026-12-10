# 0003 – The Python app is one file run with uv

Status: accepted, 2026-12-09

## Context

ketab-ocr is already on PyPI and does everything (lines, pages, books). A separate PyPI package for a GUI would add a
name, a release process and an install step for little gain.

## Decision

The Python app is one file, `apps/python/ketab_gui.py`, with a PEP 723 header that lists its dependencies
(`ketab-ocr`, `PySide6`). `uv run ketab_gui.py` installs them in a cached environment and starts it, on Windows, macOS
and Linux. Development tooling (tests, ruff) also uses uv. A PyPI package can be added later without moving code.

## Consequences

- No port: the Python app is always exactly the reference.
- Users need uv (one command to install) instead of pip.
