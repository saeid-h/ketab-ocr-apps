# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""Build the app list the apps check for their own updates (docs/decisions/0013-app-updates.md): dist/apps.json,
attached to every release.

    uv run scripts/make_apps_json.py release-2026.12.21       # -> dist/apps.json, from the built files in dist/

It holds every app's version, its files with size and sha256, and what is new in English and Farsi (whats-new.json, a
few plain lines written for each release). Its layout (`schema`) can only grow: released apps read it.
"""

from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path

from release_notes import APPS, ROOT, version

DIST = ROOT / "dist"
SCHEMA = 1
FILES = {  # app -> kind of device -> file name ({v}: version)
    "android": {abi: f"ketab-ocr-android-{{v}}-{abi}.apk" for abi in ("arm64-v8a", "armeabi-v7a", "x86_64")},
    "windows": {"x64": "KetabOCR-{v}-windows-x64.exe"},
    "python": {"any": "ketab_gui.py"},
    "macos": {"arm64": "KetabOCR-{v}-macos-arm64.dmg"},
    "ios": {"any": "KetabOCR-{v}-ios.ipa"},
}


def build(tag: str, versions: dict[str, str], news: dict, dist: Path) -> dict:
    if not (news.get("en", "").strip() and news.get("fa", "").strip()):
        raise SystemExit("whats-new.json needs text in en and fa")
    apps = {}
    for app, kinds in FILES.items():
        files = {}
        for kind, pattern in kinds.items():
            path = dist / pattern.format(v=versions[app])
            files[kind] = {
                "name": path.name,
                "size": path.stat().st_size,
                "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
            }
        apps[app] = {"version": versions[app], "files": files}
    return {"schema": SCHEMA, "release": tag, "news": {"en": news["en"], "fa": news["fa"]}, "apps": apps}


def main() -> None:
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    versions = {prefix: version(path, pattern, None) for _, prefix, path, pattern, _ in APPS}
    news = json.loads((ROOT / "whats-new.json").read_text(encoding="utf-8"))
    out = DIST / "apps.json"
    text = json.dumps(build(sys.argv[1], versions, news, DIST), indent=2, ensure_ascii=False)
    out.write_text(text + "\n", encoding="utf-8")
    print(out)


if __name__ == "__main__":
    main()
