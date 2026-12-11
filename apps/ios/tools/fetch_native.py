# /// script
# requires-python = ">=3.10"
# ///
"""Downloads the native libraries the iOS app links into apps/ios/vendor, pinned by version and sha256: the same
versions as the other apps.

- ONNX Runtime 1.32.0: onnxruntime.xcframework (static; device and simulator) from Microsoft's NuGet package, which
  carries it for .NET on iOS. (The CocoaPods build stops at 1.30.0.)
- PDFium chromium/8206 (bblanchon/pdfium-binaries): the device and simulator frameworks, joined into
  pdfium.xcframework with `xcodebuild -create-xcframework` (needs Xcode).

    uv run apps/ios/tools/fetch_native.py
"""

import hashlib
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
import zipfile
from pathlib import Path

VENDOR = Path(__file__).resolve().parents[1] / "vendor"
ORT = (
    "https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime/1.32.0/microsoft.ml.onnxruntime.1.32.0.nupkg",
    "a9150bc2992cbbb6722070da9910e1ffa989a8bfc67bdd5bb8e745ca755641db",
)
PDFIUM = "https://github.com/bblanchon/pdfium-binaries/releases/download/chromium/8206/"
PDFIUM_FILES = {
    "pdfium-ios-device-arm64.tgz": "ad59aa2301ce0d893b12007cbdb879b44f188d15ffeed147f6175cd2439b1819",
    "pdfium-ios-simulator-arm64.tgz": "06c0c330f1d430d9d71a8cc8e471af86306f74415e1a052f6255198c1f2298b5",
}


def download(url: str, sha256: str, to: Path) -> Path:
    print(f"downloading {url}")
    with urllib.request.urlopen(url) as r, open(to, "wb") as f:
        shutil.copyfileobj(r, f)
    digest = hashlib.sha256(to.read_bytes()).hexdigest()
    if digest != sha256:
        sys.exit(f"{to.name}: sha256 {digest}, expected {sha256}")
    return to


def main() -> None:
    if VENDOR.exists():
        shutil.rmtree(VENDOR)
    (VENDOR / "include").mkdir(parents=True)
    with tempfile.TemporaryDirectory() as tmp:
        t = Path(tmp)
        nupkg = download(*ORT, t / "ort.nupkg")
        with zipfile.ZipFile(nupkg) as z:
            z.extract("runtimes/ios/native/onnxruntime.xcframework.zip", t)
            (VENDOR / "onnxruntime-LICENSE.txt").write_bytes(z.read("LICENSE"))
            (VENDOR / "onnxruntime-ThirdPartyNotices.txt").write_bytes(z.read("ThirdPartyNotices.txt"))
        with zipfile.ZipFile(t / "runtimes/ios/native/onnxruntime.xcframework.zip") as z:
            z.extractall(VENDOR)
        headers = VENDOR / "onnxruntime.xcframework/ios-arm64/onnxruntime.framework/Headers"
        shutil.copytree(headers, VENDOR / "include/onnxruntime")

        frameworks = []
        for name, sha in PDFIUM_FILES.items():
            folder = t / name.removesuffix(".tgz")
            with tarfile.open(download(PDFIUM + name, sha, t / name)) as tar:
                tar.extractall(folder, filter="data")
            frameworks += ["-framework", str(folder / "lib/pdfium.framework")]
        shutil.copytree(folder / "include", VENDOR / "include/pdfium")
        shutil.copy(folder / "LICENSE", VENDOR / "pdfium-LICENSE.txt")
        shutil.copytree(folder / "licenses", VENDOR / "pdfium-licenses")
        subprocess.run(["xcodebuild", "-create-xcframework", *frameworks, "-output", str(VENDOR / "pdfium.xcframework")],
                       check=True, stdout=subprocess.DEVNULL)
    print(f"done: {VENDOR}")


if __name__ == "__main__":
    main()
