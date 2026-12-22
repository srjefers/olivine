# Phase 2: results

Levels. What the plan asks of this phase is in the table of phases in [PLAN.md](../PLAN.md). What it builds is in [DESIGN.md](../DESIGN.md), marked **Phase 2**. One section for each session, written when the session ended.

## Session 1, 2026-12-10: the level pyramid and the selection by distance

**Where it stands.** The levels are built and were seen in the game. They were not measured in a flight. The tool summarised the conversation before the session's work was done, so the session finished the step in hand and stopped, as rule 3 of the sessions says. The flights, the fixed viewpoints and the level distance are session 2 now, and the table in the plan is corrected.

The work is two commits on the branch `jefers/phase-2-levels`, taken from `develop` after pull request 5 was merged: `305955d`, the pyramid and a mesher for any level, and `95fd9f6`, the selection and the seam walls. Both build.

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

The work is seven commits on the branch `jefers/phase-2-levels`, after `461f77d`. Each builds.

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


## Session 4, 2026-12-11: the far plane's side effects, and a strip of land out to the LOD's end

**Where it stands.** Three of the session's four parts are done. The pictures that risk 6 asks for were taken with the far plane raised, and nothing was seen broken. A scene now travels a strip of land 4,600 blocks long, so there is land out to where the LOD ends, and levels 2 and 3 have been seen in the game. On that strip the rule for trees was photographed beside trees kept solid and beside level 0 alone, and the spyglass was measured. The flights were not flown. The tool summarised the conversation while the plays of the strip were running, so the session finished that step and stopped, as rule 3 of the sessions says. The flights are session 5 now, the VRAM cap is session 6, and the table in the plan is corrected.

The work is two commits on the branch `jefers/phase-2-levels`, after `4ae3789`. Each builds.

| Commit | What |
|---|---|
| `b6d469e` | Step 12: scenes for the far plane's pictures and for a strip of far land |
| `39d6a57` | The strip's views stay under the clouds, and two look at its wood from the ice |

### What was built

All of it is in the benchmark's driver, for looking and for measuring. In the mod's own code only `Lod.install` changed: it hands the driver two things, whether the capture has chunks waiting and a call that writes the LOD's state to the log.

- **Two options for a play.** `-Polivine.bench.improvedTransparency=true` and `-Polivine.bench.improvedFog=false` set those options after the Fancy preset. The driver stops a play whose options changed when it started, so such a play needs `bench/bench.sh prepare` with the same property before it, and a plain `prepare` after it to put the options back.
- **Stops.** A stop of a scene can show the HUD. The hand needs it: the game does not draw the hand while the HUD is hidden. A stop can also be one that is only passed through: it waits for the chunks around it and for the capture to have taken them, and moves on.
- **A lap before the fixed viewpoints.** `bench/bench.sh shots <variant> -Polivine.bench.prelap=true` flies the route's lap before the first viewpoint, so the LOD of the whole route is behind each picture.
- **What the log says at a picture.** The frames per second over the three seconds the camera stood there, the LOD's time on the render thread and the far plane. The renderer writes its state line as the camera arrives and again as it leaves, so the pass's GPU time in the second line covers the frames stood there.
- **Four scenes.**
  - `far`: the walk of the scene `levels`, then the hand with a pickaxe and the HUD shown, then the world border set 20 blocks from the camera, looked at along the wall and up it.
  - `nether`: one picture in the Overworld, then one in the Nether.
  - `strip`: a walk due east from 640 to 4,864 blocks along z = 0, in stops 192 blocks apart that are only passed through, then six pictures: back along the strip from over the hills at its end, back at its wood from two places over the ice, and east from where the walk began, from three heights.
  - `stripzoom`: the same walk, then two pictures through the spyglass from where the walk began and one without it.
- **The archived world is longer.** `bench/bench.sh extend -Polivine.bench.scene=strip` generated the strip's chunks, once: the archive has 29,225 chunks and 232 MB, where it had 132 MB. The world as it was is copied in `run/bench/world-before-session-4`.

### The far plane's side effects

Every play was on mains power with the screen unlocked. In each one the log says the LOD started, where it should, and all the pictures were taken; no worker failed.

**Where the far plane is**, read from the frame's own camera state at each picture:

| Play | Far plane |
|---|---|
| The LOD drawn | 4,608 |
| The LOD drawn with `lodDistance=0` | 1,024 |
| In the Nether, where the log says "LOD inactive (the Nether is not covered)" | 1,024 |
| Improved Fog off, where the log says "The LOD is not drawn while Improved Fog is off" | 1,024 |
| Without Olivine | 1,024 |

In the play of the scene `nether` the plane is 4,608 at the picture in the Overworld and 1,024 at the one in the Nether, so it comes back when the LOD stops being drawn. With Improved Fog off the renderer draws no section.

**What was looked at.** Each pair is the far plane raised against `lodDistance=0`, in both transparency modes. The pictures were looked at whole at a third or a quarter of their size, and where the counts or the eye found a difference, in crops at full size.

- **The hand**, a pickaxe held in creative mode with the HUD shown. The hand, the hotbar and the crosshair are the same. 3,844 of 4,096,000 pixels differ with the game's transparency and 10,174 with Improved Transparency, and none is on the hand: they are on the edges of clouds and at the far corner of the LOD's land, which the plane at 1,024 cuts. The game's tutorial toast is in these pictures, because the player is in creative mode.
- **The world border**, 20 blocks from the camera. Along the wall, it ends at the same place in all four pictures and the LOD shows through it. Looking up it, its top edge is by the sun in all four; with the plane raised the wall is 4,608 blocks tall instead of 1,024, which from 20 blocks away moves that edge by less than a degree. The wall's stripes move, so the counts of pixels between any two of these pictures, 824,414 to 1,282,829, say nothing.
- **The four fixed viewpoints**, after a lap, beside the same viewpoints without Olivine. At `terrain` and `water` the three pictures look the same. They differ in the water, whose texture moves, and in an animal that walked. At `terrain` two plays differ by 54,000 to 180,000 pixels whatever is compared, two without Olivine included, and at `water` by 2,300 to 64,000, so those counts say nothing about the far plane. At `clouds` and `entities` the one difference is the one that was wanted: the land straight ahead beyond 1,024 blocks, which the game's plane cuts out of the middle of the horizon, is whole. The clouds are the same, and the golem, the cow and the sheep stand in front of the LOD.
- **Improved Transparency.** With it on, each of the above looks as it does with it off. No viewpoint has the LOD seen through a cloud or through water from above, so that case was not looked at.
- **Not looked at:** rain and snow, the sky at night, and the game's own cull frustum, which reaches 4,608 blocks too. The game loads nothing beyond the render distance, so a longer frustum should cost it nothing; that is reasoned, and a flight with `lodDistance=0` beside one without is session 5's.

**What the raised plane adds to the pass**, at the four viewpoints, in the benchmark's world, where land ends about 1,470 blocks away:

| Viewpoint | Quads drawn, plane raised | With `lodDistance=0` |
|---|---|---|
| terrain | 692,603 | 565,163 |
| water | 602,051 | 447,818 |
| clouds | 607,588 | 470,663 |
| entities | 493,416 | 413,110 |

That is 19 to 34% more. A plane cuts the LOD straight across the view at 1,024 blocks; the circle lets through what is beyond, out to the corners.

### Land out to the LOD's end

**The strip.** From west to east: a snowy spruce wood where the walk begins, a frozen sea with ice spikes, a snowy rise with a wood between 1,000 and 1,600 blocks along it, more ice, and green hills 100 to 180 blocks high at its end. After the walk the LOD holds 7,764 chunks, a band some 4,600 blocks long and a little over 400 wide. It is not a horizon: the land ends in straight edges on both sides. The whole circle cannot be filled before phase 3 keeps land from one play to the next.

**What a view draws**, in the play `20261211-191659-lod-strip`. Every stop stood at 120.0 frames per second.

| View | Sections | Quads drawn | Level 0 | Level 1 | Level 2 | Level 3 | Pass, GPU ms | LOD, render thread ms |
|---|---|---|---|---|---|---|---|---|
| `strip-west`, back from over the hills | 96 | 410,160 | 169,468 | 146,352 | 71,135 | 23,205 | 1.24 | 0.07 |
| `strip-far`, 1,850 to 2,450 blocks from the wood | 86 | 403,784 | 264,807 | 55,559 | 75,878 | 7,540 | 1.35 | 0.07 |
| `strip-mid`, 1,150 to 1,750 from it | 90 | 412,611 | 203,339 | 172,182 | 35,798 | 1,292 | 1.29 | 0.07 |
| `strip-along`, east from the start | 92 | 282,317 | 122,020 | 71,013 | 64,476 | 24,808 | 0.92 | 0.07 |
| `strip-high`, the same from y 185 | 90 | 281,018 | 120,740 | 71,013 | 64,476 | 24,789 | 0.93 | 0.07 |
| `strip-low`, the same from y 100 | 90 | 299,134 | 124,812 | 72,043 | 74,359 | 27,920 | 0.89 | 0.06 |

- Levels 2 and 3 are drawn, for the first time in the game at this level distance: 8 to 10 sections of level 2 and 2 to 8 of level 3, between them 37,000 to 102,000 quads. Level 4 is never drawn.
- **What is held.** 5,574,872 quads in 96 MB of Metal memory and 106,155 KB of heap for the columns: 12.7 KB and 13.7 KB a chunk. By level, sections and quads: 582 and 3,337,141 at level 0, 148 and 1,671,299 at level 1, 38 and 419,522 at level 2, 20 and 115,600 at level 3, 10 and 31,310 at level 4. Level 1 has half of level 0's quads, as in the benchmark, and each level above it about a quarter of the one below.
- **The walk.** It looked at 146 to 162 sections and left 4 to 14 of them with everything under them. With `walkAll`, `20261211-192139-lod-strip-walkall`, it looked at 186 to 274. The LOD's time on the render thread was 55 to 72 µs against 71 to 88, and the play with the tint, which is the same code as the first, had 68 to 98. So the strip does not show what the walk saves: nearly all of a strip is in view when the camera looks along it.
- **Held back, and borders seen from the coarser side:** 0 and 0 at every picture of every play. The camera stands still at a picture and every mesh has come. In a flight these were not read.

### The trees on the strip

Three plays of the scene `strip`: the rule for trees as built, `20261211-191659-lod-strip`; trees kept solid, `20261211-191809-lod-strip-solid`; and level 0 alone, `20261211-191919-lod-strip-l0`. A fourth has the tint, `20261211-192030-lod-strip-tint`. In `strip-far` the wood on the rise is at levels 2 and 3, in `strip-west` at level 3, and in `strip-mid` at levels 0 and 1 with its top at level 2.

Pixels that differ from level 0 alone, of 4,096,000, by `bench/diff_shots.py`. The last column is the play with `walkAll` against the first play: the same picture twice.

| View | The rule for trees | Trees kept solid | The same picture twice |
|---|---|---|---|
| `strip-west` | 21,135 | 20,576 | 1,798 |
| `strip-far` | 25,942 | 25,171 | 1,320 |
| `strip-mid` | 24,363 | 18,920 | 7,363 |
| `strip-along` | 28,715 | 26,753 | 2,981 |
| `strip-high` | 32,253 | 31,942 | 669 |
| `strip-low` | 16,087 | 11,020 | 7,993 |

- **The counts do not tell the two rules apart here.** In each view the two differ by less than the same picture differs from itself in another play. But the sign is the same in all six: trees kept solid are the nearer to level 0 alone, by 1 to 7% in four views and by 22 and 31% in the two where a play differs most from the next. Session 3 found the opposite, the rule for trees nearer by 5 to 15%, with levels 1 and 2 forced on the benchmark's wood from 300 to 1,000 blocks away.
- **Looked at in crops at full size**, in `strip-far` and `strip-mid`. With either rule the far wood keeps its shape and its outline against the sky, and the two are hard to tell apart. Both have less green than level 0 alone. The wood is snowy: a coarser column's walls take the colour of its top, which is snow, where at level 0 the sides of the leaves show green. That is finding 9 of the review, which phase 4 takes with the textures. The ice spikes are thicker at levels 1 and up than at level 0, as land is by the rule.
- **Cost.** Trees kept solid draw 3 to 6% more quads in these views, 290,433 to 433,358, and hold 5,708,711 quads against 5,574,872. They hold more at levels 1 and 2 and fewer at levels 3 and 4, as in session 3. Level 0 alone draws 969,698 to 1,928,566 quads, 2.3 to 6.4 times the rule's, with the pass at 2.40 to 3.47 ms of GPU time and the LOD at 0.17 to 0.24 ms on the render thread. It stood at 120.0 frames per second too.
- No gap was seen at a border between levels. Nobody searched the pictures for one by program.

### The spyglass on the strip

Plays of the scene `stripzoom`: as built, `20261211-192249-lod-stripzoom`; with the tint, `20261211-192351-lod-stripzoom-tint`; and with the zoom not followed and the tint, `20261211-192454-lod-stripzoom-off-tint`. The camera is where the walk began and looks at the hills at the strip's end, 2,500 blocks away and more, and at the snowy rise.

| View | | Sections | Quads drawn | Pass, GPU ms | LOD, render thread ms |
|---|---|---|---|---|---|
| The hills | the level follows the zoom | 354 | 1,486,840 | 3.26 | 0.17 |
| The hills | it does not | 24 | 125,375 | 0.51 | 0.05 |
| The rise | the level follows the zoom | 376 | 1,527,308 | 3.10 and 3.48 | 0.18 and 0.16 |
| The rise | it does not | 29 | 137,930 | 0.60 | 0.05 |
| The hills, no spyglass | | 90 | 281,038 | 0.91 | 0.07 |

- Through the spyglass the zoom is 11.45 and everything drawn is level 0: the picture with the tint has none. With the zoom not followed the hills stand in columns 8 and 4 blocks wide, tinted as levels 3 and 2.
- **What it costs.** 5.3 times the quads of the same view without it and 3.6 times the pass's GPU time. Every stop stood at 120.0 frames per second, and one at 119.8.
- **How near that is to a whole world** is worked out, not measured. Through the spyglass the view is 11 degrees wide, which is 400 blocks at 2,048 blocks away. So the strip fills the view out to there and half of it at 4,096. With land everywhere the view would hold about a third more.
- With `walkAll`, `20261211-192556-lod-stripzoom-walkall`, the walk looked at 746 sections where it looks at 558 and 598 and leaves 48 and 54. The LOD's time on the render thread was 0.16 to 0.17 ms, against 0.17 to 0.18.
- In that play the pass once took 15.3 ms on the GPU, at the rise. It is the hitch that STATUS.md has open.

### What 4,096 blocks cost

This is for the decision that is yours, how far the LOD reaches. The first list is measured on the strip. The second is worked out from it.

Measured:

- With land out to the LOD's end along a strip, a view draws 0.28 to 0.41 million quads and the pass takes 0.89 to 1.35 ms of GPU time.
- The game holds 120 frames per second in every view, through the spyglass and with level 0 alone as well, up to 1.93 million quads.
- A chunk held takes 13.7 KB of heap and 12.7 KB of Metal memory, with its five levels.

Worked out:

- **A frame, with the whole horizon filled.** Looking along it, the strip is 22 degrees of the view at 1,024 blocks and 6 at 4,096, and the view is 96 degrees wide. Each level's quads, scaled from the strip's width to the whole view, give 1.0 to 1.6 million quads a frame. By session 2's line, 0.34 ms and 2.14 ms for each million, that is 2.5 to 3.8 ms of GPU time on the dev Mac. The gate there is 0.5 ms.
- **Memory, with the whole circle visited.** A circle of 4,096 blocks is 205,900 chunks. At the strip's figures that is 148 million quads, 2.5 GB of Metal memory and 2.7 GB of heap. At the benchmark's, whose land has more faces, 198 million quads and 3.5 GB. DESIGN.md allows 768 MB and 512 MB, and the arena stops at 256 MB today.
- The memory is that large because every level is kept for all captured land, which STATUS.md has open for the VRAM cap. Level 0 is 60% of the quads, and beyond 512 blocks it is drawn only through the spyglass.

### The display's pacing, again

Five of the session's plays were not paced at some of their stops, all on mains power: the first play of `far`, `lod-views-far0`, `lod-views-it` and the first two plays of the strip. The nine plays that are used for the strip were all paced.

The two ways give different GPU times for the same pass. The second play of the strip, `20261211-191522-lod-strip`, and the third, `20261211-191659-lod-strip`, are the same code and the same three views from where the walk began:

| View | Quads drawn | Not paced: frames per second, pass GPU ms | Paced: frames per second, pass GPU ms |
|---|---|---|---|
| `strip-along` | 282,315 and 282,317 | 194.4, 0.52 | 120.0, 0.92 |
| `strip-high` | 281,016 and 281,018 | 194.3, 0.56 | 120.0, 0.93 |
| `strip-low` | 299,132 and 299,134 | 208.0, 0.35 | 120.0, 0.89 |

At the viewpoint `terrain` with `lodDistance=0`, 565,000 quads took 0.42 ms in a play that ran at 213 to 232 frames per second and 1.31 ms in one at 120, in plays that differ in the transparency mode. So a paced pass takes 1.7 to 3.1 times as long for the same work. That fits the guess in STATUS.md that the paced figures measure a GPU that runs slowly because it has little to do. It was not followed.

### Read in the 26.4-rc-1 jar

With `javap -c`.

- `GameRenderer.renderItemInHand` draws the hand only in first person, with the player awake, not a spectator, and with `guiRenderState.isHudHidden` false. `render3dHud` clears the depth and sets the hand's projection with `setupPerspective(0.05, depthFar, …)`.
- `WorldBorderRenderer.extract` shows the wall only when the camera is within the render distance of it, and fades it by that distance. In `prepare` the wall reaches the render distance along the ground and the far plane up and down, and its texture is stretched by the far plane as well. So the stripes should keep their size, and in the pictures they do.
- `GraphicsPreset.apply` sets Improved Fog and Improved Transparency, so the Fancy preset puts both back.

### Decided by the session, assumed until you say otherwise

1. **Phase 2 has a sixth session.** Session 5 flies what session 4 did not, and the VRAM cap, the loop and the GPU limit are session 6.
2. **The archived world keeps the strip.** Every play copies 232 MB where it copied 132. Whether a flight measures the same in it is for session 5's baseline to show; the world as it was is kept beside it.
3. **The rule for trees stays as decided.** What the strip showed is above and in the page of pictures.

### Not done

- The flights: level distances of 512 and 768 and level 0 alone with the far plane raised, `walkAll`, `lodDistance=0` and a baseline. So nothing is known yet of what the level distance of 512, the zoom, the rule for trees, the walk or the far plane cost in the benchmark.
- The counts of sections held back and of borders seen from the coarser side in a flight, and the search for gaps if there are any.
- A whole horizon. The strip is 400 blocks wide.

### Also seen

- **A snowy wood turns white with distance**, with either rule: see the trees above.
- **The LOD's land ends in straight walls** where the camera did not go, on both sides of the strip. It is the edge of captured land that STATUS.md has open for phase 4.
- **The first views of the strip were wrong twice.** From y 300 the clouds hid the land, and no view had the wood at levels 2 and 3. They were moved and one was added, which is the second commit. The pictures of those two plays were deleted; their logs are kept.

### Runs and pictures

- The far plane: `20261211-184703-lod-far`, `20261211-185006-lod-far0`, `20261211-190405-lod-far-it` and `20261211-190544-lod-far0-it`.
- The Nether and Improved Fog off: `20261211-185144-lod-nether` and `20261211-190733-lod-nofog`.
- The fixed viewpoints after a lap: `20261211-185225-lod-views`, `20261211-185419-lod-views-far0`, `20261211-185615-baseline-views`, `20261211-185820-lod-views-it`, `20261211-190015-lod-views-it-far0` and `20261211-190210-baseline-views-it`.
- The world made longer: `20261211-191107-extend`.
- The strip: `20261211-191246-lod-strip` and `20261211-191522-lod-strip`, whose views were moved afterwards, then `20261211-191659-lod-strip`, `20261211-191809-lod-strip-solid`, `20261211-191919-lod-strip-l0`, `20261211-192030-lod-strip-tint` and `20261211-192139-lod-strip-walkall`.
- The spyglass: `20261211-192249-lod-stripzoom`, `20261211-192351-lod-stripzoom-tint`, `20261211-192454-lod-stripzoom-off-tint` and `20261211-192556-lod-stripzoom-walkall`.

The logs are in `run/bench/results/`, and the 83 pictures in `run/screenshots/phase-2/session-4/` under the same names, with a page that sets them side by side, `index.html`, in Spanish: whole pictures at the game's own size, switched in place. Git ignores `run/`, so all of these exist only on the dev Mac.

### After the session: your answers, 2026-12-11

- **The rule for trees stands.** You kept it as decided. You said again that a player whose Mac can take it must be able to have the land block by block. That is row 16 of the open decisions in PLAN.md: the level distance can be raised in the settings up to all land at level 0, and at level 0 nothing is merged, so every tree is drawn as it stands. The setting comes in phase 5, session 3; until then the debug switch `levelDistance` does it. What it costs on the strip is above: level 0 alone drew 0.97 to 1.93 million quads a view with the pass at 2.40 to 3.47 ms of GPU time, where the default drew 0.28 to 0.41 million at 0.89 to 1.35 ms, and the dev Mac held 120 frames per second with both.
- **The LOD reaches 4,096 blocks.** Decided; it is row 19 of the open decisions. You said memory is not a reason to make it shorter: a player who has explored a great deal accepts that the world weighs more, and Olivine is to tell the player what a world can come to weigh, with the figures found.
- **The figures so far**, as land is kept today, with five levels for every chunk. Measured on the strip: 12.7 KB of Metal memory and 13.7 KB of heap for each chunk held. Worked out from that: 2.5 GB and 2.7 GB for a whole circle of 4,096 blocks, which is 205,900 chunks, and 3.5 GB of Metal memory at the benchmark's figures. Nothing is known yet of what a world weighs on disk; phase 3 writes the files.
- **Not said, and assumed until you say:** that a cap on memory stays and the player can raise it, and that the figures are shown in the README and beside the settings. Both are in STATUS.md, "Yours to say".


## Session 5, 2026-12-12: the flights

**Where it stands.** The flights that session 4 left are flown: 14, all on mains power with the screen unlocked, each one paced at 120 frames per second and clean at its first try. The longer world measures as the world did before it. The level distance of 512, the rule for trees, the walk and the far plane are costed. In the frames a flight records nothing is held back and no border is seen from the coarser side. In the lap before them, where land is new, both happen. Pictures of those frames were then searched for the gaps that the rule for trees can open, and the gaps are there: with the rule, a tree beside a section that is held back shows one in 9 of 28 pictures, and with trees kept solid none shows in 34.

The work is four commits on the branch `jefers/phase-2-levels`, after `2c66c7a`. Each builds.

| Commit | What |
|---|---|
| `98ba68c` | Step 13: the walk's two counts over a whole play, the lap included |
| `481c352` | `bench/bench.sh` can start a play from another archived world |
| `14a5322` | Step 14: a debug view that shows holes, and pictures of the lap |
| `d670d29` | Step 15: the hole view keeps the LOD's near edge closed, and holes are counted by piece |

The first nine flights were flown with the code as session 4 left it. The last five have step 13, which only counts.

### The longer world measures the same

Session 4 added a strip of land to the archived world: 29,225 chunks where it had 15,775. Three kinds of flight were compared, and no flight generated a chunk.

| Flight | World | GPU busy with a frame, and at p99 | Frame time, and at p99 | Render thread's CPU, median and mean | Footprint's peak | Hitches |
|---|---|---|---|---|---|---|
| The probe, session A's three | as it was | 3.32 to 3.33 ms, 4.54 to 4.67 | 8.23 to 8.24 ms, 9.48 to 9.49 | 0.74 to 0.76 ms, 0.92 to 0.94 | 4,166 to 4,196 MB | 0 |
| The probe, today, two | longer | 3.36 and 3.32 ms, 4.88 and 4.55 | 8.23 and 8.22 ms, 9.48 and 9.49 | 0.74 and 0.72 ms, 0.94 and 0.91 | 4,244 and 4,225 MB | 0 |
| The probe, today | as it was | 3.31 ms, 4.44 | 8.46 ms, 9.24 | 0.74 ms, 0.90 | 4,140 MB | 1 |
| The LOD at 512, today, four | longer | 4.60 to 4.74 ms | 8.23 to 8.25 ms, 9.49 to 9.51 | 0.72 to 0.76 ms, 0.90 to 0.91 | 4,716 to 4,797 MB | 0 |
| The LOD at 512, today | as it was | 4.65 ms | 8.25 ms, 9.49 | 0.75 ms, 0.91 | 4,709 MB | 1 |
| The LOD off, phase 1's three | as it was | not timed | 8.23 to 8.27 ms, 9.47 to 9.50 | 0.75 to 0.80 ms, 0.97 to 1.00 | 4,166 to 4,248 MB | 0 |
| The LOD off, today | longer | not timed | 8.46 ms, 9.21 | 0.71 ms, 0.88 | 4,229 MB | 0 |

- The probe is the flight in which Olivine's hooks and timer run and nothing is drawn. It is the baseline of the GPU figures since phase 0, because with the LOD off nothing times the GPU.
- **In the longer world the probe is where it was.** Its two flights are 0.00 and 0.03 ms from session A's range in the time the GPU is busy, and inside it in frame time.
- **The LOD draws the same in both worlds:** 624,573 quads a frame in the world as it was and 624,371 to 624,570 in the longer one, with the pass at 1.76 ms against 1.76 to 1.79.
- **Frame time has two shapes, and the world does not choose between them.** Most flights have a median of 8.23 ms and a p99 of 9.48. Two of today's have 8.46 and 9.21 to 9.24: the flight with the LOD off in the longer world, and the probe in the world as it was. Two of session B's three flights had that shape too, in the world as it was. Every one of them averages 8.334 ms, which is 120.0 frames per second. In the probe that has the second shape, the wait for the window's next drawable is 7.95 ms at the median, where it is 7.58 in the others. What chooses the shape is not known.
- The two hitches of the world as it was are one frame each, of 18.3 ms in the probe and 16.6 ms in the LOD's flight.

### What a frame costs with the far plane raised

One flight each, and at 512 the middle of three, with their range. "Level 0 alone" is a level distance of 4,096. The last three rows are session 2's, flown with the far plane at 1,024 blocks, trees solid and the walk as it was.

| Flight | Quads per frame | Of them at levels 0, 1, 2 | Sections | The pass's GPU time, and at p99 | GPU busy with a frame | The LOD on the render thread, and at p99 | Hitches |
|---|---|---|---|---|---|---|---|
| 512 | 624,569 | 256,292, 303,731, 64,542 | 104 | 1.77 ms (1.76 to 1.79), 2.24 (2.24 to 2.29) | 4.65 ms (4.60 to 4.74) | 0.058 ms, 0.104 | 0, 0 and 0 |
| 768 | 884,288 | 462,886, 421,401, 0 | 156 | 2.13 ms, 2.90 | 4.81 ms | 0.073 ms, 0.132 | 2 |
| Level 0 alone | 1,637,139 | all at level 0 | 327 | 2.40 ms, 4.32 | 4.51 ms | 0.112 ms, 0.200 | 6 |
| 512, the far plane left alone (`lodDistance=0`) | 499,474 | 256,096, 243,377, 0 | 82 | 1.53 ms, 1.94 | 4.53 ms | 0.051 ms, 0.099 | 0 |
| 512, the walk going everywhere (`walkAll`) | 624,301 | 256,118, 303,640, 64,542 | 104 | 1.77 ms, 2.26 | 4.69 ms | 0.061 ms, 0.116 | 0 |
| 512, trees kept solid (`solidTrees`) | 646,863 | 256,287, 319,868, 70,708 | 104 | 1.81 ms, 2.54 | 4.63 ms | 0.058 ms, 0.107 | 0 |
| Session 2: 512 | 512,279 | 256,271, 256,008, 0 | 82 | 1.47 ms, 1.84 | 4.46 ms | 0.051 ms | 1, 0 and 1 |
| Session 2: 768 | 637,093 | 462,717, 174,375, 0 | 110 | 1.71 ms, 2.28 | 4.61 ms | 0.057 ms | 0 |
| Session 2: level 0 alone | 806,556 | all at level 0 | 151 | 2.03 ms, 2.70 | 4.94 ms | 0.067 ms | 2 |

- **Frames.** Every flight ran at 120.0 frames per second, and the one with level 0 alone at 119.95. Median frame time is 8.23 to 8.28 ms and p99 9.49 to 9.51 in all of them.
- **The default now costs 1.77 ms of GPU time for the pass,** 3.5 times its gate of 0.5 ms, and the GPU is busy with a frame for 4.65 ms, 1.29 to 1.33 ms longer than in the probe's two flights. Session 6 judges the gate.
- **The far plane.** Raised, it adds 125,095 quads a frame at a level distance of 512, a quarter more: 60,354 at level 1 and 64,542 at level 2, in 22 more sections. That is the land between 1,024 blocks and where the benchmark's land ends, about 1,470 blocks away. The pass takes 0.24 ms longer, the GPU is busy 0.13 ms longer, and the LOD takes 0.007 ms more of the render thread. At 768 it adds 247,195 quads to session 2's flight, and with level 0 alone 830,583, which doubles them.
- **The game's own cull frustum** reaches 4,608 blocks with the plane raised. Outside the LOD's own time the render thread used 0.69 ms a frame with the plane raised, the middle of three, and 0.70 with it left alone. So the longer frustum costs the game nothing that a flight shows.
- **The rule for trees.** With trees thinned a frame has 22,294 quads fewer than with trees kept solid, 3.4%: 5.0% fewer at level 1 and 8.7% fewer at level 2. The pass takes 1.76 to 1.79 ms against 1.81 in the one flight with solid trees. The LOD holds 6,996,409 quads against 7,082,099: 4% and 6% fewer at levels 1 and 2, and 23% and 40% more at levels 3 and 4, which no flight draws. The columns take the same heap, 100.0 MB against 99.8. Meshing a section of level 3 takes 1.6 to 1.7 ms against 1.5, and of level 4 1.5 to 1.6 ms against 1.2.
- **The walk.** It looks at 199 sections a frame and leaves 29 of them with everything under them. Going everywhere it looks at 322. That saves 0.003 ms of the render thread at the median, 0.061 against 0.058, and 0.012 ms at p99. The three flights at 512 lie between 0.0575 and 0.0580 ms, so the difference is there, and it is small. With the far plane left alone the new walk takes 0.051 ms for 82 sections, as session 2's walk did for the same 82.
- **Against session 2 with the plane left alone:** 2.5% fewer quads, all of them at level 1, which is the rule for trees. The pass takes 1.53 ms where it took 1.47. Since then the sections that cross the LOD's far end are cut pixel by pixel, as those at its near end are; whether that is the 0.06 ms was not measured.

### The pass's GPU time no longer follows the quads

Session 2 found the pass at 0.34 ms plus 2.14 ms for each million quads, with no flight more than 0.04 ms off. With the far plane raised that line is wrong.

| Flight | Quads per frame | By session 2's line | Measured, median | Measured, mean |
|---|---|---|---|---|
| 512, far plane left alone | 499,474 | 1.41 ms | 1.53 ms | 1.49 ms |
| 512 | 624,569 | 1.68 ms | 1.77 ms | 1.65 ms |
| 768 | 884,288 | 2.23 ms | 2.13 ms | 1.89 ms |
| Level 0 alone | 1,637,139 | 3.84 ms | 2.40 ms | 2.61 ms |

- With level 0 alone the pass draws twice the quads of session 2's flight and takes 0.37 ms longer at the median. The GPU is busy with a frame for 4.51 ms, less than in any other of today's flights of the LOD.
- That flight's pass is also uneven: a quarter of its frames are under 1.90 ms and a quarter over 3.37, and 659 frames are over 4 ms, where session 2's flight had 5.
- **Why is not known.** Two readings fit. The quads beyond 1,024 blocks are cheaper: a block there is 1.1 pixels wide or less (a calculation). Or the GPU runs faster when it has more to do, which is the guess STATUS.md has open since session A. These flights do not tell them apart.
- **So what session 4 worked out for a whole horizon is too high by this flight.** It took 1.0 to 1.6 million quads through session 2's line to 2.5 to 3.8 ms. A flight that drew 1.64 million measured 2.40 ms at the median, 2.61 on average and 4.32 at p99.

### Hitches

- At 512, raised or not, with the walk going everywhere and with solid trees: none in seven flights. Session 2's three at 512 had 1, 0 and 1.
- At 768: two frames, of 23.1 and 20.9 ms. In the first the pass took 6.7 ms and the GPU was busy for 8.6 ms.
- With level 0 alone: six frames of 19.1 to 24.0 ms, all in the last quarter of the flight. In each the pass took 7.0 to 8.6 ms and the GPU was busy for 7.9 to 9.8 ms. The longest pass of the flight took 16.9 ms.
- One in the LOD's flight in the world as it was, 16.6 ms, and one in a probe, 18.3 ms, with nothing of Olivine's drawn.

This is the hitch STATUS.md has open for session 6.

### The walk's counts

**In the frames a flight records**, which are its warm-up and its two minutes, 16,800 frames: no section held back and no border seen from the coarser side, in all ten flights of the LOD. The flight comes after a lap of the route, so every piece of land it looks at was captured and meshed once before.

**Over the whole play**, counted since step 13 from the moment the world is entered, in the three flights flown after it. A play has some 9,570 frames before the recorded ones: the lap, flown at twice the route's speed, and the wait at the start.

| Flight | Frames in the play | Sections held back, and in how many frames | Borders seen from the coarser side, and in how many frames |
|---|---|---|---|
| 512, the longer world | 26,368 | 633 in 480 | 506 in 280 |
| 512, the world as it was | 26,363 | 727 in 573 | 566 in 342 |
| 512, trees kept solid | 26,375 | 780 in 595 | 456 in 281 |

- All of it is before the recorded frames. So while land is new, 3 to 4% of the frames look at one or more borders from the coarser side, and 5 to 6% hold one or more sections back.
- The counts say how often the rule for trees *could* show a gap, not whether one shows: with trees kept solid, where no gap can open, the borders are as many.
- **Sections looked at and left**, a frame, in the recorded frames: 199 and 29 at 512, 282 and 35 at 768, 530 and 39 with level 0 alone, and 189 and 28 with the far plane left alone.

### The search for gaps

STATUS.md asked that, if borders are seen from the coarser side, the pictures be searched for the gaps the rule for trees can open there. They are seen, in the lap. No picture existed of such a frame, so step 14 built what takes and searches them, and twelve plays were played: five, the same five again after step 15, and two in the normal view.

**What was built.**

- **`-Polivine.debug.showHoles=true`** draws the faces that look away from the camera as well, in magenta. Seen from outside, a closed surface never shows one. So a magenta pixel is a hole: the eye went in through a face that is missing.
- **`-Polivine.bench.lapShots=N`** takes a picture of up to N frames of the lap in which a border is seen from the coarser side, 30 frames apart or more, and writes the LOD's state at each.
- **`bench/count_holes.py`** counts the magenta pixels of a picture and the pieces they fall into, by size.

**The view as step 14 built it was wrong, and step 15 corrects it.** Played for the first time, it showed magenta wherever the LOD is cut at the clip radius, where the game's own terrain takes over. The cut opens the surface and no face is missing there.

- In the scene `levels` with its seam walls, which should show none, the three pictures had 148, 584 and 128 magenta pixels, most of them along that cut.
- In the lap a section held back near the camera gave thousands: 25,988 pixels with the rule for trees and 26,097 with trees kept solid, in two pictures of the same tick.
- Step 15: with `showHoles` the sections that cross the clip radius are drawn whole. The walk is as it was, so the same frames are pictured. The first round's 76 pictures are kept apart and not counted below.

**The control**, the scene `levels` from its three viewpoints, in magenta pixels:

| Viewpoint | With seam walls | Without them (`noSeams`) | Largest piece with, and without |
|---|---|---|---|
| `along` | 101 | 133 | 3 and 5 pixels |
| `high` | 91 | 139 | 42 and 42 |
| `low` | 39 | 50 | 2 and 4 |

- Without its seam walls each picture has 11 to 48 magenta pixels more, in pieces of up to 8 pixels along the border between levels. So the view shows a hole that is known to be there.
- With them the magenta is pieces of 1 to 4 pixels, and one piece of 42 pixels at the lower edge of `high`. That piece is at the land under the camera, which nobody draws from that height; the row is in STATUS.md since session 3. That it is this is a reading of the picture.

**The lap, with the rule for trees and with trees kept solid.** One play each; a picture is a frame in which one or more borders are seen from the coarser side.

| | The rule for trees | Trees kept solid |
|---|---|---|
| Pictures | 28 | 34 |
| Magenta pixels, all pictures | 4,400 | 1,497 |
| Magenta pixels a picture, median, and least to most | 60.5, 4 to 1,950 | 37, 1 to 136 |
| Pictures with a piece of 5 pixels or more | 9 | 1 |
| Pieces of 5 to 20 pixels, of 21 to 100, of 101 to 1,000, and larger | 25, 9, 5 and 1 | 1, 0, 0 and 0 |
| The largest piece | 1,054 pixels, in a box of 39 by 38 | 5 pixels |

- **The rule for trees opens gaps, and trees kept solid do not.** The pieces of 5 pixels or more are trees: in the four pictures that were cropped and looked at, each is the inside of a tree's leaves, seen through the side that faces a coarser section.
- **The gap is wider than session 3 reasoned.** It reasoned a gap one finer column wide. Where the section beside the tree is three or four levels coarser, the whole side of a tree's crown is open: the largest piece is one, 39 pixels wide and 38 tall. Why, as a reading of the pictures and not checked in the code: the tree's own section draws no face where its neighbour of the same level has leaves, and the section drawn there, many levels coarser, has thinned those leaves away.
- **The coarser section is a section held back.** In every one of the 120 pictures of the four plays of the lap after step 15, one or two sections are held back: a section drawn whole and coarse because a finer mesh under it is late. With the rule for trees, 6 of the 28 pictures have one drawn at level 3 and 4 have one at level 4, with columns 8 and 16 blocks wide, right beyond the game's own terrain. Without a mesh that is late, the benchmark's land is never drawn at those levels.
- **How often** is in "The walk's counts": 3 to 4% of the frames of a lap, and none of the frames a flight records. In these four plays, 269 to 372 frames of 12,045 to 12,712.

**How a gap looks in the normal view.** Two more plays of the lap took the same pictures without `showHoles`, and two ticks have a picture in all four plays. Each play loads the land at its own pace, so the pictures of a tick agree in the camera and not in every mesh.

- **Tick 2,672, a tree in front of a wood.** Through the gap of 1,054 pixels the wood behind shows, green on green, and the tree's trunk stands without its leaves. At the game's own size it is hard to find.
- **Tick 2,410, trees against the sky.** A tree with a gap of 234 pixels is in shreds, with the sky through it. It shows.
- **In both, what stands out is the section held back**, a block of columns 8 or 16 wide beside the game's terrain, and behind it the wall at the edge of captured land. Both have their rows in STATUS.md.
- A page sets the crops side by side: `run/screenshots/phase-2/session-5/index.html`.

**In every picture, with either rule: single magenta pixels.** A still scene with every mesh there has them too.

- The six pictures of the scene `strip` have 28 to 121 magenta pixels in 16 to 60 pieces, with no section held back and no border seen from the coarser side. The pieces are single pixels and lines one pixel tall, up to 22 pixels long, where two faces of a mesh meet.
- In the normal view such a pixel shows what is behind the land. Not followed.
- Some of them are only the hole view's: near the camera it draws the LOD under the game's own leaves, whose texture lets it show through.

### Memory and the workers

From the three flights at 512; the others agree unless said.

- **Columns.** 100.0 MB of heap for 7,353 chunks, 13.9 KB a chunk, 33.2 MB of it above level 0. As in session 2.
- **Quads held.** 7.00 million in 736 sections, in an arena of 128 MB, and no mesh refused: 4.31 million at level 0, 1.97 at level 1, 0.54 at level 2, 0.14 at level 3 and 0.03 at level 4. Metal's allocated memory peaks at 791 MB.
- **Footprint.** It peaks between 4,643 and 4,797 MB in the flights at 512 and 768, and at 5,111 MB with level 0 alone, where session 2's flight peaked at 4,744. Not followed.
- **Building a chunk** takes 0.74 to 0.76 ms, 0.10 to 0.12 of it for the four coarser levels.
- **Meshing a section** takes 1.4 ms at level 0, 2.4 at level 1, 2.7 at level 2, 1.6 to 1.7 at level 3 and 1.5 to 1.6 at level 4.
- **Capture** takes 0.003 ms a frame on the main thread, 0.06 at p99 and 0.17 at most, in the recorded frames.

### Also seen

- **A chunk's copy once took 2.1 to 4.6 ms** on the main thread in four of the ten flights of the LOD, where the longest is 0.1 to 0.3 ms in the other six. Five of session 2's fifteen flights have one of 1.5 to 5.8 ms as well, which nobody had read. It is outside the recorded frames, in which capture never took more than 0.17 ms. The budget is 0.3 ms a frame. Not followed.
- **The first queue of flights stopped after one flight.** The game's launcher read the rest of the list from the queue's standard input. The queue was corrected and the other eight flown. It is a script outside the repository, as in session 2.
- **The screen locked** between the last flight and the plays of step 14, some five minutes after the flight ended. Between two launches nothing keeps the display awake. The plays were played three and a half hours later, with `caffeinate -d` keeping it awake.
- **`bench/count_holes.py` gave the box around the magenta upside down.** `sips` writes its BMP rows from the top, and the script took them from the bottom. Step 15 corrects it; the counts were right.
- **A section held back is now photographed:** the pictures of the lap in the normal view are `lod-lap-view-lap-*.png`.

### Decided by the session, assumed until you say otherwise

1. **The archived world stays the longer one.** A flight measures the same in it. The world as it was is still in `run/bench/world-before-session-4`, and `OLIVINE_BENCH_ARCHIVE` flies in it.
2. **The probe is flown beside the baseline.** STATUS.md asked for a baseline. With the LOD off nothing times the GPU, so one flight of each was flown, and then one more probe in each world.
3. **Two flights were added to the list:** trees kept solid, to cost the rule for trees on the same day and code, and the LOD in the world as it was.
4. **The hole view draws the sections that cross the clip radius whole.** It is a debug view, and cut there it showed magenta where no face is missing.
5. **Two plays in the normal view were added,** so that a gap can be judged as the player sees it.
6. **Nothing was built against the gap.** Whether it is closed is yours to say; STATUS.md has it.

### Runs

- The LOD off: `20261212-052300-baseline`.
- The probe: `20261212-052709-probe` and `20261212-060552-probe` in the longer world, `20261212-060159-probe` in the world as it was.
- 512: `20261212-053100-lod-far-ld512`, `20261212-053453-lod-far-ld512` and `20261212-053845-lod-far-ld512`. With step 13's counts: `20261212-061336-lod-play-ld512`. In the world as it was: `20261212-060945-lod-oldworld-ld512`.
- 768 and level 0 alone: `20261212-054236-lod-far-ld768` and `20261212-054628-lod-far-ld4096`.
- The walk going everywhere, the far plane left alone and trees kept solid: `20261212-055020-lod-far-walkall`, `20261212-055412-lod-far0-ld512` and `20261212-061729-lod-far-solid`.
- The search for gaps, the first round, with the view as step 14 built it: `20261212-094913-lod-holes-noseams`, `20261212-095031-lod-holes`, `20261212-095145-lod-holes-strip`, `20261212-095255-lod-holes-lap` and `20261212-095450-lod-holes-lap-solid`. Its 76 pictures are in `run/screenshots/phase-2/session-5/first-view/`.
- The search for gaps, with step 15: `20261212-100141-lod-holes-noseams`, `20261212-100255-lod-holes`, `20261212-100408-lod-holes-strip`, `20261212-100519-lod-holes-lap` and `20261212-100713-lod-holes-lap-solid`. In the normal view: `20261212-101041-lod-lap-view` and `20261212-101235-lod-lap-view-solid`. Their 148 pictures, the crops and the page are in `run/screenshots/phase-2/session-5/`.

The logs and raw files are in `run/bench/results/`. Git ignores `run/`, so they exist only on the dev Mac. The figures are `bench/summarize.py`'s; of the three at 512, each is the middle one for that measure.

## Session 6, 2026-12-16: the VRAM cap

**Where it stands.** The LOD's Metal memory has a cap, 768 MB by default, and stays under it. At the cap the land farthest away gives up its finer meshes first and is drawn coarser, as a shorter level distance would draw it. A mesh dropped or refused is asked for again when the camera comes near it. When a world is left or the LOD goes inactive, the memory goes back to the device, measured with the device's own figure. *Corrected by session 6b:* a shorter level distance still draws only level 0 within the render distance plus 48 blocks, and the cap did not, until step 27, which does so while it fits. A mesh is asked for again only while the budget has room for it, and since step 25 also without room when its arrival lets finer meshes be dropped. The LOD going inactive means the Nether and a failed pass here: with Improved Fog off it draws nothing but keeps its blocks and goes on meshing, which is finding G. With the default cap the benchmark flight costs what it did in session 5 on the GPU and in frames, and 0.0025 ms more of the render thread, whose cause was not found. The loop of 30 minutes is ready and was tried for 5 minutes. *Session 6b* had the code reviewed and then flew the loop; both are in its section. The tool summarised the conversation while the last flights ran, so the session wrote this and stopped, which is also where its first stop was planned.

The work is eleven commits on the branch `jefers/phase-2-levels`, after `d8dd08a`. Each builds.

| Commit | What |
|---|---|
| `42dd0c4` | Step 16: the LOD's GPU memory goes back when no world is drawn |
| `2cc1742` | Step 17: the VRAM cap |
| `93ceb5a` | Bench: the loop's length, the cap's figures per frame, and a scene that leaves the world |
| `11511f1` | Step 18: a change of world reported off the render thread waits for the frame |
| `979ef12` | Step 19: Metal objects are touched inside autorelease pools |
| `7b58b45` | Step 20: the debug cap goes down to 20 MB |
| `c76db15` | Bench: a scene that stands still for two minutes |
| `c18d9d0` | Step 21: the cap keeps or drops the four sections under one together |
| `67984f8` | Step 22: under the cap, finer land is drawn only under a mark of its own |
| `0911aa1` | Step 23: no ranking while everything fits with room to spare |
| `c2a633e` | Bench: pictures of the lap at given ticks |

Steps 21 and 22 came from the first flights at small caps, flown with step 20, and step 23 from the first flights with the default cap; what they showed is under "Gaps" and "The default cap" below.

### What the cap counts

- **Every Metal buffer the LOD makes:** the blocks of 8 MB that hold the quads, the index buffer of 192 KB, and the draw tables, 16 to 32 KB each, one for each pass on the GPU. The LOD makes no texture. The native side adds each buffer's `allocatedSize` to one counter when it makes it and takes it off when it lets go of it. The log and each frame of a flight carry the counter. *Corrected by session 6b:* a draw table made for one pass that then got no encoder stayed counted, finding C, until step 26.
- **Against the device's figure.** Metal's `currentAllocatedSize` for the whole device counts the game's memory too. In a play it rose by 8,192 KB with each block the LOD made, to the KB, from 695,392 KB with 2 blocks to 801,904 with 15, when the LOD's own counter read 123,104 KB (`20261216-120617-lod-leave`).
- **The cap.** 768 MB; `-Polivine.debug.vramCap=N` sets another, in MB, from 20 to 8,192. The blocks may take the cap less 4 MB, which is left to the index buffer and the draw tables: 95 blocks, 760 MB, by default. When they are all made and full, a new mesh is refused.

### How the cap chooses

- **A budget for the meshes.** The renderer keeps the meshes under the blocks less an eighth of them, at least two blocks and at most half: 665 MB by default, 40 MB with a cap of 64 and 8 MB with a cap of 20. What the budget leaves of the blocks is room for meshes on their way in, for ranges the GPU may still read and for the gaps between ranges.
- **A rank for each section.** The distance across the ground from the camera to the nearest point of the section above it, over the distance out to which the section's own level is drawn: 512 blocks for level 0, 1,024 for level 1 and so on. Under 1, the walk wants the section. The four sections under one share a rank, so they are kept or dropped together, as the walk draws them only all together. A larger rank is land farther away, and at the same distance a finer level.
- **Three marks.** The render thread ranks a thirty-second of the sections each frame, at least 64, and adds each one's bytes into a table by rank, the meshes held and the ones missing alike. The table has eight steps for each doubling of the rank squared. When all are ranked, the rank at which the table passes the budget is where meshes are dropped. Three steps under it, about 10 to 15% nearer, missing ones are asked for again. Two steps under that, finer land stops being drawn. While everything fits there are no marks.
- **Dropping.** A mesh ranked at or past the first mark goes, with the three beside it, if the section above has a mesh that covers it. The section above is drawn in its place. The top level is never dropped. A range the GPU may still read is freed when the last pass that drew it has finished, as before; a mesh that arrives ranked past the mark is dropped at once and was never drawn. *Session 6b:* until the render thread takes it off the queue and frees it, it takes room in the blocks like any other.
- **Asking again.** A dropped or refused mesh ranked under the second mark is asked for again while the budget has room for it. The render thread puts its key on a queue that takes no lock and wakes a worker. After a refusal it waits 120 frames; an answer that has not come in 600 frames is taken as lost.
- **Drawing.** The walk splits a section only where the sections under it are ranked under the third mark. So what is drawn ends at one distance for each level, as with a shorter level distance shortened by the same share at every level, and a mesh asked for has come before the walk needs it. *Session 6b:* not within the render distance plus 48 blocks, where a shorter level distance still draws only level 0; step 27 keeps that while it fits. Meshes held between the third mark and the first are kept and not drawn.
- **No endless loop.** The marks follow where the camera is, not what is held. A mesh asked for again is ranked three steps under the mark at which it would be dropped, so it stays until the camera moves away from it.
- **While everything fits** with room to spare, nothing is ranked: no mark is set, no mesh is missing and the meshes fill less than half the budget. The benchmark with the default cap holds a sixth of it.
- **Memory back to the device.** A worker lets go of the blocks under the arena's lock once no range is in use, which happens when no world is drawn: a world left, the Nether, or a pass that failed. The render thread looks once every 60 frames and hands the work to a worker. Inside a world the blocks made stay, up to the cap.

### Leaving a world, the Nether and a failed pass

The device's figure just before and while the LOD holds nothing, with the default cap after the lap, 15 blocks:

| Play | Before | After | What the LOD let go of |
|---|---|---|---|
| A failed pass (`failPass`), same world and view, a second later | 801,904 KB | 678,992 KB | 122,912 KB: 15 blocks and 32 KB of draw tables |
| The world left, on the title screen | 801,904 KB | 646,480 KB | the same; the game let go of 32,512 KB of its own |
| The Nether | 801,904 KB | 416,848 KB | the same, by the LOD's log; the game let go of the overworld's |

- **The world opened again** starts from no block, and the LOD fills again: 2 blocks at the stop after it.
- **Two faults were found on the way,** both by the device's figure. First, Fabric reports a lost connection on the network thread. There `enter(null)` started the LOD over: with the debug checks on, the renderer's reset threw and the meshes stayed counted, so nothing was let go of; without them, the reset would have run on the network thread while the render thread drew. The event now does nothing off the render thread, and the frame starts over when it sees the level go (step 18). The thread is in the log: `Netty Local IO #1`. Second, with the blocks let go of, the device's figure did not fall: 769,360 KB on the title screen with the LOD at 192 KB, the same as with all 15 blocks held. A worker read a block's memory, `contents`, on a thread with no autorelease pool, which left the buffer in the thread's pool until the thread ends, and a worker lives as long as the game. A check program outside the repository showed it: with a pool the device's figure falls at once; without one, only when the thread ends. Every native function that touches a Metal object now has its own pool (step 19).

### The default cap costs what session 5 did

Three flights each, with the middle one and the range. Session 5's are `lod-far-ld512`, with the same code but for this session's.

| | Pass on the GPU, median and p99 | GPU busy with a frame | LOD on the render thread, median and p99 | Sections, quads | Held | Hitches |
|---|---|---|---|---|---|---|
| Session 6, step 23 | 1.77 ms (1.74 to 1.78), 2.27 | 4.68 ms (4.64 to 4.69) | 0.0605 ms (0.0604 to 0.0612), 0.106 | 104, 624,560 | 128.2 MB, 6.99 million quads | 0, 0, 0 |
| Session 6, step 22 | 1.78 ms (1.77 to 1.78), 2.25 | 4.71 ms (4.70 to 4.77) | 0.0622 ms (0.0617 to 0.0625), 0.110 | 104, 624,533 | the same | 0, 0, 0 |
| Session 6, step 20 | 1.77 ms (1.76 to 1.77), 2.32 | 4.70 ms (4.67 to 4.71) | 0.0619 ms (0.0618 to 0.0621), 0.108 | 104, 624,562 | the same | 0, 1, 0 |
| Session 5 | 1.77 ms (1.76 to 1.79), 2.24 | 4.65 ms (4.60 to 4.74) | 0.058 ms (0.0575 to 0.0580), 0.104 | 104, 624,569 | 128 MB, 7.00 million quads | 0, 0, 0 |

- **Frames.** The median frame is 8.25 to 8.28 ms and p99 9.49 to 9.51 in all nine, at 120 frames per second; the one hitch, 16.95 ms, is of the kind in "Open". Each of the three flights at 20 MB has one too, of 16.7 to 17.3 ms, and the loop's short pass one; no other flight of the session has any.
- **The render thread** takes 0.0025 ms more than in session 5, 4%, outside the range of its three flights. Step 23 stops the ranking while everything fits; these flights ranked nothing, and the render thread took 0.0017 ms less than with step 22. What the rest is was not found: the walk looks at the same 199 sections a frame. It is in "Open" for the rest of the session.
- **Memory.** The LOD holds 128.2 MB in 16 blocks, nothing dropped or refused. The device peaks at 791 MB, as in session 5.

### A cap under what a flight holds: 64 MB

A flight holds 128 MB with the default cap. Where the route starts, the walk wants 50.5 MB of meshes. A cap of 64 MB gives 7 blocks, 56 MB, and a budget of 40 MB, so the cap is at work all along the route. One flight with steps 21 and 22, `20261216-125937-lod-cap64`:

- **Memory.** The LOD held 56.2 MB in every frame, never more; the device read 719 MB at its peak, against 791 with the default cap. The meshes came to 37 to 41 MB, at most 1.2 MB over the budget between two rankings, inside the blocks. No mesh was refused.
- **Drops and asks.** In the 2 measured minutes, 556 meshes were dropped and 571 asked for again, 84 to 105 of each in every 20 seconds, as the camera moved along. None was dropped as it arrived.
- **What it drew.** 63 sections and 374,406 quads a frame, against 104 and 624,562. Where the route starts, level 0 was kept out to 384 blocks and drawn out to 314 ("Standing still" below). Level 3, which the default draws in a few frames of the lap, was drawn in 17,101 of the play's 26,357 frames.
- **Cost.** The pass took 1.20 ms on the GPU, 1.55 at p99; the GPU was busy with a frame for 4.26 ms; the LOD took 0.049 ms of the render thread, 0.088 at p99. 120 frames per second, no hitch.
- **The walk.** No section was drawn whole because the cap had taken the meshes under it. A border was seen from the coarser side in 267 frames of the play, all in the lap, against 211 to 369 with the default cap.

### A cap under what a frame draws: 20 MB

A frame of the default draws 624,562 quads, 9.5 MB. A cap of 20 MB gives two blocks and a budget of 8 MB: not even what one frame draws fits. One flight with steps 21 and 22, `20261216-130329-lod-cap20`:

- **Memory.** The LOD held 16.2 MB in every frame; the device read 679 MB at its peak. The meshes came to 9.2 to 9.9 MB, up to 1.9 MB over the budget, inside the two blocks. No mesh was refused.
- **Drops and asks.** 8,073 meshes dropped and 309 asked for again in the 2 measured minutes, 38 to 70 asks in every 20 seconds. Of the play's 16,802 drops, 15,413 were meshes dropped as they arrived: the workers mesh the land again when its chunks load again, as they do at every cap, and here most of it is ranked past the mark.
- **What it drew.** 11 sections and 77,994 quads a frame. Level 0 was kept out to 64 blocks and drawn out to 53, inside the game's own terrain, so none of it shows; level 4 was drawn in 25,071 of the play's 26,392 frames.
- **Cost.** The pass took 0.37 ms on the GPU; the GPU was busy with a frame for 3.48 ms; the LOD took 0.029 ms of the render thread. 120 frames per second, one hitch of 16.7 ms.
- **The walk.** A section was drawn whole because the cap had taken the meshes under it in 443 frames of the play, and a border was seen from the coarser side in 1,219, against 211 to 369 with the default cap. At this cap a step of rank is only a few blocks of level 0 and 1, so the camera passes the mark for drawing before an asked mesh has come more often than at 64 MB.

### Standing still

The scene `still` flies the lap, takes a picture where the route starts, stands there for two minutes writing the LOD's state every 5 seconds, and takes the picture again. With steps 21 and 22:

| Cap | The LOD held | Meshes, of what the walk wants there | Level 0 kept out to, drawn out to | In the 130 s standing |
|---|---|---|---|---|
| 768 MB | 123,104 KB in 15 blocks | 109,219 KB, all | everywhere, 512 blocks | nothing dropped, asked for or made |
| 64 MB | 57,568 KB in 7 blocks | 37,331 KB of 51,726 | 384 blocks, 314 | the same |
| 20 MB | 16,608 KB in 2 blocks | 6,868 KB of 51,726 | 64 blocks, 53 | the same |

- **Every count stood still** from the first line written there to the last: drops, asks, refusals, and the count of meshes the workers made. No section was drawn whole because the cap had taken the meshes under it, and no border was seen from the coarser side. The game ran at 120 frames per second.
- At 20 MB, level 0 and most of level 1 lie inside the game's own terrain, which reaches 192 blocks, so the LOD shows levels 2 to 4 there.

### Gaps

Two counts of the walk tell where a gap can open: a section drawn whole because the cap had taken the meshes under it, and a border seen from the coarser side, where session 5 found that the rule for trees opens one. Each flight counts frames over the whole play of about 26,300, the lap before the measured frames included:

| Code | Cap | Frames with a section held back by the cap | Frames with a border seen from the coarser side |
|---|---|---|---|
| Step 20 | 768 MB | 0, 0, 0 | 328, 277, 231 |
| Step 20 | 64 MB | 20,915 | 4,859 |
| Step 20 | 20 MB | 25,995 | 6,715 |
| Step 21 | 64 MB | 20,166 | 702 |
| Step 21 | 20 MB | 25,998 | 1,597 |
| Step 22 | 64 MB | 0 | 267 |
| Step 22 | 20 MB | 443 | 1,219 |
| Step 22 | 768 MB | 0, 0, 0 | 211, 239, 253 |
| Step 23 | 768 MB | 0, 0, 0 | 369, 342, 296 |

- **Step 20 dropped a mesh alone.** The walk draws the four sections under one all together or not at all, so the section above was drawn whole wherever one of its four was gone, in nearly every frame. Step 21 drops the four together, and the borders seen from the coarser side fell to a seventh. Sections were still held back in most frames: the walk wanted land the cap had dropped. With step 22 the walk splits a section only under the cap's mark for drawing, and at 64 MB nothing is held back by the cap and borders are seen from the coarser side about as often as with the default cap, all in the lap. With the default cap it is 211 to 369 frames a play, 1 in 70 to 1 in 120, from one flight to the next.
- **In the frames a flight records,** none of either at 64 MB and at the default cap; at 20 MB a border was seen from the coarser side in 16 of the 16,798.
- **Pictures in the hole view,** with trees kept solid so that the gap the rule for trees opens is not counted, of the lap at frames with a border seen from the coarser side, 12 a play (`lod-holes-cap64` and `lod-holes-cap20`, step 22). At 64 MB no piece of magenta is over 4 pixels in any of the 14 pictures, as in session 5's 34 with trees kept solid, where none was over 20. At 20 MB, three pictures have pieces of 5 to 20 pixels, and the one at tick 212 of the lap has a piece of 201 pixels: the side of a tree's leaves is open where a coarser block of land stands beside it. Step 21's play had it at the same tick, 197 pixels.
- **The same frame at three caps,** with step 23: a picture at tick 212 of the lap, in the hole view with trees kept solid. With the default cap and at 64 MB the walk sees no border from the coarser side there and no piece is over 4 pixels. At 20 MB it sees two, none held back by the cap, 23 meshes are waiting, and the piece is there again, 193 pixels. So it comes with the cap of 20 MB, but not by a section the cap holds back. Whether a mesh the cap dropped and asked for again is the late one was not found out; it is in "Open" for the rest of the session.

### The loop

- **A cap of 64 MB, not more land.** It is half of the 128 MB a flight holds with the default cap, which is what "the cap halved" meant against what a flight holds. Its budget of 40 MB is under what the walk wanted at each of the three points where it was read: 50.5 MB where the route starts, 52.6 MB at the end of a flight and 58.6 MB at the end of the short pass. So the cap is at work in every stretch of the loop, as the short pass shows. More land would need another archived world and another route, and land kept from one play to the next comes with phase 3.
- **The short pass,** 5 minutes, `20261216-133350-lod-loop64`, with step 22: the LOD held 56.2 MB in every one of its 35,996 measured frames and never went over the cap; the meshes came to 39.5 to 41.3 MB. In each 30 seconds 119 to 164 meshes were dropped and 114 to 160 asked for again, with no trend over the 5 minutes; none was refused. The median frame was 8.24 to 8.30 ms and p99 9.48 to 9.53 in each 30 seconds, one hitch of 16.6 ms in all. The pass took 1.15 to 1.33 ms on the GPU, the LOD 0.048 to 0.056 ms of the render thread.
- **The loop of 30 minutes** is `bench/bench.sh run lod-loop64 -Polivine.debug.vramCap=64 -Polivine.bench.seconds=1800`: 20 seconds of warm-up and 30 minutes recorded, about 32 minutes with the game's start. `bench/timeline.py run/bench/results/<run>.csv` gives it minute by minute: the LOD's memory against the cap, the device's, drops, asks, refusals, frame time and hitches. *Session 6b* flew it, after the review; see its section.

### What the player sees

Whole frames first, at the game's size of 2,560 by 1,600 and the Fancy preset, where the route starts after the lap, with steps 21 and 22: `lod-still-cap768-view.png`, `lod-still-cap64-view.png` and `lod-still-cap20-view.png`. Of 4,096,000 pixels, 88,340 differ between the default and 64 MB and 402,175 between the default and 20 MB. Two pictures of the same play two minutes apart differ in about 468,000, as the clouds move.

- **At 64 MB** the view is the default's but for the cliff on the right, a few hundred blocks away, which is drawn in columns two blocks wide where the default draws it block by block.
- **At 20 MB** the land right past the game's own terrain is drawn in columns 8 and 16 blocks wide: the cliff is a row of grey pillars and the snow's edge goes in steps.
- Crops of the cliff and of the snow's edge at full size, labelled, and the three frames side by side are in `run/screenshots/phase-2/session-6/index.html`.

### Read in the jar, Fabric API and the SDK

- `Minecraft.disconnectFromWorld(Component)`, `ClientLevel.DEFAULT_QUIT_MESSAGE`, `Minecraft.createWorldOpenFlows()` with `WorldOpenFlows.openWorld(String, Runnable)`, and `TitleScreen`: in the 26.4-rc-1 jar, by `javap`. The pause screen leaves a world with the first two.
- Fabric API's networking module, 6.4.7: `ConnectionMixin` calls `handleDisconnect` at the head of `Connection.channelInactive` and before `PacketListener.onDisconnect` in `Connection.handleDisconnection`, which fire `ClientPlayConnectionEvents.DISCONNECT` on the thread that runs them.
- The macOS SDK's Metal headers: `MTLDevice.currentAllocatedSize`, `MTLResource.allocatedSize`, and that a command buffer from `commandBuffer` holds strong references to the resources it uses until it completes.

### Decided by the session, assumed until you say otherwise

1. **The loop flies a cap of 64 MB, not more land,** for the reasons under "The loop".
2. **At the cap, the land given up is chosen by the rank above,** which STATUS.md left to the session: the farthest land first and the finer level first, so that what is drawn is what a shorter level distance would draw, shortened by the same share at every level. Ranking by distance alone would drop a far section of level 3, which covers much land for few bytes, before a nearer one of level 0, and the walk would then draw nothing finer there either.
3. **Level 4 is built and kept,** though the default never draws it with a level distance of 512: it is what the cap falls back to. It is never dropped, so land far away is always drawn, at worst in columns of 16 blocks. At 20 MB it was drawn in 25,071 of a play's 26,392 frames. It costs 0.03 million quads, 0.5 MB, and 133 of a flight's 22,000 meshes.
4. **The blocks are let go of only when no world is drawn.** Inside a world the blocks made stay, up to the cap: meshes go and come back in the same blocks. A player who flew far and came back holds the blocks of the farthest point until leaving the world. It is in STATUS.md under "Yours to say", with the other way.
5. **The debug cap goes down to 20 MB,** two blocks, for the test under what a frame draws. The player's setting comes in phase 5.
6. **Under the cap, finer land is drawn only under its own mark,** two steps under the mark for asking. Meshes held between that mark and the one for dropping are kept and not drawn: some memory for no picture, so that a mesh is not dropped and asked for again each time the camera goes back and forth over a mark.
7. **Gaps were searched for with trees kept solid,** so that the gap the rule for trees opens beside a coarser section, which is not this session's, is not counted.

### Not done

- **The review of the session's code** by someone who did not write it, and **the loop of 30 minutes,** which is flown after it, with the code as the review leaves it. *Both came in session 6b.*
- **The workers still mesh land the cap drops at once.** When chunks load again, every level of their land is meshed again, and at a small cap most of those meshes are ranked past the mark and dropped as they arrive: 15,413 in a play at 20 MB, none at 64 MB. They cost the workers' time and nothing else. Not followed.
- **A whole circle of land under the cap** was not measured: no play has that much land before phase 3. That 768 MB holds it by drawing its far land coarser is reasoned from the rule, and how much coarser is not known. *Worked out after session 6b,* not measured, with the camera in the middle of a circle of 4,096 blocks visited whole, from the quads a flight holds for each chunk at levels 0 to 4 (587, 268, 73, 19 and 5, of 16 bytes each) and the ranks of the rule: the meshes of the circle would take 2,991 MB, and a plain view needs 261 MB of them, under the budget of 665. The cap would keep each level out to about 1.9 times its reach and draw it out to about 1.5 times, so a plain view would be drawn as without the cap. The spyglass asks for each level about eleven times farther, so through it land past 1.5 times the reach, some 770 blocks for level 0, would be coarser than without the cap.
- **The spyglass under a small cap** was not tried. Under pressure the cap's mark bounds the walk through it too.

### Also seen

- **Fabric's disconnect event comes on the network thread,** and Olivine has started over in it since phase 1. In a game without the debug checks that ran the renderer's reset on the network thread, beside the render thread. Step 18 closes it.
- **One copy of a chunk took 6.49 ms on the main thread** inside the recorded frames of `20261216-130329-lod-cap20`, where session 5 never saw more than 0.17 ms there. It is the row about the longest copy of a chunk in STATUS.md; not followed.
- **What the LOD takes of the render thread standing at a stop** is higher after two minutes standing than before them, at every cap and the default alike: 93 and 161 µs a frame with the default cap, 86 and 119 at 64 MB, 51 and 86 at 20 MB. Not followed.

### Runs

- The default cap: with step 20, `20261216-121236-lod-cap768`, `20261216-121628-lod-cap768` and `20261216-122020-lod-cap768`; with step 22, `20261216-132215-lod-cap768`, `20261216-132607-lod-cap768` and `20261216-132958-lod-cap768`; with step 23, `20261216-134703-lod-cap768`, `20261216-135055-lod-cap768` and `20261216-135447-lod-cap768`.
- 64 MB: `20261216-122412-lod-cap64` with step 20, `20261216-123218-lod-cap64` with step 21 and `20261216-125937-lod-cap64` with step 22. 20 MB: `20261216-122804-lod-cap20`, `20261216-123610-lod-cap20` and `20261216-130329-lod-cap20`, the same.
- Standing still: with step 21, `20261216-124040-lod-still-cap20`, `20261216-124424-lod-still-cap64` and `20261216-124807-lod-still-cap768`; with step 22, `20261216-130721-lod-still-cap20` and `20261216-131104-lod-still-cap64`.
- The hole view in the lap: with step 21, `20261216-125151-lod-holes-cap20` and `20261216-125534-lod-holes-cap64`; with step 22, `20261216-131448-lod-holes-cap20` and `20261216-131831-lod-holes-cap64`. Tick 212 with step 23, each of which also leaves the world: `20261216-134107-lod-tick-cap768`, `20261216-134306-lod-tick-cap64` and `20261216-134505-lod-tick-cap20`.
- Leaving a world, the Nether and a failed pass: with step 17, `20261216-115341-lod-leave`; with step 18 but not 19, `20261216-115902-lod-leave`, `20261216-120101-lod-nether` and `20261216-120256-lod-failpass`; with step 19, `20261216-120617-lod-leave`, `20261216-120816-lod-nether` and `20261216-121011-lod-failpass`.
- The loop's short pass: `20261216-133350-lod-loop64`, with step 22.

The logs and raw files are in `run/bench/results/`, and the pictures with a page that sets them side by side in `run/screenshots/phase-2/session-6/`, those taken before step 22 in its folder `step-21/`. Git ignores `run/`, so they exist only on the dev Mac. The figures are `bench/summarize.py`'s and the cap's lines in each run's log and header. Every flight was paced at 120 frames per second and clean at its first try.

## Session 6b, 2026-12-16: the review's findings A to D, and the loop

**Where it stands.** The review of session 6's code found four faults, A to D. All four are real, and each is fixed in a commit of its own. A, B and D were checked by the review's programs before and after the fix, B and D in the game after it as well, and C by reading the code. Four more findings, E to H, are written in STATUS.md under "Open", each with the session that takes it. The tool summarised the conversation after the checks in the game, so the first part stopped there, as planned. A second part read the 30-minute loop, flown on this code at a cap of 64 MB, and changed no code. The LOD held 56.2 MB in every frame, the device's figure did not move, no mesh was refused, and from the fourth lap on each lap dropped 703 meshes and asked for 703 again. Over the 30 minutes the process's footprint rose from 4,653 to a peak of 5,103 MB, and the LOD's time on the render thread by 3%, most of both in the first half; what either is made of, the run does not tell. With this, session 6 is done. The phase's exit criteria are judged in session 7.

The work is six commits on the branch `jefers/phase-2-levels`, after `4b819f1`. Each builds.

| Commit | What |
|---|---|
| `0beeeb3` | Step 24: a refused mesh is not forgotten when an older one arrives after it |
| `be63ee1` | Step 25: a section whose mesh lets finer ones be dropped is asked for without room |
| `0e2c85d` | Step 26: a draw table made for one pass stops counting when the pass cannot be encoded |
| `3f2549e` | Step 27: under the cap, only level 0 is drawn near the game's terrain while it fits |
| `2a944b0` | Bench: frames with coarse land near the game's terrain, and the still scene at a lap tick |
| `5cd982f` | Step 28: the cap's log says when nothing was ranked. With the default cap it read "needs 0 KB, more than fits"; log only, built and not played |

The review's programs were copied out of its folder and run against the code before step 24 and after each step. They live outside the repository, as the review's did.

### A: a refused mesh forgotten

- **The fault.** A worker takes its stamp before it reads the store, so two meshes of one section can arrive out of order. When the newer one, stamp 12, is refused for want of room and the older one, stamp 11, arrives after it and is stored, the section was marked as no longer wanted. The land of the newer mesh was then not asked for again until its chunks loaded again.
- **The fix.** Each section keeps the highest stamp of a mesh of its own that was refused. An older mesh is stored and drawn, but the section stays wanted, and the count of quads that the cap reckons with is not taken from it.
- **Checked** by the review's program, extended to send a mesh with stamp 13 last. Before: "refused 12, then stored 11" leaves the section not wanted. After: both orders leave it wanted, and the mesh of stamp 13 clears it, with its own count of quads.

### B: meshes over the budget that nothing could drop

- **The fault.** The four meshes under a section can be dropped only once that section has had a mesh of its own, which is then drawn in their place. In a burst of chunks the finer meshes are stored first and can take the room the coarser one needs. With no room, the coarser one was never asked for, so the finer ones stayed past the mark for dropping, and the meshes stayed over the budget.
- **The fix.** A missing mesh whose arrival lets finer meshes ranked past the mark be dropped is asked for even without room. It is asked for once: a section that has had a mesh keeps its four droppable after its own mesh is dropped, so no section is asked for and dropped over and over.
- **Checked by the review's program,** which joins a world at 20 MB and loads chunks in bursts:

| Case | Before | After |
|---|---|---|
| Render distance 24, 100 chunks a frame | Frozen at 8.0 MB in use, no room; 16 sections, 2.29 MB, past the mark and not droppable; asked again 0 | 7.7 MB; none past the mark and not droppable; asked again 7 |
| Render distance 32, 100 and 400 chunks a frame | 13.5 MB, 5.5 MB over the budget of 8; 58 sections, 8.77 MB, not droppable; asked again 0 | 6.6 MB; none; asked again 38 |
| Render distance 32, the camera moving 0.5 blocks a frame | 13.1 MB; 8.42 MB not droppable; asked again 0 | 9.2 MB; 0.74 MB not droppable while meshes are on their way; asked again 785 |

- **In the game,** a play at 20 MB and render distance 32 that joins and stands where the route starts, without the lap (`20261216-152058-lod-b-cap20-rd32`): the meshes came to 7,081 KB, under the budget of 8 MB, the LOD held 16,608 KB in its two blocks, and nothing was refused in the whole play. In the 2 minutes 13 seconds of standing, every count stood still: 2,953 dropped, 2,691 of them as they came, 45 asked again. No play at that render distance was made before the fix.
- **The review's stress program** of the arena, 20 seconds at a cap of 40 MB: 336,000 frames, 573,198 meshes stored, 168 times the blocks let go of, no error.

### C: a draw table counted after its pass failed

- **The fault.** When every draw table is in use, a pass makes one for itself and counts its bytes. If the pass then could not get an encoder, the native code returned without taking them off, and the LOD's counter grew by 16 to 32 KB each time.
- **The fix.** They are taken off before it returns.
- **Checked** by reading the code only. Nothing harmless makes Metal refuse an encoder, and the debug switch `failPass` counts a pass as failed when it completes, after the encoder.

### D: coarse land right past the game's terrain

- **The fault.** Closer than the render distance plus 48 blocks the walk draws only level 0, as it did before the cap, so that the land that meets the game's own terrain is drawn block by block. The cap's mark for drawing had no such floor. When the mark came closer than that, the walk drew coarser land right past the game's terrain. In the review's program, flying at 64 MB and render distance 20, that happened in 1,120 of 7,200 frames.
- **The fix.** The cap works out what the walk needs within that distance: the meshes of every level that it draws there. While that fits in the budget, it is kept before anything else, within the render distance plus 96 blocks, and asked for first, within plus 64. The walk draws only level 0 there once no mesh of it is missing. The floor starts to hold with an eighth of the budget to spare and stops when it no longer fits at all, so it does not turn on and off from one ranking to the next. When it does not fit, the cap works as in session 6. A rise of the mark for drawing now reaches the walk one ranking late, so the meshes asked for under the new mark have come before the walk needs them. Without that delay, a flight at 64 MB and render distance 24 had sections held back by the cap in 174 frames of 7,200.
- **Checked by the review's program,** flying along a ring at 0.25 blocks a frame for 7,200 frames after 10 seconds. The counts are frames with coarse land closer than the render distance plus 48 that the cap's mark caused, and frames with a section held back by the cap:

| Cap, render distance | Before | After |
|---|---|---|
| 64 MB, 12 and 17 | 0 and 0 | 0 and 0; the floor holds |
| 64 MB, 20 | 1,120 and 0 | 0 and 0. Frames with coarse land there for any reason, late meshes included: 1,221 before, 115 after |
| 64 MB, 20, at 0.5 blocks a frame | 3,159 and 0 | 0 and 0 |
| 64 MB, 24 | 6,036 and 0 | 5,945 and 3; the floor does not fit. The 3 frames come when it stops holding and the marks jump |
| 64 MB, 32 | 7,200 and 0 | the same; it does not fit |
| 20 MB, 12 | 7,136 and 0 | the same; it does not fit |

- **What it needs, and where it stops.** Measured in the game: 21.2 MB at render distance 12 in a flight (`20261216-150037-lod-cap64`), 30.2 MB standing at 16 and 86.8 MB at 32, where the route starts after the lap. A model of the land along the route gives 21 to 22 MB at 12, 30 to 31 at 16, 31 to 34 at 17, 33 to 36 at 18, 43 to 49 at 20, 58 to 59 at 24 and 91 to 97 at 32. With a budget of 40 MB, the floor holds at 64 MB up to a render distance of about 17 (modelled), and at 20 MB, with a budget of 8, at none. Under those caps the land right past the game's terrain is drawn coarser, as in session 6. Which cap a player may set, against the render distance, is finding E.
- **In the game,** standing where the route starts after the lap, at 64 MB beside the default cap:
  - At render distance 16 (`20261216-152743-lod-d-cap64-rd16`) the floor held and was drawn: level 0 out to 304 blocks, nothing coarser than level 0 within it at the stop. Of the play, 755 frames had some, all in the lap, where meshes are late; with the default cap 861 (`20261216-145242-lod-d-cap768-rd16`). The trees right past the game's terrain are drawn block by block at both caps. The cliff behind them lies past those 304 blocks: at 64 MB it is drawn in columns two blocks wide, as in session 6, and with the default cap block by block.
  - At render distance 32 (`20261216-152338-lod-d-cap64-rd32`) it does not fit: level 0 is drawn out to 212 blocks, inside the game's terrain, which reaches 512. So level 2 is drawn past it, in columns 4 blocks wide (worked out from the marks), and 15 sections coarser than level 0 lie within it at the stop. The snowy peak right past the game's terrain has a ragged outline of columns where the default draws it block by block (`20261216-145636-lod-d-cap768-rd32`).
  - Of 4,096,000 pixels, 150,881 differ between the caps at 16 and 175,780 at 32, against about 470,000 between two pictures of one play two minutes apart, as the clouds move. The crops say more than the counts.

### Flights

Three with the default cap, against session 6's with step 23:

| | Pass on the GPU, median | GPU busy with a frame | LOD on the render thread | Frame, median | Hitches |
|---|---|---|---|---|---|
| Steps 24 to 27 | 1.77 ms (1.74 to 1.79), p99 2.38 | 4.69 ms (4.63 to 4.78) | 0.0607 ms (0.0600 to 0.0610), p99 0.106 | 8.35 to 8.50 ms | 0, 0, 1 |
| Session 6, step 23 | 1.77 ms (1.74 to 1.78), p99 2.27 | 4.68 ms (4.64 to 4.69) | 0.0605 ms (0.0604 to 0.0612), p99 0.106 | 8.25 to 8.28 ms | 0, 0, 0 |

- They draw the same: 104 sections and 624,562 quads a frame, 128.2 MB held, nothing dropped, ranked or refused. The hitch is of 18.9 ms. Two of the three have the frame time's second shape, a median of 8.50 ms and a p99 of 9.21 to 9.25, with the same mean of 8.334; it is a row of "Open".
- A fourth flight was disturbed: the display stopped pacing in 10 of its 28 windows, at up to 455 frames per second, on mains power, and it does not count. It was flown again. It says something for session 7 all the same: in those windows the pass took 0.46 ms on the GPU at the median and the GPU was busy with a frame for 1.18 ms, where the three clean flights have 1.72 to 1.75 and 4.48 to 4.54 ms over the same part of the route.

One at 64 MB and one at 20 MB, against session 6's with step 22:

| | Pass on the GPU | LOD on the render thread | Sections, quads a frame | Dropped, asked again, refused | Frames held back by the cap | Frames with coarse land near the game's terrain |
|---|---|---|---|---|---|---|
| 64 MB, steps 24 to 27 | 1.19 ms | 0.0496 ms | 63, 372,982 | 1,273, 769, 0 | 0 | 387, all in the lap |
| 64 MB, step 22 | 1.20 ms | 0.0488 ms | 63, 374,406 | 1,261, 757, 0 | 0 | not counted then |
| 20 MB, steps 24 to 27 | 0.37 ms | 0.0299 ms | 11, 77,637 | 16,930, 668, 0 | 318 | 25,929, and every recorded frame |
| 20 MB, step 22 | 0.37 ms | 0.0293 ms | 11, 77,994 | 16,802, 623, 0 | 443 | not counted then |

- **At 64 MB** the floor held and was drawn all along the route. Coarse land near the game's terrain came only in the lap, as with the default cap: 345 and 437 frames of a play. The LOD held 56.2 MB in every frame. One hitch, of 17.6 ms.
- **At 20 MB** it never fits, and level 0 ends inside the game's terrain as in session 6. Of the 16,930 drops, 15,550 were meshes dropped as they came, against 15,413 of 16,802. No hitch.
- Borders seen from the coarser side, in frames of the play: 267 at 64 MB, as in session 6's flight; 1,203 at 20 MB, against 1,219; 283 and 296 with the default cap.

### The gap at tick 212

At 20 MB, with trees kept solid, the picture at tick 212 of the lap showed the side of a tree's leaves open in session 6's three plays. With steps 24 to 27 (`20261216-153137-lod-tick212-cap20`) the walk saw no border from the coarser side at that frame, 10 meshes were waiting against 23, and no piece of magenta is over 4 pixels. Standing at the same place after the lap, the two pictures have the single pixels where two faces meet and nothing more. One play does not tell which step did it, or whether the timing of the lap did. The guess left: a coarser section drawn while a finer mesh is late was meshed before all its chunks had come, as coarser levels wait 0.25 seconds and more, and lacks the land beside the tree.

### The 0.0025 ms

With the default cap the LOD took 0.0605 ms of the render thread in session 6 and 0.058 in session 5. Between them a section's node grew from 112 to 128 bytes, and it is 136 with step 27. A trial made it 192 bytes, with fields nothing reads, and flew three flights with the default cap: 0.0610 ms (0.0605 to 0.0615), against 0.0607 (0.0600 to 0.0610) at 136 bytes the same afternoon. So the size of the node is not it. Nothing else was tried; the row goes to nobody. The trial was not committed. One of its flights had two hitches, of up to 18.0 ms.

### The loop

`20261216-155832-lod-loop64`, flown at commit `93e56d3` with `bench/bench.sh run lod-loop64 -Polivine.debug.vramCap=64 -Polivine.bench.seconds=1800`, from outside the tool, on mains power, with the screen unlocked and nobody at the Mac: the lap, 20 seconds of warm-up, then 30 minutes and 215,983 frames recorded. Every 5 seconds held 120 frames per second and the window kept its focus, so `bench/check_run.py` calls it clean. The figures are the CSV's, read with `bench/timeline.py`, `bench/summarize.py` and a script outside the repository for the columns those two do not show. A hitch is a frame over twice the run's median of 8.29 ms. By stretches of 5 minutes; the times are medians, and the meshes and the footprint the lowest and highest frame:

| Minutes | The LOD held | Meshes | Dropped, asked again, refused | Frame, median and p99 | Hitches | LOD on the render thread | Pass on the GPU | Render thread's CPU | Footprint |
|---|---|---|---|---|---|---|---|---|---|
| 0 to 5 | 56.2 MB | 33.8 to 41.2 MB | 1,452, 1,438, 0 | 8.45, 9.40 ms | 2 | 0.0496 ms | 1.21 ms | 0.771 ms | 4,618 to 4,889 MB |
| 5 to 10 | 56.2 MB | 33.7 to 41.3 MB | 1,462, 1,474, 0 | 8.29, 9.48 ms | 0 | 0.0501 ms | 1.21 ms | 0.779 ms | 4,804 to 4,991 MB |
| 10 to 15 | 56.2 MB | 33.6 to 41.1 MB | 1,466, 1,468, 0 | 8.27, 9.49 ms | 0 | 0.0507 ms | 1.21 ms | 0.788 ms | 4,847 to 5,014 MB |
| 15 to 20 | 56.2 MB | 33.6 to 41.4 MB | 1,456, 1,471, 0 | 8.27, 9.50 ms | 0 | 0.0510 ms | 1.21 ms | 0.793 ms | 4,889 to 5,082 MB |
| 20 to 25 | 56.2 MB | 33.7 to 41.1 MB | 1,459, 1,464, 0 | 8.27, 9.50 ms | 1 | 0.0510 ms | 1.21 ms | 0.792 ms | 4,934 to 5,103 MB |
| 25 to 30 | 56.2 MB | 33.8 to 41.3 MB | 1,465, 1,459, 0 | 8.27, 9.50 ms | 1 | 0.0511 ms | 1.21 ms | 0.789 ms | 4,910 to 5,068 MB |

- **The cap held.** The LOD held 58,949,632 bytes, 56.2 MB, in every one of the CSV's 218,383 frames, the warm-up included: 7 blocks of 8 MB, the index buffer and 32 KB of draw tables, under the cap of 64 MB. The meshes went over the budget of 40 MB in 777 of the recorded frames, by 1.4 MB at most, inside the blocks. The device's figure was 719.1 MB in every frame, to the byte, as in session 6's flights at 64 MB. As written, the exit criterion halves the default cap to 384 MB, three times the 128 MB a flight holds, so a loop there could not fail; this one shows the cap holding at 64 MB, where it works all the time, and whether that answers the criterion is for session 7 to judge.
- **No endless dropping.** In the 30 minutes 8,760 meshes were dropped and 8,774 asked for again; none was refused and none was dropped as it came. Lap by lap: 686, 692 and 692 of each in the first three laps, then exactly 703 of each in every full lap. The meshes held came to 37.4 MB on average in every full lap. The count follows the laps, as the camera passes the same places again, and does not grow.
- **The walk.** No section was held back by the cap in any frame of the play. In the CSV's frames no section was held back for any reason, no border was seen from the coarser side and no coarse land was drawn near the game's terrain; in the lap before them, where land is new, 627, 343 and 511 frames had one, against 517, 267 and 387 in this session's flight at 64 MB. A frame drew 62 sections and 373,326 quads on average, as in that flight. At the end the LOD held 231 sections and 2.32 million quads, and its columns took 100.2 MB of heap for 7,368 chunks, against 100.0 MB for 7,352 after that flight.
- **The process's footprint grows.** It rose from 4,653 MB at the first recorded frame to a peak of 5,103 at minute 20, and ended at 5,051. By 230 MB in the first 5 minutes, as in a flight: this session's flight at 64 MB went from 4,536 to 4,746 MB in its 2 minutes. Then by 110 MB from minute 7 to minute 24, and not after: at the end of each lap from minute 24 it read 5,041 to 5,062 MB. Whose it is, the run does not tell. It is not Metal memory, since the device's figure did not move, nor the LOD's columns, which took 0.24 MB more than after the flight, for 16 more chunks. The rest, the Java heap of the game and the LOD with its garbage and the native memory, the benchmark does not split. A guess: the Java heap, which the collector may let grow up to its 4 GB. The same loop with the LOD off, with the heap's used and committed bytes recorded in each frame, would settle it.
- **The LOD's time on the render thread grows a little.** At the median, 0.0496 ms a frame in the first 5 minutes and 0.0511 in the last, 3% more; the mean went from 0.0522 to 0.0547. Compared over the same part of the route, lap by lap: in the last 74 seconds of each lap it went from 0.0521 in the first two laps to 0.0540 to 0.0548 in the last six, and in the first 70 seconds from 0.0469 to 0.0473 in the first three to 0.0473 to 0.0485 after. Most of it came before minute 15. It is not the frame time's change of shape at minute 6, below: in the first 70 seconds of a lap, lap 0 with one shape and laps 1 and 2 with the other read 0.0469 to 0.0473. The pass's GPU time and the drops and asks per lap did not change. The benchmark times the LOD on the render thread as one figure, so which part of its work grows is not known. Session 6 saw the same direction standing still, at every cap. A loop with the default cap, where nothing is ranked, and the walk, the ranking and the encoding timed apart would tell more.
- **Nothing else grows.** The pass took 1.21 ms of GPU time at the median in every stretch, the GPU was busy with a frame for 4.30 to 4.37 ms, and capture took 0.003 ms a frame. The render thread's CPU time, the game's work included, was 0.771 ms in the first 5 minutes and 0.779 to 0.793 after; from one lap to the next it moves by up to 0.02 ms, so the run does not tell that rise apart from the noise.
- **Frames and hitches.** The mean frame was 8.334 ms in every stretch. The frame time changed shape twice: a median of about 8.26 ms for the first 70 seconds, about 8.50 with a p99 of 9.24 until minute 6, and about 8.27 with 9.50 to the end; these are the two shapes of the row in STATUS.md. Four hitches: 17.3 ms at 16 seconds, 19.1 at minute 1, 18.0 at minute 23 and 16.7 at minute 28; session 6's pass of 5 minutes had one. In each, the driver's submit took 15.8 to 18.0 ms, against 7.8 at the median, and its wait for a drawable was the usual 7.6. The GPU was busy for 2.7 to 5.4 ms, the LOD's pass for 0.7 to 1.8, and the next frame took 1.0 to 2.1 ms.
- **Two long frames of Olivine's.** One copy of a chunk took 5.96 ms on the main thread, 26.6 minutes in, in a frame of 14.7 ms in which the render thread used 1.26 ms of CPU; no other frame's capture took over 0.11 ms. In one frame at minute 6.5 the LOD took 6.06 ms of the render thread, in a frame of 8.74 ms in which the thread used 2.80 ms of CPU; the next longest was 0.43 ms.
- **Warnings.** The launcher counted 29,226 chunks in the save after the run against 29,225 before, which is its warning that a chunk was generated during the run; none of the 127 flights before it that recorded the count had one. The new chunk is at x −416, z 1,040, at the edge of the archived land and 485 blocks outside the route's circle, and was generated only to its first step, `structure_starts`. It was written to the save at minute 17 of the loop. What asked for it is not known. The log has only the lines every flight has at the start: the dev account refused by Realms and by the signalling service, MoltenVK's three notes on primitive restart, and a post effect the game does not find. Nothing came from the game or from Olivine in the 30 minutes. The header has no failed pass of 227,887, no worker error and no overflow of the frames' record.
- **At the end** the LOD let go of its 7 blocks, 56 MB, and kept 192 KB, its index buffer; the device read 694 MB, as at the end of every flight of sessions 6 and 6b, at every cap.

### Not done

- **The loop at half the default cap,** 384 MB, as the exit criterion is written, was not flown: a flight holds 128 MB, so the cap would never act.
- **What the footprint's rise is made of** was not found. The benchmark records only the whole process's footprint, and no loop was flown with the LOD off or with the default cap.
- **A play before the fixes** at 20 MB and render distance 32, and pictures before D at 64 MB, were not made. Before and after come from the review's programs.
- **Which of steps 24 to 27 took the gap at tick 212 away** was not found.

### Also seen

- **The bench driver stops a play** whose render distance differs from the one saved by `bench/bench.sh prepare`. The first queue's four plays at other render distances stopped at their start for that reason, and were played again after a `prepare` with the property and a plain one after them. It is the row about `prepare` in STATUS.md.

### Runs

- The default cap: `20261216-150820-lod-cap768`, `20261216-151211-lod-cap768` and `20261216-153521-lod-cap768`; disturbed, `20261216-151603-lod-cap768`. 64 MB: `20261216-150037-lod-cap64`; 20 MB: `20261216-150428-lod-cap20`.
- Standing still: `20261216-152058-lod-b-cap20-rd32`; `20261216-152743-lod-d-cap64-rd16` beside `20261216-145242-lod-d-cap768-rd16`; `20261216-152338-lod-d-cap64-rd32` beside `20261216-145636-lod-d-cap768-rd32`; `20261216-153137-lod-tick212-cap20`.
- The trial with a node of 192 bytes, not committed: `20261216-154057-lod-pad192`, `20261216-154449-lod-pad192` and `20261216-154840-lod-pad192`.
- The loop of 30 minutes, at `93e56d3`: `20261216-155832-lod-loop64`.

The logs and raw files are in `run/bench/results/`, which Git ignores. The pictures, and crops of the land right past the game's terrain at full size and labelled, are in `run/screenshots/phase-2/session-6b/` on the dev Mac, which Git ignores.

## Session 7, 2026-12-17: the GPU limit, and the exit criteria

**Where it stands.** Held at 120 frames per second by the display, the GPU of the dev Mac spends 91% of the time it is on at its lowest clock step, 338 MHz of the 1,578 its power manager lists. The LOD's pass costs the same number of the GPU's cycles at any step, so its 1.76 ms measured paced is 0.37 to 0.44 ms at the top step, worked out, against a limit of 0.5 ms, and 0.56 ms was measured with a load that held the GPU at 1,243 MHz on average. The figure every flight measured so far made the cost look about four times larger than the work is. The five rows of "Open" given to this session are answered, each exit criterion of the phase is judged below with its figure and its run, and the GPU limit is put to you with its options and a recommendation. The phase is ready for you to judge.

The work is one commit on the branch `jefers/phase-2-levels`, after `1075992`, and this text. It builds.

| Commit | What |
|---|---|
| `ccd9097` | Step 29: a debug switch, `-Dolivine.debug.gpuLoad=n`, that runs fixed GPU arithmetic after each pass, and two columns in the CSV for it. Off by default; with it off nothing is encoded |

The screen's brightness was turned all the way down tonight, which no earlier flight had. The first flight, with the default cap and before any change, measured as session 6b's three: the pass 1.78 ms at the median, the GPU busy with a frame for 4.73 ms, 120 frames per second and one hitch, against 1.77 ms, 4.69 ms and 120 (`20261216-233235-lod-s7bright`). So tonight's flights compare with the earlier ones.

### What the GPU runs at while the display paces the game

The question left open since session A: in the flights the pass takes 1.77 ms, and in the few frames where the display stopped pacing the game it took a quarter of that. The guess was that the paced game gives the GPU so little to do that it runs at a low clock. It holds.

How it was measured:

- **The GPU's clock.** A small program outside the repository reads, once a second, how long the GPU spent in each of its performance states, through IOReport, a library that ships with macOS; it needs no root. The GPU has an off state and 15 steps. What each step runs at comes from the `voltage-states9` table of the power manager in the IORegistry: 338, 618, 796, 924, 952, 1,056, 1,062, 1,182, 1,182, 1,312, 1,242, 1,380, 1,326, 1,470 and 1,578 MHz. That this table belongs to the GPU is read from its 16 entries matching the 16 states, not from Apple's documentation (TV). "Clock" below is the mean over the time the GPU was on, in the 120 recorded seconds of a flight.
- **A load that holds the GPU's clock up** (step 29). With `-Polivine.debug.gpuLoad=n` a compute kernel of n rounds of multiply-adds per thread, 65,536 threads, runs after every pass in a command buffer of its own, which waits on the GPU for the pass to finish. The display still paces the game. The CSV records the load's own GPU time, and counts the passes that began before the load ahead of them ended: none did in any flight, so the pass's time is its own. Off by default; with it off nothing is encoded.

Each flight is the benchmark's, with the default settings and the default cap, at 120 frames per second and clean by `bench/check_run.py`:

| Flight | Load after each pass | GPU on | Clock while on | Of it at 338 MHz | Pass, median, mean and p99 | The load's own time |
|---|---|---|---|---|---|---|
| The finals, `20261217-000243`, `001027` and `001811-lod-s7final` | none | 65 to 68% | 371 to 396 MHz | 87 to 93% | 1.73 to 1.78, 1.59 to 1.71, 2.15 to 2.32 ms | |
| `20261216-234116-lod-s7probe1500` | 1,500 rounds | 77% | 374 MHz | 91% | 1.78, 1.70, 2.11 ms | 0.41 ms |
| `20261216-233724-lod-s7load30k` | 30,000 | 80% | 811 MHz | 1.5% | 0.81, 0.83, 1.22 ms | 3.48 ms |
| `20261216-234900-lod-s7load30k` | 30,000 | 83% | 807 MHz | 1.3% | 0.81, 0.81, 1.12 ms | 3.48 ms |
| `20261216-234509-lod-s7load60k` | 60,000 | 85% | 1,243 MHz | 1.7% | 0.56, 0.56, 0.71 ms | 4.52 ms |

- **Paced, the GPU sits on its lowest step.** In the three finals it was on 65 to 68% of the time and at 338 MHz for 87 to 93% of that; with the LOD off, 52% of the time and 98 to 99% at 338 MHz. With a load after each pass the clock climbs, and the pass gets shorter in step with it.
- **The pass costs the same number of the GPU's cycles at any step.** Its median times the mean clock is 665 thousand cycles at 374 MHz, 659 at 811 and 692 at 1,243. The load's own time follows the clock the same way, 94 thousand cycles for each thousand rounds at 807, 811 and 1,243 MHz, which is also a check of the clock the reader gives.
- **At the GPU's top step,** 1,578 MHz, the pass would take 0.37 to 0.44 ms at the median and 0.47 to 0.56 ms at p99 (worked out from the rows above). The reader counts time in each step once a second and cannot tell which step a given frame ran at: the lower figure takes the frame at the step the GPU spent most of its time at, the higher one at the mean clock. The flight the display did not pace, `20261216-151603-lod-cap768`, measured 0.46 ms in its unpaced windows; its clock was not read.
- **So the paced figure makes the pass look about four times longer** than at the top clock: 1.78 ms against 0.37 to 0.44. The work is the same; the GPU runs slower because the paced game asks little of it. What the GPU's governor looks at to choose a step is not documented; it held the lowest step while the GPU was on 77% of the time, and climbed only when the load kept it on more.
- **The game's own work** slows the same way: the GPU is busy with a frame for 4.7 ms when paced and was busy for 1.18 ms in the unpaced windows of the disturbed flight.

**What it means for the gate.** DESIGN.md gets the gate by dividing the LOD's 3.0 ms on a base M1 by 6, an assumed factor between this Mac's GPU and a base M1's. A factor between two GPUs compares what each does flat out, so it takes both at their top clock. This Mac's GPU is an Apple M4 Max with 40 cores (`system_profiler SPDisplaysDataType`), whose top step is 1,578 MHz by the table above. A base M1 has a GPU of 7 or 8 cores by Apple's specifications, not checked tonight (TV); its clock is not known here, and no M1 was measured. Measured paced, the M4 Max runs at a quarter of its top clock, so dividing the M1's budget by 6 and comparing it with a paced figure counts the M4 Max's spare clock against the LOD. What can be said about a base M1: if the factor of 6 holds and the M1 runs at its top clock when the LOD and the game fill a good part of its frame, the pass at the default would take 2.2 to 2.6 ms there at the median (worked out), under the 3.0 ms. What cannot be said: whether the factor is 6, whether the M1's governor climbs as this one does, and how a GPU with an eighth of the memory bandwidth (TV) takes a pass that draws 0.62 million quads. Only a base M1 can tell.

### The five rows of "Open"

**Late frames of 15 to 19 ms.** Counted by a program outside the repository in every flight in `run/bench/results/` that `bench/check_run.py` calls clean, tonight's included, over every frame each CSV records, the warm-up's too: a late frame is one over twice its flight's median.

| | Flights | Minutes recorded | Late frames | Per minute |
|---|---|---|---|---|
| The LOD off (`baseline`) | 13 | 30.3 | 9 | 0.30 |
| The LOD on, every variant | 76 | 208.3 | 57 | 0.27 |
| The LOD on, at the default since session 5 | 26 | 60.7 | 10 | 0.16 |

- With the LOD off they come as often as with it on. They are the game's, or the Mac's, and not the LOD's.
- Of the 57 with the LOD on, 10 had the GPU busy for more than a frame's 8.3 ms: eight with level 0 alone, tonight's two among them, one at 768 and one in a flight of the fixes before phase 2, which drew level 0 alone too. In each the pass itself took 6 to 9 ms. Those are the LOD's, and they come only where it draws far more than the default.
- In 43 of the others the GPU was busy for 1.6 to 8.0 ms, under a frame, and in 19 of those the driver's submit took more than 12 ms, against 7.8 at the median. Four come from flights that did not record the GPU's time.
- The six finals flown tonight on the same code had 1, 1 and 0 hitches with the LOD off and 0, 1 and 1 with it on.
- **Closed** for the default. The late frames with level 0 alone or at 768 go with the pass's own long frames, which are part of the GPU cost below.

**The pass's p99 at 2.45 or at 2.70 ms.** The pass's time is a number of the GPU's cycles over the clock it runs at, and the clock moves between steps from one second to the next: in tonight's three finals the GPU spent 87 to 93% of its time on at the lowest step and the rest higher, and their p99 was 2.15 to 2.32 ms. A frame drawn at 338 MHz takes 1.8 times as long as the same frame at 618. The flights of phase 1 and of sessions A and B did not record the clock, so it cannot be shown for them; the median, which is the same in all of them, says the work was the same. **Closed:** the p99 of a paced flight measures the GPU's clock as much as the LOD. The judgement below uses figures that take the clock out.

**The pass faster when the display does not pace.** Answered above: the work is the same, and the clock is higher. **Closed.**

**The line of 0.34 ms plus 2.14 ms for each million quads.** It was fitted to session 2's flights, which all held the GPU near its lowest step. With level 0 alone, `20261216-235252-lod-s7l0`, the pass draws 1.63 million quads in 2.48 ms at the median, with the GPU at 543 MHz on average and 43% of its time on at 338, where the default flight sits at 374 MHz and 91%. The more the pass draws, the higher the GPU climbs, so its time grows more slowly than the quads. In cycles that flight costs 1.34 million, 2.0 times the default's for 2.6 times the quads; whether far quads also cost less than near ones, two flights cannot tell. **Closed:** a line in milliseconds does not describe the pass; one in cycles might, and needs more flights with the clock read.

**The spyglass.** Played again with the clock read, `20261216-235644-lod-s7zoom`: at the two views through it the pass took 2.98 to 3.57 ms for 1.49 and 1.53 million quads, with the GPU at 391 to 435 MHz. With the load, `20261216-235747-lod-s7zoomload`, it took 1.38 to 1.64 ms at 782 to 963 MHz. Both are 1.26 to 1.45 million cycles. At the top step that is 0.8 to 0.9 ms (worked out), 1.6 to 1.8 times the limit, and by the assumed factor about 5 ms on a base M1. The game held 119.5 to 120 frames per second. **Not closed:** it is the one view where the LOD is over its limit at the top clock. It is put to you in the judgement below, and the settings of phase 5 are where a player could give some of it back.

### The exit criteria, one by one

Row 2 of the plan's table of phases, and row 1's frame limits, which row 2 takes over. "The finals" are the three flights of the LOD and the three of the baseline flown tonight on the final code, `20261216-235851`, `20261217-000635` and `20261217-001418-baseline`, and `20261217-000243`, `001027` and `001811-lod-s7final`; the figures are the middle run's, with the range.

| Criterion, as the plan writes it | Figure | Run | Measured or worked out | Met? |
|---|---|---|---|---|
| VRAM ≤ cap in a 30-minute loop with the cap halved | 56.2 MB held in every frame of 30 minutes, under a cap of 64 MB; the device's figure did not move | `20261216-155832-lod-loop64` (session 6b) | Measured | Met at 64 MB, half of what a flight holds. Half the default cap, 384 MB, was not flown: a flight holds 128 MB, so it could not fail |
| Capture ≤ 0.3 ms per frame (p99) | 0.003 ms a frame, 0.056 ms at p99 (0.055 to 0.058) | The finals | Measured | Met. The longest copy was 9.05 ms, once, in `001027`; the loop had one of 5.96 ms in 30 minutes. Both are outside the p99 |
| LOD ≤ 3 ms per frame (p99) | As phase 1 read it, the pass's GPU time and the LOD's render-thread time at p99, as measured on this Mac: 2.19 ms and 0.103 ms, 2.29 ms together (2.25 to 2.42) | The finals | Measured | Met. Beside it: the render thread alone takes 0.059 ms at the median and 0.103 at p99, against 0.67 ms and 1.33 ms for this Mac (DESIGN.md's 1.0 and 2.0 ms over 1.5): met. The GPU against its gate for this Mac is the last row |
| Hitches ≤ baseline + 1 | The LOD: 0, 1 and 1. The baseline: 1, 1 and 0. Middle run: 1 against 1 | The finals | Measured | Met |
| Debug build asserts no disk access or GPU wait on the render thread | `ThreadRules`, with `-Dolivine.debug=true`, checks seven places: off the render thread, storing a mesh, compiling the LOD's pipelines and letting go of its GPU memory; on it, the three calls of chunk capture and resetting the renderer. The build's `checkNative` refuses any line of the native code with `waitUntil` in it, comments too. A play of the scene `levels` with the checks on, on the final code, logged none. In a trial that was not committed, a call of each kind from the wrong thread made each of the two checks fire once, and a line with `waitUntilCompleted` added to the native code stopped the build | `20261217-002204-lod-s7debug`; the trial `20261217-002317-lod-s7trial` | Checked | Met as far as the checks reach. They do not see disk access as such: Olivine has no disk code before phase 3, and only the places named are guarded. Nothing sees a wait on a lock, a sleep or a `Future.get` on the render thread, or a wait for the GPU written without `waitUntil`, such as a semaphore. The flights run without the property, so the checks run only in plays that ask for them |
| A horizon out to the configured distance, without holes between levels | Land out to the LOD's end, 4,096 blocks, was seen only on session 4's strip, where levels 2 and 3 were drawn; the benchmark's land ends about 1,470 blocks away, and a whole horizon waits for phase 3. No border was seen from the coarser side in the frames ten flights record. In the lap before a flight, where land is new, a tree beside a section held back while a mesh is late had the side of its leaves open in 9 of 28 pictures, and in none of 34 with trees kept solid | Session 4's plays of `strip` and `stripzoom`; session 5's pictures in `run/screenshots/phase-2/session-5/` | Seen in pictures, and counted by the renderer | Met for land seen before. Not met while a mesh is late, by the gap the rule for trees opens; whether that gap is closed is yours to say |
| The GPU limit of phase 1: the pass ≤ 0.5 ms on this Mac | Paced: 1.76 ms at the median (1.73 to 1.78), 2.19 ms at p99 (2.15 to 2.32). At the top clock: 0.37 to 0.44 ms, and 0.47 to 0.56 ms at p99 | The finals; the load's flights | Paced measured; at the top clock worked out from the clock read beside the flights | Not met as measured paced. At the top clock, met at the median and at the limit at p99. The judgement is below |

### The judgement, for you

**What the GPU limit is for.** DESIGN.md gives the LOD 3.0 ms of GPU time in a frame of 16.7 ms on a base M1, so that a player on the slowest Mac Olivine aims at keeps 60 frames per second with the far land drawn. Nobody has a base M1, so the limit is checked on this Mac through an assumed factor: 3.0 ms divided by 6 is 0.5 ms for the pass on the M4 Max.

**What it measures today,** at the default (level distance 512, the far plane raised, the default cap), on this Mac:

| Reading | Pass, median | Pass, p99 | Against 0.5 ms |
|---|---|---|---|
| Paced, as every flight measured it so far | 1.76 ms (1.73 to 1.78) | 2.19 ms (2.15 to 2.32) | 3.5 times over |
| With the load holding the GPU at 1,243 MHz on average | 0.56 ms | 0.71 ms | 1.1 and 1.4 times over |
| At the top step, 1,578 MHz (worked out) | 0.37 to 0.44 ms | 0.47 to 0.56 ms | under at the median, at it at p99 |
| Unpaced by accident, 50 seconds of one flight | 0.46 ms | | under |

The work in the pass is the same in every row: 0.6 to 0.7 million cycles of the GPU at the median. Only the clock changes. The game holds 120 frames per second in every row.

**The options.**

1. **Judge the pass at the GPU's top clock.** Its time is read with the clock beside it and scaled to the top step. The default meets the limit at the median and is at it at p99, within what the reader can tell. In the game nothing changes. It costs a reader of the clock in the benchmark, which today is a program outside the repository, and it trusts that the pass's cycles stay the same at every clock, which five flights show between 374 and 1,243 MHz. The factor of 6 stays assumed.
2. **Keep the paced figure.** The limit is 3.5 times over and stays over. Meeting it means drawing less: a level distance under 512, which you ruled out, a shorter reach than 4,096, which you decided, or a renderer built another way, which this session was not to start. In the game the far land would be coarser or end nearer. It is also the figure that says least about a slower Mac: the M4 Max is measured at a quarter of its clock, and the M1 would not run at a quarter of its own while the LOD fills its frame.
3. **Leave the limit unjudged until a slower Mac reports** (phase 7), and close phase 2 on what this Mac measures: 2.29 ms at p99 for the pass and the render thread together, under 3 ms, as phase 1 read "LOD at most 3 ms". In the game nothing changes. It leaves the base M1 a guess for longer.

**Recommended: 1, with 3's caveat written beside it.** The paced figure measures this Mac's spare clock more than the LOD, and the factor of 6 already compares the two GPUs flat out. At the top clock the default fits the budget DESIGN.md set at the median, and its p99 is at the limit. Whether a base M1 really keeps 60 frames per second only a base M1 can say, so the factor stays assumed until players report. The spyglass is the exception: at the top clock it is 0.8 to 0.9 ms, 1.6 to 1.8 times the limit, and on a base M1 that would be about 5 ms of the 16.7 by the same factor. You decided that land through the spyglass shows its whole shape (2026-12-11); a slower Mac then pays for it while the spyglass is up, unless the setting for the level distance or the reach, which comes in phase 5, lets the player give some back.

The phase's other criteria are judged in the table above. The phase is ready for you to judge.

### Not done

- **A way to let the game run unpaced on purpose,** and the pass encoded several times in one frame, were not built. The load answered the question with the display still pacing, and the clock reader showed why.
- **The clock of the earlier flights** is not known, since nothing read it then, so the p99 of each of them cannot be explained one by one.
- **A base M1,** or any Mac other than this one, was not measured. Everything said of it is worked out with the assumed factor.
- **The loop at half the default cap,** 384 MB, was not flown, as in session 6b: a flight holds 128 MB, so the cap would never act.
- **The reader of the clock** is not in the repository. Its source is kept on the dev Mac in `run/bench/tools/`, which Git ignores. The programs that counted the late frames and read the scenes' logs are not kept.

### Also seen

- **With the load on, the frame's GPU time counts the load,** since its command buffer is made on the game's queue during the frame. It runs beside the game's own work, so the load's time cannot be taken away from the frame's busy time to give the game's alone. The pass's own time is not touched: no pass began before the load ahead of it ended.
- **With the LOD off the GPU is on 52% of the time, 98% of it at 338 MHz** (`20261216-235851-baseline`). The game alone also runs at the lowest step.
- **The governor holds the lowest step while the GPU is on most of the time.** In the flight with the small load the GPU was on 77% of the time and at 338 MHz for 91% of it; it climbed only when the load kept it on 80% and more. What it looks at is not documented.

### Runs

- Tonight's default flight, against session 6b's: `20261216-233235-lod-s7bright`.
- The load: `20261216-234116-lod-s7probe1500`; `20261216-233724-lod-s7load30k` and `20261216-234900-lod-s7load30k`; `20261216-234509-lod-s7load60k`.
- Level 0 alone, with the clock read: `20261216-235252-lod-s7l0`.
- The spyglass: `20261216-235644-lod-s7zoom` and, with the load, `20261216-235747-lod-s7zoomload`.
- The finals: the LOD's `20261217-000243-lod-s7final`, `20261217-001027-lod-s7final` and `20261217-001811-lod-s7final`; the baseline's `20261216-235851-baseline`, `20261217-000635-baseline` and `20261217-001418-baseline`.
- The checks of the debug build: `20261217-002204-lod-s7debug` and the trial `20261217-002317-lod-s7trial`.

The logs and raw files are in `run/bench/results/`, which Git ignores. The clock reader's readings were in the session's scratch folder and are not kept.

### After the session: your answers, 2026-12-22

- **The GPU limit is judged at the GPU's top clock.** You took option 1 of the judgement above: the pass's own time, its cycles from the clock read beside the flight, over the top step. At the default, over the benchmark's land, that is 0.37 to 0.44 ms at the median and 0.47 to 0.56 ms at p99 against the gate of 0.5 ms: met at the median, at the gate at p99. Both are worked out from the clock read beside the flights; nothing has measured the pass with the GPU at its top step, and the nearest measured figure is 0.56 ms with the load holding the GPU at 1,243 MHz. You said you want to see what the figure at the top clock comes to, and that the judgement can be corrected later if it proves wrong. It is row 20 of the open decisions in PLAN.md.
- **Pull request 6 is merged.** You merged it into `develop` the same day. With the merge and that answer the phase is taken as closed.
- **Not said, and assumed until you say:** the spyglass stays as built, though at the top clock its pass is 1.6 to 1.8 times the gate; the gap that the rule for trees opens is not closed now; and the factor of 6 to a base M1 stays. The first two are in STATUS.md, "Yours to say".
- **What it leaves to do.** The benchmark does not read the GPU's clock: the reader is a program outside the repository. Until the benchmark has it, a figure at the top clock is worked out and not measured. It is in STATUS.md, "Carried over".
