#!/usr/bin/env python3
"""Shows a long benchmark run over time: one row for each stretch of it.

    bench/timeline.py run/bench/results/<run>.csv [seconds per row, 60 by default]

For the loop of docs/PLAN.md. Each row gives the LOD's own Metal memory
against its cap, the device's, the meshes dropped, asked for again and
refused in that stretch, and the frame time with its hitches: frames over
twice the median frame time of the whole run. Only the measured frames are
counted, as in summarize.py. Columns a run did not record show as "-".
"""
import statistics
import sys

sys.dont_write_bytecode = True
from summarize import percentile, read  # noqa: E402


def field(header, key, name):
    for part in header.get(key, "").split():
        k, _, v = part.partition("=")
        if k == name:
            return v
    return None


def main(path, step_s):
    header, rows = read(path)
    warmup = int(header.get("warmup_ticks", "400"))
    measured = int(header.get("measured_ticks", "2400"))
    rows = [r for r in rows if warmup <= int(r["tick"]) < warmup + measured]
    if not rows:
        print("no measured frames")
        return
    has_lod = "lod_bytes" in rows[0] and int(rows[0]["lod_bytes"]) >= 0
    cap = field(header, "lod_cap", "cap_bytes")
    cap_mb = int(cap) / 2**20 if cap else float("nan")
    budget = field(header, "lod_cap", "budget_bytes")
    frame_all = sorted(int(r["frame_ns"]) / 1e6 for r in rows)
    median_all = statistics.median(frame_all)
    start = int(rows[0]["t_ns"])
    groups = {}
    for r in rows:
        groups.setdefault((int(r["t_ns"]) - start) // int(step_s * 1e9), []).append(r)

    print(f"{path.rsplit('/', 1)[-1]}: {len(rows)} measured frames, {(int(rows[-1]['t_ns']) - start) / 60e9:.1f} minutes, "
          f"median frame {median_all:.3f} ms; cap {cap_mb:.0f} MB, mesh budget "
          f"{int(budget) / 2**20 if budget else float('nan'):.0f} MB")
    print(f"{'from':>6} {'frames':>6} {'lod_MB':>7} {'max':>7} {'mesh_MB':>7} {'dev_MB':>7} {'dropped':>7} {'asked':>6} "
          f"{'refused':>7} {'median':>7} {'p99':>7} {'max_ms':>7} {'hitch':>5} {'lod_cpu':>7} {'lod_gpu':>7}")
    previous = None
    over_cap = 0
    totals = [0, 0, 0]
    for k in sorted(groups):
        g = groups[k]
        frame = sorted(int(r["frame_ns"]) / 1e6 for r in g)
        hitches = sum(1 for v in frame if v > 2 * median_all)
        device = max(int(r["metal_bytes"]) for r in g) / 2**20
        cpu = statistics.fmean(int(r["lod_cpu_ns"]) / 1e6 for r in g)
        gpu_values = [int(r["lod_gpu_ns"]) / 1e6 for r in g if int(r["lod_gpu_ns"]) >= 0]
        gpu = statistics.median(gpu_values) if gpu_values else float("nan")
        if has_lod:
            lod = [int(r["lod_bytes"]) for r in g]
            over_cap += sum(1 for v in lod if cap and v > int(cap))
            first, last = g[0], g[-1]
            base = previous if previous is not None else first
            counts = [int(last[c]) - int(base[c]) for c in ("lod_dropped", "lod_asked", "lod_refused")]
            totals = [t + c for t, c in zip(totals, counts)]
            previous = last
            lod_text = (f"{statistics.fmean(lod) / 2**20:>7.1f} {max(lod) / 2**20:>7.1f} "
                        f"{max(int(r['lod_mesh_bytes']) for r in g) / 2**20:>7.1f}")
            count_text = f"{counts[0]:>7} {counts[1]:>6} {counts[2]:>7}"
        else:
            lod_text = f"{'-':>7} {'-':>7} {'-':>7}"
            count_text = f"{'-':>7} {'-':>6} {'-':>7}"
        print(f"{k * step_s:>5.0f}s {len(g):>6} {lod_text} {device:>7.0f} {count_text} {statistics.median(frame):>7.3f} "
              f"{percentile(frame, 0.99):>7.3f} {frame[-1]:>7.2f} {hitches:>5} {cpu:>7.4f} {gpu:>7.3f}")
    if has_lod:
        print(f"In all: dropped {totals[0]}, asked for again {totals[1]}, refused {totals[2]}; "
              f"frames with the LOD's memory over the cap: {over_cap}")


if __name__ == "__main__":
    main(sys.argv[1], float(sys.argv[2]) if len(sys.argv) > 2 else 60.0)
