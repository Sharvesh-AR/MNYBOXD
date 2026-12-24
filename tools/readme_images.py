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
    "home": None, "quick-add": "favourites-quick-add", "bank-message": None, "select-many": None,
    "activity": None, "accounts": None, "budgets": None, "safe-to-spend": None, "insights": None,
    "calendar": None, "places": None, "year": "year-3", "afford": None, "forecast": None, "goals": None,
    "subscriptions": None, "loans": None, "cards": None, "trip": None, "home-light": None,
}
WIDTH = 480
RADIUS = 40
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
    """Quick Add filled in, then the bill prints, waits and flies to Activity."""
    first = Image.open(shots / "quick-add.png")
    frames = [rounded(first, 400, 34)]
    times = [1_000]
    # The first frames show Home still tucked behind the closing sheet, which can't be captured.
    for path in sorted((shots / "bill").glob("*.png"))[6:]:
        # A window above the activity can make a capture a pixel taller; every frame must match.
        frame = rounded(Image.open(path).crop((0, 0, *first.size)), 400, 34)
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
        rounded(Image.open(shots / f"{capture or name}.png")).save(out / f"{name}.png", optimize=True)
    widgets(shots).save(out / "widgets.png", optimize=True)
    bill(shots, out)


if __name__ == "__main__":
    main()
