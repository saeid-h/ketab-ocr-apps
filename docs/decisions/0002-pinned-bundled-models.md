# 0002 – Pinned, bundled models

Status: accepted, 2026-12-09

## Context

ketab-ocr's GitHub releases carry no model files: models live on Hugging Face and change often (v3 to v9 in weeks).
Apps that download "the latest" model at run time would change behaviour without a release and fail offline.

## Decision

`models/models.lock.json` pins one Hub commit and lists the files the apps use with their sha256.
`scripts/fetch_models.py` downloads and checks them; builds bundle them. The upstream source is a git submodule at a
release tag, and the golden outputs come from the matching PyPI release, so code, models and expected results move
together through `scripts/bump_upstream.py`.

## Consequences

- Apps work offline from the first start and read the same in every release until we choose to update.
- Apps are bigger (the Android APK carries 28 MB of models). Large models (`layout.onnx`, 172 MB) need a separate
  decision (Phase 1b).
