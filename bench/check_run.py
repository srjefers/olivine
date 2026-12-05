#!/usr/bin/env python3
"""Says whether a benchmark run was flown undisturbed: prints "clean" or the reason it was not.

    bench/check_run.py run/bench/results/<run>.csv

A run is disturbed when the game window lost focus, when the display stopped
pacing the game for a while (some 5 s window is not at 120 frames per second),
or when a frame waited half a second or more.
"""
import sys


def check(path):
    columns = None
    windows = {}
    last_t = 0
    with open(path, encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            parts = line.rstrip("\n").split(",")
            if columns is None:
                columns = {name: i for i, name in enumerate(parts)}
                continue
            if parts[columns["focused"]] != "1":
                return "lost focus"
            if int(parts[columns["frame_ns"]]) >= 500_000_000:
                return "a frame of half a second or more"
            t = int(parts[columns["t_ns"]])
            last_t = t
            windows[t // 5_000_000_000] = windows.get(t // 5_000_000_000, 0) + 1
    rates = []
    for key, count in windows.items():
        # The last window is shorter; leave it out only if it is under a second.
        seconds = min(5.0, (last_t - key * 5_000_000_000) / 1e9)
        if seconds >= 1.0:
            rates.append(count / seconds)
    off = [rate for rate in rates if abs(rate - 120) > 2]
    if off:
        return f"{len(off)} of {len(rates)} five-second windows off 120 fps (for example {off[0]:.0f})"
    return "clean"


if __name__ == "__main__":
    print(check(sys.argv[1]))
