#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
# SPDX-License-Identifier: GPL-3.0-or-later
"""Turns ScreenshotTest's captures into the README's pictures (needs Pillow).

    MNYBOXD_SCREENSHOT_DIR=/tmp/shots ./gradlew testDebugUnitTest --tests '*ScreenshotTest*'
    python3 tools/readme_images.py /tmp/shots

Writes docs/screenshots: every screen with rounded corners and a thin edge that shows on GitHub's
light and dark pages, the five widgets in one picture, and the bill animation.
"""
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw

# Each picture in docs/screenshots, and the capture it's made from when that has another name.
SCREENS = {
    "home": None, "insights": None, "home-light": None,
    # Add it in seconds
    "quick-add": "favourites-quick-add", "bank-message": None, "note-suggestions": None, "split": None,
    "csv-import": None, "activity": None, "search": None, "select-many": None,
    # Know where you stand
    "safe-to-spend": None, "budgets": None, "calendar": None, "places": None,
    "place": None, "dates": None, "month-start": None, "year": "year-3",
    # Plan ahead
    "afford": None, "forecast": None, "repeating": None, "subscriptions": None,
    "goals": None, "loans": None, "cards": None, "trip": None,
    # Money that adds up
    "accounts": None, "account": None, "transaction": "add-again", "fix-balance": None,
    # Make it yours
    "categories": None, "merge": None, "features": None,
    # Private by design
    "app-lock": None, "hidden-balances": "hidden", "auto-backup": "auto-backup-on", "privacy": None,
}
WIDTH = 480
RADIUS = 40
EDGE_COLOURS = 64
EDGE = (128, 128, 134, 110)
FRAME_MS = 48


def rounded(image, width=WIDTH, radius=RADIUS):
    """Scaled to `width`, corners rounded smoothly, with a hairline edge."""
    image = image.convert("RGBA")
    image = image.resize((width, round(image.height * width / image.width)), Image.LANCZOS)
    big = (image.width * 4, image.height * 4)
    mask = Image.new("L", big, 0)
    box = (0, 0, big[0] - 1, big[1] - 1)
    ImageDraw.Draw(mask).rounded_rectangle(box, radius * 4, fill=255)
    edge = Image.new("L", big, 0)
    ImageDraw.Draw(edge).rounded_rectangle(box, radius * 4, outline=255, width=6)
    mask, edge = (m.resize(image.size, Image.LANCZOS) for m in (mask, edge))
    line = Image.new("RGBA", image.size, EDGE)
    line.putalpha(edge.point(lambda a: a * EDGE[3] // 255))
    image = Image.alpha_composite(image, line)
    image.putalpha(ImageChops.multiply(image.getchannel("A"), mask))
    return image


def stand_ins(colours, count):
    """Up to `count` of the colours, each the furthest from those before it, and which one stands in for each."""
    def gap(a, b):
        return sum((x * a[3] - y * b[3]) ** 2 for x, y in zip(a[:3] + (255,), b[:3] + (255,)))
    picked = [min(colours, key=lambda c: c[3])]
    best = {c: (gap(c, picked[0]), 0) for c in colours}
    while len(picked) < count and max(best.values())[0] > 0:
        picked.append(max(best, key=best.get))
        best = {c: min(so_far, (gap(c, picked[-1]), len(picked) - 1)) for c, so_far in best.items()}
    return picked, {c: i for c, (_, i) in best.items()}


def save_small(image, path):
    """Saves a rounded screen with 256 colours, which looks the same at under half the size."""
    solid = 256 - EDGE_COLOURS
    flat = image.convert("RGB").quantize(solid, method=Image.Quantize.MEDIANCUT, kmeans=6, dither=Image.Dither.NONE)
    palette = flat.getpalette()[:solid * 3]
    palette += [0] * (solid * 3 - len(palette))
    # The see-through pixels, all at the corners, have colours of their own.
    rgba, pixels = image.tobytes(), bytearray(flat.tobytes())
    corners = {n: tuple(rgba[n * 4:n * 4 + 4]) for n in range(len(pixels)) if rgba[n * 4 + 3] < 255}
    picked, index = stand_ins(sorted(set(corners.values())), EDGE_COLOURS)
    for n, colour in corners.items():
        pixels[n] = solid + index[colour]
    small = Image.frombytes("P", image.size, bytes(pixels))
    small.putpalette(palette + [v for c in picked for v in c[:3]])
    small.save(path, optimize=True, transparency=bytes([255] * solid + [c[3] for c in picked]))


def widgets(shots):
    """All five widgets, two by two and one below, on a clear background."""
    tiles = [Image.open(shots / f"widget-{n}.png").convert("RGBA") for n in ("quick_add", "monthly", "add_income", "trend", "favourites")]
    w, h = tiles[0].size
    gap = 24
    sheet = Image.new("RGBA", (2 * w + gap, 3 * h + 2 * gap), (0, 0, 0, 0))
    for i, tile in enumerate(tiles):
        x = (w + gap) // 2 if i == 4 else (i % 2) * (w + gap)
        sheet.paste(tile, (x, (i // 2) * (h + gap)))
    return sheet


def bill(shots, out):
    """Quick Add filled in, which closes; then the bill prints, waits and flies to Activity."""
    first, *rest = sorted((shots / "bill").glob("*.png"))
    frames = [rounded(Image.open(first), 400, 34)]
    times = [1_000]
    for path in rest:
        frame = rounded(Image.open(path), 400, 34)
        if frame.tobytes() == frames[-1].tobytes():
            times[-1] += FRAME_MS
        else:
            frames.append(frame)
            times.append(FRAME_MS)
    times[-1] = max(times[-1], 1_000)
    frames[0].save(out / "bill.webp", save_all=True, append_images=frames[1:], duration=times, loop=0, quality=82, method=6)


def main():
    shots = Path(sys.argv[1])
    out = Path(__file__).resolve().parent.parent / "docs" / "screenshots"
    out.mkdir(parents=True, exist_ok=True)
    for name, capture in SCREENS.items():
        save_small(rounded(Image.open(shots / f"{capture or name}.png")), out / f"{name}.png")
    widgets(shots).save(out / "widgets.png", optimize=True)
    bill(shots, out)


if __name__ == "__main__":
    main()
