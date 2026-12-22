# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""Sign a release's app list and publish the release (docs/releasing.md, "Update signing"). Runs on the maintainer's
computer, never in CI: the private key is only there. Needs gh and openssl.

    uv run scripts/sign_release.py release-2026.12.21            # check, sign, upload apps.json.sig, publish the draft
    uv run scripts/sign_release.py release-test-1                # the same, but the release stays a draft
    uv run scripts/sign_release.py --file samples/app-update/apps.json    # only sign a file, beside it

The release workflow leaves a draft. Before signing, its apps.json is compared with this checkout (versions, what is
new) and with the files GitHub holds (names, sizes, sha256).
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

from make_apps_json import FILES
from release_notes import APPS, ROOT, version

KEY = Path(os.environ.get("KETAB_UPDATE_KEY", Path.home() / ".config/ketab-ocr/update-signing-key.pem"))
SAMPLE = ROOT / "samples/app-update/apps.json"


def run(*command: str) -> str:
    return subprocess.run(command, check=True, stdout=subprocess.PIPE, text=True).stdout


def sign(path: Path) -> Path:
    """An ECDSA P-256 signature over SHA-256 (DER) beside the file, checked with the key's public half."""
    signature = path.with_name(path.name + ".sig")
    run("openssl", "dgst", "-sha256", "-sign", str(KEY), "-out", str(signature), str(path))
    with tempfile.TemporaryDirectory() as tmp:
        public = f"{tmp}/public.pem"
        run("openssl", "ec", "-in", str(KEY), "-pubout", "-out", public)
        run("openssl", "dgst", "-sha256", "-verify", public, "-signature", str(signature), str(path))
        # the apps' tests check the sample with the key inside the apps: this key must have signed it too
        run("openssl", "dgst", "-sha256", "-verify", public, "-signature", f"{SAMPLE}.sig", str(SAMPLE))
    return signature


def problems(tag: str, listed: dict, assets: list[dict]) -> list[str]:
    """What in the release's apps.json is not as this checkout and GitHub's files say."""
    news = json.loads((ROOT / "whats-new.json").read_text(encoding="utf-8"))
    held = {a["name"]: (a["size"], a["digest"]) for a in assets}
    found = []
    if listed["release"] != tag:
        found.append(f"release is {listed['release']}")
    if listed["news"] != {"en": news["en"], "fa": news["fa"]}:
        found.append("what is new differs from whats-new.json")
    if set(listed["apps"]) != set(FILES):
        return [*found, f"apps are {sorted(listed['apps'])}"]
    for _, app, path, pattern, _ in APPS:
        mine, entry = version(path, pattern, None), listed["apps"][app]
        if entry["version"] != mine:
            found.append(f"{app} is {entry['version']}, here {mine}")
        if {k: f["name"] for k, f in entry["files"].items()} != {k: n.format(v=mine) for k, n in FILES[app].items()}:
            found.append(f"{app}: unexpected files")
        for file in entry["files"].values():
            if held.get(file["name"]) != (file["size"], f"sha256:{file['sha256']}"):
                found.append(f"{file['name']} is not the file in the release")
    return found


def main() -> None:
    if len(sys.argv) == 3 and sys.argv[1] == "--file":
        print(sign(Path(sys.argv[2])))
        return
    if len(sys.argv) != 2 or not sys.argv[1].startswith("release-"):
        sys.exit(__doc__)
    tag = sys.argv[1]
    git = ("git", "-C", str(ROOT))
    if run(*git, "rev-parse", "HEAD") != run(*git, "rev-parse", f"{tag}^{{commit}}") or run(*git, "status", "--porcelain"):
        sys.exit(f"check out {tag}, with no changes, first: the release is compared with this checkout")
    release = json.loads(run("gh", "release", "view", tag, "--json", "assets,isDraft"))
    with tempfile.TemporaryDirectory() as tmp:
        run("gh", "release", "download", tag, "--pattern", "apps.json", "--dir", tmp)
        path = Path(tmp) / "apps.json"
        found = problems(tag, json.loads(path.read_text(encoding="utf-8")), release["assets"])
        if found:
            sys.exit("not signed:\n  " + "\n  ".join(found))
        run("gh", "release", "upload", tag, str(sign(path)), "--clobber")
    print(f"signed {tag}")
    if tag.startswith("release-test-"):
        print("a test release: left as a draft")
    elif release["isDraft"]:
        run("gh", "release", "edit", tag, "--draft=false", "--latest")
        print("published")


if __name__ == "__main__":
    main()
