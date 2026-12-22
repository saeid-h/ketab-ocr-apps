#!/bin/bash
# The manual's screenshots (docs/manuals/macos/images/<en|fa>), taken of the app's own window only, from the app built
# by tools/make_app.sh. Everything the app keeps goes to a scratch folder, so your own settings and books are left alone.
# The book models are linked from models/.cache (uv run scripts/fetch_models.py --all).
#   tools/screenshots.sh        (KETAB_SHOTS=<folder> writes the pictures there instead)
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(cd ../.. && pwd)"
APP="$PWD/dist/Ketab OCR.app/Contents/MacOS/KetabOCR"
OUT="${KETAB_SHOTS:-$ROOT/docs/manuals/macos/images}"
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

# shot <lang> <light|dark> <name> <what to wait for> [VAR=value ...]: start the app, wait, capture its window, quit.
# To wait for: a number of seconds, "pages N" (N pages of a book read) or "files" (a book's files made).
shot() {
  local lang=$1 theme=$2 name=$3 wait=$4
  shift 4
  local out="$OUT/$lang/$name.png"
  mkdir -p "$(dirname "$out")"
  env KETAB_OCR_DATA="$DATA" "$@" "$APP" -theme "$theme" >/dev/null 2>&1 &
  local pid=$!
  case $wait in
    pages*) until [ "$(find "$DATA/books" -path '*pages/*.json' 2>/dev/null | wc -l)" -ge "${wait#pages }" ]; do sleep 0.2; done; sleep 1 ;;
    files) until grep -qs '"done" : true' "$DATA"/books/*/job.json; do sleep 0.5; done; sleep 2 ;;
    *) sleep "$wait" ;;
  esac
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
  name=$([ $lang = fa ] && echo گلستان || echo Golestan)  # a document is named after its file
  mkdir -p "$WORK/$lang"
  cp "$ROOT/samples/pages/golestan_worn.png" "$WORK/$lang/$name.png"
  cp "$ROOT/samples/book/golestan_worn.pdf" "$WORK/$lang/$name.pdf"
  image=KETAB_OCR_OPEN="$WORK/$lang/$name.png"
  pdf=KETAB_OCR_OPEN="$WORK/$lang/$name.pdf"
  shot $lang light 02-read 4 "$image"
  rm -rf "$DATA/documents"
  shot $lang light 03-check 8 "$image" KETAB_OCR_STEP=check
  rm -rf "$DATA/documents"
  shot $lang light 04-export 8 "$image" KETAB_OCR_STEP=export
  shot $lang light 05-pdf 4 "$pdf"
  # the book models, as the app installs them: the files and a marker with their sha256
  mkdir -p "$DATA/book-models/book"
  python3 - "$ROOT/models/models.lock.json" "$DATA/book-models/verified" <<'PY'
import json, sys
files = json.load(open(sys.argv[1]))["files"]
open(sys.argv[2], "w").write("\n".join(f"{k} {v['sha256']}" for k, v in sorted(files.items()) if v.get("pack") == "book"))
PY
  for f in layout couplets english tables; do ln -s "$ROOT/models/.cache/book/$f.onnx" "$DATA/book-models/book/$f.onnx"; done
  shot $lang light 06-book-read "pages 4" "$pdf" KETAB_OCR_BOOK="$name"
  rm -rf "$DATA/books"
  shot $lang light 07-book-check 25 "$pdf" KETAB_OCR_BOOK="$name" KETAB_OCR_STEP=check
  rm -rf "$DATA/books"
  shot $lang light 08-book-export files "$pdf" KETAB_OCR_BOOK="$name" KETAB_OCR_STEP=export
  shot $lang light 09-settings 3 KETAB_OCR_SETTINGS=1
  shot $lang light 01-home 3  # with the document and the book of the pictures before
  rm -rf "$DATA/documents"
  shot $lang dark 11-dark 8 "$image" KETAB_OCR_STEP=check
done
