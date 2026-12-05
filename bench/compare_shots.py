#!/usr/bin/env python3
"""Compare the test mesh in two screenshots, pixel by pixel.

    bench/compare_shots.py a.png b.png [more pairs...]

The test mesh is drawn in twelve flat colours with no lighting and no fog, so
a pixel that shows the mesh has exactly one of those colours unless something
translucent (a cloud, water) is in front of it. For each pair this prints how
many pixels show the mesh in each picture, how many show it in both, and in
how many of those the colour differs. Clouds and water move between runs, so
pixels that show the mesh in only one picture are listed apart.

It needs macOS: the PNG files are decoded with sips.
"""
import os
import struct
import subprocess
import sys
import tempfile

# The colours of experiment/TestMesh.java, as (red, green, blue).
MESH_COLOURS = {
    (0xFF, 0x00, 0xFF), (0x40, 0x00, 0x40),  # west
    (0x00, 0xFF, 0xFF), (0x00, 0x40, 0x40),  # east
    (0xFF, 0xFF, 0x00), (0x40, 0x40, 0x00),  # north
    (0xFF, 0x80, 0x00), (0x40, 0x20, 0x00),  # south
    (0xFF, 0xFF, 0xFF), (0x40, 0x40, 0x40),  # top
    (0xFF, 0x00, 0x00), (0x40, 0x00, 0x00),  # bottom
}


def read_pixels(png, work):
    """Returns (width, height, rows) with rows top to bottom, each a bytes of B, G, R triples or quads."""
    bmp = os.path.join(work, os.path.basename(png) + ".bmp")
    subprocess.run(["sips", "-s", "format", "bmp", png, "--out", bmp], check=True, capture_output=True)
    with open(bmp, "rb") as f:
        data = f.read()
    offset = struct.unpack_from("<I", data, 10)[0]
    width, height = struct.unpack_from("<ii", data, 18)
    bits = struct.unpack_from("<H", data, 28)[0]
    if bits not in (24, 32):
        raise SystemExit(f"{png}: {bits} bits per pixel is not handled")
    step = bits // 8
    stride = (width * step + 3) & ~3
    rows = []
    for y in range(abs(height)):
        start = offset + y * stride
        rows.append(data[start:start + width * step])
    if height > 0:
        rows.reverse()
    return width, abs(height), step, rows


def mesh_pixels(width, step, rows):
    """Maps (x, y) to the colour for every pixel that has one of the mesh's colours."""
    found = {}
    wanted = {bytes((b, g, r)) for (r, g, b) in MESH_COLOURS}
    for y, row in enumerate(rows):
        # Skip rows with no mesh colour at all, which is most of them.
        if not any(colour in row for colour in wanted):
            continue
        for x in range(width):
            pixel = row[x * step:x * step + 3]
            if pixel in wanted:
                found[(x, y)] = pixel
    return found


def compare(a, b, work):
    wa, ha, sa, rows_a = read_pixels(a, work)
    wb, hb, sb, rows_b = read_pixels(b, work)
    if (wa, ha) != (wb, hb):
        raise SystemExit(f"{a} is {wa}x{ha} and {b} is {wb}x{hb}")
    mesh_a = mesh_pixels(wa, sa, rows_a)
    mesh_b = mesh_pixels(wb, sb, rows_b)
    both = mesh_a.keys() & mesh_b.keys()
    different = sum(1 for p in both if mesh_a[p] != mesh_b[p])
    any_difference = 0
    for row_a, row_b in zip(rows_a, rows_b):
        if row_a != row_b:
            any_difference += sum(
                1 for x in range(wa) if row_a[x * sa:x * sa + 3] != row_b[x * sb:x * sb + 3]
            )
    print(f"{os.path.basename(a)} against {os.path.basename(b)} ({wa}x{ha}, {wa * ha} pixels)")
    print(f"  pixels showing the mesh: {len(mesh_a)} and {len(mesh_b)}; in both: {len(both)}")
    print(f"  of those in both, with a different colour: {different}")
    print(f"  showing the mesh in only one: {len(mesh_a) - len(both)} and {len(mesh_b) - len(both)}")
    print(f"  pixels that differ at all, moving clouds and water included: {any_difference}")
    return different


def main(paths):
    if len(paths) < 2 or len(paths) % 2:
        print(__doc__)
        sys.exit(1)
    worst = 0
    with tempfile.TemporaryDirectory() as work:
        for i in range(0, len(paths), 2):
            worst = max(worst, compare(paths[i], paths[i + 1], work))
    sys.exit(1 if worst else 0)


if __name__ == "__main__":
    main(sys.argv[1:])
