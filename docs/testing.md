# Testing

## The idea

The Python package `ketab-ocr` is the reference. Every app runs its own port of the same pipeline, so every app is
tested against what the reference does on the same images, **at every step**: a port that reads one sample right by
luck but cuts its lines differently fails.

```
samples/lines/*.png ──► scripts/make_golden.py (ketab-ocr 1.7.0, pinned models) ──► samples/expected/reference.json
                                                                                  samples/golden/<image>/…
                    ──► each app's golden tests ──► same contrast, boxes, crops and text?
```

## The samples

16 line images ([samples/MANIFEST.md](../samples/MANIFEST.md)): ketab-ocr's own test images, synthetic lines with a
known text (half-spaces, digits, English, vowel marks, brackets, white on dark, uneven light, three lines) and real
1921 newspaper scans (including three lines whose ink touches). Two pages and a PDF wait for page and book mode.

`samples/ground_truth.json` holds the exact text of 13 of them. The reference reads all 13 without an error, with and
without the line finder; on the touching lines it needs the finder (`plain` mode gives garbage, as expected).

## What the golden files hold

| file | content | a port must match |
|---|---|---|
| `expected/reference.json` → `finder` / `plain` | text, visual string, confidence and CER of line mode with and without the line finder | the text exactly |
| `expected/reference.json` → `finder_boxes` | the line finder's boxes on the strong-contrast image | count equal, each side within 3 px |
| `golden/<image>/contrast.png`, `contrast_gentle.png` | `normalize_contrast` strong and gentle | mean difference ≤ 0.5 grey level |
| `golden/<image>/crop_<i>.png` | the line crops, with the line finder | count equal, size within 2 px |
| `golden/<image>/input_<i>.npy` | each crop scaled to the model's input (float32 `[48, W]`) | for debugging a port |

The test book (Golestan, `book/test_book.pdf`, and its page 3 as `pages/golestan_p3.png`) is also what the manuals,
screenshots and demos show: clean, typeset and public-domain text. The *Kaveh* scans stay for the tests: real 1921
letterpress with show-through, a harder case than anyone's screenshots.

Book mode has its own reference: `expected/book/` holds what ketab-ocr's book converter makes of the typeset test book
`book/test_book.pdf` (see [MANIFEST](../samples/MANIFEST.md#the-test-book)). A port must give each page the same lines
(text exact, role and paragraph start equal, box within 3 px), the same reading order, couplet pairs, contents entries
and tables, and the same `book.md`.

Regenerate after changing samples or upstream (the results are committed):

```bash
uv run scripts/fetch_models.py
uv run scripts/make_golden.py      # dependencies locked in scripts/make_golden.py.lock
```

CI (`samples.yml`) regenerates them on every change to `samples/`, `scripts/` or `models/` and fails if they differ
from the committed files.

## Android

| tests | where | how |
|---|---|---|
| unit (JVM) | `apps/android/ocr-core/src/test` | `./gradlew :ocr-core:testDebugUnitTest`: bidi against all 32 reference strings and ketab-ocr's own bidi cases; bands, rows, percentiles, Python rounding, CTC, Clipper offset |
| golden (device) | `apps/android/ocr-core/src/androidTest/.../GoldenTest.kt` | `./gradlew :ocr-core:connectedDebugAndroidTest` with a phone or emulator: contrast, finder boxes, crops and text of every sample, both modes |

The golden tests run on a device because they need OpenCV's and ONNX Runtime's Android builds (the same versions as
the reference). CI runs them on an emulator. Result on 0.1.0: **all 4 golden tests pass, all 16 samples identical
to Python**, on a Galaxy S25 Ultra (Android 17) and on the API 36 emulator.

## Manual checks before a release

1. Install the release APK on a phone; read `samples/lines/real_kaveh_paragraph.png` from the gallery, a camera
   photo of a printed page (select one paragraph) and a shared screenshot.
2. Switch the language; check Help and About.
3. Take the manual's screenshots ([releasing.md](releasing.md)).
