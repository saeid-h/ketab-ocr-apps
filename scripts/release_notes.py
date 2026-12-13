# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""Write the notes of a combined release (every app in one release, docs/releasing.md).

    uv run scripts/release_notes.py release-2026.12.20 > notes.md
    uv run scripts/release_notes.py release-test-1 --allow-unreleased > notes.md   # a dry run

Each app's version is read from its own file; an app whose version is the same as in the previous combined release
(or, before the first one, its last own tag) is marked unchanged. Each changed app's notes come from its
"### [<version>]" section of CHANGELOG.md; with --allow-unreleased a missing section falls back to "### Unreleased".
"""

from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REPO = "https://github.com/saeid-h/ketab-ocr-apps"

# name, tag prefix of the 0.1 releases, file and pattern of its version, download line ({v}: version)
APPS = [
    ("Android", "android", "apps/android/app/build.gradle.kts", r'val appVersion = "([^"]+)"',
     "`ketab-ocr-android-{v}-arm64-v8a.apk` (almost every phone; `armeabi-v7a`: older 32-bit phones, "
     "`x86_64`: emulators)"),
    ("Windows", "windows", "apps/windows/src/Ketab.App/Ketab.App.csproj", r"<Version>([^<]+)</Version>",
     "`KetabOCR-{v}-windows-x64.exe`: run it, nothing to install (Windows 10 or 11, 64-bit; not code-signed: "
     "More info → Run anyway)"),
    ("Python", "python", "apps/python/ketab_gui.py", r'^APP_VERSION = "([^"]+)"$',
     "`ketab_gui.py` for Windows, macOS and Linux: `uv run {url}/ketab_gui.py`"),
    ("macOS", "macos", "apps/macos/VERSION", r"^(\S+)$",
     "`KetabOCR-{v}-macos-arm64.dmg` (Apple silicon, macOS 14 or newer; not notarized: System Settings → "
     "Privacy & Security → Open Anyway)"),
    ("iOS", "ios", "apps/ios/VERSION", r"^(\S+)$",
     "`KetabOCR-{v}-ios.ipa`, unsigned: install with AltStore or Sideloadly (iOS 17 or newer)"),
]


def git(*args: str) -> str:
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, check=True).stdout


def version(path: str, pattern: str, ref: str | None) -> str | None:
    try:
        text = git("show", f"{ref}:{path}") if ref else (ROOT / path).read_text(encoding="utf-8")
    except subprocess.CalledProcessError:
        return None
    m = re.search(pattern, text, re.MULTILINE)
    return m.group(1) if m else None


def previous(tag: str, prefix: str) -> str | None:
    """The newest tag before `tag` starting with `prefix` (test tags never count)."""
    tags = [t for t in git("tag", "--list", f"{prefix}*", "--sort=-creatordate").split() if t != tag]
    return next((t for t in tags if not t.startswith("release-test")), None)


def section(app: str, v: str, allow_unreleased: bool) -> str:
    out: dict[str, list[str]] = {}
    current_app = current = None
    for line in (ROOT / "CHANGELOG.md").read_text(encoding="utf-8").splitlines():
        if line.startswith("## "):
            current_app, current = line[3:].strip(), None
        elif line.startswith("### "):
            current = line[4:].strip()
        elif current_app == app and current is not None:
            out.setdefault(current, []).append(line)
    for head, lines in out.items():
        if head.startswith(f"[{v}]"):
            return "\n".join(lines).strip()
    if allow_unreleased and "Unreleased" in out:
        return "\n".join(out["Unreleased"]).strip()
    sys.exit(f"CHANGELOG.md has no '### [{v}]' section under '## {app}'")


def main() -> None:
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if len(args) != 1:
        sys.exit(__doc__)
    tag, allow_unreleased = args[0], "--allow-unreleased" in sys.argv
    lock = json.loads((ROOT / "models" / "models.lock.json").read_text(encoding="utf-8"))
    url = f"{REPO}/releases/download/{tag}"
    blob = f"{REPO}/blob/{tag}"
    last = previous(tag, "release-")
    rows, changes = [], []
    for name, prefix, path, pattern, download in APPS:
        v = version(path, pattern, None)
        if v is None:
            sys.exit(f"no version in {path}")
        before = version(path, pattern, last) if last else (previous(tag, f"{prefix}-v") or "")[len(prefix) + 2:] or None
        status = "unchanged" if v == before else "new"
        manual = f"[manual]({blob}/docs/manuals/{prefix}/en.md) · [راهنما]({blob}/docs/manuals/{prefix}/fa.md)"
        rows.append(f"| {name} | {v} ({status}) | {download.format(v=v, url=url)} | {manual} |")
        if status == "new":
            changes.append(f"### {name} {v}\n\n{section(name, v, allow_unreleased)}")
    print(f"Ketab OCR apps, {tag}. Every app is attached, also those unchanged since the last release.\n")
    print("| app | version | download | how to use |\n|---|---|---|---|")
    print("\n".join(rows))
    print(
        f"\n`ketab-book-models-{lock['revision'][:10]}.zip` is the book models pack (Apache-2.0): the apps download it "
        "when you first convert a book; you don't need to download it yourself. `models.json` is the model list "
        "the apps read when you check for model updates. `SHA256SUMS.txt` holds the "
        "checksums of every file.\n"
    )
    print(
        f"Built on [Ketab OCR](https://github.com/iw4p/ketab-ocr) {lock['upstream_tag']} by Nima Akbarzadeh "
        f"([@iw4p](https://github.com/iw4p)); models from [huggingface.co/{lock['hf_repo']}]"
        f"(https://huggingface.co/{lock['hf_repo']}) at revision `{lock['revision'][:10]}`. Thank you!\n"
    )
    print("## Changes\n")
    print("\n\n".join(changes) if changes else "No app changed.")


if __name__ == "__main__":
    main()
