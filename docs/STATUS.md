# Where the work stands

Rewritten at the end of every session; the rules are under "Sessions" in [PLAN.md](PLAN.md). Last written 2026-12-10, after session B of the fixes before phase 2.

## Done

- **Phase 0**, foundations and the Metal experiment. Merged into `develop` and `main`. [Results](results/phase-0.md).
- **Phase 1**, the first LOD. Merged into `develop` by pull request 3 and into `main` by pull request 4, both on 2026-12-10. [Results](results/phase-1.md).
- **Review of phases 0 and 1**, 2026-12-07. [What it checked and found](results/review-2026-12-07.md).
- **Fixes before phase 2**, both sessions, 2026-12-10. A: the cave rule and the frame's GPU time. B: a mixin target that is not found, a Metal pass that fails and MoltenVK set not to submit synchronously each leave Olivine inactive, and the game goes on. On the branch `jefers/fixes-before-phase-2`, pushed on 2026-12-10, with no pull request yet. [Results](results/fixes-before-phase-2.md).

## Next

A session takes the first item that is not yours. If an item of yours comes before it and is not done, the session says so and stops.

1. Yours: the branch `jefers/fixes-before-phase-2` goes into `develop` by pull request, and `develop` into `main`. The branch is pushed. The pull requests are opened when you ask, and you merge them.
2. Phase 2, session 1: the level pyramid and the selection by distance.

## Yours to say

Each has an assumption that holds until you say otherwise.

- Which figure judges the LOD's GPU cost at the exit of phase 2: the pass's own time (1.96 ms) or what the LOD adds to the time the GPU is busy with a frame (1.51 ms in session A). Assumed: the pass's own time, as in phase 1.

## Carried over

- The GPU limit of phase 1 is judged at the exit of phase 2 (decided 2026-12-05).
- A way to make frame time show a cost in the benchmark (decided 2026-12-05). No session has it yet.

## Open

What the review found that the two fix sessions did not take, and what they saw outside their work. The numbers are the review's. Who takes each one is assumed until you say otherwise.

| Finding | What | Who takes it |
|---|---|---|
| 6 | At the arena's cap a mesh is refused and never asked for again, a gap can open between two sections, and the Metal memory is not given back when a world is left or the LOD goes inactive | Phase 2, session 3, with the VRAM cap |
| 7 | The main thread takes the column store's lock when the world changes, and copies with no budget the chunks that unload while they wait for light | Phase 3, session 3, with world and dimension change |
| 8 | No automated tests | Nobody: none for now (decided 2026-12-09) |
| 9 | An underside, and a wall of filled space, takes the block and colour of the top of its span. Undersides show since session A | Phase 4, session 1, with the textures |
| 9 | The rest of it: how the native library is written and checked, what the jar carries, the seventeenth span and the benchmark's table | Phase 5, session 2, for the native library. Phase 6 for what the jar carries. Nobody yet for the seventeenth span and the benchmark's table |
| | The edge of captured land is a wall that shows the underground cut through. How it should look is yours to decide | Phase 4 |
| | The review's leads that were not followed, view bobbing first | Nobody yet |
| | With the LOD on, now and then the GPU is busy for 15 to 19 ms with one frame and the next frame comes late. Session A's three runs have 0, 3 and 1 hitches and session B's 0, 2 and 1; the probe's have none and phase 1 had 1, 0 and 0 | Phase 2, session 3, with the GPU limit |
| | The p99 of the pass's GPU time sits at about 2.45 ms in some flights and at about 2.70 in others, with the same median: 2.44 to 2.45 in phase 1's three, 2.66 to 2.74 in session A's, and 2.66, 2.67 and 2.47 in session B's, with the same code. What decides it is not known | Phase 2, session 3, with the GPU limit |
| | In two flights the display did not pace, at about 213 frames per second, the same pass took 0.57 ms on the GPU, against 1.99 when paced on the same battery power. The paced figures may measure a GPU that runs slowly because it has little to do. A guess, not followed | Phase 2, session 3, with the GPU limit |
| | The process's footprint peaked 48 MB higher in session A than in phase 1. Session B's three flights peaked between 4,501 and 4,640 MB, the middle one 17 MB under phase 1, so the difference may be no more than what one flight differs from the next. The LOD's own data did not grow. Not followed | Phase 3, session 2, with the RAM cap |
| | The check of the mixins' targets reads the game's code before other mods change it. If another mod removes a call that Olivine hooks, the hook is missing and nothing says so | Phase 5, session 3, with other mods |
| | What a pass that really fails on the GPU does to the game's own passes is not known. No harmless way to make one fail was found, so the case was forced by a debug switch | Phase 5, session 2, with failures |
| | The display stopped pacing the game in three of session B's nine flights, all three on battery power, and in two of the eleven that session A names, on mains power. The cause is not known. `bench/bench.sh` does not notice a locked screen, with which the game draws a frame a second, and does not say when the Mac is on battery power | Nobody yet |
