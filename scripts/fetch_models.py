# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""Download the model files pinned in models/models.lock.json into models/.cache/ and check their sha256.

    uv run scripts/fetch_models.py            # all pinned files
    uv run scripts/fetch_models.py models/v10.onnx

Files already present with the right hash are not downloaded again.
"""

from __future__ import annotations

import hashlib
import json
import shutil
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LOCK = ROOT / "models" / "models.lock.json"
CACHE = ROOT / "models" / ".cache"


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def fetch(repo: str, revision: str, name: str, expected: str) -> Path:
    target = CACHE / name
    if target.exists() and sha256(target) == expected:
        print(f"ok      {name}")
        return target
    target.parent.mkdir(parents=True, exist_ok=True)
    url = f"https://huggingface.co/{repo}/resolve/{revision}/{name}"
    print(f"fetch   {name}")
    partial = target.with_suffix(target.suffix + ".part")
    with urllib.request.urlopen(url) as response, partial.open("wb") as out:
        shutil.copyfileobj(response, out)
    actual = sha256(partial)
    if actual != expected:
        partial.unlink()
        sys.exit(f"sha256 mismatch for {name}: expected {expected}, got {actual}")
    partial.replace(target)
    return target


def main(argv: list[str]) -> None:
    lock = json.loads(LOCK.read_text(encoding="utf-8"))
    names = argv or list(lock["files"])
    for name in names:
        if name not in lock["files"]:
            sys.exit(f"{name} is not pinned in {LOCK.relative_to(ROOT)}")
        fetch(lock["hf_repo"], lock["revision"], name, lock["files"][name]["sha256"])


if __name__ == "__main__":
    main(sys.argv[1:])
