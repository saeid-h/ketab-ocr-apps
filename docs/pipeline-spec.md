# Pipeline spec: what every port must do

The exact algorithm of ketab-ocr's line mode (ketab-ocr 1.8.1: `src/ketab_ocr/ocr.py`, `bidi.py`,
`book/models/text_lines.py`), written down for porting. The Python code in [upstream/ketab-ocr](../upstream/) is the
authority when this page and the code disagree; the golden tests ([testing.md](testing.md)) decide whether a port is
right. The Android port ([apps/android/ocr-core](../apps/android/ocr-core/src/main/kotlin/io/github/saeidh/ketab/core/))
follows this page function for function and can serve as a second example.

Book mode is not spelled out step by step: its ports follow the upstream files one to one ([section 9](#9-book-mode-where-each-upstream-file-went)).

## Overview

```
image ─► to_gray ─► line_crops ─────────────────────────────────► scale_to_height ─► batch ─► reader ─► CTC ─► bidi
                       │  normalize_contrast (strong) → ink masks → text_bands
                       │  normalize_contrast (gentle) → the pixels that are cut out
                       └─ LineFinder.detect (on the strong image) → finder_rows (when it sees more lines)
```

`read(image)` returns the lines' texts joined with `"\n"`, in reading (logical) order.

## Numeric rules that matter

Ports differ from Python in small ways that change pixels. These are the ones that bit us:

| Python / numpy | what to do |
|---|---|
| `np.percentile(a, q)` | linear interpolation between the sorted values at ranks `floor(i)` and `ceil(i)`, `i = q/100·(n−1)`; on 8-bit images use the histogram |
| `round(x)` | **half to even** (`round(2.5) == 2`): `Math.rint`, `MidpointRounding.ToEven`, `.toNearestOrEven` |
| `int(x)`, `.astype(np.int32)`, `.astype(np.uint8)` | truncate toward zero (no rounding), after `np.clip` where the code clips |
| `a // b` on ints | floor division |
| `uint8 array.astype(np.float32) / x * 255` | float32 arithmetic (NEP 50: Python floats do not widen float32 arrays) |
| PIL `convert("L")` | `L = (19595·R + 38470·G + 7471·B + 0x8000) >> 16`, alpha ignored |
| `min(seq, key=…)`, `max(…)`, `sorted(…)` | the **first** extreme wins; sorts are stable |
| OpenCV | use the same major version as the reference (OpenCV **5.1** now); in OpenCV 5 `minAreaRect`, `boxPoints`, `contourArea` and `arcLength` are in the `geometry` module |

## 1. `to_gray(image)`

8-bit gray as PIL's `convert("L")`. Phones: apply the EXIF rotation when decoding (Android's `ImageDecoder` does).

## 2. `normalize_contrast(gray, gentle)`

Returns dark text on light paper. Two versions are made of every image: `g` (strong, `gentle=False`, used to find
the ink and the lines) and `read` (`gentle=True`, the pixels the reader sees).

1. If `min(h, w) < 4`: return unchanged.
2. **Dark background**: `lo, hi = percentile(gray, 1, 99)`; if `hi − lo ≥ 25` and fewer than half the pixels are
   `> (lo + hi) / 2`, invert (`255 − v`).
3. If `min(h, w) ≥ 8`, **paper**: `k = max(3, (min(h, w) // 3) | 1)`; `paper = blur(morphologyEx(gray, CLOSE,
   ellipse(k, k)), (k, k))` (OpenCV default borders). `p_lo, p_hi = percentile(paper, 5, 95)`. If not gentle, or
   `p_hi − p_lo > 40`: `gray = clip(gray_f32 / max(paper_f32, 1) · 255, 0, 255)` truncated to uint8.
4. **Stretch**: `lo, hi = percentile(gray, 1, 99)`; if not gentle, or `hi − lo < 100`: if `hi − lo ≥ 25`,
   `gray = clip((gray_f32 − lo) · (255 / (hi − lo)), 0, 255)` truncated (the percentiles of the image *after* step 3).

## 3. `line_crops(gray, split=True, finder)`

1. `g = normalize_contrast(gray)`, `read = normalize_contrast(gray, gentle=True)`.
2. If `min(g.shape) < 4` or `max(g) − min(g) < 25`: return `[read]`.
3. `blurred = medianBlur(g, 3)`; `otsu` = the threshold `cv2.threshold(blurred, 0, 255, BINARY | OTSU)` returns;
   `lo = min(blurred)`, `hi = percentile(blurred, 99)`; `strict = min(otsu, lo + 0.5·(hi − lo))`,
   `loose = min(otsu, lo + 0.8·(hi − lo))`.
4. Masks: `ink = blurred ≤ strict`; then `ink = joined(g ≤ strict, ink)`; `soft = joined(g ≤ loose, ink)`.
   `joined(mask, seeds)`: label `mask` (`connectedComponents`, 8-connected); keep the components that contain a pixel
   of `seeds & mask` (never label 0), OR with `seeds`. If that result covers more than 30% of the image **and** has
   more than `3·max(1, count(seeds))` pixels, return `seeds` instead (a pattern, not strokes). If there is at most one
   label, return `seeds`.
5. `bands = text_bands(ink)` (below).
6. With a finder and `split`: `boxes = finder.detect(g)`; `rows = finder_rows(boxes, ink)`; use `rows` instead of
   `bands` when `len(rows) > len(bands)` and the boxes hold at least 60% of the ink pixels (`ink_in`: a box covers
   rows `int(max(0, y0)) … ceil(y1)` and columns `int(max(0, x0)) … ceil(x1)`, end exclusive).
7. No bands: return `[read]`. If not `split` or one band: keep only the tallest band (first one on ties).
8. For each band `i` (`top`, `bottom`): `cols` = columns with ink in `ink[top:bottom]` (skip the band if none);
   `th = bottom − top`; `up = (bands[i−1].bottom + top) // 2` or 0; `down = (bottom + bands[i+1].top) // 2` or `h`;
   `grow = max(1, round(0.3·th))`; `left, right = cols[0], cols[-1] + 1`; `need = max(1, 0.003·(right − left))`.
   Grow `t` up while `t > max(up, top − grow)` and row `t−1` of `soft[:, left:right]` has `≥ need` pixels; grow `b`
   down likewise (`b < min(down, bottom + grow)`, row `b`); grow `left` while `left > max(0, cols[0] − grow)` and
   column `left−1` of `soft[t:b]` has any pixel; grow `right` while `right < min(w, cols[-1] + 1 + grow)` and column
   `right` of `soft[t:b]` has any. Then `th = b − t`, `pv = max(2, round(0.2·th))`, `ph = max(2, round(0.4·th))`, crop
   `read[max(up, t − pv) : min(down, b + pv), max(0, left − ph) : right + ph]`.
9. No crop made: `[read]`.

### `text_bands(ink)`

1. A row is text when it has more than `max(1, 0.003·w)` ink pixels. Runs of text rows → `runs` `[a, b)`.
2. Join a run to the previous one when the gap `a − prev.b ≤ max(1, 0.15·tallest)` (tallest of the raw runs).
3. With the new `tallest`: `bands` = runs at least `0.4·tallest` tall. Every thinner run, tallest first: find the band
   with the smallest `max(a − band.b, band.a − b)`; if that distance is `≤ 0.5·band height`, widen the band to include
   the run (dots and vowel marks); else if the run is at least `0.25·tallest` tall, it is a line of small print.
4. Add the small-print lines, sort by `(top, bottom)`. Drop bands touching the top or bottom edge that are shorter
   than `0.75·tallest` (a cut-off neighbour), unless that drops all.

### `finder_rows(boxes, ink)`

1. Boxes tallest first; a box joins the first row it overlaps by at least half the smaller height; else it starts a
   row.
2. Drop rows shorter than `0.4·tallest`; sort; drop edge rows (`top ≤ 1` or `bottom ≥ h − 1`) shorter than
   `0.75·tallest` unless that drops all.
3. Cuts: `[0] + [round((row.bottom + next.top) / 2)] + [h]`. For each row: `margin = 0.15·height`,
   `top = max(cut_before, int(row.top − margin))`, `bottom = min(cut_after, int(ceil(row.bottom + margin)))`; keep
   `[first ink row, last ink row + 1)` within that range.

## 4. Line finder (`book/lines.onnx`, PP-OCRv5 mobile DBNet)

`detect(gray)` on the **strong** image `g`:

1. Images at least 160 px tall: `detect_raw(gray)`.
2. Smaller: pad 8 px on every side (`BORDER_REPLICATE`); `scale = min(4, 160 / padded_h)`; if `scale > 1`, resize by
   `fx = fy = scale` with `INTER_CUBIC` (let OpenCV compute the size). Map each box back (`/scale − 8`), clamp to the
   image, keep boxes at least 2×2.

`detect_raw`:

1. `ratio = 960 / max(h, w)` if the long side is over 960, else 1; `rh = max(round(int(h·ratio) / 32)·32, 32)`, same
   for `rw`. Resize (`INTER_LINEAR`) when the size changes. Three equal channels, `(v/255 − mean[c]) / std[c]` with
   `mean = (0.485, 0.456, 0.406)`, `std = (0.229, 0.224, 0.225)`, float32, NCHW `[1, 3, rh, rw]`, input name `x`.
2. Output `[1, 1, rh, rw]` probabilities. `mask = prob > 0.3`; `findContours(RETR_LIST, CHAIN_APPROX_SIMPLE)`; at most
   1000 contours.
3. For each contour: `mini_box` = `minAreaRect` → `boxPoints` (float32), sorted by x; left pair and right pair each
   ordered by y → `[top-left, top-right, bottom-right, bottom-left]`; `short = min(rect size)`. Skip if `short < 3`.
   **Score**: on the window `floor/ceil` of the box's extent clamped to the map, `fillPoly` the box (corner coordinates
   minus the window origin, truncated to int) with 1 and take `mean(prob, mask)`; skip if `< 0.6`.
4. **Unclip**: `distance = contourArea(box) · 1.5 / arcLength(box, closed)`; offset the box polygon outward by
   `distance` the way Clipper's `ClipperOffset` does with round joins (corner coordinates truncated to integers first,
   arc tolerance 0.25, output rounded half away from zero; the Android port has a 60-line version). `mini_box` again;
   skip if `short < 5`.
5. Scale corners to the image (`x·w/rw`, `y·h/rh`), `round` half to even, clip to `[0, w]`/`[0, h]`; the line box is
   the axis-aligned extent.

## 5. `scale_to_height(crop, 48)`

`new_w = max(8, min(1600, round(w·48 / h)))`; `resize(INTER_AREA)` to `(new_w, 48)`; `x = 1 − v/255` (float32; ink 1).

## 6. Reader (`models/v10.onnx`)

- Metadata: `alphabet` (JSON list of 181 strings; class `k` is `alphabet[k−1]`, class 0 the CTC blank),
  `line_height` (48), `version`. Show the version from `models.lock.json` (older files carried a wrong label).
- Inputs: `image` float32 `[N, 1, 48, W]` with `W = round_up(max width + 16, 4)`, every line left-aligned and padded
  with 0; `widths` int64 `[N]`, each line's own width. Outputs: `logprobs` `[N, T, 182]`, `lengths` int64 `[N]`.
- **Batching**: sort the lines by width; a batch grows while `count · width_of_next ≤ 65 536`. Results are put back
  in input order.

## 7. CTC decoding

For frames `0 … lengths[n] − 1`: `best = argmax` (first max), `p = exp(max)`. A non-blank class different from the
previous frame's class adds its letter with confidence `p`; the same class again raises that letter's confidence to
the max. Strip the string (it is the *visual*, left-to-right string). Confidence of a line = mean of its letters'
confidences (0 when empty); of an image = mean over its non-empty lines.

## 8. Bidi: visual → logical (`bidi.py`)

The model reads left to right, so its output is visual order. `logical_from_visual(visual)`:

1. No R/AL character: return it unchanged.
2. Three candidates: `islands(visual, digits_join=True)`, `reverse_runs(visual)`, `islands(visual, digits_join=False)`.
3. For paragraph base 1 (RTL) then 0 (LTR), return the first candidate whose `visual_label(candidate, base)` equals
   the visual string; else the first candidate.

`visual_label` = UAX #9 (rules W1–W7, N0 bracket pairs, N1–N2, I1–I2, L1, L2 with mirroring of `()[]{}<>«»‹›`) as
written in `bidi.py`, with Python's `unicodedata.bidirectional` classes (unassigned → `ON`; boundary neutrals such as
ZWNJ are skipped and take their neighbour's level). Port `bidi.py` literally: its small departures from the full
UAX #9 (no explicit embeddings, the N0 simplification) are part of the contract. Then strip the result.

## 9. Book mode: where each upstream file went

Book mode is ported file for file; the golden book test ([testing.md](testing.md)) checks every port against the
Python output for the test book, line for line, with the same roles, reading order and Markdown.
A saved page's lines also hold what the apps' Check step needs and the reference does not have: `confidence` (the
reader's mean letter confidence) and `checked` (the user looked at the line). A corrected line's `visual` is made from
its text again with `visual_label`.

| ketab-ocr 1.8.1 (`src/ketab_ocr/book/`) | C# (`apps/windows/src/Ketab.Core/Book/`) | Kotlin (`…/core/book/`) | Swift (`KetabCore/Book/`) |
|---|---|---|---|
| `lines/detect.py`, `layout/analyze.py`, `layout/assets.py` | `Analyze.cs` | `Analyze.kt` | `Analyze.swift` |
| `lines/boxes.py` | `Boxes.cs` | `Boxes.kt` | `Boxes.swift` |
| `layout/rules.py`, `layout/book_rules.py`, `layout/footnotes.py` | `Rules.cs`, `BookRules.cs`, `Footnotes.cs` | same names | same names |
| `models/*.py` | `Models.cs` | `BookModels.kt` and others | `Models.swift` |
| `output/*.py` | `Export.cs`, `Render.cs`, `SearchablePdf.cs` | same names | same names |

Added in 1.6.2 and 1.7.0 (each port has them under the Python names):

- `part_overlaps`: two wide boxes side by side on a row (couplet halves) that overlap are cut at the widest blank
  column between them (ink: Otsu threshold of the page).
- `verse_rows`: on a page with a gutter of couplets (`_gutter`) that `rules.is_verse` accepts, pieces of one
  half-line are joined and specks in the gutter dropped; when the boxes change, every line is read again.
- `_pairs_in_order`: the reading order puts each right-to-left couplet right half first, where its first half stood.
- `_few_lines` / `_plain`: one or two stacked lines in a short image are body text in top-to-bottom order, with no
  regions (no page numbers, pictures or blocks).
- `_in_rows` (1.8.1): a column's lines are read row by row, each row right to left (left to right for code and Latin).
  Where rows of two lines show a gutter, a line across it cuts the column into segments; a segment of six or more rows
  with full-width running text on both sides is two columns: the right one top to bottom, then the left one.
- `text_pictures(…, page_area)`: a picture covering the whole image is text when one of its lines has a Persian word
  and such lines are most of its lines.
