# Where the work stands

Rewritten at the end of every session; the rules are under "Sessions" in [PLAN.md](PLAN.md). Last written 2026-12-11, after session 1 of phase 2 and your answers to it.

## Done

- **Phase 0**, foundations and the Metal experiment. Merged into `develop` and `main`. [Results](results/phase-0.md).
- **Phase 1**, the first LOD. Merged into `develop` by pull request 3 and into `main` by pull request 4, both on 2026-12-10. [Results](results/phase-1.md).
- **Review of phases 0 and 1**, 2026-12-07. [What it checked and found](results/review-2026-12-07.md).
- **Fixes before phase 2**, both sessions, 2026-12-10. A: the cave rule and the frame's GPU time. B: a mixin target that is not found, a Metal pass that fails and MoltenVK set not to submit synchronously each leave Olivine inactive, and the game goes on. Merged into `develop` by pull request 5 on 2026-12-10. Not in `main` yet. [Results](results/fixes-before-phase-2.md).
- **Phase 2, session 1**, 2026-12-10: the levels are built. Each chunk carries its columns at five levels, the renderer picks a level by distance, and a seam wall closes the border where a section is drawn beside finer land. It was seen in the game, and no hole was found in the pictures. It was not measured in a flight: the tool summarised the conversation first, so the session stopped after the step in hand and the measuring is session 2 now. On the branch `jefers/phase-2-levels`, taken from `develop`; not pushed. [Results](results/phase-2.md).

## Next

A session takes the first item that is not yours. If an item of yours comes before it and is not done, the session says so and stops.

1. Phase 2, session 2: the levels measured. Two things you asked for on 2026-12-11 lead it.
   - *How far level 0 can reach without costing frames.* One flight each at level distances from 256 up to one so large that only level 0 is drawn (`-Polivine.debug.levelDistance=N`), set against session B's flights on mains power: frame time, the pass's GPU time and the quads drawn at each. Then three flights at the distance that comes out.
   - *How four columns become one without losing the land's shape.* The rule as built against others, on the same land: pictures, quads and heap. And how LOD mods other than Distant Horizons keep detail far away, read only in their public pages and public documentation. Their code and shaders are not opened.

   With them: the columns' heap, the quads held and the workers' times with five levels, and the four fixed viewpoints and the scene `levels` photographed without the tint. Both choices are then put to you, with the pictures and the numbers.
2. Phase 2, session 3: culling and the far plane.
3. Phase 2, session 4: the VRAM cap, the 30-minute loop, and the GPU limit carried over from phase 1.

Not in the way of any session: `develop` goes into `main` by a pull request of its own, opened when you ask, and the branch `jefers/phase-2-levels` is pushed when you ask.

## Yours to say

Each has an assumption that holds until you say otherwise.

- Which figure judges the LOD's GPU cost at the exit of phase 2: the pass's own time (1.96 ms) or what the LOD adds to the time the GPU is busy with a frame (1.51 ms in session A). Assumed: the pass's own time, as in phase 1.
- The level distance: how far level 0 is drawn before level 1 takes over, with each level above reaching twice as far. You want it as large as it can be without costing frames (2026-12-11). Assumed: 256 blocks in the code until session 2 has measured the limit. A calculation, not a measurement: on the benchmark's window, with the game's default field of view of 70, a block is about 4.5 pixels wide at 256 blocks, 2.2 at 512 and 1.1 at 1,024, so where level 1 begins at 256 its columns are about 9 pixels wide.
- What "without costing frames" is judged by. On the dev Mac the frame rate does not move: with level 0 everywhere out to the far plane, phase 1 held the display's 120 frames per second, 8.268 ms a frame against 8.245. What moves is the GPU time, and its limit stands for a base M1. Assumed: session 2 reports both at each level distance, and the limit is the GPU budget of DESIGN.md unless you say the dev Mac's frame rate is enough.
- How four columns become one. As built, a coarser column is solid wherever any of the four under it is: far land is never lower than the real land, and trees and peaks grow as wide as the column. You want it evaluated, with neither the land's shape nor the frame rate given up (2026-12-11). Assumed: as built until session 2 has compared it with other rules.

## Carried over

- The GPU limit of phase 1 is judged at the exit of phase 2 (decided 2026-12-05).
- A way to make frame time show a cost in the benchmark (decided 2026-12-05). No session has it yet.

## Open

What the review found that the two fix sessions did not take, and what sessions saw outside their work. The numbers are the review's. Who takes each one is assumed until you say otherwise.

| Finding | What | Who takes it |
|---|---|---|
| 6 | At the arena's cap a mesh is refused and never asked for again, a gap can open between two sections, and the Metal memory is not given back when a world is left or the LOD goes inactive | Phase 2, session 4, with the VRAM cap |
| 7 | The main thread takes the column store's lock when the world changes, and copies with no budget the chunks that unload while they wait for light | Phase 3, session 3, with world and dimension change |
| 8 | No automated tests | Nobody: none for now (decided 2026-12-09) |
| 9 | An underside, and a wall of filled space, takes the block and colour of the top of its span. Undersides show since session A | Phase 4, session 1, with the textures |
| 9 | The rest of it: how the native library is written and checked, what the jar carries, the seventeenth span and the benchmark's table | Phase 5, session 2, for the native library. Phase 6 for what the jar carries. Nobody yet for the seventeenth span and the benchmark's table |
| | The edge of captured land is a wall that shows the underground cut through. How it should look is yours to decide | Phase 4 |
| | The review's leads that were not followed, view bobbing first | Nobody yet |
| | With the LOD on, now and then the GPU is busy for 15 to 19 ms with one frame and the next frame comes late. Session A's three runs have 0, 3 and 1 hitches and session B's 0, 2 and 1; the probe's have none and phase 1 had 1, 0 and 0 | Phase 2, session 4, with the GPU limit |
| | The p99 of the pass's GPU time sits at about 2.45 ms in some flights and at about 2.70 in others, with the same median: 2.44 to 2.45 in phase 1's three, 2.66 to 2.74 in session A's, and 2.66, 2.67 and 2.47 in session B's, with the same code. What decides it is not known | Phase 2, session 4, with the GPU limit |
| | In two flights the display did not pace, at about 213 frames per second, the same pass took 0.57 ms on the GPU, against 1.99 when paced on the same battery power. The paced figures may measure a GPU that runs slowly because it has little to do. A guess, not followed | Phase 2, session 4, with the GPU limit |
| | The process's footprint peaked 48 MB higher in session A than in phase 1. Session B's three flights peaked between 4,501 and 4,640 MB, the middle one 17 MB under phase 1, so the difference may be no more than what one flight differs from the next. The LOD's own data did not grow. Not followed | Phase 3, session 2, with the RAM cap |
| | The check of the mixins' targets reads the game's code before other mods change it. If another mod removes a call that Olivine hooks, the hook is missing and nothing says so | Phase 5, session 3, with other mods |
| | What a pass that really fails on the GPU does to the game's own passes is not known. No harmless way to make one fail was found, so the case was forced by a debug switch | Phase 5, session 2, with failures |
| | The display stopped pacing the game in three of session B's nine flights, all three on battery power, and in two of the eleven that session A names, on mains power. The cause is not known. `bench/bench.sh` does not notice a locked screen, with which the game draws a frame a second, and does not say when the Mac is on battery power | Nobody yet |
| | Levels switch at once and meet edge to edge, where DESIGN.md has them overlap and cross-fade. As the camera moves, land changes shape in one frame at each border | Phase 4, session 4, defines it (your answer, 2026-12-11) |
| | With five levels the columns take 13.8 KB of heap per chunk, standing in the scene `levels`, against 9.3 for level 0 alone in phase 1's flights over other land. Levels that each held a quarter of the level below would add a third. A coarser column holds more spans than a finer one | Phase 2, session 2, measures it in a flight. Phase 3, session 2, with the RAM cap |
| | Every level's mesh is kept for all captured land, drawn or not. The scene holds 2.84 million quads and draws 0.22 million | Phase 2, session 4, with the VRAM cap |
| | One section took 43 ms to mesh on a worker in one play of the scene, where the average is 1.3 to 1.8 ms. Not looked into | Phase 2, session 2 |
| | The mesher joins two faces only when their block state is the same, and the LOD shows only their colour. How many quads that costs was not measured | Nobody yet |
| | Which sections and which seam walls the renderer chooses was checked only by looking at pictures. The program outside the repository checks the pyramid and the mesher, not the renderer | Nobody: no automated tests for now |
| | From well above the ground, y 300 in the scene `levels`, the land right under the camera is drawn by nobody. The LOD is clipped by its distance across the ground, as in phase 1. That the game's fog hides its own terrain by the distance in three dimensions is a guess | Phase 4, session 3, with the fog |
