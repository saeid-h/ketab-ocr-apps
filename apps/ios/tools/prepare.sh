#!/bin/bash
# Gets the iOS app ready to build: the native libraries (once), the bundled models and licences in build/stage, and
# KetabOCR.xcodeproj from project.yml (XcodeGen). Needs Xcode, uv and xcodegen (brew install xcodegen).
#   apps/ios/tools/prepare.sh        then open apps/ios/KetabOCR.xcodeproj, or run tools/make_ipa.sh
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=../..
[ -d vendor/pdfium.xcframework ] || uv run tools/fetch_native.py
[ -f "$ROOT/models/.cache/models/v10.onnx" ] || uv run "$ROOT/scripts/fetch_models.py"

S=build/stage
rm -rf "$S"
mkdir -p "$S/models/models" "$S/models/book" "$S/licenses"
# the reader and the line finder; the book models are downloaded in the app
/bin/cp -f "$ROOT/models/.cache/models/v10.onnx" "$S/models/models/"
/bin/cp -f "$ROOT/models/.cache/book/lines.onnx" "$S/models/book/"
/bin/cp -f "$ROOT/models/models.lock.json" "$S/"
/bin/cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$ROOT/LICENSES/Apache-2.0.txt" "$S/licenses/"
/bin/cp -f vendor/onnxruntime-LICENSE.txt vendor/onnxruntime-ThirdPartyNotices.txt vendor/pdfium-LICENSE.txt "$S/licenses/"
/bin/cp -R vendor/pdfium-licenses "$S/licenses/pdfium"

xcodegen generate --quiet
echo "ready: apps/ios/KetabOCR.xcodeproj"
