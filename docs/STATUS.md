# Where the work stands

Rewritten at the end of every session; the rules are under "Sessions" in [PLAN.md](PLAN.md). Last written 2026-12-11, after session 3 of phase 2.

## Done

- **Phase 0**, foundations and the Metal experiment. Merged into `develop` and `main`. [Results](results/phase-0.md).
- **Phase 1**, the first LOD. Merged into `develop` by pull request 3 and into `main` by pull request 4, both on 2026-12-10. [Results](results/phase-1.md).
- **Review of phases 0 and 1**, 2026-12-07. [What it checked and found](results/review-2026-12-07.md).
- **Fixes before phase 2**, both sessions, 2026-12-10. A: the cave rule and the frame's GPU time. B: a mixin target that is not found, a Metal pass that fails and MoltenVK set not to submit synchronously each leave Olivine inactive, and the game goes on. Merged into `develop` by pull request 5 on 2026-12-10. Not in `main` yet. [Results](results/fixes-before-phase-2.md).
- **Phase 2, session 1**, 2026-12-10: the levels are built. Each chunk carries its columns at five levels, the renderer picks a level by distance, and a seam wall closes the border where a section is drawn beside finer land. It was seen in the game, and no hole was found in the pictures. It was not measured in a flight: the tool summarised the conversation first, so the session stopped after the step in hand and the measuring is session 2 now. On the branch `jefers/phase-2-levels`, taken from `develop`. [Results](results/phase-2.md).
- **Phase 2, session 2**, 2026-12-11: the levels are measured. Flights at level distances from 128 to 768 and with level 0 alone all held 120 frames per second; the pass's GPU time follows the quads drawn, from 0.76 ms to 2.03 ms, and is over its gate of 0.5 ms at every distance. Five rules for making one column of four were photographed and flown. Nothing but debug switches changed in the code. On the same branch. [Results](results/phase-2.md#session-2-2026-12-11-the-levels-measured). The 117 pictures and a page that sets them side by side are in `run/screenshots/phase-2/session-2/` on the dev Mac, which Git ignores. Your answers the same day: the level distance, the zoom and the rule for trees are decided; they are rows 16 to 18 of the open decisions in PLAN.md.
- **Phase 2, session 3**, 2026-12-11: what you decided is built, and so are the walk and the far plane. The level distance is 512 blocks and no shorter. The level follows the zoom, so land seen through the spyglass is drawn block by block. Trees have their rule: leaves need two of the four columns, and a trunk is kept at level 1 and thins from level 2 up. The renderer leaves the sections that are out of view. The game's far plane moves out while the LOD is drawn, and the LOD ends on a circle 4,096 blocks away. Each was seen in the game in plays of a scene, and the rule for trees passed a check by program. Nothing was flown and the trees were not photographed over the horizon: the tool summarised the conversation while the far plane was in hand, so the session finished that step and stopped. Seven commits on the same branch, not pushed. [Results](results/phase-2.md#session-3-2026-12-11-what-you-decided-the-walk-and-the-far-plane). The 21 pictures are in `run/screenshots/phase-2/session-3/` on the dev Mac, which Git ignores.

## Next

A session takes the first item that is not yours. If an item of yours comes before it and is not done, the session says so and stops.

1. Phase 2, session 4: the far plane's side effects, and the LOD out to its end. In this order:
   - The pictures that risk 6 of DESIGN.md asks for, with the far plane raised: the four fixed viewpoints in both transparency modes, the world border, the clouds and the hand. One play in the Nether and one with Improved Fog off, where the far plane must be the game's own.
   - Land out to the LOD's end. A play of the benchmark has none beyond about 1,470 blocks from the camera, so the session first makes a scene that travels a strip of land some 4 km long and looks back along it. Session 3's results say where there is land. The archived world must be made longer for it once, with `bench/bench.sh extend`.
   - On that strip, the trees photographed at the game's own size: the rule for trees, trees kept solid (`solidTrees`) and level 0 alone, with levels 2 and 3 in view. And the spyglass: what it draws and what it costs.
   - The flights of the benchmark again, at level distances of 512 and 768 and with level 0 alone, the far plane raised. They read the walk's counts: sections looked at and left, with `walkAll` beside them, sections held back, and borders seen from the coarser side. If borders are seen from the coarser side, the pictures are searched for the gaps the rule for trees can open there.
2. Phase 2, session 5: the VRAM cap, the 30-minute loop, and the GPU limit carried over from phase 1.

Not in the way of any session: the branch `jefers/phase-2-levels` was pushed on 2026-12-11 with sessions 1 and 2, and pull request 6 takes it into `develop`; it is yours to merge. Session 3's seven commits and the documents are on the branch on the dev Mac and are not pushed; they go up when you ask. Sessions 4 and 5 go on the same branch. `develop` goes into `main` by a pull request of its own, opened when you ask.

## Yours to say

Each has an assumption that holds until you say otherwise.

- How far the LOD reaches. Assumed: 4,096 blocks, with the far plane 512 beyond. It is the distance at which you stop seeing land you have visited: from a mountain top, a coast you walked along 4,000 blocks away is still drawn, and one 5,000 away is not. Farther costs more quads and more memory, and nothing has measured either: the benchmark has no land beyond 1,470 blocks. With 4,096 the coarsest level, columns 16 blocks wide, is never used; with 8,192 it would be. Session 4 measures what 4,096 costs. The player's setting for it comes in phase 5.
- What the zoom is measured against. Assumed: a view of 70 degrees, the game's default, at which you judged 512 blocks. A player who sets the field of view to 30 sees far land 2.6 times larger, and Olivine then draws block by block out to 1,338 blocks, as it does for the spyglass. The other way is to measure against the player's own setting: that player would keep 512 blocks, pay nothing more, and see columns two blocks wide 2.6 times larger than you judged them. A wider view than 70 changes nothing either way. The size of the window is not counted: on a taller window the same column covers more pixels.
- Whether what is built of leaves or logs may thin like a tree. Assumed: yes, since the rule tells a tree by its blocks. A hedge or a wall of logs one block thick stays, because along it two of every four columns have it. A bush of leaves one block wide disappears from 512 blocks away, and a single post of logs from 1,024. The other way is to thin only what the world generator grew, which Olivine cannot tell today.
- What a slower Mac does when the LOD costs it too much. The level distance does not go under 512 (decided 2026-12-11), so drawing nearer land coarser is not an answer. By the assumed factor of 6, the pass at 512 would take about 8.8 ms of GPU time on a base M1, where DESIGN.md allows 3.0, with a horizon of 1,024 blocks. Nothing measures a base M1. Assumed: session 5 judges the GPU limit and puts to you what is left to give, how far the LOD reaches first.
- Which figure judges the LOD's GPU cost at the exit of phase 2: the pass's own time or what the LOD adds to the time the GPU is busy with a frame. With level 0 alone they were 1.96 and 1.51 ms in session A. Assumed: the pass's own time, as in phase 1.
- What "without costing frames" is judged by. On the dev Mac the frame rate does not move at any level distance, and the GPU gate of DESIGN.md, which stands for a base M1, is met at none. Assumed: the GPU budget stays the limit and is judged in session 5; the level distance is chosen by the pictures.

## Carried over

- The GPU limit of phase 1 is judged at the exit of phase 2 (decided 2026-12-05).
- A way to make frame time show a cost in the benchmark (decided 2026-12-05). No session has it yet.

## Open

What the review found that the two fix sessions did not take, and what sessions saw outside their work. The numbers are the review's. Who takes each one is assumed until you say otherwise.

| Finding | What | Who takes it |
|---|---|---|
| 6 | At the arena's cap a mesh is refused and never asked for again, a gap can open between two sections, and the Metal memory is not given back when a world is left or the LOD goes inactive | Phase 2, session 5, with the VRAM cap |
| 7 | The main thread takes the column store's lock when the world changes, and copies with no budget the chunks that unload while they wait for light | Phase 3, session 3, with world and dimension change |
| 8 | No automated tests | Nobody: none for now (decided 2026-12-09) |
| 9 | An underside, and a wall of filled space, takes the block and colour of the top of its span. Undersides show since session A | Phase 4, session 1, with the textures |
| 9 | The rest of it: how the native library is written and checked, what the jar carries, the seventeenth span and the benchmark's table | Phase 5, session 2, for the native library. Phase 6 for what the jar carries. Nobody yet for the seventeenth span and the benchmark's table |
| | The edge of captured land is a wall that shows the underground cut through. How it should look is yours to decide | Phase 4 |
| | The review's leads that were not followed, view bobbing first | Nobody yet |
| | With the LOD on, now and then the GPU is busy for 15 to 19 ms with one frame and the next frame comes late. Session A's three runs have 0, 3 and 1 hitches and session B's 0, 2 and 1; the probe's have none and phase 1 had 1, 0 and 0 | Phase 2, session 5, with the GPU limit |
| | The p99 of the pass's GPU time sits at about 2.45 ms in some flights and at about 2.70 in others, with the same median: 2.44 to 2.45 in phase 1's three, 2.66 to 2.74 in session A's, and 2.66, 2.67 and 2.47 in session B's, with the same code. What decides it is not known | Phase 2, session 5, with the GPU limit |
| | In two flights the display did not pace, at about 213 frames per second, the same pass took 0.57 ms on the GPU, against 1.99 when paced on the same battery power. The paced figures may measure a GPU that runs slowly because it has little to do. A guess, not followed | Phase 2, session 5, with the GPU limit |
| | The process's footprint peaked 48 MB higher in session A than in phase 1. Session B's three flights peaked between 4,501 and 4,640 MB, the middle one 17 MB under phase 1, so the difference may be no more than what one flight differs from the next. With five levels, session 2's flights peak between 4,715 and 4,851 MB; the levels add 33 MB of heap and 48 MB of Metal memory. Not followed | Phase 3, session 2, with the RAM cap |
| | The check of the mixins' targets reads the game's code before other mods change it. If another mod removes a call that Olivine hooks, the hook is missing and nothing says so | Phase 5, session 3, with other mods |
| | What a pass that really fails on the GPU does to the game's own passes is not known. No harmless way to make one fail was found, so the case was forced by a debug switch | Phase 5, session 2, with failures |
| | The display stopped pacing the game in three of session B's nine flights, all three on battery power, in two of the eleven that session A names, on mains power, and in one of session 2's fifteen, on mains power while something else was using the Mac. The cause is not known. `bench/bench.sh` does not notice a locked screen, with which the game draws a frame a second, and does not say when the Mac is on battery power | Nobody yet |
| | Levels switch at once and meet edge to edge, where DESIGN.md has them overlap and cross-fade. As the camera moves, land changes shape in one frame at each border | Phase 4, session 4, defines it (your answer, 2026-12-11) |
| | With five levels the columns take 13.9 KB of heap per chunk in a flight, 99.8 MB for 7,352 chunks, against 9.3 KB for level 0 alone. The four levels above 0 add a half, where levels that each held a quarter of the one below would add a third. A coarser column holds more spans than a finer one | Phase 3, session 2, with the RAM cap |
| | Every level's mesh is kept for all captured land, drawn or not. A flight holds 7.08 million quads in 128 MB and draws 0.31 million a frame. Level 1 holds 48% of level 0's quads and level 2 13%, where a quarter and a sixteenth would follow the count of columns | Phase 2, session 5, with the VRAM cap |
| | The pass's GPU time is about 0.34 ms plus 2.14 ms for each million quads, so its gate of 0.5 ms stands for about 76,000 quads a frame. The benchmark draws 214,000 at a level distance of 128 and 314,000 at 256. The level distance alone cannot meet the gate | Phase 2, session 5, with the GPU limit |
| | A coarser section is meshed 26 to 35 times in a flight, as its chunks arrive: 15 s of the workers' time beside 22 s for level 0 | Nobody yet |
| | With the rule for trees a coarser column can lack leaves that the finer ones under it have. A border between levels that is looked at from the coarser side can then show a gap one finer column wide. By the reasoning in session 3's results that needs a mesh that is late. The renderer counts such borders since session 3; the counts were read only standing still, where they are 0 | Phase 2, session 4 |
| | A section whose own mesh has come while a finer mesh under it has not is drawn whole and coarse until that mesh comes, even near the camera. The renderer counts such sections since session 3; not read in a flight | Phase 2, session 4 |
| | With the far plane raised the game's own cull frustum, the world border's wall and the hand's projection reach 4,608 blocks. Read in the jar, not seen in the game | Phase 2, session 4 |
| | Through the spyglass the level distance is 5,862 blocks, so all the LOD in view is drawn at level 0. What that costs with land out to the LOD's end was not measured | Phase 2, session 4 |
| | With a level distance of 512 and the LOD ending at 4,096 blocks, level 4 is never drawn. It is built and meshed for all captured land | Phase 2, session 5, with the VRAM cap |
| | The LOD ends in a hard edge on its circle, where DESIGN.md has it dither out into the sky | Phase 4, session 3, with the fog |
| | No play of the benchmark has land beyond about 1,470 blocks from the camera, since the LOD holds only what the play has loaded. A whole horizon cannot be filled before phase 3 keeps land from one play to the next | Phase 2, session 4, for a strip. Phase 3 for the rest |
| | Session 2 counted the pixels that differ between pictures with a script that was not kept. `bench/diff_shots.py` gives counts several times larger for the same pictures, so session 2's tables of pixels cannot be made again or compared with later ones | Nobody yet |
| | Git tracks `bench/__pycache__/summarize.cpython-315.pyc`, and `.gitignore` does not name `__pycache__`, so Python's cache files show as changes | Nobody yet |
| | The mesher joins two faces only when their block state is the same, and the LOD shows only their colour. How many quads that costs was not measured | Nobody yet |
| | Which sections and which seam walls the renderer chooses was checked only by looking at pictures, and session 3 rewrote that walk. The program outside the repository checks the pyramid and the mesher, not the renderer | Nobody: no automated tests for now |
| | From well above the ground, y 300 in the scene `levels`, the land right under the camera is drawn by nobody. The LOD is clipped by its distance across the ground, as in phase 1. That the game's fog hides its own terrain by the distance in three dimensions is a guess | Phase 4, session 3, with the fog |
