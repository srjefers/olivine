# Phase 1: results

The first LOD. What the plan asked of this phase is in the table of phases in [PLAN.md](../PLAN.md). What it built, with sizes and times, is in [DESIGN.md](../DESIGN.md), marked **Phase 1**. The text of the first three sections was written when the phase ended. It was moved here from the plan on 2026-12-09, unchanged.

## Result, 2026-12-05

Land that has been left stays visible beyond the render distance, in flat colours, out to the game's far plane. Three clean runs each of the baseline, the probe and the LOD on the dev Mac; the figures are the middle run's unless a range is given.

- Capture: 0.003 ms per frame, 0.06 at p99, 0.11 at most. Inside the limit.
- LOD on the render thread: 0.07 ms per frame, 0.15 to 0.23 at p99. Inside the limit.
- LOD on the GPU: 1.98 ms for its own pass, 2.45 at p99, drawing 0.80 million quads per frame; the GPU time of the whole frame goes from 3.28 to 6.50 ms. With the render thread's part that is 2.7 ms at p99, under 3 ms as measured on the M4 Max. Against the gate DESIGN.md sets for this Mac (3 ms on the design target divided by 6, an assumed factor) the GPU part is four to five times too much.
- Hitches: 0, 0 and 1 in the LOD's runs, 0 in each of the baseline's. Median frame time is 8.268 ms against 8.245, and p99 9.504 against 9.480.
- The debug build checks that meshes are stored and pipelines compiled off the render thread, and that capture runs on it; the checks did not fire. The build refuses native code that waits for the GPU. This phase's code does not touch the disk.

## Decided 2026-12-05

Phase 1 is closed with the GPU limit not met. It is judged at the exit of phase 2, whose levels are the means to meet it.

## The benchmark's phase 1 notes

Before the warm-up, every run now flies one lap of the route at twice the route's speed, not recorded. A run covers less than one lap, so without it the flight never looks at land it has left and the LOD has nothing to draw. The CSV gains the main-thread time spent copying chunks in each frame. The change to the benchmark was evaluated with the game alone, standing at four points of the route: it holds 120 frames per second at render distance 12, 16 and 24, and 116 to 120 at 32, the highest the game offers. A larger render distance does not take the game under 120 on the dev Mac.

**Decided 2026-12-05.** The benchmark stays as it is. A later phase looks for another way to make frame time show a cost: something that takes the game under 120 frames per second, or lets it run above them.

## Runs

Named by the review of 2026-12-07. The baseline's are `20261205-152705`, `20261205-153840` and `20261205-155015`; the probe's are `20261205-153057`, `20261205-154232` and `20261205-155406`; the LOD's are `20261205-153448`, `20261205-154623` and `20261205-155758`. Each figure in the result is the middle one of the three runs' values for that measure, as `bench/summarize.py` prints them. A fourth baseline, `20261205-152309`, does not count: the display was not pacing the game, which ran at about 240 frames per second.

The raw files are in `run/bench/results/` on the dev Mac. Git ignores that folder, so they exist only there.
