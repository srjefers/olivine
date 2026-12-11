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
