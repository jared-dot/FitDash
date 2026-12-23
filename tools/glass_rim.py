"""Draws the widgets' lit rim as nine-patch images: a dark hairline outside, then a 1 dp light line, bright at the top left
and faint at the bottom right. Corners never stretch, so they stay round whatever size a launcher gives the widget.
Run from the project folder: python3 tools/glass_rim.py"""
import math
import os
from PIL import Image

SIZES = {'large': 28, 'medium': 24, 'small': 20}  # Same radii as values/dimens.xml, in dp
DENSITIES = {'xhdpi': 2, 'xxhdpi': 3, 'xxxhdpi': 4}
HAIR, LINE, MIDDLE = 0.55, 1.0, 48  # dp
STEPS = 5  # Samples per pixel, each way


def draw(radius, scale, dark):
    side = 2 * radius + MIDDLE
    n = round(side * scale)
    bright, hairline = (0.62, 0.26) if dark else (0.95, 0.32)
    image = Image.new('RGBA', (n + 2, n + 2), (0, 0, 0, 0))
    px = image.load()
    for y in range(n):
        for x in range(n):
            if min(x, y, n - 1 - x, n - 1 - y) > radius * scale * 0.5 + 2:
                continue
            white = black = 0.0
            for i in range(STEPS):
                for j in range(STEPS):
                    u, v = (x + (i + 0.5) / STEPS) / scale, (y + (j + 0.5) / STEPS) / scale
                    # Distance inside one rounded outline, so both lines share exactly the same curve
                    dx, dy = max(radius - u, u - (side - radius), 0), max(radius - v, v - (side - radius), 0)
                    inside = radius - math.hypot(dx, dy) if dx and dy else min(u, v, side - u, side - v)
                    if 0 <= inside < HAIR:
                        black += 1
                    elif HAIR <= inside < HAIR + LINE:
                        white += bright * max(0.14, 1 - 0.38 * u / side - 0.62 * v / side)
            white, black = white / STEPS ** 2, black / STEPS ** 2 * hairline
            alpha = white + black
            if alpha:
                px[x + 1, y + 1] = (round(255 * white / alpha),) * 3 + (round(255 * alpha),)
    start, end = round(radius * scale) + 1, n - round(radius * scale) + 1
    for i in range(start, end):
        px[i, 0] = px[0, i] = (0, 0, 0, 255)
    # No padding marks would mean "same as the stretch area", so say the whole inside is content
    for i in range(1, n + 1):
        px[i, n + 1] = px[n + 1, i] = (0, 0, 0, 255)
    return image


for name, radius in SIZES.items():
    for folder, scale in DENSITIES.items():
        path = f'app/src/main/res/drawable-{folder}'
        os.makedirs(path, exist_ok=True)
        for tone in ('dark', 'light'):
            draw(radius, scale, tone == 'dark').save(f'{path}/glass_rim_{name}_{tone}.9.png', optimize=True)
