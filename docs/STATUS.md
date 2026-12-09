# Where the work stands

Rewritten at the end of every session; the rules are under "Sessions" in [PLAN.md](PLAN.md). Last written 2026-12-09, after the review of phases 0 and 1 and your decisions on it.

## Done

- **Phase 0**, foundations and the Metal experiment. Merged into `develop` and `main`. [Results](results/phase-0.md).
- **Phase 1**, the first LOD. On the branch `jefers/phase-1-first-lod`, pushed on 2026-12-09, with no pull request yet. [Results](results/phase-1.md).
- **Review of phases 0 and 1**, 2026-12-07. [What it checked and found](results/review-2026-12-07.md).

## Next

A session takes the first item that is not yours. If an item of yours comes before it and is not done, the session says so and stops.

1. Yours: phase 1 goes into `develop`, and `develop` into `main`, by pull requests that you merge.
2. Fixes before phase 2, session A: the cave rule and the frame's GPU time. On a new branch from `develop`.
3. Fixes before phase 2, session B: a failed pass, the mixins and the MoltenVK setting. On the same branch.
4. Phase 2, session 1: the level pyramid and the selection by distance.

## Carried over

- The GPU limit of phase 1 is judged at the exit of phase 2 (decided 2026-12-05). Session A of the fixes first corrects how the frame's GPU time is measured.
- A way to make frame time show a cost in the benchmark (decided 2026-12-05). No session has it yet.

## Open

What the review found that the two fix sessions do not take. The numbers are the review's. Who takes each one is assumed until you say otherwise.

| Finding | What | Who takes it |
|---|---|---|
| 6 | At the arena's cap a mesh is refused and never asked for again, a gap can open between two sections, and the Metal memory is not given back when a world is left | Phase 2, session 3, with the VRAM cap |
| 7 | The main thread takes the column store's lock when the world changes, and copies with no budget the chunks that unload while they wait for light | Phase 3, session 3, with world and dimension change |
| 8 | No automated tests | Nobody: none for now (decided 2026-12-09) |
| 9 | An underside, and a wall of filled space, takes the block and colour of the top of its span. Session A makes undersides visible, and shows them in its screenshots | Phase 4, session 1, with the textures |
| 9 | The rest of it, but for the deferred screenshots, which session B takes | Phase 5, session 2, for the native library. Phase 6 for what the jar carries. Nobody yet for the seventeenth span and the benchmark's table |
| | The edge of captured land is a wall that shows the underground cut through. How it should look is yours to decide | Phase 4 |
| | The review's leads that were not followed, view bobbing first | Nobody yet |
