# /// script
# requires-python = ">=3.10"
# ///
"""Downloads the native libraries the macOS app links (ONNX Runtime, PDFium; Apple silicon) into apps/macos/vendor,
pinned by version and sha256 — the same versions as the Android and Windows apps.

    uv run apps/macos/tools/fetch_native.py
"""

import hashlib
import shutil
import sys
import tarfile
import tempfile
import urllib.request
from pathlib import Path

VENDOR = Path(__file__).resolve().parents[1] / "vendor"
LIBRARIES = {
    "onnxruntime": (
        "https://github.com/microsoft/onnxruntime/releases/download/v1.32.0/onnxruntime-osx-arm64-1.32.0.tgz",
        "8ddca23f532b9d4fbb279ba9b08dab6c0ac94fdc9aec2eb44a1db7049216c043",
        "onnxruntime-osx-arm64-1.32.0/",  # folder inside the archive
    ),
    "pdfium": (
        "https://github.com/bblanchon/pdfium-binaries/releases/download/chromium/8206/pdfium-mac-arm64.tgz",
        "ff8b91a67548f723170700a4b6ca68d4facf40c12996b503f33b7a8b440fbc45",
        "",
    ),
}


def main() -> None:
    for name, (url, sha256, prefix) in LIBRARIES.items():
        target = VENDOR / name
        stamp = target / ".sha256"
        if stamp.exists() and stamp.read_text().strip() == sha256:
            print(f"{name}: up to date")
            continue
        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp) / "archive.tgz"
            print(f"{name}: downloading {url}")
            urllib.request.urlretrieve(url, archive)
            digest = hashlib.sha256(archive.read_bytes()).hexdigest()
            if digest != sha256:
                sys.exit(f"{name}: sha256 {digest} does not match the pinned {sha256}")
            shutil.rmtree(target, ignore_errors=True)
            target.mkdir(parents=True)
            with tarfile.open(archive) as tar:
                for member in tar.getmembers():
                    if not member.name.startswith(prefix) or member.name == prefix.rstrip("/"):
                        continue
                    member.name = member.name[len(prefix) :]
                    if member.name and ".dSYM" not in member.name and "testdata" not in member.name:
                        tar.extract(member, target, filter="data")
            stamp.write_text(sha256)
            print(f"{name}: ok")


if __name__ == "__main__":
    main()
