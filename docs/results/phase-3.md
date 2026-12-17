# Phase 3: results

Land kept on disk. What the plan asks of this phase is in the table of phases in [PLAN.md](../PLAN.md). What was built is in [DESIGN.md](../DESIGN.md), marked **Phase 3**. Measured, worked out and assumed figures are kept apart, each with its run. The runs' files are in `run/bench/results/` on the dev Mac, which Git ignores.

## Session 1, 2026-12-17: region files and the I/O thread

In a single-player world the land the LOD captures goes to disk a few seconds later, and when the world is opened again the horizon is drawn from the files 2.3 to 2.4 seconds after joining, with only the chunks within the render distance loaded by the game. A flight that writes its land costs what session 7's finals cost. Seven steps and two changes to the benchmark, on `jefers/phase-3-persistence`.

### The format

Land is kept in `olivine/lod/<save folder>/<namespace>/<dimension>/` in the game folder. Beside the dimensions, `world.txt` holds the world's seed and the time the save folder was made, in whole seconds. A region file holds 8 by 8 sections of one level, and a section is 64 by 64 columns at any level: 4 by 4 chunks at level 0, 64 by 64 at level 4. So a level is read without the finer ones, a section without the rest of its region, and a write needs only the one section in memory.

| Part | Layout, big-endian |
|---|---|
| Name | `l<level>.<region x>.<region z>.olr`; region x is the section x divided by 8, rounded down |
| Header, 32 bytes | `OLVR`; u16 version, 1; u8 level; u8 sections along a side, 8; i32 region x; i32 region z; i32 lowest y of the dimension; 12 zero bytes |
| Entries, 64 × 16 bytes | Entry i is the section at x = i % 8, z = i / 8 of the region: u32 where its block starts, 0 for none; u32 the block's length; u32 the length before compression; u32 CRC-32 of the block |
| Blocks, from byte 1,056 | One LZ4 block (raw block format, no frame) per section, in any order, with unused bytes between |
| Section, before compression | u8 level; i32 section x; i32 section z; u16 palette size, then each state as u16 length and UTF-8, `namespace:path[key=value,...]`; one bit per chunk of the section, chunk i = z · along + x, set where it has land (along = 4 << level); for each chunk with land and each of its (16 >> level)² columns, u8 span count, 0 to 16; then for all those spans field by field: u16 top (exclusive, from the lowest y), u16 bottom, u16 palette index, u8 light (sky high, block low), u8 marks (1 leaves of a tree, 2 trunk) |

A section is written to the end of its file and only then does its entry point to it, so a write cut short leaves the entry on the old block. When the unused bytes pass half the used ones and 1 MB, the file is copied without them to `.tmp`, forced to disk, and moved over the old one in one step. The compressor is LZ4's slower one at level 5 of 17, which the game ships: on the first flight's land, 736 sections and 101.4 MB before compression, its blocks take 28.0 MB against 45.3 MB with the fast one, for 2.7 ms a section instead of 0.3 (measured by a program outside the repository; level 9 gives 26.6 MB for 10.4 ms).

A file of another version is not read. An older one is started again at the next write into it; a newer one is left as it is, and nothing is written into it. Phase 4 adds the biome as version 2.

### The threads

- **One I/O thread, "Olivine I/O",** opens, reads, writes, lists and deletes every file, and each of those calls `ThreadRules.offRenderThread`. An uncommitted trial opened a region file on the render thread in the debug build; the check threw `IllegalStateException: opening a region file on the render thread` (`20261217-010521-lod-p3trial`).
- **The render thread** only posts messages, world opened and world left, to a queue that takes no lock, and reads two volatile fields. It never waits for the I/O thread.
- **Workers** hand built chunks to the world's own map of chunks to write, and put the land read into the store as loads, which they take after builds and before meshes. The I/O thread stops reading while more than 64 loads wait.
- **Writes** come every 5 seconds, or at once when 4,096 chunks wait. A world keeps at most 32,768 chunks waiting; past that a chunk is kept in memory only, with one log line.
- **A world change.** Each world and dimension has its own folder and its own map of chunks to write. A chunk captured before the change is still built for the old world's files and is not stored. Closing a world, on the I/O thread, waits up to 5 seconds for those builds, then writes them and closes its files. Reading stops when the world changes.
- **Precedence.** A chunk captured in this play is marked. Land read from a file fills only the levels a chunk lacks and never a marked chunk, and a capture replaces what was read. A section written keeps what the file holds of its other chunks.
- **Quitting.** A shutdown hook closes the open world and waits up to 10 seconds; the game's own watchdog ends the process after 15.
- **The same name, a new world.** If `world.txt` does not match, the I/O thread deletes Olivine's own region files under that save, and nothing else.

### Figures

Measured unless marked. The heap figure is phase 2's.

| What | Figure | Run |
|---|---|---|
| Bytes on disk per chunk, in live blocks, levels 0 to 4 | 2,409, 1,001, 322, 65 and 14 bytes: 3.8 KB, against 13.9 KB of heap | `20261217-005140-lod-p3ra`'s files, by the check program |
| The same with the unused bytes in the files | 3,280, 1,229, 723, 207 and 61 bytes: 5.5 KB | same |
| A flight's land on disk | 40.5 to 41.6 MB at the end of a flight from an empty store, 44.3 MB after a second flight over the same land; 15,852 to 15,868 chunks written in 2,873 to 2,905 sections | `20261217-010650`, `011041`, `011433-lod-p3final`, `011825-lod-p3kept` |
| A whole circle of 4,096 blocks, 205,900 chunks | 785 MB in live blocks, 1.18 GB at most with unused bytes, against the disk cap of 2 GB (worked out) | |
| Writing a section, merged with what the file holds | 3.2 to 3.6 ms on the I/O thread in a flight, 9.3 to 10.4 s of it in all, in 44 writes; the longest write 287 to 399 ms | the four flights |
| Writing a region, 64 sections | about 0.2 s (worked out) | |
| Reading a section and decoding it | 216 to 519 µs in the game's plays; 235 to 315 µs in the check program, the longest 6.5 ms | `20261217-005313-lod-p3rb`, `011825-lod-p3kept`, check |
| Reading a whole region | 14.8 to 17.6 ms on average, the longest 115 ms, 32 regions | check |
| The horizon back after joining | 736 sections read in 247 ms, handed to the workers in 309 ms; every section meshed and the view complete 2,275 ms after entering, 102 sections drawn | `20261217-005313-lod-p3rb` |
| Same, other plays | 2,419 ms; 2,303 ms when the world is left and opened again in one play | `20261217-005506-lod-p3rb2`, `20261217-005526-lod-p3leave` |
| Leaving the world | the I/O thread closed the world in 0 to 1 ms after the leave; the render thread only posts | the plays above |
| Quitting | the shutdown hook waited 0 ms in every play | the plays above |
| The I/O thread's cost to the render thread | none that a flight shows: the LOD's time on the render thread 0.058 to 0.059 ms a frame, as in session 7's finals | below |
| The first 30 s in the world, full store against empty | 4 frames over 16.7 ms, the longest 27.5 ms, against 3 to 6 and 29.2 to 60.1 ms from an empty store | the four flights |

A crash loses at most the land captured in the last 5 seconds, plus the chunks still being built or waiting for their light (worked out from the write interval).

### The restart, in pictures

The scene `restart` takes one picture at the route's start. `lod-p3ra` flew the lap before it, starting from an empty store; `lod-p3rb` is the next start of the game, from the files, without the lap. Counted with `bench/diff_shots.py` over the whole frame, and with `--from-row 640` over the land below the clouds, which move with the game's time:

| Pair | Whole frame | Land |
|---|---|---|
| `lod-p3ra` against `lod-p3rb`, before and after the restart | 289,865 of 4,096,000 | 0 of 2,457,600 |
| `lod-p3ra2` against `lod-p3rb2`, the same again | 289,826 | 112 |
| `lod-p3ra` against `lod-p3ra2`, two plays from capture | 622 | 112 |
| `lod-p3leave`, before leaving and after opening again | 82,770 | 152 |

The runs are `20261217-005140-lod-p3ra`, `005313-lod-p3rb`, `005333-lod-p3ra2`, `005506-lod-p3rb2` and `005526-lod-p3leave`; the pictures are in `run/screenshots/` on the dev Mac.

The check program, outside the repository, compared the store as it was at leaving, written out by a debug switch, with the files, span by span: 36,725 chunk-levels the same, none different, missing or damaged, in a play from capture (`20261217-005140-lod-p3ra`). It did the same after a start from the files in which the game captured 637 chunks over land read from them, so the store held the newer land wherever the two met and the file land of their neighbours: 36,725 the same (`20261217-012501-lod-p3prec`, on a copy of the store; `20261217-004913-lod-p3b` with the fast compressor).

### Each failure, forced once

On copies of a store, with `-Polivine.lodDir`. Each cost only its own land, with one log line and no crash; the game went on to the end of its scene.

| Forced | What the game did | Run |
|---|---|---|
| A file cut to 500 bytes, inside its header | "it is cut short at 500 bytes; its land is not read, the rest is"; started again at the next write into it | `20261217-005821-lod-p3damage`, `010246-lod-p3damage2` |
| A file cut to 900,000 of 1.85 MB | Step 3 lost the 25 sections past the cut, one line; but their entries stayed, and the copy that drops unused bytes would have failed on them. Step 5 drops them when the file is opened: "25 sections point outside the file" | same |
| A byte changed in a block | "section 0,-8: its block fails its CRC"; that section alone is lost | same |
| An empty file | Step 3 said nothing; step 5 says "it is empty" and starts it again at the next write | `010246-lod-p3damage2`, `010521-lod-p3trial` |
| Version 0 and version 2 | "of format version 0 (2), and this Olivine reads 1"; with step 5, 21 sections bound for the newer file were not written and the other 61 were | `005821-lod-p3damage`, `010246`, `010305-lod-p3damage3` |
| A block that no longer exists, a property value that does not | One line each: drawn as stone, the block's default kept; the rest of the land is as before | `005821-lod-p3damage` |
| A folder and files that cannot be written | The land was read; at the first write "stops keeping land on disk ... in this play: AccessDeniedException", once | `005840-lod-p3ro` |
| A full disk, a 6 MB disk image | After 3 writes, "stops keeping land on disk ... No space left on device", once; the check program read back all 159 sections on it | `005918-lod-p3full` |
| The game killed in a write, between a section's block and its entry | The next play read 284 sections, none damaged | `010052-lod-p3kill`, `010128-lod-p3afterkill` |
| `world.txt` of another world | "the land kept ... was another world's ...; 32 files deleted"; the LOD began empty | `005859-lod-p3ident` |

A program in a scratch folder made a folder, deleted it and made it again 1.5 seconds later: Java read a birth time 1 second later for the second one, and the same after a file was written inside it. Birth times are compared in whole seconds, so a world made again within the same second would not be told apart.

**Found in review, step 7.** Three faults in `DiskIo`, each fixed and forced once with a short scene on a copy of the store:

- A dimension's path may hold slashes, `mod:caves/deep`, and deleting a world's land looked two folders deep only, so such a dimension kept the old world's land. It now walks every folder under the save's root, without following links, and deletes only region files; the dimension's folder is made by the game's `Identifier.resolveAgainst`, which refuses a path that leaves the root. Forced with `world.txt` of another world, a region file and a `.tmp` under `mod/caves/deep`, a text file beside them, and a link to a folder outside holding a region file: 34 files deleted, the 32 and the two nested; the text file, the link and the file outside stayed (`20261217-013508-lod-p3r7other`). Called outside the game, `resolveAgainst` gave `<root>/mod/caves/deep` and refused `mod:../../../outside`.
- A `world.txt` of bytes that are not UTF-8 made reading it throw, and the world was then not kept at all, at every start. Now a `world.txt` that does not have the two lines Olivine writes is written again and the land kept, with one log line. Forced with such bytes: one line, 736 sections read, the file written again (`013410-lod-p3r7bad`). The `world.txt` of step 3, in milliseconds, is read the same way, and its land kept (`013429-lod-p3r7old`).
- The folder's age was kept in milliseconds. The file system keeps a fraction, 1796417191.121534537 seconds for the bench world, which Java 25 reads as 1796417191000 ms; a Java that read the fraction would give another number, and every world's land would be deleted at the next start. It is kept in whole seconds now. A `world.txt` written by hand with `stat -f %B`'s seconds kept its land, with no log line (`013448-lod-p3r7sec`); a program outside the game gave 1796417191 seconds both with and without the fraction, and two different numbers in milliseconds.

### Flights

With the benchmark's defaults, on the final code: three flights from an empty store and one from the store the third left. Each writes the flight's land as it goes. All four were clean, at 120 frames per second. Middle run, or lowest to highest, beside session 7's finals `20261217-000243`, `001027` and `001811-lod-s7final`:

| Measure | This session | Session 7 |
|---|---|---|
| Frame time, median and p99 | 8.249 and 9.496 ms | 8.247 and 9.503 ms |
| Hitches | 1, 0, 0; 1 from the full store | 0, 1, 1 |
| The LOD on the render thread | 0.058 to 0.059 ms; 0.058 from the full store | 0.058 to 0.059 ms |
| The render thread's CPU | 0.757 to 0.766 ms | 0.751 to 0.770 ms |
| The pass on the GPU | 1.757 to 1.771 ms | 1.734 to 1.775 ms |
| The process's footprint, peak | 4,745 to 4,859 MB; 4,901 from the full store | 4,645 to 4,852 MB |

The runs are `20261217-010650`, `011041` and `011433-lod-p3final`, and `20261217-011825-lod-p3kept` from the full store. In the last, one recorded frame had the LOD on the render thread for 8.60 ms, at tick 489, while the render thread used 2.1 ms of CPU in the whole frame; so for most of it the thread was not running. The frame took 15.8 ms and was not a hitch. Session 7's finals had one of 6.18 ms. The benchmark does not tell a stop of the JVM from a lock or the system, and the render thread touches no file. From the full store the workers meshed 22,615 times against 21,473 to 21,707, and the LOD took one more block of Metal memory, 136 MB against 128.

### What this session did not do

- Chunks still waiting for their light when the world is left are not kept, as before (one log line gives their number).
- A chunk captured again is written again, even when nothing changed.
- The RAM and disk caps, a whole horizon, and the rest of world and dimension change are later sessions'.
