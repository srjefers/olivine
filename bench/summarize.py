#!/usr/bin/env python3
"""Summarise benchmark CSV files written by the development driver.

    bench/summarize.py run/bench/results/*.csv

Prints one line per run and, per variant, the middle run of each group of
runs (ordered by median frame time), next to the baseline's middle run.
The last tables take the middle value of each measure on its own, because
the frame time alone does not order the runs when the display holds the
frame rate.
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
    gpu_busy = sorted(int(r["gpu_busy_ns"]) / 1e6 for r in rows if int(r.get("gpu_busy_ns", -1)) >= 0)
    waits = {}
    for name in ("acquire", "submit", "present"):
        waits[name] = sorted(int(r.get(name + "_ns", 0)) / 1e6 for r in rows)
    # What the render thread did outside the game's three blocking calls.
    work = sorted(
        (int(r["frame_ns"]) - int(r.get("acquire_ns", 0)) - int(r.get("submit_ns", 0)) - int(r.get("present_ns", 0))) / 1e6
        for r in rows
    )
    # The part of the frame in which the render thread was not waiting for a
    # window image, a present or an earlier frame on the GPU.
    has_split = "await_ns" in rows[0]
    # The drawable wait is only known when the native library timed it.
    has_wait = "drawable_wait_ns" in rows[0] and int(rows[len(rows) // 2]["drawable_wait_ns"]) >= 0
    active = sorted(
        (
            int(r["frame_ns"]) - int(r.get("acquire_ns", 0)) - int(r.get("present_ns", 0)) - int(r["await_ns"])
            - int(r["drawable_wait_ns"])
        ) / 1e6
        for r in rows
    ) if has_wait else []
    drawable_wait = sorted(int(r["drawable_wait_ns"]) / 1e6 for r in rows) if has_wait else []
    render_cpu = sorted(int(r["render_cpu_ns"]) / 1e6 for r in rows) if "render_cpu_ns" in rows[0] else []
    capture = sorted(int(r["capture_ns"]) / 1e6 for r in rows) if "capture_ns" in rows[0] else []
    queue_submit = sorted(int(r["queue_submit_ns"]) / 1e6 for r in rows) if has_split else []
    awaits = sorted(int(r["await_ns"]) / 1e6 for r in rows) if has_split else []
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
        "active_median": statistics.median(active) if active else float("nan"),
        "active_mean": statistics.fmean(active) if active else float("nan"),
        "active_p99": percentile(active, 0.99),
        "active_max": active[-1] if active else float("nan"),
        "queue_submit_median": statistics.median(queue_submit) if queue_submit else float("nan"),
        "queue_submit_mean": statistics.fmean(queue_submit) if queue_submit else float("nan"),
        "queue_submit_p99": percentile(queue_submit, 0.99),
        "await_median": statistics.median(awaits) if awaits else float("nan"),
        "drawable_wait_median": statistics.median(drawable_wait) if drawable_wait else float("nan"),
        "rcpu_median": statistics.median(render_cpu) if render_cpu else float("nan"),
        "rcpu_mean": statistics.fmean(render_cpu) if render_cpu else float("nan"),
        "rcpu_p99": percentile(render_cpu, 0.99),
        "rcpu_max": render_cpu[-1] if render_cpu else float("nan"),
        "gpu_all_median": statistics.median(gpu_all) if gpu_all else float("nan"),
        "gpu_all_mean": statistics.fmean(gpu_all) if gpu_all else float("nan"),
        "gpu_all_p99": percentile(gpu_all, 0.99),
        "gpu_busy_median": statistics.median(gpu_busy) if gpu_busy else float("nan"),
        "gpu_busy_mean": statistics.fmean(gpu_busy) if gpu_busy else float("nan"),
        "gpu_busy_p99": percentile(gpu_busy, 0.99),
        "queue_buffers": header.get("queue_buffers", ""),
        "cpu_mean": statistics.fmean(cpu),
        "cpu_max": cpu[-1],
        "gpu_max": gpu[-1] if gpu else float("nan"),
        "capture_mean": statistics.fmean(capture) if capture else float("nan"),
        "capture_p99": percentile(capture, 0.99),
        "capture_max": capture[-1] if capture else float("nan"),
        "lod_drawn": header.get("lod_drawn", ""),
        "lod_meshes": header.get("lod_meshes", ""),
        "lod_work": header.get("lod_work", ""),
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
    print("The render thread's work without the waiting (ms). render_cpu: CPU time the thread used in the frame, the")
    print("driver's work included. active: frame time less the waits for a window image, a drawable, a present and an")
    print("earlier frame on the GPU (needs the native library). q_submit: the driver's submit call, drawable wait included.")
    print(
        f"{'variant':<14} {'rend_cpu':>8} {'mean':>8} {'p99':>8} {'max':>8} {'active':>8} {'mean':>8} {'p99':>8} "
        f"{'q_submit':>8} {'drawable':>8} {'await':>8}"
    )
    for s in runs:
        print(
            f"{s['variant']:<14} {s['rcpu_median']:>8.4f} {s['rcpu_mean']:>8.4f} {s['rcpu_p99']:>8.4f} {s['rcpu_max']:>8.2f} "
            f"{s['active_median']:>8.4f} {s['active_mean']:>8.4f} {s['active_p99']:>8.4f} "
            f"{s['queue_submit_median']:>8.4f} {s['drawable_wait_median']:>8.4f} {s['await_median']:>8.4f}"
        )

    print()
    print("Direct cost per frame (ms). lod_cpu: Olivine's code on the render thread. lod_gpu: Olivine's own Metal pass.")
    print("gpu_all: every command buffer of the frame on the game's queue, the game's own included, added up. Their")
    print("spans on the GPU can overlap. gpu_busy: the time during which at least one of them was running.")
    print(
        f"{'variant':<14} {'lod_cpu':>8} {'mean':>8} {'p99':>8} {'lod_gpu':>8} {'mean':>8} {'p99':>8} "
        f"{'gpu_all':>8} {'mean':>8} {'p99':>8} {'gpu_busy':>8} {'mean':>8} {'p99':>8} {'work_mean':>9}"
    )
    for s in runs:
        print(
            f"{s['variant']:<14} {s['cpu_median']:>8.4f} {s['cpu_mean']:>8.4f} {s['cpu_p99']:>8.4f} "
            f"{s['gpu_median']:>8.4f} {s['gpu_mean']:>8.4f} {s['gpu_p99']:>8.4f} "
            f"{s['gpu_all_median']:>8.4f} {s['gpu_all_mean']:>8.4f} {s['gpu_all_p99']:>8.4f} "
            f"{s['gpu_busy_median']:>8.4f} {s['gpu_busy_mean']:>8.4f} {s['gpu_busy_p99']:>8.4f} {s['work_mean']:>9.4f}"
        )
    for s in runs:
        if s["queue_buffers"]:
            print(f"{s['path'].rsplit('/', 1)[-1]}: command buffers {s['queue_buffers']}")

    print()
    print("The LOD (ms). capture: copying chunks on the main thread. lod_cpu and lod_gpu as above, with their largest frame.")
    print(f"{'variant':<14} {'capture':>8} {'p99':>8} {'max':>8} {'lod_cpu':>8} {'p99':>8} {'max':>8} {'lod_gpu':>8} {'p99':>8} {'max':>8}")
    for s in runs:
        print(
            f"{s['variant']:<14} {s['capture_mean']:>8.4f} {s['capture_p99']:>8.4f} {s['capture_max']:>8.4f} "
            f"{s['cpu_mean']:>8.4f} {s['cpu_p99']:>8.4f} {s['cpu_max']:>8.4f} "
            f"{s['gpu_mean']:>8.4f} {s['gpu_p99']:>8.4f} {s['gpu_max']:>8.4f}"
        )
    for s in runs:
        if s["lod_drawn"]:
            print(f"{s['path'].rsplit('/', 1)[-1]}: drawn {s['lod_drawn']}; held {s['lod_meshes']}; {s['lod_work']}")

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

    per_measure(by_variant)


# The measures of the per-measure table: key in the summary, column title, decimals.
MEASURES = [
    ("median", "frame", 3),
    ("p99", "fr_p99", 3),
    ("max", "fr_max", 2),
    ("hitches", "hitch", 0),
    ("rcpu_median", "rend_cpu", 4),
    ("rcpu_mean", "rcpu_mean", 4),
    ("rcpu_p99", "rcpu_p99", 4),
    ("active_median", "active", 4),
    ("active_mean", "act_mean", 4),
    ("cpu_median", "lod_cpu", 4),
    ("queue_submit_median", "q_submit", 4),
    ("gpu_median", "lod_gpu", 4),
    ("gpu_all_median", "gpu_all", 4),
    ("gpu_all_mean", "gpua_mean", 4),
    ("gpu_all_p99", "gpua_p99", 4),
    ("gpu_busy_median", "gpu_busy", 4),
    ("gpu_busy_mean", "gpub_mean", 4),
    ("gpu_busy_p99", "gpub_p99", 4),
    ("gpu_p99", "lgpu_p99", 4),
    ("ram_peak", "ram_MB", 0),
    ("metal_peak", "mtl_MB", 0),
]


def middle(values):
    """The middle value of a variant's runs, without the runs that did not record the measure."""
    values = sorted(v for v in values if v == v)
    return values[len(values) // 2] if values else float("nan")


def per_measure(by_variant):
    """Each measure's middle value over a variant's runs, taken measure by measure."""
    print()
    print("Middle value of each measure over the variant's runs (ms, except hitch, ram_MB and mtl_MB):")
    print(f"{'variant':<14} {'runs':>4} " + " ".join(f"{title:>9}" for _, title, _ in MEASURES))
    table = {}
    for variant, group in by_variant.items():
        table[variant] = {key: middle([s[key] for s in group]) for key, _, _ in MEASURES}
        print(
            f"{variant:<14} {len(group):>4} "
            + " ".join(f"{table[variant][key]:>9.{digits}f}" for key, _, digits in MEASURES)
        )

    print()
    print("Lowest and highest run of the measures that carry the cost (ms):")
    spread_keys = ["median", "rcpu_median", "rcpu_mean", "active_median", "cpu_median", "gpu_median", "gpu_all_median", "gpu_busy_median", "hitches"]
    print(f"{'variant':<14} " + " ".join(f"{dict((k, t) for k, t, _ in MEASURES)[key]:>17}" for key in spread_keys))
    for variant, group in by_variant.items():
        cells = []
        for key in spread_keys:
            values = sorted(s[key] for s in group if s[key] == s[key])
            cells.append(f"{values[0]:>8.3f}-{values[-1]:<8.3f}" if values else f"{'-':>17}")
        print(f"{variant:<14} " + " ".join(cells))

    for reference in ("baseline", "probe"):
        if reference not in table:
            continue
        print()
        print(f"Difference from {reference}, middle values (ms):")
        keys = [
            "median", "p99", "hitches", "rcpu_median", "rcpu_mean", "rcpu_p99", "active_median", "active_mean", "cpu_median",
            "gpu_all_median", "gpu_all_mean", "gpu_busy_median", "gpu_busy_mean", "ram_peak", "metal_peak",
        ]
        titles = dict((k, t) for k, t, _ in MEASURES)
        print(f"{'variant':<14} " + " ".join(f"{titles[key]:>9}" for key in keys))
        for variant in table:
            print(
                f"{variant:<14} "
                + " ".join(f"{table[variant][key] - table[reference][key]:>+9.4f}" for key in keys)
            )


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(1)
    main(sys.argv[1:])
