#!/usr/bin/env python3
"""Draws the 3DS PORT launcher icon (the yellow smiley) at every screen density.

Pure standard library — no Pillow, no ImageMagick — so CI and a fresh checkout can both
regenerate it. Run from the repo root:

    python3 tools/make-icon.py

Writes port/res/mipmap-<density>/ic_launcher_smiley.png. tools/apply-port.sh copies those into
the core's Android project and points the manifest at them.
"""

import os
import struct
import zlib

YELLOW = (0xF7, 0xD2, 0x1B)
INK = (0x14, 0x14, 0x14)

# Android's launcher icon sizes: 48 dp at mdpi, scaled by each density factor.
SIZES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}

SUPERSAMPLE = 4  # samples per axis, for smooth edges


def colour_at(u, v):
    """Colour at normalised (u, v), or None for transparent."""
    dx, dy = u - 0.5, v - 0.5
    radius = (dx * dx + dy * dy) ** 0.5
    if radius > 0.47:
        return None
    if radius > 0.415:
        return INK

    # eyes: two upright blocks
    if 0.27 <= v <= 0.44 and (0.22 <= u <= 0.36 or 0.64 <= u <= 0.78):
        return INK

    # mouth: the lower arc of a circle, which reads as a grin
    mx, my = u - 0.5, v - 0.52
    distance = (mx * mx + my * my) ** 0.5
    if v >= 0.52 and 0.21 <= distance <= 0.31:
        return INK

    return YELLOW


def render(size):
    """One PNG row per entry, RGBA."""
    step = 1.0 / SUPERSAMPLE
    rows = []
    for py in range(size):
        row = bytearray()
        for px in range(size):
            total = [0.0, 0.0, 0.0]
            hits = 0
            for sy in range(SUPERSAMPLE):
                v = (py + (sy + 0.5) * step) / size
                for sx in range(SUPERSAMPLE):
                    u = (px + (sx + 0.5) * step) / size
                    colour = colour_at(u, v)
                    if colour is not None:
                        hits += 1
                        total[0] += colour[0]
                        total[1] += colour[1]
                        total[2] += colour[2]
            if hits == 0:
                row += bytes((0, 0, 0, 0))
            else:
                alpha = round(255 * hits / (SUPERSAMPLE * SUPERSAMPLE))
                row += bytes((round(total[0] / hits), round(total[1] / hits),
                              round(total[2] / hits), alpha))
        rows.append(bytes(row))
    return rows


def write_png(path, size, rows):
    def chunk(tag, data):
        body = tag + data
        return (struct.pack(">I", len(data)) + body +
                struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF))

    raw = b"".join(b"\x00" + row for row in rows)
    header = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) +
           chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))
    with open(path, "wb") as handle:
        handle.write(png)


def main():
    for density, size in SIZES.items():
        directory = os.path.join("port", "res", "mipmap-" + density)
        os.makedirs(directory, exist_ok=True)
        path = os.path.join(directory, "ic_launcher_smiley.png")
        write_png(path, size, render(size))
        print("%s: %d px, %d bytes" % (path, size, os.path.getsize(path)))


if __name__ == "__main__":
    main()
