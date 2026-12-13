#!/bin/bash
# Builds "Ketab OCR.app" and a .dmg in apps/macos/dist (Apple silicon, macOS 14+). Unsigned: signed ad hoc only.
#   uv run tools/fetch_native.py && uv run ../../scripts/fetch_models.py   (once)
#   tools/make_app.sh [version]   (default: the VERSION file)
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION="${1:-$(cat VERSION)}"
ROOT="$(cd ../.. && pwd)"
APP="dist/Ketab OCR.app"
C="$APP/Contents"

swift build -c release --product KetabOCR -j 1
BIN="$(swift build -c release --product KetabOCR --show-bin-path)/KetabOCR"

rm -rf dist
mkdir -p "$C/MacOS" "$C/Frameworks" "$C/Resources/models/models" "$C/Resources/models/book" "$C/Resources/licenses"
cp "$BIN" "$C/MacOS/KetabOCR"
cp -L vendor/onnxruntime/lib/libonnxruntime.1.dylib "$C/Frameworks/"
cp vendor/pdfium/lib/libpdfium.dylib "$C/Frameworks/"
# only the bundle's own library folder: drop the build machine's paths
for p in $(otool -l "$C/MacOS/KetabOCR" | awk '/LC_RPATH/{getline; getline; print $2}'); do
  [ "$p" = "@executable_path/../Frameworks" ] || install_name_tool -delete_rpath "$p" "$C/MacOS/KetabOCR"
done
install_name_tool -id @rpath/libpdfium.dylib "$C/Frameworks/libpdfium.dylib"

# the reader and the line finder; the book models are downloaded in the app
cp "$ROOT/models/.cache/models/v10.onnx" "$C/Resources/models/models/"
cp "$ROOT/models/.cache/book/lines.onnx" "$C/Resources/models/book/"
cp "$ROOT/models/models.lock.json" "$C/Resources/"
cp "$ROOT/LICENSE" "$ROOT/NOTICE" "$C/Resources/licenses/"
cp "$ROOT/LICENSES/Apache-2.0.txt" "$C/Resources/licenses/"
cp vendor/onnxruntime/LICENSE "$C/Resources/licenses/onnxruntime-LICENSE.txt"
cp vendor/onnxruntime/ThirdPartyNotices.txt "$C/Resources/licenses/onnxruntime-ThirdPartyNotices.txt"
cp vendor/pdfium/LICENSE "$C/Resources/licenses/pdfium-LICENSE.txt"
cp -R vendor/pdfium/licenses "$C/Resources/licenses/pdfium"

ICONSET="$(mktemp -d)/ketab.iconset"
mkdir -p "$ICONSET"
for s in 16 32 128 256; do
  sips -z $s $s Resources/ketab.png --out "$ICONSET/icon_${s}x${s}.png" >/dev/null
  sips -z $((2 * s)) $((2 * s)) Resources/ketab.png --out "$ICONSET/icon_${s}x${s}@2x.png" >/dev/null
done
sips -z 512 512 Resources/ketab.png --out "$ICONSET/icon_512x512.png" >/dev/null
iconutil -c icns "$ICONSET" -o "$C/Resources/ketab.icns"

cat > "$C/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>Ketab OCR</string>
  <key>CFBundleDisplayName</key><string>Ketab OCR</string>
  <key>CFBundleIdentifier</key><string>io.github.saeid-h.ketab-ocr</string>
  <key>CFBundleExecutable</key><string>KetabOCR</string>
  <key>CFBundleIconFile</key><string>ketab</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>$VERSION</string>
  <key>CFBundleVersion</key><string>$VERSION</string>
  <key>CFBundleDevelopmentRegion</key><string>en</string>
  <key>CFBundleLocalizations</key><array><string>en</string><string>fa</string></array>
  <key>LSMinimumSystemVersion</key><string>14.0</string>
  <key>LSApplicationCategoryType</key><string>public.app-category.productivity</string>
  <key>NSHighResolutionCapable</key><true/>
  <key>KetabReleaseTag</key><string>${KETAB_RELEASE_TAG:-}</string>
  <key>NSHumanReadableCopyright</key><string>MIT licence. Built on Ketab OCR by Nima Akbarzadeh (Apache-2.0).</string>
</dict>
</plist>
PLIST

codesign --force --sign - "$C/Frameworks/libonnxruntime.1.dylib" "$C/Frameworks/libpdfium.dylib"
codesign --force --sign - "$APP"
codesign --verify --deep --strict "$APP"

STAGE="$(mktemp -d)/Ketab OCR"
mkdir -p "$STAGE"
cp -R "$APP" "$STAGE/"
ln -s /Applications "$STAGE/Applications"
hdiutil create -quiet -volname "Ketab OCR" -srcfolder "$STAGE" -format UDZO -ov "dist/KetabOCR-$VERSION-macos-arm64.dmg"
echo "dist/KetabOCR-$VERSION-macos-arm64.dmg"
