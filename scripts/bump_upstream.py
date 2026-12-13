# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""Move to a new upstream ketab-ocr release in one step.

    uv run scripts/bump_upstream.py v1.7.0
    uv run scripts/bump_upstream.py v1.7.0 --main

1. checks out the tag in the submodule upstream/ketab-ocr,
2. pins models/models.lock.json to the commit of the Hub tag with the same name (same file list, new hashes); with
   --main, to the newest commit on main, for an upstream release that has no Hub tag,
3. sets the pinned PyPI version to the tag's version.

Then run `uv run scripts/fetch_models.py` and `uv run scripts/make_golden.py`, and let CI show which apps drift.
"""

from __future__ import annotations

import json
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LOCK = ROOT / "models" / "models.lock.json"
SUBMODULE = ROOT / "upstream" / "ketab-ocr"


def git(*args: str) -> None:
    subprocess.run(["git", "-C", str(SUBMODULE), *args], check=True)


def main(tag: str, main_branch: bool = False) -> None:
    git("fetch", "--tags", "--quiet")
    git("checkout", "--quiet", tag)

    lock = json.loads(LOCK.read_text(encoding="utf-8"))
    api = f"https://huggingface.co/api/models/{lock['hf_repo']}/revision/{'main' if main_branch else tag}?blobs=true"
    try:
        with urllib.request.urlopen(api) as response:
            info = json.load(response)
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        sys.exit(f"the Hub has no tag {tag}: ask upstream to tag it, or pin main with --main")
    blobs = {s["rfilename"]: s for s in info["siblings"]}
    for name in lock["files"]:
        if name not in blobs or not blobs[name].get("lfs"):
            sys.exit(f"{name} is no longer on the Hub (or not an LFS file): update the lock by hand")
        lock["files"][name].update(size=blobs[name]["size"], sha256=blobs[name]["lfs"]["sha256"])  # keeps "pack"
    lock["revision"] = info["sha"]
    lock["upstream_tag"] = tag
    lock["pypi"] = f"ketab-ocr=={tag.removeprefix('v')}"
    LOCK.write_text(json.dumps(lock, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"upstream/ketab-ocr -> {tag}; models pinned to {info['sha']}")
    print("next: uv run scripts/fetch_models.py && uv run scripts/make_golden.py")


if __name__ == "__main__":
    args = sys.argv[1:]
    if len(args) not in (1, 2) or (len(args) == 2 and args[1] != "--main"):
        sys.exit(__doc__)
    main(args[0], main_branch=len(args) == 2)
