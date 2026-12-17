#!/usr/bin/env python3
"""Draws the TV banner (res/drawable-xhdpi/banner.png) and icon.png (release asset) with Pillow."""
import os
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FONT = os.path.join(ROOT, "app/src/main/res/font/space_grotesk.ttf")
GROUND = (7, 9, 13)
ACCENT = (242, 165, 65)


def glow(size, center, radius, color, alpha):
    layer = Image.new("RGBA", size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    x, y = center
    d.ellipse((x - radius, y - radius, x + radius, y + radius), fill=color + (alpha,))
    return layer.filter(ImageFilter.GaussianBlur(radius * 0.6))


def house(d, cx, cy, s, width):
    # same shape as the adaptive icon (108-unit grid, centred on 54/54)
    def p(x, y):
        return (cx + (x - 54) * s, cy + (y - 54) * s)
    lines = [[(32, 54), (54, 35), (76, 54)], [(38, 49), (38, 74), (70, 74), (70, 49)], [(48, 74), (48, 61), (60, 61), (60, 74)]]
    for pts in lines:
        d.line([p(*q) for q in pts], fill=ACCENT, width=width, joint="curve")
        for q in (pts[0], pts[-1]):
            x, y = p(*q)
            r = width / 2
            d.ellipse((x - r, y - r, x + r, y + r), fill=ACCENT)


def font(size, weight=700):
    f = ImageFont.truetype(FONT, size)
    try:
        f.set_variation_by_axes([weight])
    except Exception:
        pass
    return f


def banner(scale=2):
    w, h = 320 * scale, 180 * scale
    img = Image.new("RGBA", (w, h), GROUND + (255,))
    img = Image.alpha_composite(img, glow((w, h), (int(w * 0.18), int(h * 0.2)), int(h * 0.75), ACCENT, 90))
    img = Image.alpha_composite(img, glow((w, h), (int(w * 0.95), int(h * 0.9)), int(h * 0.7), (26, 63, 115), 140))
    d = ImageDraw.Draw(img)
    house(d, int(w * 0.14), int(h * 0.5), 1.05 * scale, int(4.5 * scale))
    d.text((int(w * 0.255), int(h * 0.5)), "Hauszentrale", font=font(31 * scale), fill=(238, 241, 245), anchor="lm")
    return img.resize((320, 180), Image.LANCZOS).convert("RGB")


def icon(size=512):
    img = Image.new("RGBA", (size, size), GROUND + (255,))
    img = Image.alpha_composite(img, glow((size, size), (int(size * 0.3), int(size * 0.25)), int(size * 0.55), ACCENT, 70))
    d = ImageDraw.Draw(img)
    house(d, size // 2, size // 2, size / 108 * 1.0, int(size / 108 * 5))
    return img.convert("RGB")


out = os.path.join(ROOT, "app/src/main/res/drawable-xhdpi")
os.makedirs(out, exist_ok=True)
banner().save(os.path.join(out, "banner.png"))
icon().save(os.path.join(ROOT, "icon.png"))
print("banner.png und icon.png erzeugt")
