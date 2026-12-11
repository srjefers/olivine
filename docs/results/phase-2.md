# Phase 2: results

Levels. What the plan asks of this phase is in the table of phases in [PLAN.md](../PLAN.md). What it builds is in [DESIGN.md](../DESIGN.md), marked **Phase 2**. One section for each session, written when the session ended.

## Session 1, 2026-12-10: the level pyramid and the selection by distance

**Where it stands.** The levels are built and were seen in the game. They were not measured in a flight. The tool summarised the conversation before the session's work was done, so the session finished the step in hand and stopped, as rule 3 of the sessions says. The flights, the fixed viewpoints and the level distance are session 2 now, and the table in the plan is corrected.

The work is two commits on the branch `jefers/phase-2-levels`, taken from `develop` after pull request 5 was merged: `305955d`, the pyramid and a mesher for any level, and `95fd9f6`, the selection and the seam walls. Both build. Nothing is pushed.

### What was built

- **The pyramid.** Each chunk carries its columns at five levels, 0 to 4. A column of level n is 2^n blocks wide, so a chunk has 16 × 16 columns at level 0 and one at level 4. The worker that builds a chunk's level 0 builds the other four right after it. The pyramid is made chunk by chunk; nothing is merged across chunks.
- **How four columns become one.** The new column is solid wherever any of the four is, so land is never lower or thinner than it really is. The top of each run shows the colour that most of the four show on top of theirs. Under the top, at each height, only the spans that began last on the way down vote, and a tie keeps the colour above. A colour that lasts for fewer blocks than the column is wide is left out, except at the top. A column still holds 16 spans at most.
- **The mesher** builds a section of any level: 64 × 64 columns, which is 4 × 4 chunks at level 0 and 64 × 64 chunks, 1,024 blocks, at level 4. A quad counts columns across the ground and blocks in height, and the shader widens it by its level.
- **Seam walls.** A section above level 0 also holds four more runs of quads, one for each side: the part of its outer wall that the next section of the same level covers. Its ordinary faces and its seam wall together are the whole wall.
- **The selection.** The renderer keeps the sections in a tree, four finer ones under each coarser one. Each frame it goes down from level 4. It splits a section into its four while the section's nearest point is closer than the level distance times 2^(level − 1), and its four are meshed wherever it has land. Otherwise it draws the section. Closer than the render distance plus 48 blocks, only level 0 is drawn.
- **Where the seam wall is drawn.** A section draws the seam wall of a side when the section of its own level on that side was split in this frame, so finer land is drawn there, and the camera is outside that side. The finer side needs nothing more: a coarser column covers at least what the finer ones under it do, so the finer side's own faces are already enough.
- **Coarser sections wait before they are meshed**: 0.25 s at level 1, and twice as long at each level above. Without the wait a section of level 4 would be built again for each of its chunks as they arrive.
- **For looking at it.** A scene, `bench/bench.sh scene levels lod`, walks part of the route and then takes three pictures. Three debug switches, passed as `-Polivine.debug.levelDistance=N`, `-Polivine.debug.levelTint=true` and `-Polivine.debug.noSeams=true`: the level distance, a tint for each level above 0, and no seam walls.

### What was checked, and what each check showed

- **The build**, `./gradlew build --offline`: passes at each of the two commits.
- **A program outside the repository** makes chunks at random, builds their pyramid, and meshes sections of every level. It checks that spans are in order, that a column has 16 at most, that a coarser column is solid exactly where one of its four is unless it met the cap, and that its blocks come from its four. It then compares each mesh, seam walls included, unit face by unit face with a count made block by block. On the final code, seeds 11, 12 and 13: 300 sections, 25.8 million columns and 20.7 million unit faces, with nothing missing, extra, doubled or with the wrong block or light. The first commit passed the same check on 340 sections. Broken on purpose, by adding one quad, it fails and names the quad. The program is not in the repository, because there are no automated tests for now (open decision 15). A copy is at `run/check/LevelCheck.java` on the dev Mac, in a folder git ignores.
- **What that program does not cover**: the renderer's tree, which sections and which seam walls it chooses, the wait before a coarser mesh, and the shader. Those were only looked at in the game.
- **How far the game keeps chunks loaded**, read in the 26.4-rc-1 jar with `javap -c` on `net.minecraft.server.level.ChunkTrackingView.isWithinDistance`: less than the render distance plus 45.3 blocks from the camera. Hence the 48 blocks inside which only level 0 is drawn.
- **In the game**, five plays of the scene `levels`, on mains power with the screen unlocked. In each one the log says the LOD started, the pipelines compiled and all the pictures were taken; no worker failed, no mesh was refused and Olivine did not go inactive.
- **The pictures.** With the tint on, levels 0, 1 and 2 show one behind the other at the default level distance. With the level distance at 16, levels 3 and 4 show too, and a section of level 4 is drawn right beside level 0. Whole pictures and full-size crops along the borders between levels were looked at: no hole was seen. No program counted holes.
- **The seam walls, on and off**, with the level distance at 16. Of 4,096,000 pixels, 5,662, 4,347 and 6,169 differ by more than 8 in a channel in the three pictures. In the part looked at, they sit along the borders between levels, where the seam walls fill what was open without them. The two sets of pictures come from two plays, so some of the difference may be the game's own.
- **A fault found and fixed in the pictures.** With a plain majority vote under the top, a cliff showed the grass of the columns behind it, in stripes. Level 0 cuts a span where the colour changes in sight and lets it run on through closed rock, so only where a span begins is its colour sure. The vote was changed to the spans that began last, and the cliff shows its stone.

### What the scene's log gave

These are the last "LOD state" line of each play, standing at the last stop with 2,738 chunks captured. They are not a flight and do not compare with phase 1's figures.

| Play | What differs | Columns' heap | Quads drawn, of those held | Sections drawn | Meshing a section, by level 0 to 4 |
|---|---|---|---|---|---|
| `20261210-232413` | Tint. Majority vote | 31.6 MB | 196,778 of 2.73 M | 43 of 293 | 1.35, 1.11, 0.76, 0.58, 0.66 ms |
| `20261210-232735` | The vote of the spans that began last | 42.6 MB | 235,488 of 3.00 M | 42 of 293 | 1.31, 2.49, 2.64, 2.78, 1.90 ms |
| `20261210-233038` | Thin bands left out: the final rule | 37.9 MB | 221,254 of 2.84 M | 42 of 293 | 1.31, 1.82, 1.58, 0.86, 0.60 ms |
| `20261210-233252` | Tint, level distance 16 | 37.9 MB | 98,641 of 2.84 M | 27 of 293 | 1.35, 2.02, 1.56, 0.78, 0.84 ms |
| `20261210-233433` | The same, no seam walls | 37.9 MB | 95,637 of 2.84 M | 27 of 293 | 1.32, 1.97, 1.53, 0.80, 0.66 ms |

- With the final rule the columns take 13.8 KB of heap per chunk. Phase 1 measured 9.3 KB for level 0 in a flight, over other land, so the two do not compare exactly. How much of the 13.8 is level 0 was not printed.
- At the last stop the seam walls are about 3,000 of 98,641 quads drawn, with the level distance at 16.
- The longest a worker took to mesh one section was 43 ms, in the third play. It was not looked into.

### Decided by the session, assumed until you say otherwise

1. **The level distance is 256 blocks.** Level 0 is drawn out to 256 blocks, level 1 out to 512, level 2 out to 1,024, and so on. No flight has compared it with others.
2. **Levels switch at once.** DESIGN.md says neighbouring levels overlap by one section and cross-fade with the dither. The dither is phase 4's, so for now levels meet edge to edge and the seam walls close the holes. The design's cross-fade stays the plan for phase 4.
3. **Coarser land is never lower or thinner than the real land**, at the price of trees and peaks that grow as wide as the column.
4. **Five levels**, so the coarsest section is 1,024 blocks wide.
5. **The wait before a coarser mesh**, 0.25 s doubling by level.

### Not done

- No flight. So nothing is known yet of the GPU time against phase 1, the render thread's time, the workers' times in a flight, the memory in the benchmark, or hitches.
- The four fixed viewpoints were not photographed with the levels.
- The level distance was not chosen from measurements.
- Levels 3 and 4 are built and meshed for all captured land, and do not show at the default level distance until the far plane is raised.

### Your answers, 2026-12-11

1. **The level distance is not settled.** You want as much land as possible drawn block by block, before it turns into columns two blocks wide, for as far as that costs no frames. Session 2 looks for that limit with flights.
2. **Levels switching at once**: phase 4 defines it.
3. **How four columns become one is not settled.** You want it evaluated: neither the land's shape and detail nor the frame rate is to be given up. Session 2 compares rules in the game, and reads how LOD mods other than Distant Horizons keep detail far away. Of those mods only the public pages and public documentation are read. Their code and shaders are not opened, and nothing of theirs is copied or adapted.
4. **The check program** stays out of the repository.
5. **The branch** keeps its name.

Phase 2 is not closed by this session: three sessions are left, and its exit criteria have not been judged.

### Pictures and logs

The logs are `run/bench/results/<play>-lod.log`. The pictures are in `run/screenshots/phase-2/`: `try1-tint-*` from the first play, `try2-*` and `try3-*` from the second and third, `stress16-*` and `stress16noseams-*` from the last two. In `try2`, `try3` and the two `stress16` sets the picture `levels-high` was taken from y 230, inside the clouds; the scene as committed takes it from y 300. Git ignores `run/`, so all of these exist only on the dev Mac.

## Session 2, 2026-12-11: the levels measured

**Where it stands.** The levels are measured: 14 clean flights and one disturbed, 30 plays of the scene `levels` and 3 of the fixed viewpoints, all on mains power with the screen unlocked. The two choices you left open are put to you with pictures: the level distance, and the rule by which four columns become one. Neither is changed in the code, which still has 256 blocks and the rule as built.

The work is three commits of debug switches on `jefers/phase-2-levels`: `31c701f`, `f00864e` and `7cd715d`. Without a switch nothing changes, and session 1's check program passes on each.

### How far level 0 can reach

One flight at each level distance, and at 512 the middle of three. "Level 0 alone" is a level distance of 4,096, more than the far plane's 1,024 blocks. At 128, level 1 begins at 240 blocks, the edge of the loaded chunks.

| Level distance | Quads per frame | Of them at levels 0, 1, 2, 3 | The pass's GPU time, and at p99 | The frame's GPU time, busy | The LOD on the render thread | Frames per second | Frame time, and at p99 | Hitches |
|---|---|---|---|---|---|---|---|---|
| 128 | 213,884 | 115,782, 26,061, 49,089, 22,950 | 0.76 ms, 1.01 | 3.84 ms | 0.035 ms | 120.0 | 8.24 ms, 9.49 | 1 |
| 256, as in the code | 313,730 | 124,376, 89,611, 99,742, 0 | 1.01 ms, 1.44 | 4.05 ms | 0.040 ms | 120.0 | 8.24 ms, 9.50 | 0 |
| 384 | 414,341 | 188,624, 159,317, 66,400, 0 | 1.26 ms, 1.73 | 4.27 ms | 0.046 ms | 120.0 | 8.26 ms, 9.51 | 0 |
| 512 | 512,279 | 256,271, 256,008, 0, 0 | 1.47 ms, 1.84 | 4.46 ms | 0.051 ms | 120.0 | 8.24 ms, 9.51 | 1, 0 and 1 |
| 768 | 637,093 | 462,717, 174,375, 0, 0 | 1.71 ms, 2.28 | 4.61 ms | 0.057 ms | 120.0 | 8.24 ms, 9.51 | 0 |
| Level 0 alone | 806,556 | all at level 0 | 2.03 ms, 2.70 | 4.94 ms | 0.067 ms | 120.0 | 8.26 ms, 9.50 | 2 |
| Session B: level 0 alone, before the levels were built | 806,152 | all at level 0 | 1.96 ms, 2.66 | 4.84 ms | 0.06 ms | 120.0 | 8.50 ms, 9.26 | 0, 2 and 1 |

- **Frames.** No level distance costs a frame on the dev Mac. Every flight ran at 120.0 frames per second, because the display holds the game there, with level 0 alone as much as with 128.
- **GPU time follows the quads.** Over the six single flights the pass takes about 0.34 ms plus 2.14 ms for each million quads, and no flight is more than 0.04 ms off that line. The three flights at 512 took 1.46 to 1.47 ms, 1.83 to 1.93 at p99, with 512,047 to 512,283 quads.
- **The gate of 0.5 ms** for the pass (DESIGN.md, section 4) is met at no distance: the pass takes 1.5 times the gate at 128, twice at 256, three times at 512 and four times with level 0 alone. By the line above it would take about 76,000 quads a frame. The level distance alone cannot meet it; it is judged in session 4.
- **So neither measure picks a distance.** The frame rate allows all of them and the GPU gate allows none. The three flights were flown at 512, the shortest distance at which I could not tell the far land from level 0 alone in the pictures.
- **What the pictures show**, with the rule as built, in crops at full size of land 300 to 1,000 blocks away. At 768 and 512 I could not tell the land from level 0 alone. At 384 the far wood is a little denser. At 256 the woods are darker and closed, the trees wider and the skyline lumpier; the outline of the land holds. At 128 the land is plainly made of blocks of four and eight.
- **A calculation, not a measurement.** Where a level begins, one of its columns is 2,285 pixels divided by the level distance wide, on the benchmark's window with a field of view of 70: 17.9 pixels at 128, 8.9 at 256, 6.0 at 384, 4.5 at 512 and 3.0 at 768.
- **Beyond 1,024 blocks nothing was flown**, since the far plane is not raised yet. What the flights do show: the ring from 512 to 1,024 blocks takes 256,000 quads a frame at level 1 and 100,000 at level 2. Each level beyond covers a ring twice as wide with columns twice as wide, so about as many columns again. What the horizon costs at each level distance is for session 3 to fly.

### How four columns become one

Five rules, on the same land. The fifth was added after looking at the first four: what the rule as built changes most is the woods.

| Rule | Switch | Quads per frame | The pass's GPU time, and at p99 | Quads held at levels 1 to 4 | Heap above level 0 | Building a chunk's levels |
|---|---|---|---|---|---|---|
| Solid where any of the four is: as built | none | 313,730 | 1.01 ms, 1.44 | 2.77 million | 33.2 MB | 0.11 ms |
| Where at least two are | `mergeAtLeast=2` | 303,054 | 0.99 ms, 1.25 | 2.72 million | 33.0 MB | 0.10 ms |
| Where at least three are | `mergeAtLeast=3` | 261,437 | 0.87 ms, 1.20 | 2.18 million | 31.9 MB | 0.08 ms |
| One of the four stands for all | `mergeAtLeast=0` | 290,161 | 0.96 ms, 1.44 | 2.29 million | 21.3 MB | 0.02 ms |
| Any of the four, but trees need two | `thinTrees=true` | 299,045 | 0.98 ms, 1.40 | 2.66 million | 33.0 MB | 0.10 ms |

One flight each at a level distance of 256; every one ran at 120.0 frames per second. At 512 the rule as built draws 512,279 quads in 1.47 ms and "at least two" 499,915 in 1.45 ms. The rules cost about the same, so the pictures decide.

**What the pictures show.** Each rule was photographed at a level distance of 256, and with all far land forced to level 1, 2 and 3, against the same land at level 0.

- *Any of the four.* Nothing is lost and the ground is clean, but everything grows: a wood becomes one dark mass with no ground between the trees.
- *At least two.* The woods keep their gaps and look like the land at level 0. Dirt and stone show on slopes where grass or snow should: a column that stands higher than the new top votes with its side, not with its top. Anything thinner than half a column is lost, a pillar one block wide at level 1.
- *At least three.* The woods are mostly gone and the slopes are brown. It loses too much.
- *One of the four.* About as dense as "at least two", with more specks, and a green stripe down the wall at the edge of the land: a span of level 0 is sure of its colour only where it begins.
- *Any of the four, but trees need two.* The woods keep their gaps as with "at least two", and the ground is as clean as with the rule as built. Land and anything built are never lower or thinner than they really are; only leaves and logs thin out. A trunk alone in its four columns is lost at level 1, so far trees can stand without one.

**What the fifth rule needs in the code.** Level 0 ends a span of a tree where the tree ends, in sight or not, and marks it, so that the ground under a tree never thins with it. That adds 0.3% to the spans of level 0 in the scene. A coarser span keeps the mark only when every span it was made of had it. Leaves and logs are the game's block tags `LEAVES` and `LOGS`, read in the 26.4-rc-1 jar.

**What none of the other rules was checked for.** Holes. The seam walls close a border because a coarser column covers at least what the finer ones under it do. That holds for the rule as built and, with the fifth rule, for everything but trees. I saw no hole in the crops; no program counted them. Session 1's check program tests the rule as built and fails the others by design.

**What other mods' pages say.** A helper read, on 2026-12-11, the store pages of LOD mods other than Distant Horizons: Voxy, Neopoculus, Eminus, Ecstatic and WorldFarView on Modrinth, and FarPlaneTwo, LODistance and CWG Far Plane View on CurseForge. No repository, code or shader was opened. None of those pages says by which rule several blocks become one. What they do say: Voxy numbers its levels and makes the coarser ones by "mipping" sections; Neopoculus lowers detail in five steps, keeps the nearest ring at full block resolution and has a setting for how much distant vegetation is drawn; Eminus has a "detail distance" in which each step doubles how far the finer detail reaches; LODistance keeps real shapes near and has a "3D detail distance". So a distance for full detail that the player can set is common, and one mod treats far vegetation apart from the land.

### With five levels: memory and the workers

From the flight at 256; the other flights with the rule as built agree to the last digit shown.

- **Columns.** 99.8 MB of heap for 7,352 chunks, 13.9 KB per chunk: 66.6 MB for level 0 and 33.2 MB for the four levels above it. Levels that each held a quarter of the one below would add a third; these add a half.
- **Quads held.** 7.08 million in 736 sections, against 4.31 million in 520 with level 0 alone: 4.31 million at level 0, 2.05 at level 1, 0.58 at level 2, 0.11 at level 3 and 0.02 at level 4. The arena is 128 MB, up from 80 MB, and no mesh was refused. Metal's allocated memory peaks at 791 MB, against 743 MB in session B.
- **Footprint.** It peaks between 4,715 and 4,851 MB in the flights with the rule as built, against 4,501 to 4,640 MB in session B's three.
- **Building a chunk** takes 0.66 to 0.70 ms, of which about 0.1 ms is the four coarser levels. It was 0.61 ms with level 0 alone.
- **Meshing a section** takes 1.4 ms at level 0, 2.4 ms at level 1, 2.7 ms at level 2, 1.4 ms at level 3 and 1.2 ms at level 4.
- **A coarser section is meshed many times.** The flight makes 15,485 meshes of level 0 and 3,813, 1,643, 555 and 134 of levels 1 to 4, for 148, 48, 16 and 4 sections: 26 to 35 meshes for each coarser section, as its chunks arrive. That is 15 s of the workers' time for the levels above 0, beside 22 s for level 0, in a flight of four minutes with its lap.

### The slowest mesh

Session 1 saw one section take 43 ms. The log now says what the slowest mesh was, and the slowest without a world's first thousand.

- In 13 of the 14 clean flights the slowest mesh is one of the first 431, and in 12 of them one of the first 127: 15 to 67 ms on the clock, of which 1 to 15 ms are the worker's own CPU time. The worker mostly waits: the game is loading the world on every core, and the workers run in the utility class. The code is also not compiled yet. In one flight the second mesh spent 7 ms taking the arena's first block of memory.
- After the first thousand, the slowest mesh of a flight takes 8 to 15 ms on the clock and 2 to 9 ms of CPU time, in the eight flights that recorded it. Seven of the eight are sections of levels 1 to 3, and one is of level 0.

Nothing in it needs fixing now. A mesh that is late shows as land that stays coarser for a moment, never as a missing frame.

### The fixed viewpoints, without the tint

Photographed at level distances of 256 and 512 and with level 0 alone. Terrain, the three animals, water and clouds hide the LOD as before, and the LOD shows behind them. Little far land is in view at these four places: between 256 and level 0 alone, 37 to 25,600 of 4.1 million pixels differ by more than 3%, moving clouds and water included. The game stood at 120 frames per second at each.

### Put to you

1. **The level distance.** Assumed until you say: 256, as in the code. Recommended: 512. It is the shortest distance at which the far land looked to me like level 0 alone, it costs 0.46 ms of GPU time more than 256 in this benchmark, and no frames. It should be flown again once the far plane is raised, and it is a natural setting for the player in phase 5.
2. **How four columns become one.** Assumed until you say: as built. Recommended: any of the four, but trees need two. It keeps what you asked for, land that is never lower or thinner than it is, and gives back the look of the woods, at the cost of the rule as built.
3. **What judges the LOD's GPU cost**, carried from session A, and whether the dev Mac's frame rate is enough for "without costing frames". Both stand as they were.

### Also seen

- **One flight was disturbed**, `20261211-102627-lod-k0-ld256`: 72 to 117 frames per second, and a chunk took 8.6 ms to build where 0.7 is usual, so something else was using the Mac. The launch then took two hours to end. It was flown again and does not count.
- **Levels 1 and 2 hold more quads than their share.** Level 1 holds 48% of level 0's quads and level 2 13%, where a quarter and a sixteenth would follow the count of columns.
- **The queue of launches** used for these flights is a script outside the repository. It checks the power source and the screen lock before each launch, which `bench/bench.sh` still does not.

### Runs and pictures

- Level distances, one flight each: `20261211-094110-lod-ld128`, `20261211-092131-lod-ld256`, `20261211-092543-lod-ld384`, `20261211-092935-lod-ld512`, `20261211-093326-lod-ld768` and `20261211-093718-lod-ld4096`.
- The three at 512: `20261211-124620-lod-ld512`, `20261211-125012-lod-ld512` and `20261211-125404-lod-ld512`.
- Rules at 256: `20261211-101844-lod-k2-ld256`, `20261211-102235-lod-k3-ld256`, `20261211-124002-lod-k0-ld256` and `20261211-130746-lod-kt-ld256`. At 512: `20261211-125756-lod-k2-ld512`.
- The scene and the viewpoints: the logs named `lod-ld<distance>`, `lod-ld<distance>tint`, `lod-k<rule>-l<level>`, `lod-k<rule>-ld256` and `lod-views-ld<distance>`, where the rule is 1, 2, 3, 0 or `t` for the trees.

The logs and raw files are in `run/bench/results/`. The 117 pictures are in `run/screenshots/phase-2/session-2/` under the same names, with a page, `index.html`, that sets them side by side with the tables. Git ignores `run/`, so all of these exist only on the dev Mac.

### After the session: your answers, 2026-12-11

- **The level distance is decided:** 512 blocks by default and at the least, and the player can raise it in the settings, up to all land at level 0. Not built yet.
- **Zoom.** You asked whether land seen through the spyglass takes its natural shape at once. Not today. The renderer picks a level by distance alone (`LodRenderer`, where it sets the distance at which each level is split). The spyglass multiplies the field of view by 0.1, read in `AbstractClientPlayer.getFieldOfViewModifier` of the 26.4-rc-1 jar. With a field of view of 70 that enlarges far land about 11 times, so a column 4.5 pixels wide would show about 51 wide. Every level's mesh is held for all captured land, so the level can change in the frame the zoom does. Decided, and built in session 3.
- **The rule is not chosen.** Every picture of the rules looked wrong to you, and the page was at fault in two ways. It said its crops were at full size, and on the dev Mac's display, which draws two pixels for each point, it showed them at twice the game's size. And most of its comparisons forced columns 4 and 8 blocks wide to begin 240 blocks away, to tell the rules apart, which the game never draws: at a level distance of 512 they begin at 1,024 and 2,048 blocks. The page now shows crops at the game's size, and whole pictures that change in place between the reference, the rule as built and the rule that thins trees.
- **At the game's size and a level distance of 512**, one more play of the scene with the rule that thins trees (`lod-kt-ld512`): the three pictures differ from level 0 alone in 1,141 to 5,525 of 4,096,000 pixels with the rule as built and in 1,169 to 5,365 with the trees thinned, counting a pixel that differs by more than 3%. Between the two rules, 1,475 to 3,349 pixels differ. At 256 it is 22,192 and 20,217 against level 0 alone, in the view along the land. Standing there the game ran at 120 frames per second and drew 485,346 quads.
- **Why so little.** With a level distance of 512 and the far plane at 1,024 blocks, only level 1 is drawn besides level 0. Where a level begins, one of its columns is as wide on screen as one block seen 256 blocks away, 4.5 pixels of the benchmark's window, at any level (a calculation). The rules will differ more once the horizon is farther: session 3 photographs them then.
- **Trunks.** You then saw that the rule that thins trees takes the trunk away, and asked for a mix: that rule seen from the sky, a finer one than the rule as built seen from the ground. A trunk is one column of the four, so "at least two" drops it, and the crown is left in the air.
- **A variant that keeps them** (commit `69eb71e`, `thinTrees=leaves`): only leaves need two of the four, and a trunk stays under the rule as built. Four plays of the scene: `lod-kl-ld512`, `lod-kl-ld256`, `lod-kl-l1` and `lod-kl-l2`. With level 1 forced the trunks are back, two blocks wide, and the wood keeps its gaps, from the ground and from above alike: from above a trunk stands under its crown whatever the rule. Pixels that differ from level 0 alone, in the views along, from above and low:

| | Level 1 forced | A level distance of 512 | 256, along |
|---|---|---|---|
| As built | 20,812, 33,779 and 9,068 | 3,762, 5,525 and 1,141 | 22,192 |
| Whole trees need two | 18,344, 29,805 and 7,872 | 3,539, 5,365 and 1,169 | 20,217 |
| Only leaves need two | 18,922, 30,271 and 8,137 | 3,487, 5,031 and 1,030 | 22,345 |

- **From level 2 up the variant is no better than the rule as built.** A coarser span that holds a trunk is not marked as a tree, so it takes the crown above the trunk with it, and at four blocks wide almost every column of a wood holds a trunk. The picture with level 2 forced shows the wood closed again, and at a level distance of 256, where level 2 is in sight, it is as far from level 0 alone as the rule as built.
- **Proposed, and not built:** leaves always need two of the four; a trunk is kept at level 1 and thins with the leaves from level 2 up. Where level 2 begins a real trunk is 1.1 pixels wide at a level distance of 512, and 2.2 where level 1 begins (a calculation), so a trunk dropped from level 2 on is hardly seen to go. What that looks like beyond 1,024 blocks no picture shows yet.
- **A rule chosen by where the camera is** was set aside. The rule is applied when a chunk's columns are built, not when they are drawn. Two rules would mean holding levels 1 to 4 twice, 33 MB of heap and 48 MB of Metal memory more in the flight, and a wood that changes shape as the camera climbs.
- In the scene the variant's levels above 0 take 12,405 KB of heap, against 12,561 as built, and level 0 has 0.1% more spans. It was not flown.
- **Decided.** You took the proposed rule for the trees, and said that the mod must not let the level distance go under 512: at 256 things far away change how they look. Both are built in session 3.


## Session 3, 2026-12-11: what you decided, the walk and the far plane

**Where it stands.** The three things you decided on 2026-12-11 are built: the level distance of 512 blocks, the level that follows the zoom, and the rule for trees. The walk now leaves what is out of view, and the far plane is raised. Each was seen in the game, in plays of a scene. Nothing was flown, and the trees were not photographed over the whole horizon. The tool summarised the conversation while the far plane was in hand, so the session finished that step and stopped, as rule 3 of the sessions says. The flights, the photographs and the pictures that risk 6 asks for are session 4 now, the VRAM cap is session 5, and the table in the plan is corrected.

The work is seven commits on the branch `jefers/phase-2-levels`, after `461f77d`. Each builds. Nothing is pushed.

| Commit | What |
|---|---|
| `808b106` | Step 7: the level distance is 512 blocks, and none is shorter |
| `d4beedc` | Step 8: the level follows the zoom |
| `93525bb` | Step 9: the rule for trees |
| `e295ed7` | Step 10: the walk leaves what is out of view |
| `72653ba` | Step 11: the far plane moves out to where the LOD ends |
| `7b1e7d2` | The benchmark's height dump can cover a wider area |
| `4f914c3` | `bench/diff_shots.py` counts the pixels that differ between two pictures |

### What was built

- **The level distance** is 512 blocks by default and at the least. `-Polivine.debug.levelDistance=N` stands in for the player's setting until phase 5, and a value under 512 is taken as 512.
- **The zoom.** The level distance is multiplied by how much narrower the view is than a view of 70 degrees from top to bottom, and never by less than 1. 70 is the game's default field of view, the one at which you judged 512. The angle is read from the frame's own projection matrix, so the spyglass, a potion and a changed setting all count, and the level follows in the same frames in which the view narrows. Through the spyglass at a field of view of 70 the factor is 11.4, so level 0 reaches 5,862 blocks, which is all the LOD. A view wider than 70 changes nothing. The size of the window is not counted. `-Polivine.debug.zoom=off` turns it off.
- **The rule for trees.**
  - Level 0 marks a span in which only leaves stand and a span in which only logs stand, by the game's block tags `minecraft:leaves` and `minecraft:logs`. Such a span ends where the leaves or the logs end, in sight or not, so a crown is never one span with its trunk or with the ground.
  - A coarser column is solid at a height where one of its four is solid with something that does not thin, or where at least two of its four are solid. Leaves thin at every level. A trunk does not thin on the way to level 1: it is kept by itself, and at level 1 it is marked like leaves, so from level 2 up it needs a second beside it.
  - A coarser span is a tree's when every span it was made of is. It ends where a tree gives way to land, whatever the colours. A spruce trunk has the colour of the podzol under it, and without that cut the two would be one span of land and the trunk would never thin. This was found by reading the code before it ran.
  - When a column has no room for another span, what is left becomes one span, and it is a tree's only if all of it is.
  - The switches for the rules that session 2 compared are gone (`mergeAtLeast`, `thinTrees`). One is left: `-Polivine.debug.solidTrees=true` keeps trees solid like the land, which is the rule as session 1 built it.
- **The walk.** Each section keeps the lowest and the highest height of any mesh that it or a section under it has had. On its way down the tree, the renderer leaves a section and everything under it when that box is out of view. Before, it went into every section within reach and tested each one it chose. Whether a section is split is now worked out once a frame from where the camera is, not from where it looks, and kept for the frame. A section in view asks it of the section beside it, in view or not, to know whether to draw its seam wall. The walk counts four things for the log and for the benchmark's file: the sections it looked at, those it left, the sections held back coarser than their distance asks because a mesh under them is late, and the borders with finer land that are looked at from the coarser side. `-Polivine.debug.walkAll=true` makes the walk go everywhere, to compare.
- **The far plane.** While the LOD is drawn, the game's far plane is at the LOD distance plus 512 blocks. Otherwise it is where the game puts it. One mixin, `CameraMixin`, wraps the one call of `Math.max` in `Camera.update` that chooses the far plane, so the projection and the game's own cull frustum follow. The mixin is in the list that `game/Hooks` checks before any is applied. The LOD ends on a circle across the ground at the LOD distance, cut pixel by pixel like its inner edge, so its end does not turn with the camera as a plane would. The LOD distance is 4,096 blocks; `-Polivine.debug.lodDistance=N` stands in for the player's setting, and 0 leaves the far plane alone and ends the LOD at it.
- **For looking at it.** A scene, `bench/bench.sh scene zoom lod`, puts a spyglass in the player's hand and takes three pictures: two through it and one without. A stop of a scene can hold the use key. `bench/diff_shots.py` counts the pixels that differ between two pictures. The height dump takes `-Polivine.bench.heightmapReach` and `-Polivine.bench.heightmapStep`.

### What was checked, and what each check showed

Every play was on mains power with the screen unlocked. In each one the log says the LOD started and all the pictures were taken; no worker failed and Olivine did not go inactive.

- **The build**, `./gradlew build --offline`: passes at each commit.
- **The zoom, in the game.** Two plays of the scene `zoom` with the tint: `20261211-145458-lod-zoom-tint` and `20261211-145623-lod-zoomoff-tint`. With the zoom followed, the land seen through the spyglass has no tint and shows single blocks and trunks one block wide: all of it is level 0. With the zoom off, the land beyond 512 blocks has the tint of level 1 and stands in columns two blocks wide. The game stood at 120.0 frames per second at every stop of both. What the spyglass costs was not measured: the plays were not run with the LOD's state in the log, so the quads drawn through it are not known.
- **The rule for trees, by the program outside the repository.** `run/check/LevelCheck.java` was changed for the rule. Two of three of its random chunks now have spans marked as leaves and as trunks. At every level and every height it checks that a column is solid exactly where the rule says, unless the column met the cap. It checks that a span is marked as a tree's only where everything under it is one, and that it is not kept as land where there is only tree and the column had room to end a span. It checks that land of level 0 is solid, and not marked, at every level above it, in chunks where no column met the cap; that a trunk of level 0 is solid at level 1; and that no trunk's mark is found above level 0. The meshes are compared unit face by unit face as before, seam walls included. Seeds 11, 12 and 13, 100 rounds each: 26.7 million columns, 250,873 of them at the cap, 21.4 million unit faces, 40.0 million heights thinned away and 58.4 million kept as trees, with nothing wrong. Broken on purpose in a scratch copy, three ways, it fails each time and names the level and the height: leaves solid with one of four, leaves that need three, and no cut where a tree gives way to land.
- **The first run of that program proved less than it seemed.** The change to the program failed without stopping the command, so the old program ran against the new code, and passed. That showed only that land with no marks still follows the rule as built. The figures above are from the changed program.
- **What the program does not cover.** The marks of level 0: which blocks count as leaves and logs, and where their spans end (`BlockTable`, `ColumnBuilder`). Those were only seen in the game. And the renderer, as before.
- **The rule in the game.** Two plays of the scene `levels`, with level 1 and with level 2 forced on all land beyond what the game has loaded: `20261211-150444-lod-trees-l1` and `20261211-150556-lod-trees-l2`. In the picture `low` of each, looked at half size, the far wood keeps its clearings and its trees stand apart. Full-size crops were not looked at, and nobody looked for trunks.
- **Pixels that differ from level 0 alone**, counted with `bench/diff_shots.py` against session 2's pictures `lod-ld4096`, in the views along, from above and low:

| | Level 1 forced | Level 2 forced |
|---|---|---|
| As built, session 2's pictures `lod-k1-l1` and `lod-k1-l2` | 147,397, 262,931 and 59,918 | 202,788, 336,748 and 78,165 |
| Only leaves need two, session 2's `lod-kl-l2` | | 198,330, 326,113 and 77,568 |
| The rule for trees | 133,254, 234,037 and 51,101 | 193,159, 315,135 and 72,773 |

- The rule for trees is nearer to level 0 alone than the rule as built: by 10 to 15% with level 1 forced and by 5 to 7% with level 2 forced. Each picture comes from a play of its own, so clouds and water are in the counts.
- **These counts do not compare with session 2's table.** For the same two pictures, the rule as built with level 1 forced against level 0 alone, session 2 wrote 20,812, 33,779 and 9,068. It counted with a script that was not kept, and how it counted is not known. `bench/diff_shots.py` is in the repository so that a count can be made again.
- **What the scene's log gave for the rule**, at the last stop with 2,738 chunks. Level 0 has 0.3% more spans than as built, 3,065,151, still 4.37 per column. The levels above 0 take 12,559 KB of heap, against 12,561. Quads held:

| | Level 0 | Level 1 | Level 2 | Level 3 | Level 4 |
|---|---|---|---|---|---|
| As built, `20261211-101014-lod-k1-l1` | 1,754,256 | 812,755 | 220,186 | 40,547 | 9,532 |
| The rule for trees | 1,754,347 | 765,931 | 203,889 | 52,079 | 12,732 |

- Levels 1 and 2 hold 6 and 7% fewer quads, and levels 3 and 4 hold 28 and 34% more: a wood that keeps its clearings has more faces than one closed into a block. In all it is 1.7% fewer.
- **The walk, in the game.** One play with level 1 forced after the change, `20261211-150953-lod-cull-l1`, against the play before it, `lod-trees-l1`: 64, 81 and 731 of 4,096,000 pixels differ. No two plays of the same code were compared, so how much two plays differ by themselves is not known; the pictures looked the same. At the last stop the walk looked at 113 of the 293 sections held and left 10 with everything under them. What that saves on the render thread was not measured, and no play was made with `walkAll`. The benchmark's world is small for it: the walk matters with land out to the LOD's end, and through the spyglass.
- **The far plane, in the game.** Two plays of the scene `levels`: `20261211-151433-lod-far`, as built, and `20261211-151604-lod-far0`, with `lodDistance=0`. The first log lists `CameraMixin` among the hooks applied and gives the LOD's reach as 4,096 blocks; the second gives 1,024, the game's own far plane. The game stood at 119.9 to 120.0 frames per second at the three stops photographed in both. Between the two, 2,593, 13,235 and 735 pixels differ. In the picture from above, the far corner of the land, which the game's far plane cuts off, is whole with the plane raised. At the last stop the first play draws 86 sections and 495,557 quads, two of the sections at level 2, and the second 82 and 480,819.

### Holes at the borders, with the rule for trees

Session 1's seam walls rest on one fact: a coarser column covers at least what the finer ones under it do. For trees that is no longer so. What follows is reasoned from the code. It is not measured, and no picture was searched for gaps.

- A border between two levels is always a section that is drawn beside a section of its own level that is split. If the camera stood on the drawn section's side of the line between them, the drawn section's nearest point would be nearer than the split one's, and it would be split too. So while every mesh that is asked for is there, each border is looked at from the finer side.
- From the finer side nothing is open, whatever the rule. The coarser section shows its whole outer wall, ordinary faces and seam wall together, and the faces of the finer land on that border look away from the camera.
- From the coarser side a gap can show. The finer land does not draw the part of its border wall that the finer columns across the border would cover. Those columns are not drawn; the coarser ones are, and where they have thinned a tree away, the wall that is missing shows as a gap one finer column wide and as tall as the leaves.
- A border is seen from the coarser side only while a mesh is late: a section is held back because a mesh under it has not come, or a section shows what is under it because its own mesh has not come.
- The walk counts both since step 10. At the last stop of every play, standing still, it counted no section held back and no border seen from the coarser side. In a flight, with land arriving all the time, the counts were not read. That is session 4's.

### Read in the 26.4-rc-1 jar

With `javap -c`, for the far plane and the zoom.

- `Camera.update(DeltaTracker)` takes as far plane the larger of `getEffectiveRenderDistance()` × 16 × 4 and the cloud range × 16. It is the only call of `Math.max(float, float)` in the method. It then calls `calculateFov`, `setupPerspective(0.05, far, fov, width, height)` and `prepareCullFrustum()`, which uses the far plane too.
- `Camera.extractRenderState` copies the far plane and the projection into `CameraRenderState`.
- Besides the camera, two places read the far plane. `LevelRenderer.prepareTranslucents` hands it to `WorldBorderRenderer.prepare`, where it is half the height of the border's wall and the extent of its texture. `GameRenderer.render3dHud` uses it as the far plane of the hand's projection. Clouds use the cloud range, and the fog does not read it.
- `Projection.getMatrix` builds the matrix with near and far swapped, so its `m11` is 1 / tan(half the angle from top to bottom). That is what the zoom reads.
- `Camera.calculateFov` multiplies the player's field of view by a modifier that moves half the way to its target each tick and stays between 0.1 and 1.5. The spyglass's target is 0.1 (`AbstractClientPlayer.getFieldOfViewModifier`).

### Decided by the session, assumed until you say otherwise

1. **The zoom is measured against a view of 70 degrees**, not against the player's own field of view. A player who sets 30 gets level 0 out to 1,338 blocks. One who sets 110 gets 512, as with 70. The size of the window is not counted.
2. **The LOD reaches 4,096 blocks**, and the far plane is 512 blocks beyond it.
3. **The LOD ends in a hard edge on a circle.** DESIGN.md has it dither out into the sky; that is phase 4's.
4. **Leaves and logs are told by the block alone.** What is built of leaves or of logs follows the rule for trees. A hedge or a wall of logs one block thick stays, since two of every four columns along it have it. A bush of leaves one block wide is gone from level 1 up, which begins 512 blocks away, and a single post of logs from level 2 up, which begins 1,024 blocks away.

### Not done

- No flight. So nothing is known of what the level distance of 512, the zoom, the rule for trees, the walk or the far plane cost in the benchmark.
- The trees were not photographed over the whole horizon, and levels 3 and 4 have not been seen in the game at this level distance.
- The pictures that risk 6 of DESIGN.md asks for: the fixed viewpoints in both transparency modes and the world border, with the far plane raised. The hand was not looked at either. No play was made in the Nether or with Improved Fog off, where by the code the far plane stays the game's own.
- The counts of sections held back and of borders seen from the coarser side were not read in a flight.

### Also seen

- **No play of the benchmark has land beyond about 1,470 blocks from the camera.** The LOD holds what the client has loaded in the play: the route's circle and the render distance around it. So no picture shows land between 1,470 and 4,096 blocks. Until phase 3 keeps land from one play to the next, a play can load far land only along a strip that it travels first; the whole horizon cannot be filled.
- **Where there is land to travel.** A height dump out to 6,400 blocks each way from the origin, one point every 64 blocks, is in `run/bench/heightmap-wide.csv`. It asks the world generator and generates no chunk; the archived world is still 132 MB. Counting from 640 to 4,736 blocks from the origin: due east, towards +x, 80% of the points are land and no stretch of sea is longer than 320 blocks. Towards the west and a little north, 195 degrees round from east through south, it is 83% and 192 blocks. Due north is sea for 77% of the way. The command: `bench/bench.sh shots lod-scan -Polivine.bench.heightmap=bench/heightmap-wide.csv -Polivine.bench.heightmapReach=6400 -Polivine.bench.heightmapStep=64 "-Polivine.bench.poses=here,640,160,0,90,10"`.
- **Level 4 is never drawn by default.** With a level distance of 512 it begins 4,096 blocks away, which is where the LOD ends. It is still built and meshed for all captured land.
- **Through the spyglass the walk goes deep.** With the level distance at 5,862 blocks every section in view is split down to level 0.

### Runs and pictures

- The zoom: `20261211-145458-lod-zoom-tint` and `20261211-145623-lod-zoomoff-tint`.
- The rule for trees: `20261211-150444-lod-trees-l1` and `20261211-150556-lod-trees-l2`.
- The walk: `20261211-150953-lod-cull-l1`.
- The far plane: `20261211-151433-lod-far` and `20261211-151604-lod-far0`.
- The height dump: `20261211-151314-lod-scan`.

The logs are in `run/bench/results/`, and the 21 pictures in `run/screenshots/phase-2/session-3/` under the same names. Git ignores `run/`, so all of these exist only on the dev Mac.
