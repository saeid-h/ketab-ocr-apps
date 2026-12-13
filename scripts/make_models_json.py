# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""Build the model list the apps check for updates (docs/models.md, "Model updates"): dist/models.json, attached to
every release next to the book model pack.

    uv run scripts/make_models_json.py       # -> dist/models.json

It says which Hub tag and commit the models come from, every file with its size and sha256, which reader contract
they follow (iw4p/ketab-ocr MODELS.md), the lowest app version per platform that can use them, and the self-test the
app runs before switching: a few sample lines (`samples/lines`, copied next to it as `selftest-<name>.png`), with their
sha256 and text.
"""

from __future__ import annotations

import hashlib
import json
import shutil
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LOCK = ROOT / "models" / "models.lock.json"
TRUTH = ROOT / "samples" / "ground_truth.json"
LINES = ROOT / "samples" / "lines"
DIST = ROOT / "dist"

SCHEMA = 1  # the layout of this file; apps ignore a list with a schema they don't know
SELFTEST = ["synth_digits.png", "synth_zwnj.png", "upstream_example_3.png"]  # digits, half-space, English in Persian
MAX_CER = 0.05  # a new reader passes when its character error rate on the self-test lines is at most this
# the first app versions with model updates; raise one when a list needs something an older app lacks
MIN_APP = {"android": "0.2.0", "windows": "0.2.0", "python": "0.2.0", "macos": "0.2.0", "ios": "0.2.0"}


def build(lock: dict, truth: dict) -> dict:
    readers = [name for name in lock["files"] if name.startswith("models/")]
    if len(readers) != 1:
        raise SystemExit(f"expected one reader in the lock, found {readers}")
    return {
        "schema": SCHEMA,
        "contract": lock["contract"],
        "hf_repo": lock["hf_repo"],
        "hub_tag": lock["upstream_tag"],
        "revision": lock["revision"],
        "reader": Path(readers[0]).stem,
        "files": lock["files"],
        "min_app": MIN_APP,
        "selftest": {
            "max_cer": MAX_CER,
            "lines": [
                {
                    "image": f"selftest-{name}",
                    "sha256": hashlib.sha256((LINES / name).read_bytes()).hexdigest(),
                    "text": truth[f"lines/{name}"],
                }
                for name in SELFTEST
            ],
        },
    }


def main() -> None:
    lock = json.loads(LOCK.read_text(encoding="utf-8"))
    truth = json.loads(TRUTH.read_text(encoding="utf-8"))
    DIST.mkdir(exist_ok=True)
    for name in SELFTEST:
        shutil.copyfile(LINES / name, DIST / f"selftest-{name}")
    out = DIST / "models.json"
    out.write_text(json.dumps(build(lock, truth), indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(out)


if __name__ == "__main__":
    main()
