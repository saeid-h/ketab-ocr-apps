#!/bin/bash
# The manual's screenshots (docs/manuals/ios/images/<en|fa>), from the iOS Simulator: only the simulated screen is
# captured (simctl io screenshot). Everything the app keeps goes to a scratch folder. The book models are linked from
# models/.cache (uv run scripts/fetch_models.py --all).
#   apps/ios/tools/prepare.sh && apps/ios/tools/screenshots.sh ["iPhone 17"]
#   (KETAB_SHOTS=<folder> writes the pictures there instead)
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(cd ../.. && pwd)"
DEVICE="${1:-iPhone 17}"
BUNDLE=io.github.saeidh.ketab
OUT="${KETAB_SHOTS:-$ROOT/docs/manuals/ios/images}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

xcodebuild -project KetabOCR.xcodeproj -scheme KetabOCR -configuration Release -sdk iphonesimulator \
  -destination "platform=iOS Simulator,name=$DEVICE" -derivedDataPath build/derived \
  MARKETING_VERSION="$(cat VERSION)" CODE_SIGNING_ALLOWED=NO -quiet build
APP=build/derived/Build/Products/Release-iphonesimulator/KetabOCR.app

xcrun simctl boot "$DEVICE" 2>/dev/null || true
xcrun simctl bootstatus "$DEVICE" -b >/dev/null
xcrun simctl status_bar "$DEVICE" override --time 9:41 --batteryState charged --batteryLevel 100 --wifiBars 3 --cellularBars 4
xcrun simctl install "$DEVICE" "$APP"

# shot <lang> <light|dark> <name> <what to wait for> [VAR=value ...]: start the app, wait, capture the screen.
# To wait for: a number of seconds, "pages N" (N pages of a book read) or "files" (a book's files made).
shot() {
  local lang=$1 theme=$2 name=$3 wait=$4
  shift 4
  local out="$OUT/$lang/$name.png"
  mkdir -p "$(dirname "$out")"
  local env=(SIMCTL_CHILD_KETAB_OCR_DATA="$DATA")
  for kv in "$@"; do env+=("SIMCTL_CHILD_$kv"); done
  xcrun simctl terminate "$DEVICE" $BUNDLE 2>/dev/null || true
  env "${env[@]}" xcrun simctl launch "$DEVICE" $BUNDLE -AppleLanguages "($lang)" -theme "$theme" >/dev/null
  case $wait in
    pages*) until [ "$(find "$DATA/books" -path '*pages/*.json' 2>/dev/null | wc -l)" -ge "${wait#pages }" ]; do sleep 0.2; done; sleep 0.5 ;;
    files) until grep -qs '"done" : true' "$DATA"/books/*/job.json; do
        ! grep -qs "Writing a book failed" "$DATA/crash.log" || { tail -3 "$DATA/crash.log"; exit 1; }
        sleep 0.5
      done; sleep 2 ;;
    *) sleep "$wait" ;;
  esac
  xcrun simctl io "$DEVICE" screenshot "$out" >/dev/null 2>&1
  sips -Z 1300 "$out" >/dev/null  # half the Simulator's size, enough for the manual
  echo "$out"
}

for lang in en fa; do
  DATA="$WORK/data-$lang"
  mkdir -p "$DATA"
  echo "{\"language\": \"$lang\"}" > "$DATA/settings.json"
  name=$([ $lang = fa ] && echo گلستان || echo Golestan)  # a document is named after its file
  mkdir -p "$WORK/$lang"
  cp "$ROOT/samples/pages/golestan_worn.png" "$WORK/$lang/$name.png"
  cp "$ROOT/samples/book/golestan_worn.pdf" "$WORK/$lang/$name.pdf"
  image=KETAB_OCR_OPEN="$WORK/$lang/$name.png"
  pdf=KETAB_OCR_OPEN="$WORK/$lang/$name.pdf"
  shot $lang light 02-read 10 "$image"  # the first start after installing takes longer
  rm -rf "$DATA/documents"
  shot $lang light 03-check 10 "$image" KETAB_OCR_STEP=check
  rm -rf "$DATA/documents"
  shot $lang light 04-export 10 "$image" KETAB_OCR_STEP=export
  shot $lang light 05-pdf 5 "$pdf"
  # the book models, as the app installs them: the files and a marker with their sha256
  mkdir -p "$DATA/book-models/book"
  python3 - "$ROOT/models/models.lock.json" "$DATA/book-models/verified" <<'PY'
import json, sys
files = json.load(open(sys.argv[1]))["files"]
open(sys.argv[2], "w").write("\n".join(f"{k} {v['sha256']}" for k, v in sorted(files.items()) if v.get("pack") == "book"))
PY
  for f in layout couplets english tables; do ln -s "$ROOT/models/.cache/book/$f.onnx" "$DATA/book-models/book/$f.onnx"; done
  shot $lang light 06-book-read "pages 3" "$pdf" KETAB_OCR_BOOK="$name"
  rm -rf "$DATA/books"
  shot $lang light 07-book-check 30 "$pdf" KETAB_OCR_BOOK="$name" KETAB_OCR_STEP=check
  rm -rf "$DATA/books"
  shot $lang light 08-book-export files "$pdf" KETAB_OCR_BOOK="$name" KETAB_OCR_STEP=export
  shot $lang light 09-settings 4 KETAB_OCR_SETTINGS=1
  shot $lang light 01-home 4  # with the document and the book of the pictures before
  rm -rf "$DATA/documents"
  shot $lang dark 11-dark 10 "$image" KETAB_OCR_STEP=check
done
xcrun simctl terminate "$DEVICE" $BUNDLE 2>/dev/null || true
xcrun simctl status_bar "$DEVICE" clear
