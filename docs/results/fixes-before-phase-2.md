# Fixes before phase 2: results

What the plan asked of this round is under "Fixes before phase 2" in [PLAN.md](../PLAN.md). The findings and their numbers are in the [review of 2026-12-07](review-2026-12-07.md). Session A is below. Session B adds its part when it is done.

## Session A, 2026-12-10: what is drawn and what is measured

On the branch `jefers/fixes-before-phase-2`. Every figure is from the benchmark of the plan on the dev Mac, and is the middle one of three clean runs unless it says one run.

### The cave rule (finding 1)

A run of dark empty blocks in a column is now filled only when a block lies right above it, another right below it, and the run is at most 64 blocks tall. Any other dark run stays empty. `ColumnBuilder.fillCaves` does it, and the limit is `ColumnBuilder.CAVE_LIMIT`.

**What the screenshots show.** Two scenes were added to the benchmark driver for this, `bench/bench.sh scene platforms lod` and `bench/bench.sh scene end lod`. Each was played with the old rule and with the new one. The eight pictures are in `run/screenshots/fixes/` on the dev Mac, which Git ignores.

| Scene | Before | After |
|---|---|---|
| A platform of 64 × 64 blocks, some 95 blocks above flat ground | A solid pillar from the ground up to it, under its middle | It floats, and its underside shows |
| The same platform some 45 blocks above the ground, which is under the limit | The same pillar | The same pillar: the limit leaves it |
| The End's main island, from the side and from below | A solid base down to the bottom of the world | It floats, with its rounded underside. The obsidian pillars reach down below it, as they do in the game |

**What the limit costs.** One run for each limit. The old rule's figures are phase 1's.

| Limit | Spans per column | Heap per chunk | Quads held | Quads per frame | The pass's GPU time |
|---|---|---|---|---|---|
| The old rule | 4.3 | 9.3 KB | 4.3 million | 0.80 million | 1.98 ms |
| None | 4.36 | 9.29 KB | 4.29 million | 0.802 million | 1.97 ms |
| 64 | 4.37 | 9.30 KB | 4.31 million | 0.806 million | 1.97 ms |
| 32 | 4.42 | 9.41 KB | 4.53 million | 0.843 million | 2.06 ms |
| 16 | 4.57 | 9.70 KB | 5.13 million | 0.940 million | 2.21 ms |

A limit of 64 costs nothing that the benchmark can show: half a percent more quads than no limit at all. A limit of 32 costs 5% more quads and GPU time, and 16 costs 17% more quads and 12% more GPU time. The GPU time of the pass is already over its limit, so the limit is 64. With it, a platform wider than about 30 blocks keeps a solid base under its middle when it is 64 blocks or less above the ground. A limit of 48 was not measured.

**Next to phase 1,** with the limit at 64:

| Measure | Phase 1 | Now |
|---|---|---|
| Quads per frame | 0.80 million, in 151 sections | 0.806 million, in 151 sections |
| Spans per column | 4.3 | 4.37 |
| Heap per chunk | 9.3 KB | 9.30 KB, 66.8 MB for 7,351 chunks |
| Quads held, and their Metal memory | 4.3 million, 80 MB | 4.31 million, 80 MB |
| The pass's GPU time | 1.98 ms, 2.45 at p99 | 1.97 ms, 2.73 at p99 (2.66 to 2.74) |
| The LOD on the render thread | 0.07 ms, 0.15 to 0.23 at p99 | 0.06 ms, 0.13 at p99 |
| Capture | 0.003 ms, 0.06 at p99, 0.11 at most | 0.003 ms, 0.06 at p99, 0.12 at most |
| A worker builds a chunk, and meshes a section | 0.6 ms, 1.3 ms | 0.6 ms, 1.3 ms |

The pass's p99 is 0.28 ms higher than in phase 1 and its median is the same. The rise is not tied to a stretch of the flight, and the one run with no limit measured 2.43. It is not explained.

### The frame's GPU time (finding 2)

The benchmark's timer now keeps when the GPU started and finished each command buffer of a frame. The CSV has a new column, `gpu_busy_ns`: the time during which at least one of the frame's command buffers was running. `gpu_all_ns`, the sum, stays, and `bench/summarize.py` prints both. A frame has four command buffers at most without the LOD and five with it, and the timer keeps eight.

| GPU time of the whole frame | Added up, as before | Busy time |
|---|---|---|
| The probe: Olivine draws nothing | 3.32 ms, 4.67 at p99 | 3.32 ms, 4.67 at p99 |
| The LOD | 6.44 ms, 8.32 at p99 | 4.83 ms, 6.30 at p99 |
| Difference | 3.12 ms | 1.51 ms |

The baseline of these figures is the probe, as in phases 0 and 1: with the LOD off nothing of Olivine's runs, the timer included.

The review was right. Without the LOD's pass the game's command buffers do not overlap, and the two figures agree to a thousandth of a millisecond. With it they overlap, and the sum counts the same time twice. The LOD adds 1.51 ms to the time the GPU is busy with a frame, not 3.12. That is also less than the 1.97 ms of the pass by its own timestamps, so part of the pass runs while the game's own command buffers run.

Phase 1's sums were 3.28 and 6.50 ms; today's are 3.32 and 6.44.

### Also seen

- **Hitches.** The three runs of the LOD have 0, 3 and 1, and the probe's have none. The runs with other limits have 0 (32), 1 (none) and 2 (16). Each is one frame of 17 to 24 ms. In four of the seven the GPU had been busy for 15 to 19 ms with the frame before. Two more waited 9 and 15 ms for an earlier frame to finish on the GPU, and one shows neither. Phase 1 had 1, 0 and 0. No baseline with the LOD off was flown in this session.
- **Memory.** The process's footprint peaks at 4,637 MB (4,589 to 4,669), against 4,589 MB in phase 1 (4,544 to 4,590). The columns' heap and the Metal memory did not grow. Not followed.
- **Two runs of the probe were disturbed** and do not count: the display stopped pacing the game in both.

### Decided 2026-12-10

- The eight screenshots are accepted, and session A is done.
- The limit stays at 64 blocks. At 32 the lower platform of the scene would float too, for 5% more quads and GPU time.

### Left to your judgement

- Which figure judges the LOD's GPU cost at the exit of phase 2: the pass's own time (1.97 ms) or what it adds to the frame's busy time (1.51 ms). Assumed until you say: the pass's own time, as in phase 1.

### Runs

- The LOD at limit 64: `20261210-185528-lod-cave64`, `20261210-191832-lod` and `20261210-192223-lod`.
- The probe: `20261210-190311-probe`, `20261210-192615-probe` and `20261210-193007-probe`. Disturbed and not counted: `20261210-190703-probe` and `20261210-191055-probe`.
- Other limits, one run each: `20261210-184719-lod` (32), `20261210-185136-lod-cave4095` (none) and `20261210-185920-lod-cave16` (16). A limit other than the built-in one is set with `-Polivine.debug.caveLimit`.

The raw files are in `run/bench/results/` on the dev Mac, which Git ignores.
