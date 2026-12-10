#!/bin/bash
# The manual's screenshots (docs/manuals/macos/images/<en|fa>), taken of the app's own window only, from the app built
# by tools/make_app.sh. Everything the app keeps goes to a scratch folder, so your own settings and books are left alone.
# The book models are linked from models/.cache (uv run scripts/fetch_models.py --all).
#   tools/screenshots.sh
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(cd ../.. && pwd)"
APP="$PWD/dist/Ketab OCR.app/Contents/MacOS/KetabOCR"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

cat > "$WORK/winid.swift" <<'SWIFT'
import CoreGraphics
let list = CGWindowListCopyWindowInfo([.optionOnScreenOnly, .excludeDesktopElements], kCGNullWindowID) as! [[String: Any]]
for w in list where (w[kCGWindowOwnerPID as String] as? Int) == Int(CommandLine.arguments[1]) && (w[kCGWindowLayer as String] as? Int) == 0 {
    print(w[kCGWindowNumber as String]!)
    break
}
SWIFT
swiftc -O "$WORK/winid.swift" -o "$WORK/winid"

# shot <lang> <name> <seconds or a file to wait for> [VAR=value ...]: start the app, wait, capture its window, quit
shot() {
  local lang=$1 name=$2 wait=$3
  shift 3
  local out="$ROOT/docs/manuals/macos/images/$lang/$name.png"
  mkdir -p "$(dirname "$out")"
  env KETAB_OCR_DATA="$DATA" "$@" "$APP" >/dev/null 2>&1 &
  local pid=$!
  if [[ $wait =~ ^[0-9]+$ ]]; then
    sleep "$wait"
  else
    for _ in $(seq 600); do grep -q '"done" : true' "$wait" 2>/dev/null && break; sleep 1; done
    sleep 2
  fi
  local id
  id="$("$WORK/winid" $pid)"
  screencapture -x -o -l "$id" "$out" || echo "could not capture $name: the display must be awake and unlocked" >&2
  kill $pid
  wait $pid 2>/dev/null || true
  echo "$out"
}

for lang in en fa; do
  DATA="$WORK/data-$lang"
  mkdir -p "$DATA"
  echo "{\"language\": \"$lang\"}" > "$DATA/settings.json"
  shot $lang 01-home 4
  shot $lang 02-result 12 KETAB_OCR_OPEN="$ROOT/samples/pages/kaveh_1921_no11_p2.jpg" KETAB_OCR_READ=page
  shot $lang 03-pdf 14 KETAB_OCR_OPEN="$ROOT/samples/pdf/kaveh_1921_no11_2pages.pdf" KETAB_OCR_PAGE=2 KETAB_OCR_READ=page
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
