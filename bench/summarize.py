#!/usr/bin/env python3
"""Summarise benchmark CSV files written by the development driver.

    bench/summarize.py run/bench/results/*.csv

Prints one line per run and, per variant, the middle run of each group of
runs (ordered by median frame time), next to the baseline's middle run.
Only frames of the measured part of the flight are counted; the warm-up is
dropped by tick number.
"""
import statistics
import sys


def read(path):
    header = {}
    rows = []
    with open(path, encoding="utf-8") as f:
        columns = None
        for line in f:
            line = line.rstrip("\n")
            if line.startswith("# "):
                key, _, value = line[2:].partition("=")
                header[key] = value
            elif columns is None:
                columns = line.split(",")
            elif line:
                rows.append(dict(zip(columns, line.split(","))))
    return header, rows


def percentile(sorted_values, q):
    if not sorted_values:
        return float("nan")
    i = min(len(sorted_values) - 1, max(0, int(round(q * (len(sorted_values) - 1)))))
    return sorted_values[i]


def summarise(path):
    header, rows = read(path)
    warmup = int(header.get("warmup_ticks", "400"))
    measured = int(header.get("measured_ticks", "2400"))
    rows = [r for r in rows if warmup <= int(r["tick"]) < warmup + measured]
    frame = sorted(int(r["frame_ns"]) / 1e6 for r in rows)
    median = statistics.median(frame)
    cpu = sorted(int(r["lod_cpu_ns"]) / 1e6 for r in rows)
    gpu = sorted(int(r["lod_gpu_ns"]) / 1e6 for r in rows if int(r["lod_gpu_ns"]) >= 0)
    metal = [int(r["metal_bytes"]) for r in rows if int(r["metal_bytes"]) >= 0]
    gpu_all = sorted(int(r["gpu_all_ns"]) / 1e6 for r in rows if int(r.get("gpu_all_ns", -1)) >= 0)
    waits = {}
    for name in ("acquire", "submit", "present"):
        waits[name] = sorted(int(r.get(name + "_ns", 0)) / 1e6 for r in rows)
    # What the render thread did outside the game's three blocking calls.
    work = sorted(
        (int(r["frame_ns"]) - int(r.get("acquire_ns", 0)) - int(r.get("submit_ns", 0)) - int(r.get("present_ns", 0))) / 1e6
        for r in rows
    )
    seconds = {}
    start = int(rows[0]["t_ns"])
    for r in rows:
        k = (int(r["t_ns"]) - start) // 10_000_000_000
        seconds[k] = seconds.get(k, 0) + 1
    return {
        "path": path,
        "variant": header.get("variant", "?"),
        "frames": len(frame),
        "seconds": sum(frame) / 1e3,
        "median": median,
        "mean": statistics.fmean(frame),
        "p99": percentile(frame, 0.99),
        "max": frame[-1],
        "hitches": sum(1 for v in frame if v > 2 * median),
        "cpu_median": statistics.median(cpu),
        "cpu_p99": percentile(cpu, 0.99),
        "gpu_median": statistics.median(gpu) if gpu else float("nan"),
        "gpu_p99": percentile(gpu, 0.99),
        "gpu_frames": len(gpu),
        "ram_peak": max(int(r["footprint_bytes"]) for r in rows) / 2**20,
        "metal_peak": max(metal) / 2**20 if metal else float("nan"),
        "unfocused": sum(1 for r in rows if r["focused"] != "1"),
        "render_target": header.get("render_target", "?"),
        "java": header.get("java", "?"),
        "gpu_all_median": statistics.median(gpu_all) if gpu_all else float("nan"),
        "gpu_all_mean": statistics.fmean(gpu_all) if gpu_all else float("nan"),
        "gpu_all_p99": percentile(gpu_all, 0.99),
        "cpu_mean": statistics.fmean(cpu),
        "gpu_mean": statistics.fmean(gpu) if gpu else float("nan"),
        "work_mean": statistics.fmean(work),
        "present_mode": header.get("present_mode", "?"),
        "work_median": statistics.median(work),
        "work_p99": percentile(work, 0.99),
        "acquire_median": statistics.median(waits["acquire"]),
        "submit_median": statistics.median(waits["submit"]),
        "present_median": statistics.median(waits["present"]),
        "fps_per_10s": [round(seconds[k] / 10) for k in sorted(seconds)][:12],
    }


def line(s):
    return (
        f"{s['variant']:<14} {s['frames']:>6} {s['median']:>7.3f} {s['mean']:>7.3f} {s['p99']:>7.3f} {s['max']:>8.2f} "
        f"{s['hitches']:>5} {s['cpu_median']:>7.4f} {s['cpu_p99']:>7.4f} {s['gpu_median']:>7.4f} {s['gpu_p99']:>7.4f} "
        f"{s['ram_peak']:>7.0f} {s['metal_peak']:>7.0f} {s['unfocused']:>5}  {s['path'].rsplit('/', 1)[-1]}"
    )


HEAD = (
    f"{'variant':<14} {'frames':>6} {'median':>7} {'mean':>7} {'p99':>7} {'max':>8} "
    f"{'hitch':>5} {'cpu_med':>7} {'cpu_p99':>7} {'gpu_med':>7} {'gpu_p99':>7} "
    f"{'ram_MB':>7} {'mtl_MB':>7} {'unfoc':>5}  file"
)


def main(paths):
    runs = [summarise(p) for p in paths]
    print("All runs (times in ms):")
    print(HEAD)
    for s in runs:
        print(line(s))

    print()
    print("Where the frame time goes (medians, ms): work is the frame time outside the game's three blocking calls.")
    print(f"{'variant':<14} {'work':>7} {'work99':>7} {'acquire':>8} {'submit':>7} {'present':>8}  frames per second in each 10 s; java; present mode")
    for s in runs:
        print(
            f"{s['variant']:<14} {s['work_median']:>7.3f} {s['work_p99']:>7.3f} {s['acquire_median']:>8.3f} "
            f"{s['submit_median']:>7.3f} {s['present_median']:>8.3f}  {s['fps_per_10s']}; {s['java']}; {s['present_mode']}"
        )

    print()
    print("Direct cost per frame (ms). lod_cpu: Olivine's code on the render thread. lod_gpu: Olivine's own Metal pass.")
    print("gpu_all: every command buffer of the frame on the game's queue, the game's own included.")
    print(f"{'variant':<14} {'lod_cpu':>8} {'mean':>8} {'p99':>8} {'lod_gpu':>8} {'mean':>8} {'p99':>8} {'gpu_all':>8} {'mean':>8} {'p99':>8} {'work_mean':>9}")
    for s in runs:
        print(
            f"{s['variant']:<14} {s['cpu_median']:>8.4f} {s['cpu_mean']:>8.4f} {s['cpu_p99']:>8.4f} "
            f"{s['gpu_median']:>8.4f} {s['gpu_mean']:>8.4f} {s['gpu_p99']:>8.4f} "
            f"{s['gpu_all_median']:>8.4f} {s['gpu_all_mean']:>8.4f} {s['gpu_all_p99']:>8.4f} {s['work_mean']:>9.4f}"
        )

    by_variant = {}
    for s in runs:
        by_variant.setdefault(s["variant"], []).append(s)
    middles = {}
    for variant, group in by_variant.items():
        group.sort(key=lambda s: s["median"])
        middles[variant] = group[len(group) // 2]

    print()
    print("Middle run of each variant:")
    print(HEAD)
    for variant in by_variant:
        print(line(middles[variant]))

    base = middles.get("baseline")
    if base:
        print()
        print("Against the baseline's middle run (ms):")
        print(f"{'variant':<14} {'runs':>4} {'d_median':>9} {'d_p99':>9} {'d_hitch':>8} {'median spread of its runs':>26}")
        for variant, group in by_variant.items():
            m = middles[variant]
            spread = group[-1]["median"] - group[0]["median"]
            print(
                f"{variant:<14} {len(group):>4} {m['median'] - base['median']:>+9.3f} {m['p99'] - base['p99']:>+9.3f} "
                f"{m['hitches'] - base['hitches']:>+8d} {spread:>26.3f}"
            )


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(1)
    main(sys.argv[1:])
