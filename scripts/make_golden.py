# /// script
# requires-python = ">=3.10"
# dependencies = ["ketab-ocr==1.8.0"]
# ///
"""Run the Python reference (ketab-ocr, pinned model) on samples/ and write what every app is tested against.

    uv run scripts/fetch_models.py && uv run scripts/make_golden.py
    uv run scripts/make_golden.py --check    # compare with the committed files instead (CI)

Writes
  samples/expected/reference.json   per image: truth (None for real scans), finder boxes, text, visual (left-to-right) string, confidence, CER vs ground truth,
                                     for line mode without the line finder ("plain") and with it ("finder")
  samples/golden/<image>/contrast.png, contrast_gentle.png   `normalize_contrast` (uint8, exact)
  samples/golden/<image>/crop_<i>.png   the line crops `line_crops` cuts with the line finder (uint8, exact)
  samples/golden/<image>/input_<i>.npy  the model input for each crop (float32 [48, W], ink 1, paper 0)
  samples/expected/book/<page>.json      book mode on samples/book/test_book.pdf: each page's lines (box, text, role),
                                         reading order, couplet pairs, pictures and tables, as ketab_ocr.book writes them
  samples/expected/book/book.md          the Markdown the book converter writes for it
  samples/expected/book/summary.json     per page: CER and roles against samples/book/ground_truth.json

Keep the dependency pin above equal to "pypi" in models/models.lock.json (scripts/bump_upstream.py prints a reminder).
"""

from __future__ import annotations

import json
import os
import shutil
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SAMPLES = ROOT / "samples"
CACHE = ROOT / "models" / ".cache"

for knob in ("KETAB_FLATTEN", "KETAB_UNEVEN", "KETAB_INK_LEVEL", "KETAB_GROW", "KETAB_GAP", "KETAB_FAINT", "KETAB_THIN"):
    if knob in os.environ:  # the reference must run with the library's defaults
        sys.exit(f"unset {knob} first")

import numpy as np  # noqa: E402
from PIL import Image  # noqa: E402

import ketab_ocr  # noqa: E402
from ketab_ocr import KetabOCR  # noqa: E402
from ketab_ocr.ocr import line_crops, normalize_contrast, scale_to_height, to_gray  # noqa: E402


def cer(hyp: str, ref: str) -> float:
    """Character error rate in % (Levenshtein distance / reference length)."""
    prev = list(range(len(ref) + 1))
    for i, h in enumerate(hyp, 1):
        cur = [i]
        for j, r in enumerate(ref, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (h != r)))
        prev = cur
    return round(100.0 * prev[-1] / max(1, len(ref)), 2)


def generate(out_dir: Path) -> None:
    lock = json.loads((ROOT / "models" / "models.lock.json").read_text(encoding="utf-8"))
    if lock["pypi"] != f"ketab-ocr=={ketab_ocr.__version__}":
        sys.exit(f"installed ketab-ocr {ketab_ocr.__version__} does not match the lock ({lock['pypi']})")
    reader = CACHE / "models" / "v10.onnx"
    finder = CACHE / "book" / "lines.onnx"
    if not reader.exists() or not finder.exists():
        sys.exit("models missing: run `uv run scripts/fetch_models.py` first")

    plain = KetabOCR(reader, lines=None)
    with_finder = KetabOCR(reader, lines=finder)
    truth = json.loads((SAMPLES / "ground_truth.json").read_text(encoding="utf-8"))

    golden = out_dir / "golden"
    shutil.rmtree(golden, ignore_errors=True)
    report = {
        "ketab_ocr": ketab_ocr.__version__,
        "model": "models/v10.onnx",
        "hf_revision": lock["revision"],
        "images": {},
    }
    names = sorted(f"lines/{p.name}" for p in (SAMPLES / "lines").glob("*.png"))
    for name in names:
        path = SAMPLES / name
        entry = {"truth": truth.get(name)}  # None for real scans: apps are scored against the reference text
        for mode, ocr in (("plain", plain), ("finder", with_finder)):
            r = ocr.recognize([path])[0]
            entry[mode] = {
                "text": r.text,
                "visual": r.visual,
                "confidence": round(r.confidence, 4),
                "cer": cer(r.text, truth[name]) if name in truth else None,
            }
        # the app's default path is the finder mode: store what it sees at each step
        gray = to_gray(Image.open(path))
        entry["finder_boxes"] = [[round(float(v), 1) for v in b] for b in with_finder.finder.detect(normalize_contrast(gray))]
        out = golden / Path(name).stem
        out.mkdir(parents=True)
        Image.fromarray(normalize_contrast(gray)).save(out / "contrast.png")
        Image.fromarray(normalize_contrast(gray, gentle=True)).save(out / "contrast_gentle.png")
        for i, crop in enumerate(line_crops(gray, split=True, finder=with_finder.finder.detect)):
            Image.fromarray(crop).save(out / f"crop_{i}.png")
            np.save(out / f"input_{i}.npy", scale_to_height(crop, plain.line_height).astype(np.float32))
        report["images"][name] = entry
        show = lambda v: "   n/a " if v is None else f"{v:6.2f}%"  # noqa: E731
        print(f"{show(entry['plain']['cer'])}  {show(entry['finder']['cer'])}  {name}")

    scored = [e for e in report["images"].values() if e["truth"] is not None]
    plain_mean = np.mean([e["plain"]["cer"] for e in scored])
    finder_mean = np.mean([e["finder"]["cer"] for e in scored])
    report["mean_cer"] = {"plain": round(float(plain_mean), 2), "finder": round(float(finder_mean), 2)}
    print(f"mean CER  plain {plain_mean:.2f}%  finder {finder_mean:.2f}%")
    (out_dir / "expected").mkdir(parents=True, exist_ok=True)
    (out_dir / "expected" / "reference.json").write_text(
        json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    generate_book(out_dir / "expected" / "book")


def generate_book(out: Path) -> None:
    """Book mode on the typeset test book: the page analysis every port must reproduce."""
    from ketab_ocr.book import convert
    from ketab_ocr.book.convert import load_models

    missing = [n for n in ("layout", "couplets", "english", "tables") if not (CACHE / "book" / f"{n}.onnx").exists()]
    if missing:
        sys.exit(f"book models missing ({', '.join(missing)}): run `uv run scripts/fetch_models.py` first")
    pdf = SAMPLES / "book" / "test_book.pdf"
    with tempfile.TemporaryDirectory() as tmp:
        result = convert(pdf, tmp, models=load_models(model_dir=CACHE), title="گلستان")
        markdown = Path(result.markdown).read_text(encoding="utf-8")
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    truth = json.loads((SAMPLES / "book" / "ground_truth.json").read_text(encoding="utf-8"))["pages"]
    summary = {"source": "samples/book/test_book.pdf", "pages": []}
    for page, want in zip(result.pages, truth):
        d = page.to_dict()
        d["source"]["pdf"] = "samples/book/test_book.pdf"  # not the absolute path of this machine
        for asset in d["assets"]:
            asset["score"] = round(asset["score"], 3)
        (out / f"{page.name}.json").write_text(json.dumps(d, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
        got = [page.lines[i] for i in page.order]
        text = "\n".join(line.text for line in got)
        roles = sum(a.role.value == b["role"] for a, b in zip(got, want["lines"]))
        summary["pages"].append({
            "page": page.name,
            "lines": len(got),
            "truth_lines": len(want["lines"]),
            "cer": cer(text, "\n".join(line["text"] for line in want["lines"])),
            "roles_same": roles,
        })
        print(f"{summary['pages'][-1]['cer']:6.2f}%  {page.name}  roles {roles}/{len(want['lines'])}")
    (out / "book.md").write_text(markdown, encoding="utf-8")
    (out / "summary.json").write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def check() -> None:
    """Regenerate into a temporary folder and compare with the committed files. Exact for text and pixels; ONNX
    Runtime's float results differ in the last bits between machines (macOS arm64 vs. Linux x86_64 moves the line
    finder's boxes up to 1.5 px), so boxes get the ports' tolerance of 3 px and confidences 0.01."""
    with tempfile.TemporaryDirectory() as tmp:
        fresh = Path(tmp)
        generate(fresh)
        problems = []
        new = json.loads((fresh / "expected" / "reference.json").read_text(encoding="utf-8"))
        old = json.loads((SAMPLES / "expected" / "reference.json").read_text(encoding="utf-8"))
        if sorted(new["images"]) != sorted(old["images"]):
            problems.append("the list of samples changed")
        for name in sorted(set(new["images"]) & set(old["images"])):
            a, b = new["images"][name], old["images"][name]
            for mode in ("plain", "finder"):
                if a[mode]["text"] != b[mode]["text"]:
                    problems.append(f"{name} ({mode}): text {a[mode]['text']!r} != committed {b[mode]['text']!r}")
                if abs(a[mode]["confidence"] - b[mode]["confidence"]) > 0.01:
                    problems.append(f"{name} ({mode}): confidence {a[mode]['confidence']} != {b[mode]['confidence']}")
            boxes_a, boxes_b = sorted(a["finder_boxes"]), sorted(b["finder_boxes"])
            if len(boxes_a) != len(boxes_b) or any(
                abs(x - y) > 3 for p, q in zip(boxes_a, boxes_b) for x, y in zip(p, q)
            ):
                problems.append(f"{name}: line boxes {boxes_a} != committed {boxes_b}")
            stem = Path(name).stem
            files_a = sorted(p.name for p in (fresh / "golden" / stem).glob("*.png"))
            files_b = sorted(p.name for p in (SAMPLES / "golden" / stem).glob("*.png"))
            if files_a != files_b:
                problems.append(f"{name}: golden files {files_a} != committed {files_b}")
                continue
            for f in files_a:
                x = np.asarray(Image.open(fresh / "golden" / stem / f), dtype=np.int16)
                y = np.asarray(Image.open(SAMPLES / "golden" / stem / f), dtype=np.int16)
                if x.shape != y.shape or np.abs(x - y).max() > 1:
                    problems.append(f"{name}: {f} differs")
        problems += check_book(fresh / "expected" / "book", SAMPLES / "expected" / "book")
        if problems:
            sys.exit("golden outputs are out of date (run `uv run scripts/make_golden.py`):\n" + "\n".join(problems))
        print("golden outputs match the reference")


def check_book(new_dir: Path, old_dir: Path) -> list[str]:
    """Book pages: same lines (text exact, role, box within 3 px), order, couplets and assets; the same Markdown.
    A tiny box (a page number, a note mark) may move a little more between machines: the line finder grows each box
    from its float map, so it gets up to a quarter of its short side."""
    problems = []
    new_files = sorted(p.name for p in new_dir.glob("*.json"))
    if new_files != sorted(p.name for p in old_dir.glob("*.json")):
        return [f"book: files {new_files} differ from the committed ones"]
    def near(a: list, b: list) -> bool:
        if len(a) != len(b):
            return False
        room = max(3, 0.25 * min(b[2] - b[0], b[3] - b[1])) if len(b) == 4 else 3
        return all(abs(x - y) <= room for x, y in zip(a, b))
    for name in new_files:
        if name == "summary.json":
            continue
        a = json.loads((new_dir / name).read_text(encoding="utf-8"))
        b = json.loads((old_dir / name).read_text(encoding="utf-8"))
        if len(a["lines"]) != len(b["lines"]):
            problems.append(f"book {name}: {len(a['lines'])} lines != committed {len(b['lines'])}")
            continue
        for i, (x, y) in enumerate(zip(a["lines"], b["lines"])):
            if (x["text"], x["role"], x["start"], x["reader"]) != (y["text"], y["role"], y["start"], y["reader"]):
                problems.append(f"book {name} line {i}: {x['role']} {x['text']!r} != committed {y['role']} {y['text']!r}")
            elif not near(x["box"], y["box"]):
                problems.append(f"book {name} line {i}: box {x['box']} != committed {y['box']}")
        for key in ("order", "pairs", "entries"):
            if a[key] != b[key]:
                problems.append(f"book {name}: {key} {a[key]} != committed {b[key]}")
        if [(x["label"], x["cells"], x["spans"]) for x in a["assets"]] != [(y["label"], y["cells"], y["spans"]) for y in b["assets"]] \
                or not all(near(x["box"], y["box"]) for x, y in zip(a["assets"], b["assets"])):
            problems.append(f"book {name}: pictures/tables differ")
    if (new_dir / "book.md").read_text(encoding="utf-8") != (old_dir / "book.md").read_text(encoding="utf-8"):
        problems.append("book: book.md differs")
    return problems


if __name__ == "__main__":
    if "--check" in sys.argv[1:]:
        check()
    else:
        generate(SAMPLES)
