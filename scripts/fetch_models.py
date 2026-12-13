# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""Download the model files pinned in models/models.lock.json into models/.cache/ and check their sha256.

    uv run scripts/fetch_models.py            # all pinned files
    uv run scripts/fetch_models.py models/v10.onnx
    uv run scripts/fetch_models.py --check-tag   # only check that the Hub tag still names the pinned revision

Files already present with the right hash are not downloaded again. Files come by commit (`revision`), which can't
move; the Hub tag of the upstream release (`upstream_tag`, the same name on the Hub) must name that commit.
"""

from __future__ import annotations

import hashlib
import json
import shutil
import sys
import urllib.error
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


def check_tag(lock: dict) -> None:
    """The Hub tag of the pinned upstream release must name the pinned revision (released files never change)."""
    url = f"https://huggingface.co/api/models/{lock['hf_repo']}/revision/{lock['upstream_tag']}"
    try:
        with urllib.request.urlopen(url) as response:
            sha = json.load(response)["sha"]
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        sys.exit(f"the Hub has no tag {lock['upstream_tag']}: ask upstream to tag {lock['revision']}")
    if sha != lock["revision"]:
        sys.exit(f"Hub tag {lock['upstream_tag']} names {sha}, not the pinned {lock['revision']}: ask upstream why")
    print(f"ok      Hub tag {lock['upstream_tag']} -> {sha[:10]}")


def main(argv: list[str]) -> None:
    lock = json.loads(LOCK.read_text(encoding="utf-8"))
    if argv == ["--check-tag"]:
        return check_tag(lock)
    names = argv or list(lock["files"])
    for name in names:
        if name not in lock["files"]:
            sys.exit(f"{name} is not pinned in {LOCK.relative_to(ROOT)}")
        fetch(lock["hf_repo"], lock["revision"], name, lock["files"][name]["sha256"])


if __name__ == "__main__":
    main(sys.argv[1:])
