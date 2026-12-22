# Samples

The shared test data for every app. Each app's tests read these files and must agree with the Python reference
([docs/testing.md](../docs/testing.md)).

| folder | what |
|---|---|
| `lines/` | images of one or a few text lines: the input of line mode |
| `pages/` | whole scanned pages: the input of page and book mode (Phase 1b, 1c) |
| `pdf/` | a small scanned PDF for book conversion (Phase 1c) |
| `book/` | the typeset test book for book mode: `book.json` (its content), `test_book.pdf` (6 scanned-style A5 pages), `ground_truth.json` (every printed line with its role) |
| `ground_truth.json` | the exact text of the images where it is known (hand-checked or rendered from known text) |
| `synthetic.json` | text, font and style of the synthetic lines, input of `scripts/render_synthetic.swift` |
| `expected/reference.json` | what the Python reference (ketab-ocr 1.8.1, pinned model) reads, with and without the line finder, its line boxes and its character error rate |
| `expected/book/` | what the reference's book mode makes of `book/test_book.pdf`: each page's lines, roles, reading order, couplets and tables, the Markdown output, and a summary against the ground truth |
| `golden/<image>/` | the reference's intermediate steps: `contrast.png`, `contrast_gentle.png`, `crop_<i>.png`, `input_<i>.npy` |

`expected/` and `golden/` are written by `uv run scripts/make_golden.py`; do not edit them by hand.

## Sources and licences

| files | source | licence | ground truth |
|---|---|---|---|
| `lines/upstream_line.png`, `lines/upstream_line_numbers.png` | [ketab-ocr](https://github.com/iw4p/ketab-ocr) `tests/data/` | Apache-2.0 | from ketab-ocr's tests |
| `lines/upstream_example_1.png` … `_3.png` | [ketab-ocr](https://github.com/iw4p/ketab-ocr) `assets/` (README examples) | Apache-2.0 | from ketab-ocr's tests |
| `lines/synth_*.png` | rendered by this project (`scripts/render_synthetic.swift`) with Vazirmatn and Noto Naskh Arabic | MIT (images); fonts OFL-1.1, not redistributed | exact: the rendered text |
| `pages/kaveh_1921_no11_p2.jpg`, `pages/kaveh_1921_no11_p3.jpg` | *Kaveh*, new series, year 2, no. 11, Berlin, 2 November 1921, pages 2–3, [Wikimedia Commons](https://commons.wikimedia.org/wiki/File:%DA%A9%D8%A7%D9%88%D9%87%D8%8C_%D8%AF%D9%88%D8%B1%D9%87%D9%94_%D8%AC%D8%AF%DB%8C%D8%AF%D8%8C_%D8%B3%D8%A7%D9%84_%D8%AF%D9%88%D9%91%D9%85%D8%8C_%D8%B4%D9%85%D8%A7%D8%B1%D9%87%D9%94_%DB%B1%DB%B1%D8%8C_%DB%B2%DB%B4_%D8%AE%D8%B1%D8%AF%D8%A7%D8%AF_%DB%B1%DB%B2%DB%B9%DB%B0_%DB%8C%D8%B2%D8%AF%DA%AF%D8%B1%D8%AF%DB%8C%D8%8C_%DB%B1_%D8%B1%D8%A8%DB%8C%D8%B9%E2%80%8C%D8%A7%D9%84%D8%A7%D9%88%D9%84_%DB%B1%DB%B3%DB%B3%DB%B9_%D9%82%D9%85%D8%B1%DB%8C%D8%8C_%DB%B2_%D9%86%D9%88%D8%A7%D9%85%D8%A8%D8%B1_%DB%B1%DB%B9%DB%B2%DB%B1_%D9%85%DB%8C%D9%84%D8%A7%D8%AF%DB%8C.pdf), rendered at 1280 px wide | public domain | none: scored against the reference |
| `pdf/kaveh_1921_no11_2pages.pdf` | the two pages above (front page first) as a scanned PDF | public domain | none |
| `book/test_book.pdf`, `book/ground_truth.json` | typeset by this project (`swift scripts/render_book.swift` from `book/book.json`) with Parastoo and Vazirmatn; the text is Saadi's *Golestan* (1258) and a ghazal of Hafez (14th century), public domain; footnotes and contents written for this project | MIT (images); fonts OFL-1.1, not redistributed | exact: the typeset text |
| `pages/golestan_p3.png` | page 3 of `book/test_book.pdf` (the preface), its scan taken out of the PDF unchanged (1165 × 1654, 200 dpi) | MIT | the typeset text (`book/ground_truth.json`) |
| `pages/golestan_worn.png`, `book/golestan_worn.pdf` | `pages/golestan_p3.png` and `book/test_book.pdf` with two lines each on pages 3 and 5 blurred and faded by this project, so that the reader is not sure of them; for the Check step in tests and manuals, no golden output | MIT | as above |
| `app-update/apps.json`, `apps.json.sig` | a list of versions signed with the update key, for the apps' tests ([releasing](../docs/releasing.md#update-signing)) | MIT | made by this project |
| `lines/real_kaveh_line.png`, `real_kaveh_paragraph.png` (page 3, right column), `real_kaveh_digits.png` (page 2, list of corrections) | cut from the pages above | public domain | none: scored against the reference |

## What each sample tests

| sample | tests |
|---|---|
| `upstream_*` | the README examples: digits ۲۵۰٬۰۰۰ with the Persian thousands separator, `Python 3.13` inside Persian, brackets |
| `synth_zwnj` | half-spaces (ZWNJ) kept as printed |
| `synth_digits` | Persian digits in running text |
| `synth_mixed` | English words inside a Persian line (bidi order) |
| `synth_vowels` | printed vowel marks (kasra) kept |
| `synth_brackets` | brackets mirrored correctly |
| `synth_inverted` | light text on a dark background |
| `synth_shaded` | uneven lighting across the line |
| `synth_three_lines` | an image of three lines, read line by line |
| `real_kaveh_line` | a real 1921 scan, letterpress type |
| `real_kaveh_paragraph` | three real lines with some show-through from the back of the page |
| `real_kaveh_digits` | three lines whose ink touches: only the line finder separates them (without it the reader fails, in Python as in every port) |

## The test book

Six A5 pages, rendered at 200 dpi and stored as one image per page, like a scanned book:

| page | tests |
|---|---|
| 1 | title page: large title (read as a picture by the layout model), centred lines |
| 2 | contents: titles with page numbers (the reference reads them as a table) |
| 3 | running header, heading, justified paragraphs with raised footnote markers, short couplets between prose, footnotes under a rule, page number |
| 4 | paragraphs and couplets; one long couplet whose halves the line finder joins into one line |
| 5 | chapter heading and sub-heading, a story with a couplet |
| 6 | a ghazal of five couplets, set in two columns |

The reference does not read every page perfectly (`expected/book/summary.json`): the ports must reproduce what it does,
mistakes included, and the ground truth shows where book mode can still improve.

## Adding a sample

1. Put the image in `lines/` (or `pages/`) and record its source and licence here. Only public-domain, CC0, CC-BY or
   Apache/MIT-licensed material, and nothing that shows a private person.
2. If you know the exact text, add it to `ground_truth.json` (`"lines/<file>": "<text>"`, lines joined with `\n`).
3. Run `uv run scripts/make_golden.py` and commit the new `expected/` and `golden/` files with the image.
4. Run every app's golden tests (see [docs/testing.md](../docs/testing.md)).
