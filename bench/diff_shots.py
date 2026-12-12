#!/usr/bin/env python3
"""Count the pixels that differ between two screenshots of the same size.

    bench/diff_shots.py a.png b.png [more pairs...]

A pixel differs when its red, green or blue is more than 8 of 255 away from
the other picture's, about 3%. Two plays of the same scene never give the
same picture: clouds, water and animals move. So a count says something only
next to the count between two plays of the same code.

It needs macOS: the PNG files are decoded with sips.
"""
import os
import struct
import subprocess
import sys
import tempfile

LIMIT = 8


def read(png, work, name):
    """Returns the picture's width, height, bytes per pixel and rows of bytes from the top down, blue first."""
    bmp = os.path.join(work, name + ".bmp")
    subprocess.run(["sips", "-s", "format", "bmp", png, "--out", bmp], check=True, capture_output=True)
    with open(bmp, "rb") as file:
        data = file.read()
    start = struct.unpack_from("<I", data, 10)[0]
    width, height = struct.unpack_from("<ii", data, 18)
    step = struct.unpack_from("<H", data, 28)[0] // 8
    stride = (width * step + 3) & ~3
    rows = [data[start + y * stride:start + y * stride + width * step] for y in range(abs(height))]
    # A BMP file with a positive height has its rows from the bottom up. sips writes a negative one.
    if height > 0:
        rows.reverse()
    return width, abs(height), step, rows


def differing(a, b, work):
    width, height, step_a, rows_a = read(a, work, "a")
    width_b, height_b, step_b, rows_b = read(b, work, "b")
    if (width, height) != (width_b, height_b):
        raise SystemExit(f"{a} is {width} x {height} and {b} is {width_b} x {height_b}")
    count = 0
    for row_a, row_b in zip(rows_a, rows_b):
        if step_a == step_b and row_a == row_b:
            continue
        for x in range(width):
            p = row_a[x * step_a:x * step_a + 3]
            q = row_b[x * step_b:x * step_b + 3]
            if p != q and (abs(p[0] - q[0]) > LIMIT or abs(p[1] - q[1]) > LIMIT or abs(p[2] - q[2]) > LIMIT):
                count += 1
    return count, width * height


def main():
    if len(sys.argv) < 3 or len(sys.argv) % 2 == 0:
        raise SystemExit(__doc__)
    with tempfile.TemporaryDirectory() as work:
        for i in range(1, len(sys.argv), 2):
            count, total = differing(sys.argv[i], sys.argv[i + 1], work)
            print(f"{os.path.basename(sys.argv[i])} against {os.path.basename(sys.argv[i + 1])}: "
                  f"{count} of {total} pixels differ")


if __name__ == "__main__":
    main()
