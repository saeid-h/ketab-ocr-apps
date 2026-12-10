# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""Build the book model pack: the models marked `"pack": "book"` in models/models.lock.json, with Ketab OCR's
licence and NOTICE, in one zip that is attached to each Android release and downloaded by the app (ADR 0006).

    uv run scripts/fetch_models.py           # first: the pinned models into models/.cache
    uv run scripts/make_model_pack.py        # -> dist/ketab-book-models-<revision>.zip

The zip stores the files uncompressed (ONNX weights hardly compress) under the paths the lock gives them. The app
checks every file against the sha256 built into it, so the zip itself needs no checksum.
"""

from __future__ import annotations

import hashlib
import json
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LOCK = ROOT / "models" / "models.lock.json"
CACHE = ROOT / "models" / ".cache"
DIST = ROOT / "dist"


def pack_name(lock: dict) -> str:
    return f"ketab-book-models-{lock['revision'][:10]}.zip"


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> int:
    lock = json.loads(LOCK.read_text())
    files = {name: spec for name, spec in lock["files"].items() if spec.get("pack") == "book"}
    for name, spec in files.items():
        path = CACHE / name
        if not path.exists() or sha256(path) != spec["sha256"]:
            print(f"{name} is missing or changed: run `uv run scripts/fetch_models.py` first", file=sys.stderr)
            return 1
    DIST.mkdir(exist_ok=True)
    out = DIST / pack_name(lock)
    manifest = {
        "hf_repo": lock["hf_repo"],
        "revision": lock["revision"],
        "upstream_tag": lock["upstream_tag"],
        "files": files,
    }
    with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
        for name in files:
            z.write(CACHE / name, name)
        z.write(ROOT / "LICENSES" / "Apache-2.0.txt", "LICENSE")
        z.write(ROOT / "NOTICE", "NOTICE")
        z.writestr("pack.json", json.dumps(manifest, indent=2) + "\n")
    print(f"{out.relative_to(ROOT)}: {len(files)} models, {out.stat().st_size / 1e6:.1f} MB")
    return 0


if __name__ == "__main__":
    sys.exit(main())
