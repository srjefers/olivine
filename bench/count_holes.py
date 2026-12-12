#!/usr/bin/env python3
"""Count the magenta pixels of screenshots taken with -Polivine.debug.showHoles=true.

    bench/count_holes.py a.png [more pictures...]

With that switch the LOD also draws the faces that look away from the camera,
in magenta. Seen from outside, a closed surface never shows one, so a magenta
pixel is a hole: the eye went in through a face that is missing. For each
picture this prints the count and the box around the magenta, in pixels from
the picture's top left corner.

A pixel counts when its red and blue are 200 of 255 or more and its green is
60 or less. It needs macOS: the PNG files are decoded with sips.
"""
import os
import sys
import tempfile

from diff_shots import read

HIGH = bytes(255 if value >= 200 else 0 for value in range(256))
LOW = bytes(255 if value <= 60 else 0 for value in range(256))


def magenta(png, work):
    """Returns the count of magenta pixels, the count of all pixels, and the box around the magenta or None."""
    width, height, step, rows = read(png, work, "a")
    count = 0
    left, right, top, bottom = width, -1, height, -1
    # The rows of a BMP file run from the bottom of the picture up, and each pixel has blue first.
    for index, row in enumerate(rows):
        red = int.from_bytes(row[2::step].translate(HIGH), "big")
        green = int.from_bytes(row[1::step].translate(LOW), "big")
        blue = int.from_bytes(row[0::step].translate(HIGH), "big")
        marks = (red & green & blue).to_bytes(width, "big")
        found = marks.count(255)
        if found:
            count += found
            y = height - 1 - index
            left = min(left, marks.find(255))
            right = max(right, marks.rfind(255))
            top = min(top, y)
            bottom = max(bottom, y)
    return count, width * height, (left, top, right, bottom) if count else None


def main():
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    with tempfile.TemporaryDirectory() as work:
        for png in sys.argv[1:]:
            count, total, box = magenta(png, work)
            where = "" if box is None else f", inside x {box[0]} to {box[2]}, y {box[1]} to {box[3]}"
            print(f"{os.path.basename(png)}: {count} of {total} pixels are magenta{where}")


if __name__ == "__main__":
    main()
