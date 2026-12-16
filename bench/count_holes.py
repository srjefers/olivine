#!/usr/bin/env python3
"""Count the magenta pixels of screenshots taken with -Polivine.debug.showHoles=true.

    bench/count_holes.py [--list N] a.png [more pictures...]

With that switch the LOD also draws the faces that look away from the camera,
in magenta. Seen from outside, a closed surface never shows one, so a magenta
pixel is a hole: the eye went in through a face that is missing. For each
picture this prints the count, the box around the magenta in pixels from the
picture's top left corner, and into how many pieces the magenta falls, by
size. A piece is magenta pixels that touch, corners included. With --list N
it also prints the N largest pieces and the box around each.

A pixel counts when its red and blue are 200 of 255 or more and its green is
60 or less. It needs macOS: the PNG files are decoded with sips.
"""
import os
import sys
import tempfile

from diff_shots import read

HIGH = bytes(255 if value >= 200 else 0 for value in range(256))
LOW = bytes(255 if value <= 60 else 0 for value in range(256))
# A piece of 1 to 4 pixels, of 5 to 20, of 21 to 100, of 101 to 1,000, and larger.
SIZES = (4, 20, 100, 1000)


def magenta(png, work):
    """Returns the count of all pixels and the picture's magenta pieces, largest first: pixels, left, top, right, bottom."""
    width, height, step, rows = read(png, work, "a")
    points = set()
    # Each pixel has blue first.
    for y, row in enumerate(rows):
        red = int.from_bytes(row[2::step].translate(HIGH), "big")
        green = int.from_bytes(row[1::step].translate(LOW), "big")
        blue = int.from_bytes(row[0::step].translate(HIGH), "big")
        marks = (red & green & blue).to_bytes(width, "big")
        x = marks.find(255)
        while x >= 0:
            points.add((x, y))
            x = marks.find(255, x + 1)
    pieces = []
    while points:
        first = points.pop()
        waiting = [first]
        count = 0
        left = right = first[0]
        top = bottom = first[1]
        while waiting:
            x, y = waiting.pop()
            count += 1
            left, right, top, bottom = min(left, x), max(right, x), min(top, y), max(bottom, y)
            for other in ((x - 1, y - 1), (x, y - 1), (x + 1, y - 1), (x - 1, y),
                          (x + 1, y), (x - 1, y + 1), (x, y + 1), (x + 1, y + 1)):
                if other in points:
                    points.remove(other)
                    waiting.append(other)
        pieces.append((count, left, top, right, bottom))
    pieces.sort(reverse=True)
    return width * height, pieces


def main():
    args = sys.argv[1:]
    listed = 0
    if len(args) >= 2 and args[0] == "--list":
        listed = int(args[1])
        args = args[2:]
    if not args:
        raise SystemExit(__doc__)
    with tempfile.TemporaryDirectory() as work:
        for png in args:
            total, pieces = magenta(png, work)
            count = sum(piece[0] for piece in pieces)
            line = f"{os.path.basename(png)}: {count} of {total} pixels are magenta"
            if pieces:
                by_size = [0] * (len(SIZES) + 1)
                for piece in pieces:
                    by_size[sum(piece[0] > size for size in SIZES)] += 1
                line += (f", inside x {min(piece[1] for piece in pieces)} to {max(piece[3] for piece in pieces)}"
                         f", y {min(piece[2] for piece in pieces)} to {max(piece[4] for piece in pieces)}"
                         f", in {len(pieces)} pieces: {by_size[0]} of 1 to 4 pixels, {by_size[1]} of 5 to 20"
                         f", {by_size[2]} of 21 to 100, {by_size[3]} of 101 to 1,000 and {by_size[4]} larger")
            print(line)
            for piece in pieces[:listed]:
                print(f"    {piece[0]} pixels, x {piece[1]} to {piece[3]}, y {piece[2]} to {piece[4]}")


if __name__ == "__main__":
    main()
