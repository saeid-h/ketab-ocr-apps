# /// script
# requires-python = ">=3.10"
# dependencies = ["numpy==2.3.5", "pillow==12.0.0", "pypdfium2==5.1.0"]
# ///
"""Make the worn copies of the Golestan samples that the Check step is tested and shown with: a few lines have broken
print, as on a poor scan, so the reader is not sure of them.

    uv run scripts/make_worn.py       # -> samples/pages/golestan_worn.png, samples/book/golestan_worn.pdf

The PDF holds the pages of samples/book/test_book.pdf as images; two of them are worn.
"""

from __future__ import annotations

import io
from pathlib import Path

import numpy as np
import pypdfium2 as pdfium
from PIL import Image, ImageFilter

SAMPLES = Path(__file__).resolve().parent.parent / "samples"
WORN = {  # page index -> how much ink is left, and the worn lines: (x0, y0, x1, y1) as parts of the page
    2: (0.41, [(0.237, 0.531, 1.0, 0.562), (0.443, 0.619, 0.964, 0.650)]),
    4: (0.38, [(0.360, 0.291, 1.0, 0.316), (0.0, 0.573, 1.0, 0.602)]),
}


def wear(page: Image.Image, ink: float, lines: list[tuple[float, float, float, float]]) -> Image.Image:
    w, h = page.size
    pixels = np.asarray(page).copy()
    noise = (np.random.default_rng(7).random((h // 3 + 1, w // 3 + 1)) * 255).astype(np.uint8)
    lost = np.asarray(Image.fromarray(noise).resize((w, h), Image.Resampling.BILINEAR)) / 255 > ink
    broken = Image.fromarray(np.where(lost, 255, pixels).astype(np.uint8))
    worn = np.asarray(broken.filter(ImageFilter.GaussianBlur(2)))
    for x0, y0, x1, y1 in lines:
        area = slice(int((y0 - 0.006) * h), int((y1 + 0.006) * h)), slice(int(x0 * w), int(x1 * w))
        pixels[area] = worn[area]
    return Image.fromarray(pixels)


def main() -> None:
    pdf = pdfium.PdfDocument(SAMPLES / "book" / "test_book.pdf")
    out = pdfium.PdfDocument.new()
    for k in range(len(pdf)):
        page = pdf[k]
        image = page.render(scale=2200 / page.get_height()).to_pil().convert("L")
        if k in WORN:
            image = wear(image, *WORN[k])
        if k == 2:
            image.save(SAMPLES / "pages" / "golestan_worn.png", optimize=True)
        data = io.BytesIO()
        image.save(data, "JPEG", quality=85)
        data.seek(0)
        jpeg = pdfium.PdfImage.new(out)
        jpeg.load_jpeg(data)
        size = page.get_size()
        jpeg.set_matrix(pdfium.PdfMatrix().scale(*size))
        sheet = out.new_page(*size)
        sheet.insert_obj(jpeg)
        sheet.gen_content()
    out.save(SAMPLES / "book" / "golestan_worn.pdf")


if __name__ == "__main__":
    main()
