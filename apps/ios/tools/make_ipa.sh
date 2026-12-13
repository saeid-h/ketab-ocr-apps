#!/bin/bash
# Builds the unsigned .ipa for sideloading (AltStore, Sideloadly): dist/KetabOCR-<version>-ios.ipa.
#   apps/ios/tools/prepare.sh && apps/ios/tools/make_ipa.sh
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=$(cat VERSION)
rm -rf build/Release dist
xcodebuild -project KetabOCR.xcodeproj -scheme KetabOCR -configuration Release -sdk iphoneos \
  -destination generic/platform=iOS -derivedDataPath build/derived \
  MARKETING_VERSION="$VERSION" KETAB_RELEASE_TAG="${KETAB_RELEASE_TAG:-}" CODE_SIGNING_ALLOWED=NO -quiet build
APP=build/derived/Build/Products/Release-iphoneos/KetabOCR.app
mkdir -p build/Release/Payload dist
/bin/cp -R "$APP" build/Release/Payload/
(cd build/Release && zip -qry "../../dist/KetabOCR-$VERSION-ios.ipa" Payload)
ls -l dist
