"""Render the legacy launcher PNGs (Android 6-7) and the 512x512 Play Store icon.

Uses the same camera geometry as res/drawable/ic_launcher_foreground.xml (192-unit design space).
Run from the repository root: python3 tools/render_icons.py
"""
from PIL import Image, ImageDraw

BLUE = (43, 108, 176, 255)
WHITE = (255, 255, 255, 255)
RED = (229, 57, 53, 255)
SS = 4  # supersampling factor for smooth edges
RES = "app/src/main/res"
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def draw_camera(d, s, ox, oy):
    """Draw the camera; s = scale from design units to pixels, (ox, oy) = offset."""
    def box(x0, y0, x1, y1):
        return [ox + x0 * s, oy + y0 * s, ox + x1 * s, oy + y1 * s]

    def circle(cx, cy, r, fill):
        d.ellipse(box(cx - r, cy - r, cx + r, cy + r), fill=fill)

    d.rounded_rectangle(box(76, 54, 116, 70), radius=4 * s, fill=WHITE)
    d.rounded_rectangle(box(40, 66, 152, 140), radius=10 * s, fill=WHITE)
    circle(96, 103, 24, BLUE)
    circle(96, 103, 13, WHITE)
    circle(136, 80, 6, RED)


def legacy(size, round_icon):
    """Blue circle (or rounded square) with the camera, like the original v1.4 icon."""
    n = size * SS
    img = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    pad = n * 2 / 192
    if round_icon:
        d.ellipse([pad, pad, n - pad, n - pad], fill=BLUE)
    else:
        d.rounded_rectangle([pad, pad, n - pad, n - pad], radius=n * 0.18, fill=BLUE)
    s = n / 192
    draw_camera(d, s, 0, 0)
    return img.resize((size, size), Image.LANCZOS)


def store_icon():
    """Full-bleed square for Google Play (Play applies its own rounded mask)."""
    size = 512
    n = size * SS
    img = Image.new("RGBA", (n, n), BLUE)
    d = ImageDraw.Draw(img)
    s = n * 0.56 / 112  # camera body width = 56% of the icon
    draw_camera(d, s, n / 2 - 96 * s, n / 2 - 97 * s)
    return img.resize((size, size), Image.LANCZOS)


if __name__ == "__main__":
    import os
    for name, px in DENSITIES.items():
        folder = f"{RES}/mipmap-{name}"
        os.makedirs(folder, exist_ok=True)
        legacy(px, False).save(f"{folder}/ic_launcher.png", optimize=True)
        legacy(px, True).save(f"{folder}/ic_launcher_round.png", optimize=True)
    os.makedirs("store", exist_ok=True)
    store_icon().save("store/play-store-icon-512.png", optimize=True)
