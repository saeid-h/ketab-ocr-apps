#!/bin/bash
# The manual's screenshots (docs/manuals/ios/images/<en|fa>), from the iOS Simulator: only the simulated screen is
# captured (simctl io screenshot). Everything the app keeps goes to a scratch folder. The book models are linked from
# models/.cache (uv run scripts/fetch_models.py --all).
#   apps/ios/tools/prepare.sh && apps/ios/tools/screenshots.sh ["iPhone 17"]
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(cd ../.. && pwd)"
DEVICE="${1:-iPhone 17}"
BUNDLE=io.github.saeidh.ketab
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

xcodebuild -project KetabOCR.xcodeproj -scheme KetabOCR -configuration Release -sdk iphonesimulator \
  -destination "platform=iOS Simulator,name=$DEVICE" -derivedDataPath build/derived CODE_SIGNING_ALLOWED=NO -quiet build
APP=build/derived/Build/Products/Release-iphonesimulator/KetabOCR.app

xcrun simctl boot "$DEVICE" 2>/dev/null || true
xcrun simctl bootstatus "$DEVICE" -b >/dev/null
xcrun simctl status_bar "$DEVICE" override --time 9:41 --batteryState charged --batteryLevel 100 --wifiBars 3 --cellularBars 4
xcrun simctl install "$DEVICE" "$APP"

# shot <lang> <name> <seconds or a file to wait for> [VAR=value ...]: start the app, wait, capture the screen
shot() {
  local lang=$1 name=$2 wait=$3
  shift 3
  local out="$ROOT/docs/manuals/ios/images/$lang/$name.png"
  mkdir -p "$(dirname "$out")"
  local env=(SIMCTL_CHILD_KETAB_OCR_DATA="$DATA")
  for kv in "$@"; do env+=("SIMCTL_CHILD_$kv"); done
  xcrun simctl terminate "$DEVICE" $BUNDLE 2>/dev/null || true
  env "${env[@]}" xcrun simctl launch "$DEVICE" $BUNDLE -AppleLanguages "($lang)" >/dev/null
  if [[ $wait =~ ^[0-9]+$ ]]; then
    sleep "$wait"
  else
    for _ in $(seq 900); do grep -q '"done" : true' "$wait" 2>/dev/null && break; sleep 1; done
    sleep 2
  fi
  xcrun simctl io "$DEVICE" screenshot "$out" >/dev/null
  sips -Z 1300 "$out" >/dev/null  # half the Simulator's size, enough for the manual
  echo "$out"
}

for lang in en fa; do
  DATA="$WORK/data-$lang"
  mkdir -p "$DATA"
  echo "{\"language\": \"$lang\"}" > "$DATA/settings.json"
  shot $lang 01-home 10  # the first start after installing takes longer
  shot $lang 02-result 14 KETAB_OCR_OPEN="$ROOT/samples/pages/kaveh_1921_no11_p2.jpg" KETAB_OCR_READ=page
  shot $lang 03-pdf 16 KETAB_OCR_OPEN="$ROOT/samples/pdf/kaveh_1921_no11_2pages.pdf" KETAB_OCR_PAGE=2 KETAB_OCR_READ=page
  shot $lang 04-models 4 KETAB_OCR_TAB=books
  # the book models, as the app installs them: the files and a marker with their sha256
  mkdir -p "$DATA/book-models/book"
  python3 - "$ROOT/models/models.lock.json" "$DATA/book-models/verified" <<'PY'
import json, sys
files = json.load(open(sys.argv[1]))["files"]
open(sys.argv[2], "w").write("\n".join(f"{k} {v['sha256']}" for k, v in sorted(files.items()) if v.get("pack") == "book"))
PY
  for f in layout couplets english tables; do ln -s "$ROOT/models/.cache/book/$f.onnx" "$DATA/book-models/book/$f.onnx"; done
  shot $lang 05-book "$DATA/books/screenshot/job.json" KETAB_OCR_TAB=books KETAB_OCR_CONVERT="$ROOT/samples/book/test_book.pdf" KETAB_OCR_TITLE="گلستان"
  shot $lang 06-help 4 KETAB_OCR_TAB=about
done
xcrun simctl terminate "$DEVICE" $BUNDLE 2>/dev/null || true
xcrun simctl status_bar "$DEVICE" clear
