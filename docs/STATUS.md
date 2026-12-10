# Where the work stands

Rewritten at the end of every session; the rules are under "Sessions" in [PLAN.md](PLAN.md). Last written 2026-12-10, after session A of the fixes before phase 2.

## Done

- **Phase 0**, foundations and the Metal experiment. Merged into `develop` and `main`. [Results](results/phase-0.md).
- **Phase 1**, the first LOD. Merged into `develop` on 2026-12-10 by pull request 3. [Results](results/phase-1.md).
- **Review of phases 0 and 1**, 2026-12-07. [What it checked and found](results/review-2026-12-07.md).
- **Fixes before phase 2, session A**, 2026-12-10: the cave rule and the frame's GPU time. Built and measured on the branch `jefers/fixes-before-phase-2`, which is not pushed. Its screenshots wait for you. [Results](results/fixes-before-phase-2.md).

## Next

A session takes the first item that is not yours. If an item of yours comes before it and is not done, the session says so and stops.

1. Yours: `develop` goes into `main` by pull request 4, which is open.
2. Yours: look at the eight screenshots of session A in `run/screenshots/fixes/` and accept them or not, and say whether the cave limit stays at 64 blocks. At 64 a wide platform that is 64 blocks or less above the ground keeps a solid base under its middle; at 32 only one that is 32 or less does, for 5% more quads and GPU time.
3. Fixes before phase 2, session B: a failed pass, the mixins and the MoltenVK setting. On the same branch.
4. Phase 2, session 1: the level pyramid and the selection by distance.

## Carried over

- The GPU limit of phase 1 is judged at the exit of phase 2 (decided 2026-12-05). The frame's GPU time is now measured both ways. The LOD's own pass takes 1.97 ms, and the LOD adds 1.51 ms to the time the GPU is busy with a frame. Which of the two judges the limit is yours to say; assumed: the pass's own time, as in phase 1.
- A way to make frame time show a cost in the benchmark (decided 2026-12-05). No session has it yet.

## Open

What the review found that the two fix sessions do not take, and what session A saw outside its work. The numbers are the review's. Who takes each one is assumed until you say otherwise.

| Finding | What | Who takes it |
|---|---|---|
| 6 | At the arena's cap a mesh is refused and never asked for again, a gap can open between two sections, and the Metal memory is not given back when a world is left | Phase 2, session 3, with the VRAM cap |
| 7 | The main thread takes the column store's lock when the world changes, and copies with no budget the chunks that unload while they wait for light | Phase 3, session 3, with world and dimension change |
| 8 | No automated tests | Nobody: none for now (decided 2026-12-09) |
| 9 | An underside, and a wall of filled space, takes the block and colour of the top of its span. Undersides show since session A | Phase 4, session 1, with the textures |
| 9 | The rest of it, but for the deferred screenshots, which session B takes | Phase 5, session 2, for the native library. Phase 6 for what the jar carries. Nobody yet for the seventeenth span and the benchmark's table |
| | The edge of captured land is a wall that shows the underground cut through. How it should look is yours to decide | Phase 4 |
| | The review's leads that were not followed, view bobbing first | Nobody yet |
| | With the LOD on, now and then the GPU is busy for 15 to 19 ms with one frame and the next frame comes late. Session A's three runs have 0, 3 and 1 hitches and the probe's have none; phase 1 had 1, 0 and 0 | Phase 2, session 3, with the GPU limit |
| | The p99 of the pass's GPU time is 2.73 ms, against 2.45 in phase 1, with the same median. Not explained | Phase 2, session 3, with the GPU limit |
| | The process's footprint peaks 48 MB higher than in phase 1, and the LOD's own data did not grow. Not followed | Phase 3, session 2, with the RAM cap |
