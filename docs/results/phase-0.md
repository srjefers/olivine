# Phase 0: results

Foundations and the Metal experiment. What the plan asked of this phase is in [PLAN.md](../PLAN.md). What each route cost is in [DESIGN.md](../DESIGN.md), section 3. The text of the first three sections was written when the phase ended. It was moved here from the plan on 2026-12-09, unchanged.

## Result, 2026-12-04

Route 1 meets each written criterion on the dev Mac. The box shows in the game's frame and is hidden and hides as required at the four viewpoints. There is no full-frame copy, no `waitUntilCompleted` and no extra submit. Median frame time is 8.265 ms against 8.245 ms for the baseline, with 0 hitches in the middle run of each. Measured directly, route 1 adds 0.02 ms on the render thread and about 0.1 ms of GPU time per frame. Three things are left to your judgement:

- The frame-time criterion could not tell a pass from a fail (see the benchmark's phase 0 notes); the direct measures stand in for it.
- Hitches are too few to compare: 1 in the baseline's three runs, 2 in route 1's, and 10 in the twelve runs that draw with Metal against 4 in the fifteen that do not. All are single frames of 16.5 to 21.4 ms.
- With route 1 a screenshot taken the way the game's screenshot key takes it saves the LOD alone. Route 3 and plan B do not have this.

The export path that worked is `vkExportMetalObjectsEXT` found with `vkGetInstanceProcAddr`. Route 3 and plan B costs, and the cost per draw, are in DESIGN.md, section 3.

## Decided 2026-12-05

The project goes on with route 1. Plan B is not needed, and route 3 stays a fallback (open decision 3). The direct measures are accepted in place of the frame-time criterion (see the benchmark). Hitches are counted again in phase 1, whose exit criteria include them. The fix for route 1's effect on screenshots is built at the start of phase 1.

## The benchmark's phase 0 notes

The route is one circle of radius 640 around the origin at y 160, 144 s per lap. On the dev Mac these settings do not free the frame rate: the display holds the game at 120 frames per second (the submit waits for the window's next drawable), and the three baseline runs differ by 0.23 ms in median frame time, so frame time cannot show an added cost of 0.2 ms. The driver therefore also records, per frame, the CPU time the render thread used, the wait for the next drawable, and the GPU time of all the frame's command buffers. A run is flown again when the game window loses focus or the display stops pacing the game, which then runs at 200 to 300 frames per second for a while. CPU time per frame is about 0.1 ms higher on battery than on mains power.

**Decided 2026-12-05.** With the benchmark as it is, added cost is judged by the render thread's CPU time and the GPU time, measured directly; frame time is still reported. Phase 1 also evaluates a change to the benchmark, such as a larger render distance, that takes the game under 120 frames per second so that frame time shows an added cost.

## Runs

Named by the review of 2026-12-07. Three rounds of nine variants count, 27 runs from `20261204-223732` to `20261204-235640`. The baseline's are `20261204-223732`, `20261204-232735` and `20261204-235640`; route 1's are `20261204-224248`, `20261204-230910` and `20261204-233251`. Each figure in the result is the middle one of the three runs' values for that measure, as `bench/summarize.py` prints them. The median frame times are those of `20261204-230910-route1` and `20261204-232735-baseline`. Route 1's hitch counts are 0, 2 and 0, so the result says 0, although `20261204-230910` is the run with 2. Four runs were discarded and flown again: `20261204-225320-planb`, `20261204-225836-planb-1000`, `20261204-230115-planb-10000` and `20261204-230354-baseline`.

The raw files are in `run/bench/results/` on the dev Mac, with the two lists in `phase0-final-runs.txt` and `phase0-discarded-runs.txt`. Git ignores that folder, so they exist only there.
