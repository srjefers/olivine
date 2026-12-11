# Where the work stands

Rewritten at the end of every session; the rules are under "Sessions" in [PLAN.md](PLAN.md). Last written 2026-12-11, after session 2 of phase 2 and your answers to it.

## Done

- **Phase 0**, foundations and the Metal experiment. Merged into `develop` and `main`. [Results](results/phase-0.md).
- **Phase 1**, the first LOD. Merged into `develop` by pull request 3 and into `main` by pull request 4, both on 2026-12-10. [Results](results/phase-1.md).
- **Review of phases 0 and 1**, 2026-12-07. [What it checked and found](results/review-2026-12-07.md).
- **Fixes before phase 2**, both sessions, 2026-12-10. A: the cave rule and the frame's GPU time. B: a mixin target that is not found, a Metal pass that fails and MoltenVK set not to submit synchronously each leave Olivine inactive, and the game goes on. Merged into `develop` by pull request 5 on 2026-12-10. Not in `main` yet. [Results](results/fixes-before-phase-2.md).
- **Phase 2, session 1**, 2026-12-10: the levels are built. Each chunk carries its columns at five levels, the renderer picks a level by distance, and a seam wall closes the border where a section is drawn beside finer land. It was seen in the game, and no hole was found in the pictures. It was not measured in a flight: the tool summarised the conversation first, so the session stopped after the step in hand and the measuring is session 2 now. On the branch `jefers/phase-2-levels`, taken from `develop`; not pushed. [Results](results/phase-2.md).
- **Phase 2, session 2**, 2026-12-11: the levels are measured. Flights at level distances from 128 to 768 and with level 0 alone all held 120 frames per second; the pass's GPU time follows the quads drawn, from 0.76 ms to 2.03 ms, and is over its gate of 0.5 ms at every distance. Five rules for making one column of four were photographed and flown. Nothing but debug switches changed in the code. On the same branch; not pushed. [Results](results/phase-2.md#session-2-2026-12-11-the-levels-measured). The 117 pictures and a page that sets them side by side are in `run/screenshots/phase-2/session-2/` on the dev Mac, which Git ignores. Your answers the same day: the level distance is decided, the level is to follow the zoom, and the rule is not chosen yet.

## Next

A session takes the first item that is not yours. If an item of yours comes before it and is not done, the session says so and stops.

1. Phase 2, session 3: culling and the far plane. Its first steps build what you decided on 2026-12-11: a level distance of 512 blocks, and a level that follows the zoom, so that land seen through the spyglass keeps its shape. The rule that makes one column of four stays as built. Once the far plane is raised it flies the level distances from 512 up again, since session 2 could only measure out to 1,024 blocks, and photographs the rules left for the trees over the whole horizon, at the game's own size, for you to choose.
2. Phase 2, session 4: the VRAM cap, the 30-minute loop, and the GPU limit carried over from phase 1.

Not in the way of any session: `develop` goes into `main` by a pull request of its own, opened when you ask, and the branch `jefers/phase-2-levels` is pushed when you ask.

## Yours to say

Each has an assumption that holds until you say otherwise.

- How four columns become one. Not chosen. Land and anything built stay under the rule as built, solid where any of the four is; the question is the trees. Thinning whole trees keeps a wood's gaps but takes the trunks away, as you saw. A variant in which only leaves need two of the four keeps the trunks and the gaps at level 1, from the ground and from above, and is the nearest of the three to level 0 alone at a level distance of 512; from level 2 up it is as closed as the rule as built. Proposed, and not built: leaves always need two of the four, and a trunk is kept at level 1 and thins with the leaves from level 2 up, where a real trunk is about a pixel wide. Your mix by where the camera is was set aside: it would hold the coarser levels twice, and a wood would change shape as the camera climbs. Assumed until you say: as built.
- The least level distance on slower Macs. You set it at 512 because no distance costs frames on the dev Mac. By the assumed factor of 6, the pass at 512 would take about 8.8 ms of GPU time on a base M1, where DESIGN.md allows 3.0, and that is with a horizon of 1,024 blocks. Nothing measures a base M1. Assumed: the least stays 512, and session 4 judges the GPU limit and says so if a slower Mac would need less.
- Which figure judges the LOD's GPU cost at the exit of phase 2: the pass's own time or what the LOD adds to the time the GPU is busy with a frame. With level 0 alone they were 1.96 and 1.51 ms in session A. Assumed: the pass's own time, as in phase 1.
- What "without costing frames" is judged by. On the dev Mac the frame rate does not move at any level distance, and the GPU gate of DESIGN.md, which stands for a base M1, is met at none. Assumed: the GPU budget stays the limit and is judged in session 4; the level distance is chosen by the pictures.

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
| | The process's footprint peaked 48 MB higher in session A than in phase 1. Session B's three flights peaked between 4,501 and 4,640 MB, the middle one 17 MB under phase 1, so the difference may be no more than what one flight differs from the next. With five levels, session 2's flights peak between 4,715 and 4,851 MB; the levels add 33 MB of heap and 48 MB of Metal memory. Not followed | Phase 3, session 2, with the RAM cap |
| | The check of the mixins' targets reads the game's code before other mods change it. If another mod removes a call that Olivine hooks, the hook is missing and nothing says so | Phase 5, session 3, with other mods |
| | What a pass that really fails on the GPU does to the game's own passes is not known. No harmless way to make one fail was found, so the case was forced by a debug switch | Phase 5, session 2, with failures |
| | The display stopped pacing the game in three of session B's nine flights, all three on battery power, in two of the eleven that session A names, on mains power, and in one of session 2's fifteen, on mains power while something else was using the Mac. The cause is not known. `bench/bench.sh` does not notice a locked screen, with which the game draws a frame a second, and does not say when the Mac is on battery power | Nobody yet |
| | The level is picked by distance alone. The spyglass narrows the field of view to a tenth, read in the 26.4-rc-1 jar, so it shows far land about 11 times larger: a column 4.5 pixels wide becomes about 51. Every level's mesh is held, so the level can change in the frame the zoom does | Phase 2, session 3 (your answer, 2026-12-11) |
| | Levels switch at once and meet edge to edge, where DESIGN.md has them overlap and cross-fade. As the camera moves, land changes shape in one frame at each border | Phase 4, session 4, defines it (your answer, 2026-12-11) |
| | With five levels the columns take 13.9 KB of heap per chunk in a flight, 99.8 MB for 7,352 chunks, against 9.3 KB for level 0 alone. The four levels above 0 add a half, where levels that each held a quarter of the one below would add a third. A coarser column holds more spans than a finer one | Phase 3, session 2, with the RAM cap |
| | Every level's mesh is kept for all captured land, drawn or not. A flight holds 7.08 million quads in 128 MB and draws 0.31 million a frame. Level 1 holds 48% of level 0's quads and level 2 13%, where a quarter and a sixteenth would follow the count of columns | Phase 2, session 4, with the VRAM cap |
| | The pass's GPU time is about 0.34 ms plus 2.14 ms for each million quads, so its gate of 0.5 ms stands for about 76,000 quads a frame. The benchmark draws 214,000 at a level distance of 128 and 314,000 at 256. The level distance alone cannot meet the gate | Phase 2, session 4, with the GPU limit |
| | A coarser section is meshed 26 to 35 times in a flight, as its chunks arrive: 15 s of the workers' time beside 22 s for level 0 | Nobody yet |
| | The rules other than the one as built were not checked for holes. The seam walls rely on a coarser column covering at least what the finer ones under it do, and session 1's check program tests that rule only. With the rule that thins whole trees, a trunk alone in its four columns is lost at level 1. With the variant that thins only leaves, a coarser span that holds a trunk takes the crown above it along, so from level 2 up the wood closes as with the rule as built | Phase 2, session 3, if you choose another rule |
| | Git tracks `bench/__pycache__/summarize.cpython-315.pyc`, and `.gitignore` does not name `__pycache__`, so Python's cache files show as changes | Nobody yet |
| | The mesher joins two faces only when their block state is the same, and the LOD shows only their colour. How many quads that costs was not measured | Nobody yet |
| | Which sections and which seam walls the renderer chooses was checked only by looking at pictures. The program outside the repository checks the pyramid and the mesher, not the renderer | Nobody: no automated tests for now |
| | From well above the ground, y 300 in the scene `levels`, the land right under the camera is drawn by nobody. The LOD is clipped by its distance across the ground, as in phase 1. That the game's fog hides its own terrain by the distance in three dimensions is a guess | Phase 4, session 3, with the fog |
