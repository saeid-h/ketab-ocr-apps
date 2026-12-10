# /// script
# requires-python = ">=3.10"
# dependencies = ["pillow>=11"]
# ///
"""Draws the app icon (the Android launcher icon: an open book in a scanner's corner marks, crossed by a scan line) as
apps/windows/src/Ketab.App/Assets/ketab.ico and ketab.png. Run: uv run apps/windows/tools/make_icon.py"""
from pathlib import Path

from PIL import Image, ImageDraw

S = 1024  # drawn large, then scaled down for each icon size
OUT = Path(__file__).resolve().parents[1] / "src/Ketab.App/Assets"


def cubic(p0, p1, p2, p3, n=40):
    return [tuple((1 - t) ** 3 * a + 3 * (1 - t) ** 2 * t * b + 3 * (1 - t) * t * t * c + t ** 3 * d
                  for a, b, c, d in zip(p0, p1, p2, p3)) for t in (i / n for i in range(n + 1))]


def draw() -> Image.Image:
    k = S / 108  # the Android vector is 108 units; the art is scaled 0.8 round the centre, then filled out to the tile
    z = 1.25  # the tile has no round mask: show the art larger than in the adaptive icon

    def p(x, y):
        return ((54 + (x - 54) * 0.8 * z) * k, (54 + (y - 54) * 0.8 * z) * k)

    bg = Image.new("RGBA", (S, S))
    g = ImageDraw.Draw(bg)
    for i in range(2 * S):  # diagonal gradient #17777D -> #0A3A3E
        t = i / (2 * S)
        c = tuple(round(a + (b - a) * t) for a, b in zip((0x17, 0x77, 0x7D), (0x0A, 0x3A, 0x3E)))
        g.line([(i, 0), (0, i)], fill=c + (255,), width=2)
    mask = Image.new("L", (S, S))
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=int(0.22 * S), fill=255)
    img = Image.new("RGBA", (S, S))
    img.paste(bg, mask=mask)
    d = ImageDraw.Draw(img, "RGBA")
    w = int(3.2 * 0.8 * z * k)
    for pts in ([(28, 38), (28, 28), (38, 28)], [(70, 28), (80, 28), (80, 38)], [(80, 70), (80, 80), (70, 80)],
                [(38, 80), (28, 80), (28, 70)]):
        d.line([p(*q) for q in pts], fill="white", width=w, joint="curve")
        for q in (pts[0], pts[2]):
            x, y = p(*q)
            d.ellipse([x - w / 2, y - w / 2, x + w / 2, y + w / 2], fill="white")
    left = cubic((54, 42), (48, 38.5), (42, 37.5), (36, 38.5)) + cubic((36, 69), (42, 68), (48, 69), (54, 72.5))
    right = cubic((54, 42), (60, 38.5), (66, 37.5), (72, 38.5)) + cubic((72, 69), (66, 68), (60, 69), (54, 72.5))
    d.polygon([p(*q) for q in left], fill="#FFFFFF")
    d.polygon([p(*q) for q in right], fill="#E8F3F3")
    for x0, y0, x1 in ((40, 46, 50), (42, 51.5, 50), (44, 63, 50), (58, 46, 68), (60, 51.5, 68), (58, 63, 68)):
        d.rectangle([p(x0, y0), p(x1, y0 + 2.2)], fill="#0F5257")
    d.rectangle([p(31, 55), p(77, 61)], fill=(0xFF, 0xC8, 0x57, 0x40))
    d.rectangle([p(31, 57.2), p(77, 58.8)], fill="#FFC857")
    return img


if __name__ == "__main__":
    icon = draw()
    icon.resize((512, 512), Image.LANCZOS).save(OUT / "ketab.png")
    icon.save(OUT / "ketab.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
    print("wrote", OUT / "ketab.ico")
