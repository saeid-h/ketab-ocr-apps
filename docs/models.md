# Models

All models come from the Hugging Face repository [iw4p/ketab-ocr](https://huggingface.co/iw4p/ketab-ocr) (Apache-2.0).
GitHub releases of ketab-ocr carry no model files; the Python package downloads from the Hub too.

## What is on the Hub

| file | size | what | used by |
|---|---|---|---|
| `models/v10.onnx` | 23 MB | the reader, default since ketab-ocr 1.7 (v3–v9 are kept) | all apps |
| `book/lines.onnx` | 4.8 MB | line finder (PP-OCRv5 mobile DBNet) | all apps |
| `book/layout.onnx` | 172 MB | page layout regions (RT-DETRv2) | page / book mode (Phase 1b+) |
| `book/couplets.onnx` | 7.7 MB | pairs the halves of verse lines | book mode |
| `book/english.onnx` | 7.9 MB | English line recognizer for small Latin text | book mode |
| `book/tables.onnx` | 7.8 MB | table structure (SLANet+) | book mode |
| `coreml/v10.mlpackage`, `coreml/book/*.mlpackage`, `*_alphabet.json`, `tables_tokens.json` | | Core ML versions | macOS, iOS |
| `pytorch/v*.safetensors` | | training weights | fine-tuning only |
| `config.json` | | default version and file list | |

The reader's ONNX metadata holds `alphabet` (181 symbols; class 0 is the CTC blank), `line_height` (48) and `version`
(`v10`; before Hub commit `0ceafb03`, 2026-12-11, `v9.onnx` said `v7`, so apps show the version from the lock file).

## Pinning

[models/models.lock.json](../models/models.lock.json) fixes:

- `hf_repo` and `revision`: the Hub commit every file is downloaded from,
- `upstream_tag` and `pypi`: the ketab-ocr release the golden outputs come from. The Hub has a tag of the same name
  (`v1.8.0`) on `revision`: upstream tags the Hub at every release, and files under a tag never change
  ([MODELS.md upstream](https://github.com/iw4p/ketab-ocr/pull/9), [issue #8](https://github.com/iw4p/ketab-ocr/issues/8)),
- `files`: the files the apps bundle, with size and sha256.

```bash
uv run scripts/fetch_models.py              # every pinned file into models/.cache/, sha256-checked
uv run scripts/fetch_models.py models/v10.onnx
uv run scripts/fetch_models.py --check-tag  # the Hub tag still names the pinned revision
```

Files come by commit, which can't move, rather than by tag. Samples CI and the release job run `--check-tag`: if the tag
ever names another commit, they fail, as that would mean released files changed.

Files already downloaded with the right hash are kept. Builds copy from `models/.cache/`; they fail with a hint to run
the script when a file is missing. To pin more files (for example `book/layout.onnx` in Phase 1b), add them to
`files` with their size and sha256 (from `https://huggingface.co/api/models/iw4p/ketab-ocr/revision/<rev>?blobs=true`).

## Model updates

The apps can move to a newer model without a new app version ([ADR 0011](decisions/0011-model-updates.md)). Every
release attaches `models.json` and three `selftest-*.png` lines (`uv run scripts/make_models_json.py`, in
`release.yml`):

```json
{
  "schema": 1, "contract": 1, "hf_repo": "iw4p/ketab-ocr", "hub_tag": "v1.8.0", "revision": "0ceafb03…",
  "reader": "v10", "files": {"models/v10.onnx": {"size": 23339550, "sha256": "98208e30…"}, "…": {}},
  "min_app": {"android": "0.2.0", "windows": "0.2.0", "python": "0.2.0", "macos": "0.2.0", "ios": "0.2.0"},
  "selftest": {"max_cer": 0.05, "lines": [{"image": "selftest-synth_digits.png", "sha256": "…", "text": "…"}]}
}
```

When the user asks (or weekly, if they turn it on), an app:

1. reads `releases/latest/download/models.json`, and keeps the self-test images (sha256-checked); if GitHub can't be
   reached, the newest tagged `config.json` on the Hub, when it lists `contract` and the files' sha256;
2. offers the list only if it knows its `schema` and `contract`, its own version is at least `min_app`, and a file it
   uses has another sha256 (the reader and line finder; the book models too when they are installed);
3. downloads only the changed files from the Hub at `revision` into `models/staging`, each checked against its sha256;
   unchanged files are linked from the set in use;
4. reads the self-test lines with the new reader; above `max_cer`, the staging folder is deleted and nothing changes;
5. moves the staging folder to `models/updates/<revision>` and writes `models/active.json` in one step (write, then
   rename); the update set it replaces is deleted.

If the update set does not load, or the app closes unexpectedly twice in a row while it is in use, the app deletes it,
goes back to the models it came with and says so in Help. **Use the built-in model** does the same on request.

A new upstream release that keeps contract 1 needs no app change: bump the lock (`bump_upstream.py`) and release. A
reader that breaks the contract (new inputs or outputs, another decoder) gets `contract: 2`; older apps then don't offer
it, and raising `min_app` in `make_models_json.py` does the same for any change older apps can't handle.

| app | status |
|---|---|
| Python | 0.2 |
| Windows, Android, macOS, iOS | to come in 0.2 |

## Size on devices

| app | models bundled | app download |
|---|---|---|
| Android 0.1 | `v9.onnx` + `lines.onnx` = 28 MB | 55 MB (arm64) |
| Android 0.2 | `v10.onnx` + `lines.onnx` = 28 MB | about the same |

Book mode needs `layout.onnx` (172 MB); bundling it would triple the app. Phase 1b decides between a download on
first use and a smaller export ([ROADMAP](../ROADMAP.md)).
