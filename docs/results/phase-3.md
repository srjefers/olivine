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

## Session 2, 2026-12-17: the caps on RAM and disk

The LOD reads land from its files as it needs it, keeps what fits under a RAM cap of 512 MB, and keeps a world's files under a disk cap of 2 GB. Over a whole horizon of 4,096 blocks the view is complete 5.6 to 6.1 seconds after joining, and the land drawn is the same at a cap of 48 MB, 512 MB and 4 GB. Five steps, 8 to 12, and one change to the benchmark on `jefers/phase-3-persistence`; steps 11 and 12 came from the disk cap's plays.

### How it works

- **At open** the I/O thread reads only the files' headers. The renderer gets the list of sections there, nearest first, and takes 256 a frame; each becomes a section that lacks its mesh. 17,520 sections were listed in 83 to 106 ms.
- **A mesh** needs its section and the four beside it whole in memory, since its side faces look across their edges. Those that are not are read first and the mesh waits for them, 32 meshes at most; the rest wait their turn. A section the files do not hold, and where nothing was captured, is answered as having no land, so the renderer does not ask for it again.
- **The store** keeps sections of one level each, in the order of use, and lets go of the oldest while the LOD's RAM is over the cap. Nothing is pinned: a section read again has the chunks still waiting to be written laid over it.
- **What the cap counts:** the store's columns, the chunks waiting to be written, land read and not yet stored, the list of what the files hold on both sides (16 bytes a section on the I/O thread, 200 for a section's node in the renderer, estimated), and the workers' quad lists and grids. It does not count the meshes on their way to the GPU, the I/O thread's buffers for one section, the region files' headers kept open (64 files at most, 1 KB each), the Metal memory, which has its own cap, or the native library. A chunk waiting to be written is also in the store and counted twice, so the figure errs high by the bytes waiting.
- **Reads come before writes**, unless the chunks waiting pile up to an eighth of their limit; a write serves reads between its sections. The limit is half the RAM cap. A captured chunk leaves memory only once it is on disk; past the limit, when the disk cannot keep up, a chunk is kept in memory only, with one log line.
- **The disk cap** counts a world's files, all its dimensions together, when the world is opened and after each write. Over it, files are deleted until they take 90%: level 0 first, the file written longest ago first, then level 1 and so on, so the coarse land of the horizon goes last. A chunk seen again is written again, so a file's time says when its land was last visited; that is why rewriting an unchanged chunk is kept. A file written in the last two minutes, or one within 1,024 blocks of where the player was when the world was opened, goes only when nothing else is left (step 12). A deleted file's sections are answered as having no land, and the section above is drawn in their place.
- **On the heap.** The store stays on the Java heap. The mesher reads the columns as Java arrays; off the heap they would be copied back for every mesh. With the cap the heap holds what the cap allows (assumed, DESIGN.md).

### The test land

`bench/FillHorizon.java` reads a store, finds the largest rectangle of chunks that has every level, and fills a circle of 4,096 blocks around the world's origin with copies of it, mirrored every other time so that their edges meet. The source was the store of session 1's flights: 1,260 chunks, x −30 to 29 and z −47 to −27. The land is in `run/bench/horizon/` on the dev Mac, which Git ignores and no play writes into; each play used a clone of it made with `cp -Rc`, given with `-Polivine.lodDir`. Copies of one place do not look like a world: the land the game captures around the player is the seed's own, and where it meets the copies a wall shows, as at the edge of any captured land.

| What | Figure |
|---|---|
| Chunks in the circle, sections, files | 205,892 chunks, 17,520 sections, 308 files |
| Bytes on disk | 674,273,775, 643 MB: 3.27 KB a chunk, the files new and without unused bytes. By level 0 to 4: 430.6, 178.2, 54.5, 10.0 and 1.0 MB. Before compression 2,651 MB |
| Making it | 5.5 s with 12 threads, by the program |

Session 1 worked out 785 MB for a whole circle at 3.8 KB a chunk. The copies are of one wooded place, so real land may weigh more or less.

### Figures

Measured unless marked. The scene `horizon` joins the world where the route starts, takes a picture there, turns west at the same place, takes a picture without the spyglass and through it, and stands still for a minute. The runs are `20261217-021536-lod-s2hf-d1`, `022152-lod-s2hf-d2`, `021741-lod-s2hf-r48` and `021947-lod-s2hf-r4096`, on the final code but for step 12, which acts only at the disk cap.

| What | Default cap, 512 MB | 48 MB | 4,096 MB |
|---|---|---|---|
| The view complete after entering | 5,772 and 5,664 ms | 6,064 ms | 5,602 ms |
| Sections asked of the I/O thread for it | 4,928 and 4,849; 178 of the first were in no file | 14,927 | 4,538 |
| Sections meshed, drawn | 3,457, 259 | 3,452, 259 | 3,454, 259 |
| RAM counted at the end | 512 MB, the store 507 MB | 42.7 MB, the store 38.1 MB | 901 MB, nothing let go of |
| Sections let go of | 2,214, 499 MB | 14,712, 3,060 MB | 0 |
| Reading a section on the I/O thread | 447 µs on average, 4,750 sections in 2.1 s | 341 µs | |
| From asking for a mesh to having it, while joining | 2.84 s on average, 5.24 s at most, 4,067 asks | 2.91 s, 5.19 s | |
| Standing still for a minute | nothing read, let go of or meshed | the same | the same |
| The first 30 s in the world | 6 and 5 frames over 16.7 ms, the longest 24.0 and 23.3 ms; the LOD's longest frame on the render thread 0.91 and 1.05 ms | 8, 25.3 ms; 1.20 ms | 11, 31.9 ms; 18.2 ms |

The same scene from an empty store, `20261217-025020-lod-s2h-empty`: complete 2,237 ms after entering, and in the first 30 s 5 frames over 16.7 ms, the longest 42.7 ms, the LOD's longest 0.69 ms. So joining a whole horizon adds no late frame that joining an empty store lacks.

The time from asking for a mesh to having it is taken over the whole play, so it is the join's: thousands of sections are asked for at once and answered nearest first. The longest frame of the LOD's at 4,096 MB, 18.2 ms on the render thread, was seen once and not followed; at that cap the heap holds 900 MB of columns, and a pause of the collector is a guess. In the earlier plays of the same scene the LOD's longest frame in the first 30 s was 0.9 to 8.3 ms, at any cap.

A play in the debug build (`20261217-024814-lod-s2h-dbg`) logs each wait of 250 ms or more for the view to be complete again. Joining: 5,719 ms, with 4,769 sections read, 4,140 meshes made and 2,014 sections let go of. Turning west and raising the spyglass on land out to 4,096 blocks logged no wait: at the default VRAM cap the spyglass asks for no finer meshes, which is why far land is coarser through it (below). At 8,192 MB every section of the circle is meshed while joining, in 17.3 s, and the spyglass then needs nothing either. The debug build logged one long frame of the LOD's, 7.8 ms, the first in the world, before any of the parts it times.

### Flights

With the benchmark's defaults, on the final code but for step 12: two flights from an empty store and two over a whole horizon, each on its own clone. All four were clean, at 120 frames per second. Lowest to highest, beside session 1's finals `20261217-010650`, `011041` and `011433-lod-p3final`:

| Measure | From an empty store | Session 1 | Over a whole horizon |
|---|---|---|---|
| Frame time, median and p99 | 8.226 to 8.246, 9.488 to 9.489 ms | 8.247 to 8.255, 9.493 to 9.502 ms | 8.292, 9.523 to 9.525 ms |
| Hitches | 0, 0 | 1, 0, 0 | 10, 12 |
| The LOD on the render thread, median | 0.059 to 0.060 ms | 0.058 to 0.059 ms | 0.134 to 0.137 ms |
| The pass on the GPU, median and p99 | 1.754 to 1.773, 2.16 to 2.44 ms | 1.757 to 1.771, 2.11 to 2.27 ms | 2.587 to 2.741, 4.54 to 4.62 ms |
| Quads drawn a frame, mean | 0.62 million | 0.62 million | 1.74 million |
| The RAM the LOD counts | 105 to 110 MB | | 508 to 512 MB, the store 503 to 507 |
| Sections read and let go of, measured part | none | | 26 a second each; 100 meshes a second against 80 |
| The Java heap, used and committed | 0.90 to 2.57 GB; 2.34 to 2.79 GB | | 1.40 to 3.95 GB; 3.31 to 4.10 GB |
| Metal memory | 791 MB | 791 MB | 1,303 MB |
| The process's footprint, peak | 4,970 and 4,986 MB | 4,745 to 4,859 MB | 7,032 and 7,061 MB |
| The first 30 s in the world | 3 and 4 frames over 16.7 ms, the longest 111 and 116 ms; the LOD's longest 5.0 and 8.8 ms | 3 to 6, 29 to 60 ms; 0.6 to 6.5 ms | 4 and 8, 121 and 32 ms; 4.9 and 4.1 ms |

The runs are `20261217-022614` and `023358-lod-s2e`, and `023006` and `023749-lod-s2fh`. From an empty store a flight costs what session 1's did; its land is listed as there being none, and the 996 sections a flight's capture asks for are answered from the chunks waiting to be written. Over a whole horizon the route sees land out to 4,096 blocks in every direction: the walk draws 265 sections a frame against 104, the VRAM cap holds 3,316 meshes, and as the camera goes round the cap drops far meshes and asks for them again, whose land the RAM cap has let go of. The view is never complete in the lap, which flies at twice the speed; during the measured part each read is about 450 µs of the I/O thread. Of the 22 hitches, 10 had the LOD's pass at 7 to 10.5 ms on the GPU, and 12 the driver's submit at 17 to 30 ms while the GPU was busy for 2.2 to 7.4. Joining the whole horizon had no more late frames than joining an empty store.

The same flight at a RAM cap of 48 MB (`20261217-024141-lod-s2fh-r48`), clean: the LOD counted 44 to 49 MB, and read and let go of 63 sections a second against 26, 7,561 in the measured part, 316 µs each. It cost the same on the render thread, 0.135 ms, and on the GPU, 2.607 ms, and nothing waited: no captured chunk was dropped. It had 5 hitches, each with the pass at 8.3 to 9.8 ms on the GPU, and none of the other kind. Its heap stayed at 0.78 to 1.67 GB used and 1.70 to 1.82 GB committed, and its footprint peaked at 4,770 MB, against 7,032 and 7,061 at the default cap. So over a whole horizon the default cap's 512 MB of columns made the process take about 2.3 GB more, most of it heap the collector committed and did not give back. Most of the hitches whose time is all in the driver's submit are pauses of the collector, which hold the render thread as it comes back from the driver: in 10 of those 12 frames the heap's used bytes fall by 0.45 to 2.2 GB (read after the session, from the same runs).

### The picture does not depend on the RAM cap

Pixels that differ, counted with `bench/diff_shots.py` over the whole frame of 4,096,000 pixels and over the rows from 800 down, below the clouds and the far horizon:

| Pair | Starting view | West | West, through the spyglass | West, after a minute |
|---|---|---|---|---|
| Default against default, two plays | 701; 0 | 1,734; 0 | 0; 0 | 1,354; 77 |
| Default against 4,096 MB | 314 to 1,005; 0 | 855 to 2,560; 0 | 0; 0 | 570 to 1,896; 13 to 70 |
| Default against 48 MB | 1,758 to 2,445; 101 | 5,303 to 7,007; 17 | 0; 0 | 2,875 to 4,126; 48 to 69 |

Through the spyglass nothing moves, neither clouds nor water, and the three caps give the same picture to the pixel. The 48 MB play differs a little more in the whole frame: a script outside the repository placed those pixels in the band of far clouds just above the horizon, which its later stops met a few seconds later in the game's time, and the 101 below row 800 in the game's own terrain near the camera.

The first plays of this scene did differ: at 48 MB the land the game had captured around the player was gone, and the files' land was drawn there. The chunks waiting to be written were then limited to an eighth of the RAM cap, 6 MB, and the 171 past it were dropped from the writes and let go of under the cap (`20261217-020122-lod-s2h-r48`: 87,867 pixels differ in the west view). Since then they are written as soon as they take a sixteenth of the cap, and dropped only past half of it; the same play dropped none (`021057-lod-s2h-r48b`, `021741-lod-s2hf-r48`).

### The VRAM cap over a whole horizon

At the default of 768 MB the LOD holds 3,440 to 3,457 meshes, 581 MB of them in 74 blocks of 8 MB, out of 2,600 MB that the cap ranks for a whole horizon; 192 MB of those are needed by the plain view. With a cap of 8,192 MB every section of the circle is meshed: 17,520 meshes, 135 million quads, 2,067 MB of meshes in 259 blocks, and the device's figure for the process 2,735 MB against 1,255 MB at the default; the view was complete 17.3 s after entering, with 19,960 sections asked (`20261217-022358-lod-s2hf-v8192`).

In a plain view the default cap draws nothing coarser: below row 800 the pictures differ by 20 to 263 pixels, and above it by clouds, which a crop of the horizon shows the same. Through the spyglass it does: 570,473 pixels differ, the mountains 4,000 blocks away drawn in columns 4 to 8 blocks wide at 768 MB and block by block at 8,192. Session 6 worked out both; they are measured now.

### The disk cap

`20261217-021331-lod-s2h-disk620`, on a clone in which the 42 level-0 files from x −2,560 to 1,023 and z −1,536 to 1,535 were made a day older than the rest, with a cap of 620 MB: at open, "took 643 MB, over the disk cap of 620 MB; 42 files deleted, [42, 0, 0, 0, 0] of each level", 557 MB left. The view was complete 5.7 s after entering with 4 sections answered as having no land, and nothing was asked again in the minute standing still.

Those files held the land around the player too, which the order of deletion keeps for last in a real world, since it is the land visited last. With them gone, the land past the game's terrain to the west is drawn at level 1, in columns 2 blocks wide, out to 512 blocks, where level 1 is drawn anyway; the walls where captured land met the copies went with it; and at the left edge of the starting view there is a trench with no land, through which the cut side of the level 1 land behind it shows: level 0 has only the chunks the game has loaded there, and is drawn in place of level 1, which has them all. Found in the review after the session; session 3 closes it. Step 12 keeps the files near the player for last for that reason.

With step 12, `20261217-024609-lod-s2h-disk622`, on a clone in which the 42 level-0 files from x −4,096 to −513 and z −1,536 to 1,535 were made a day older, with a cap of 622 MB: 43 files deleted, all of level 0. 38 of the aged ones went, and 4 of them were spared as near the player: where the player stood when the world was opened, before the scene moved the camera, was within 1,024 blocks of them. 5 others went in their place. The view was complete 5.4 s after entering. The pictures are those of the default cap: 0 pixels differ through the spyglass, and 0 to 29 below row 800 in the plain views. Land of level 0 farther than 1,024 blocks is not drawn in these views, plain or through the spyglass at the default VRAM cap, so its loss shows only once the player goes back there: within 512 blocks of the camera that land is then drawn in columns 2 blocks wide, as in the first play's pictures, until the game loads its chunks again within the render distance.

The pictures, at the game's size, are in `run/screenshots/` on the dev Mac: `lod-s2hf-d1-view.png`, `-west.png` and `-zoom-west.png` for a whole horizon with the default caps; `lod-s2hf-r48-*.png` for the same at a RAM cap of 48 MB; `lod-s2hf-v8192-zoom-west.png` for the spyglass at a VRAM cap of 8,192 MB; `lod-s2h-disk620-*.png` for land dropped around the player; `lod-s2h-disk622-*.png` for land dropped far from it.

### Found while building, and in the reading of the whole change

- The chain of meshes waiting their turn stopped when a mesh went on without waiting for land: 1,217 were left waiting in the first play of the scene, and the view was never complete. Each mesh made now lets one go.
- At 48 MB captured land was lost, as above: chunks waiting to be written were dropped at an eighth of the cap.
- A mesh made for the old world could enter the sets of meshes that wait after a world change had emptied them, and the LOD would then never be idle; a read whose answer came for the old world could take the new world's entry. Both now check the world's generation under the sets' lock.
- A read that threw an unchecked exception was never answered, and its mesh would have waited for ever. Every read is now answered, with no land when it fails.
- Sections let go of were counted without their chunks' bytes in the log's figure; the cap itself counted them right.
- At the disk cap, a quarter whose land was in a deleted file held the view incomplete for ever, so each stop of a scene waited out its 90 s (`20261217-020956-lod-s2h-disk620`, stopped). Step 11.
- While joining, the longest wait for a mesh, 5.2 to 5.3 s, is past the renderer's timeout of 600 frames, 5 s at 120 frames a second; such a mesh is asked for again 120 frames later. Not changed.

The reading found no queue without a bound: the reads asked are kept once each in a set, the meshes waiting their turn are a set of sections, and the I/O thread stops reading while 64 loads wait for the workers.

### What this session did not do

- No play forced a full disk, a file that cannot be written or a failed copy with the new code; step 9 was read and built, not forced.
- The disk cap acted only when a world was opened; no play passed it during a write.
- Nothing was played on a server or with nothing written.
- The 30-minute loop, the process's memory against the LOD off, and the polish of world and dimension change are sessions 3 and 4's.

## Session 3, 2026-12-17: what the review found, and changes of world

What the review of session 2's code found is fixed, and a change of world takes no lock of a worker's. Steps 13 to 22 and three changes to the benchmark on `jefers/phase-3-persistence`. Measured unless marked.

### What the review found

- **The trench (steps 13 and 20).** Each mesh now says how many chunks its section had, and a section above level 0 how many each quarter had. A section is split only where the mesh below has at least as many chunks as the section counted in that quarter; otherwise it is drawn whole. That is not a late mesh, so it does not hold the view incomplete. The first flight with step 13 alone (`20261217-032324-lod-s3e`, clean) drew coarse land near the camera in 113 of its recorded frames and in 5,995 frames of the play, against none and 418 to 427 in session 2's: while land is captured the finer mesh is often behind by chunks the game has just loaded, inside its own terrain, where nothing of the LOD is drawn, since a mesh of level 0 can wait for reads of empty files. So since step 20 a finer mesh with fewer chunks stops standing in only once the coarser mesh has been there 240 frames, 2 s at 120 frames a second; the coarser mesh is made again as chunks come, so while land is captured it stays younger than that. Where the disk cap left level 0 short, the trench then shows for those 2 s after the coarser mesh comes, and closes while the player stands still. Step 21, below, replaced this rule. `-Polivine.debug.anyCount=true` brings back the old rule, for pictures. On clones of the whole horizon without the 42 level-0 files that `20261217-021331-lod-s2h-disk620` lost, the scene `horizon` with the old rule and with the new: `run/screenshots/lod-s3-a1-before-view.png` has the trench at its left edge, as session 2's picture did, and `lod-s3-a1-after-view.png` has level 1 land there, water and grass, and a rock to the right that the old rule also left out. From 300 blocks up over the start, looking down to the west where the trench is widest, `lod-s3-a1-top-before-view.png` shows its cut sides and `lod-s3-a1-top-after-view.png` the land, with two thin walls left where the land the game captured meets the copies, as at the edge of any captured land. The runs are `20261217-030501-lod-s3-a1-before`, `030706-lod-s3-a1-after`, `030911-lod-s3-a1-top-before` and `030932-lod-s3-a1-top-after`, with step 13; the view was complete 5.2 to 5.7 s after entering in each. With step 20, `lod-s3-a1-after2-view.png` and `lod-s3-a1-top-after2-view.png` (`20261217-033101-lod-s3-a1-after2`, `033039-lod-s3-a1-top-after2`) show the same land as with step 13. The new scene `look` takes one picture from `-Polivine.bench.pose`.
- **Locks in the frame (step 14).** The frame's check that the LOD is idle, the count of sections let go of and the benchmark's RAM columns took the store's lock or the lock of the meshes waiting for land. The store and those sets now publish their figures in volatile fields, written under their locks, and the render thread reads only those. `LodStore`'s comment says so again, and is true.
- **The RAM over the cap (step 15).** The store lets go of sections until the LOD's RAM is a margin under the cap, 1/128 of it and at least 2 MB, for the renderer's list of land, which grows a part each frame. Land the I/O thread has read, and a worker's buffers that grew, are counted before the store takes them, so they now make the store trim at once.
- **Small ones (step 16).** A region file's name takes nine digits at most, so a stray name is not taken; a folder that cannot be read or a file gone during a walk is passed over; a file that cannot be deleted costs only itself (step 22, below, answers what that left open); closing the oldest open file blames that file. None of these was forced in a play.

### A change of world

**On the render thread (step 17).** The old world's requests for meshes, its sets of meshes waiting for land and its store are put aside whole and new ones put in their place, so nothing is emptied under a lock a worker can hold; what a worker still does for the old world is refused by its generation. The store's land for the debug check of the files is taken on the I/O thread. Chunks that unload while they wait for their light are copied within the frame's budget, and those past it are not kept. A worker no longer keeps the last chunk's light layers, and a mesh clears its grid when its section has no land (finding H). The log gives each change's time:

| Change, a whole horizon held | Render thread | Of it, the renderer letting go of its meshes |
|---|---|---|
| Overworld to the End, the Nether or the title | 0.97 to 1.58 ms | 0.95 to 1.43 ms, for 3,445 to 3,743 meshes, and for 372 one second after joining, with the 17,520 sections of the files' list known |
| Into a world, or from a world without meshes | 0.04 to 0.84 ms | under 0.1 ms; opening the files is up to 0.8 ms of it |

Putting the old work aside took 5 to 83 µs. The renderer's part grows with the sections it knows and the meshes it holds, which the files' list and the VRAM cap bound; it was not made smaller.

**What a change costs the player.** The scene `change` goes from where the route starts to the End and back, to the Nether and back, and out to the title and in again, with a picture after each once all is drawn. A stop that changes the world starts a count of its frames until the next such stop. Two plays over a clone of the whole horizon and two with the LOD off, frames over 16.7 ms and the longest:

| Change | With the LOD | Without it |
|---|---|---|
| Joining after a restart, first 30 s | 9, 28.4 ms; 6, 120.3 ms | 4, 31.4 ms; 4, 38.4 ms |
| To the End, 20 s | 2, 21.9 ms; 0, 15.1 ms | 0, 16.0 ms; 1, 21.9 ms |
| Back from the End | 1, 23.7 ms; 1, 28.9 ms | 0, 12.5 ms; 1, 21.7 ms |
| To the Nether | 2, 25.2 ms; 1, 20.4 ms | 1, 21.3 ms; 1, 28.8 ms |
| Back from the Nether | 2, 18.4 ms; 1, 18.6 ms | 1, 26.1 ms; 1, 24.2 ms |
| Out to the title and in again, 24 s | 334, 182 ms | 461, 187 ms |

The runs are `20261217-031249-lod-s3-change`, `031908-lod-s3-change2`, `031459-baseline` and `032118-baseline`; the first pair has no line for the title, which the count then missed. Back in the Overworld the horizon was complete 4.6 to 4.7 s after arriving from the End, 5.9 to 6.0 s from the Nether and 4.7 to 4.8 s after entering from the title, and 5.6 to 5.7 s after joining; the End, with no land kept, at once. Over a change, the LOD adds no late frame that the game alone does not have, give or take one, in either direction. Joining after a restart it adds 2 to 5 frames over 16.7 ms in the first 30 s, while it reads about 4,800 sections: the LOD's longest frame on the render thread there was 3.4 and 3.6 ms, and what the rest of those frames is made of the counts do not say. The longest, 120 ms, is the first frame in the world, which session 2 already saw in flights from an empty store. The title screen's frames are late with the LOD and without it.

**Leaving in the middle (step 18).** The scene `hops` (`20261217-031745-lod-s3-hops`) goes to the End and back one second after joining a whole horizon, while it is being read; then makes four changes in one tick, End and Overworld twice; then leaves and enters again. Every change was answered, the view was complete 4.5, 4.3 and 4.7 s after each return, and at the title the log said: no mesh, build or load waiting, no mesh waiting for land or its turn, none asked for and not come, the store empty and nothing waiting to be written. The RAM counted was then 1,331 KB, of which 273 KB was the closed world's list of land, still counted: step 18 counts only the worlds still open, and the next play counted 1,058 KB, the workers' buffers alone (`031908-lod-s3-change2`). No End block is in the Overworld's files after these plays, and the End's files hold 82 sections with no land; the Nether is never captured. A write running and the files being listed were not caught in the act: with nothing queued, the I/O thread closed each world in 0 to 3 ms.

**The I/O thread's order (B3), chunks waiting for their light (B5) and an unlit copy (B6)** were not changed. No play had a change with chunks waiting to be built: every close took 0 to 3 ms, so the new world's files were listed at once. No play left a world with chunks waiting for their light; the log now gives that number, and how many chunks were copied, or not, as they unloaded. All three are under "Open" in STATUS.md.

### Flights

On the final code, with the benchmark's defaults, beside session 2's: two from an empty store and one over a clone of the whole horizon. All clean, at 120 frames per second.

| Measure | From an empty store | Session 2 | Over a whole horizon | Session 2 |
|---|---|---|---|---|
| Frame time, median and p99 | 8.245 to 8.251, 9.487 to 9.494 ms | 8.226 to 8.246, 9.488 to 9.489 ms | 8.296, 9.519 ms | 8.292, 9.523 to 9.525 ms |
| Hitches | 1, 1 | 0, 0 | 8 | 10, 12 |
| The LOD on the render thread, median | 0.059 to 0.060 ms | 0.059 to 0.060 ms | 0.139 ms | 0.134 to 0.137 ms |
| The pass on the GPU, median | 1.752 to 1.775 ms | 1.754 to 1.773 ms | 2.945 ms | 2.587 to 2.741 ms |
| The RAM counted, largest in any recorded frame | 110.0 and 110.1 MB | 110.0 MB | 508.0 MB, under the cap of 512 | 512.7 MB |
| Recorded frames with a section held back, or coarse land near the camera | none, none | none, none | none, none | none, none |
| Frames of the play with one held back; with coarse land near | 547 and 541; 509 and 450 | 445 and 492; 418 and 427 | 655; 578 | 703 and 760; 624 and 700 |

The runs are `20261217-033306` and `033657-lod-s3e`, and `034049-lod-s3fh`; session 2's are `022614` and `023358-lod-s2e`, and `023006` and `023749-lod-s2fh`. The counts of the play are those of the lap before the measured part, where land is new; there they are a little higher than session 2's, and whether that is step 20 or the spread of the lap, two flights cannot tell. With step 13 alone the flight `032324-lod-s3e` had coarse land near the camera in 113 recorded frames and 5,995 of the play, which step 20 answers. `032715-lod-s3e` was stopped in the middle to make step 20, and does not count. Over the whole horizon the pass's GPU time is higher than session 2's, 2.945 ms against 2.587 to 2.741, with the GPU paced at its lowest clock, where one flight differs from the next by that much; the render thread's 0.139 ms is within 0.002 ms of session 2's highest. The RAM counted stayed under the cap in every frame of all three flights.

### After the review: steps 21 and 22

The session that directs the phase read this session's code and found two faults.

- **The trench while the player moves (step 21).** Step 20 counted the age of the coarser mesh, and each chunk captured in that section makes its mesh again, so in a flight the age seldom got to 240 frames. The pictures above were taken standing still and could not show it. Over a clone of the whole horizon without its level 0 files, step 20's rule would have drawn a finer mesh short of chunks in 15,758 of the 16,792 frames counted while recording; a trial counted that beside the new rule in the same flight, `20261217-035236-lod-s3t-h0`, and was taken out before the commit. Now a section that was drawn whole is split only when every quarter with land has all its chunks at the level below, and one that is split stays split while a finer mesh is short for up to 600 frames in a row, 5 s at 120 frames a second. In that flight no frame drew a short mesh, and level 1 was drawn near the camera in every frame, as it must be with no level 0 in the files. The limit is more than four times the longest run in a flight from an empty store, 131 frames (`20261217-035628-lod-s3t-e`). That flight kept a short mesh in 221 of the frames counted while recording and had none with a section held back or with coarse land near the camera; in the lap before it, 455 frames had one held back and 574 coarse land near the camera, against 541 to 547 and 450 to 509 in the table above. One flight cannot tell whether the 574 is the rule or the spread of the lap. It had no hitch, 0.0595 ms on the render thread and 1.791 ms of the pass. Moving over such land was checked by these counts, not by pictures. The log and the CSV header now carry `frames_short_kept_split` and `longest_short_run`.
- **Another world's file that cannot be deleted (step 22).** Since step 16 such a file was passed over and this world's identity written over the other's, so the other world's land would have been read as this one's from then on. Now `world.txt` is left as it was, and this world's land is neither read nor kept in that play; the next play tries again. Forced once, with one file of a clone locked and the seed in its `world.txt` changed (`20261217-040020-lod-s3-id`): the log names the file, nothing was read, `world.txt` still held the other seed, and the other 307 files were deleted.

## Session 4, 2026-12-17: the RAM cap, joining, the loop, and the judgement

The RAM cap is 128 MB now. Joining a whole horizon is measured against the game alone, the 30-minute loop is flown over a whole horizon with both caps at work, and each exit criterion of the phase is judged with its figure. One step and one change to the benchmark on `jefers/phase-3-persistence`. Measured unless marked.

### How large the RAM cap should be

Flights over a clone of the whole horizon, with the benchmark's 4 GB of heap, one at 128 MB and one at 256 MB, beside session 2 and 3's. Hitches are frames over twice the median in the measured 2 minutes; a hitch "with a collection" is one in which the heap's used bytes fall by more than 60 MB (`gc.py`'s rule), and in the flight at 256 MB also the collectors' own count, which picks the same hitch.

| RAM cap | Hitches | With a collection | Longest frame with a collection | Heap after a collection | Heap committed, peak | Footprint, peak | Sections read a second | Runs |
|---|---|---|---|---|---|---|---|---|
| 48 MB | 5 | 0 | 14.1 ms | 769 to 863 MB | 1,822 MB | 4,770 MB | 63.4 | `20261217-024141-lod-s2fh-r48` |
| 128 MB | 3 | 0 | 16.3 ms | 913 to 1,110 MB | 3,104 MB | 6,088 MB | 30.4 | `20261217-040333-lod-s4fh-r128` |
| 256 MB | 2 | 1, of 13 ms by the collector | 19.5 ms | 1,111 to 1,299 MB | 3,652 MB | 6,608 MB | 26.9 | `20261217-040725-lod-s4fh-r256` |
| 512 MB | 10, 12 and 8 | 3, 7 and 4 | 20.8 to 25.5 ms | 1,384 to 3,491 MB | 4,034 to 4,096 MB | 7,031 to 7,104 MB | 26.3 to 26.4 | `20261217-023006` and `023749-lod-s2fh`, `034049-lod-s3fh` |

The hitches without a collection are the GPU's: the LOD's pass took 7 to 10.5 ms of GPU time in them at the paced clock, as in session 2. At every cap the RAM counted stayed under it (49.4, 126.0, 254.1 and 508.0 to 512.7 MB at most; session 2's 512.7 was before step 15), the chunks waiting to be written took 4.5 MB at most, no captured chunk was dropped, and a mesh came 1.13 to 1.24 s after it was asked for on average and 5.2 to 5.3 s at most, the joining included. The LOD took 0.134 to 0.140 ms of the render thread and its pass 2.59 to 2.95 ms of GPU time at the median at every cap.

So the cap does not change what is drawn or how soon, and what it does change is the heap: the larger the cap, the more heap the collector keeps committed and goes through, and from 256 MB its pauses become late frames. 128 MB is chosen: no late frame of the collector's, 1 GB less of the process than at 512 MB, and 15% more reads than at 512 MB, on the I/O thread. The process still takes 1.3 GB more than at 48 MB, most of it heap the collector commits; what that is worth is in "What memory the process takes" below. One flight at each cap: a hitch more or less is within what one flight differs from the next.

### What joining costs

The scene `join` enters the world without the lap, stands where the route starts and ends 32 s after the chunks there settle; the log gives each frame over 16.7 ms of the first 30 s, with the render thread's CPU time, the LOD's part and the collections that ended in it, read from the JVM's own beans every frame. Reading them took 1.9 to 2.0 µs a frame on average, 0.35 to 0.45 ms once, at the first read. Four plays over a clone of the whole horizon at the RAM cap of 128 MB and four with the LOD off, in turns, all in one queue:

| Late frames in the first 30 s | With the LOD | Without it |
|---|---|---|
| In each play | 5, 5, 6, 5 | 4, 5, 4, 5 |
| The first frames in the world, within 0.3 s, with 3.8 to 106 ms of the render thread's CPU | 7 | 7 |
| With a collection, of 5 to 20 ms by the collectors | 6 | 8 |
| At 15.0 s | 4 | 3 |
| With the render thread busy for 0.7 to 1.8 ms and no collection, at 9.6, 18.2, 19.5 and 29.5 s | 4 | 0 |
| All | 21 | 18 |

The runs are `20261217-041151`, `041329`, `041505` and `041641-lod-s4join`, and `041242`, `041418`, `041554` and `041730-baseline`. The view was complete 5.5 to 5.9 s after entering. So joining a whole horizon adds 0 to 2 late frames to the game's own 4 or 5, 0.75 a play on average. The collector ran more often with the LOD, 27 to 43 times in the 30 s against 12 to 20, but its pauses were no longer, and they made no more late frames. The first frame took 23 to 123 ms with the LOD and 24 to 109 without it. The frame at 15.0 s comes without the LOD too, so it is the game's.

What the LOD adds is the last row. In those frames the render thread used little CPU and the LOD 0.13 to 0.37 ms of it, so the thread waited on something else; the scene does not time the GPU, but the flights over the whole horizon had the same frames, with the LOD's pass taking 8 to 10 ms of GPU time at the paced clock (`040333-lod-s4fh-r128`, all three of its hitches). Worked out, not measured: they are the pass drawing 1.7 million quads at the GPU's lowest clock, and what would take them away is a pass that draws fewer quads over a whole horizon, or a GPU clock that does not drop to its lowest step while the pass is that large. Session 3's 9 and 6 frames against 4 and 4 came from plays that went to the End 13 s after joining, which these did not.

### The loop

`20261217-042126-lod-s4loop`, at `aff58ca`, the code of step 23, with `bench/bench.sh run lod-s4loop -Polivine.debug.ramCap=64 -Polivine.debug.diskCap=648 -Polivine.bench.seconds=1800` over a clone of the whole horizon, on mains power with the screen unlocked and nobody at the Mac: the lap, 20 s of warm-up, then 30 minutes and 215,893 frames recorded, clean. The caps:

- **RAM: 64 MB,** half the new default.
- **Disk: 648 MB,** 5 MB above the clone's 643 MB. Half the default, 1 GB, would never act over a whole horizon. Six level-0 files under the west half of the route, more than 1,024 blocks from where the route starts, were made a day older, as session 2 did, so that the cap would take land the loop draws before the far land it never draws at level 0. (It did not: the aged files it took lie behind the camera, below.)

A program outside the game summed the files' sizes every 15 s, 127 samples. By stretches of 5 minutes; the times are medians:

| Minutes | Late frames | Of them the collector's | Collections | Heap after a collection | Heap committed | Footprint | LOD on the render thread | Pass on the GPU | RAM counted, most | Files, the CSV's figure |
|---|---|---|---|---|---|---|---|---|---|---|
| 0 to 5 | 6 | 0 | 225 | 824 to 1,009 MB | to 2,548 MB | 4,891 to 5,535 MB | 0.1371 ms | 2.80 ms | 62.1 MB | 596 to 604 MB |
| 5 to 10 | 7 | 0 | 171 | 872 to 1,047 | to 2,740 | 5,357 to 5,776 | 0.1376 | 2.59 | 62.1 | 596 to 604 |
| 10 to 15 | 12 | 0 | 169 | 884 to 1,090 | to 2,812 | 5,531 to 5,850 | 0.1373 | 2.63 | 62.0 | 593 to 605 |
| 15 to 20 | 10 | 0 | 161 | 894 to 1,139 | to 2,822 | 5,611 to 5,879 | 0.1373 | 2.57 | 62.0 | 596 to 605 |
| 20 to 25 | 12 | 0 | 160 | 893 to 1,058 | to 2,822 | 5,577 to 5,879 | 0.1376 | 2.86 | 62.2 | 597 to 605 |
| 25 to 30 | 17 | 2 | 155 | 884 to 1,041 | to 2,824 | 5,622 to 5,883 | 0.1379 | 2.64 | 62.8 | 594 to 607 |

- **The RAM cap held.** The RAM counted was at most 62.78 MB, under 64, in every one of the CSV's 218,289 frames.
- **The disk cap acted once, during a write.** 7 s after joining, in the lap, the files took 650 MB after a write, and the I/O thread deleted 37 level-0 files, 67 MB, down to 582 MB: two of the six aged files, `l0.-3.-1` and `l0.-3.0`, 384 blocks west of the route's west end; the other four lie within 1,024 blocks of the origin, which the cap took as the player's place at opening (below); and 35 far files, which share one age and went in the order the folder listed them. After that the files stayed between 593 and 607 MB in the CSV's figure and between 587 and 606 MB in the samples outside, so the cap did not act again: it deletes down to 90%, 583 MB, and a loop over the same land grows its files by a few MB at most, which the copy without unused bytes takes back. Before the deletion the samples read at most 646 MB, and no recorded frame or sample was over the cap. Nothing else was deleted: the files at the end are those at the start less the 37, and the log has no damaged section, no chunk dropped from the writes and no write skipped; 106,760 chunks were written in 392 writes.
- **No short mesh stood in for whole land.** `frames_short_kept_split` and `longest_short_run` are 0 in the recorded frames and in the whole play: that says nothing of the land the cap deleted. Worked out after the session from the route and the view: the camera looks inwards, and none of the 37 files has land it ever sees within 512 blocks, where level 0 is drawn. What is drawn where level 0 is gone was flown in session 3, over a horizon without those files (`20261217-035236-lod-s3t-h0`). No section was held back and no coarse land was drawn near the camera in the recorded frames; in the lap 734 and 655 frames had one, as in the flights.
- **Nothing is dropped and read again without end.** Each lap read 6,892 to 6,944 sections and let go of as many, made 14,119 to 14,290 meshes, and dropped and asked again 2,620 to 2,644 meshes under the VRAM cap, with no trend from the first lap to the last; none refused, none answered with no land.
- **What grows, and only in the first 15 minutes.** The footprint went from 4,820 MB at the first recorded frame to a peak of 5,850 by minute 15, and its peak was 5,879 to 5,883 in each 5 minutes after that. Of the 1,030 MB it rose by minute 15, 938 are heap the collector committed, from 1,884 to 2,822 MB, and about 100 the rest; Metal stayed at 1,319 MB in every frame. The heap after a collection went from 874 MB at the median in the first lap to 904 to 959 in the others. The LOD's time on the render thread did not grow: 0.1366 to 0.1384 ms at the median in every lap, 0.142 ms on average and 0.222 at p99. The render thread's CPU was 0.80 ms in every stretch.
- **Late frames: 64 in 30 minutes, 2.1 a minute,** against 0.30 a minute with the LOD off in session 7's count, and 0.45 in the 20 minutes flown after the session. In 57 the LOD's pass took 6.9 to 10.6 ms on the GPU at the paced clock; 2 had a collection, of 14 ms and less; in 5 nothing the benchmark times was long. The longest was 32.3 ms. There were more in the second half, 39 against 25, with the pass's median time the same; whether the GPU's clock did it, the benchmark cannot tell. The collector ran 1,041 times, 4.0 s in all, at most 14 ms in a frame.
- **Capture** took 0.003 ms a frame, 0.053 ms at p99; one copy took 6.69 ms. The LOD's longest frame on the render thread was 7.54 ms, once.
- **Leaving.** At the end the world was left while the camera flew: 0 chunks waiting for their light, 6 copied as they unloaded since the game started.
- **Warnings.** The launcher counted one chunk more in the save after the run than before, as in phase 2's loop; nothing else. The log has no warning from Olivine and no error.

### What memory the process takes

The footprint is the process's own figure, which macOS counts with the Metal memory it has (assumed, TV); the heap is the JVM's committed bytes and Metal the device's figure, both read in the same frame, and the rest is what is left: the game's and the JVM's native memory, the native library and the threads. Peaks, in MB:

| | Footprint | Heap committed | Metal | Rest | Runs |
|---|---|---|---|---|---|
| The LOD off, flights | 4,230 to 4,357 | not recorded | not recorded | | session 7's `20261216-235851`, `20261217-000635` and `001418-baseline` |
| The LOD off, 20 minutes, its first recorded frame and its peak | 4,050 and 4,598 | 2,032 and 2,486 | not recorded | | `20261217-050022-baseline`, flown after the session |
| The LOD off, 30 s after joining | 2,763 to 3,098 | 762 to 1,136 | not recorded | | the `join` plays |
| The LOD on a whole horizon at 128 MB, 30 s after joining | 3,862 to 4,169 | 1,164 to 1,396 | 1,246 to 1,319 | | the `join` plays |
| The LOD, flights from an empty store | 4,975 and 4,986 | 2,750 and 2,768 | 790 | 1,416 and 1,445 | session 3's `033306` and `033657-lod-s3e` |
| The LOD on a whole horizon, flights at 128 MB | 6,088 | 3,104 | 1,303 | 1,680 | `040333-lod-s4fh-r128` |
| The same at 512 MB | 7,104 | 4,096 | 1,303 | 1,705 | `034049-lod-s3fh` |
| The loop at 64 MB, its first recorded frame and its peak | 4,820 and 5,882 | 1,884 and 2,822 | 1,319 | 1,617 and 1,741 | `20261217-042126-lod-s4loop` |

So the LOD on a whole horizon takes about 1.7 to 1.9 GB more of the process than the game alone in a flight, at the default caps: 6,088 MB against 4,230 to 4,357. Of that, Metal is about 610 MB, the LOD's blocks of meshes under the VRAM cap (1,303 MB against the 694 MB the device reads once the LOD has let go of its own, in every flight since phase 2, session 6); the heap is most of the rest, the collector keeping about 3.1 GB committed against about 2.2 GB for the game alone (worked out from the game's footprint less its Metal and a rest of 1.4 GB; read after the session in a flight with the LOD off, 2.3 to 2.4 GB in its first 5 minutes); and the rest grows by about 250 MB over a whole horizon against an empty store, which the benchmark does not split. Joining, the difference is about 1.0 GB. In the loop the footprint rose by about 1 GB in its first 15 minutes, 938 MB of it heap the collector committed, and did not grow after; Metal did not move. So nothing of the LOD's grows in 30 minutes over a whole horizon; the heap the collector keeps settles at about 2.8 GB there.

**With the LOD off, flown after the session.** `20261217-050022-baseline`: the same lap with nothing of Olivine's running, 20 minutes and 143,975 frames recorded, clean, on mains power with nobody at the Mac. Beside the loop at the same minutes, medians over 20 s, in MB:

| Minute | Footprint, LOD off | Footprint, the loop | Heap committed, LOD off | Heap committed, the loop |
|---|---|---|---|---|
| The first recorded frame | 4,050 | 4,820 | 2,032 | 1,884 |
| 5 | 4,512 | 5,579 | 2,446 | 2,588 |
| 10 | 4,538 | 5,770 | 2,472 | 2,740 |
| 15 | 4,534 | 5,838 | 2,474 | 2,812 |
| 19.5 | 4,544 | 5,871 | 2,486 | 2,822 |

So the game alone grows too, by about 0.5 GB, nearly all of it in the first 5 minutes and nearly all of it heap the collector commits: about half of the loop's rise is the game's own. At minute 19.5 the loop's process takes 1.3 GB more: 625 MB of it Metal (against the 694 MB the device reads without the LOD's blocks, from other flights), 336 MB committed heap, and about 370 MB the rest. The game alone had 9 late frames in the 20 minutes, 0.45 a minute, 5 of them with a collection; the loop had 35 in its first 20. The collector ran 646 times for 2.9 s in all, against 726 times for 2.8 s in the loop's first 20 minutes, so at a RAM cap of 64 MB the LOD makes it work no longer. No chunk was generated. One flight, and not with the cap of 128 MB, whose loop nobody has flown.

### The rows of "Open" given to this session

- **The footprint's rise in phase 2's loop.** This loop records the heap: its footprint rose by about 1 GB in 15 minutes and not after, 938 MB of it heap the collector committed. Flown after the session for 20 minutes, the game alone rose by about 0.5 GB, so about half of this rise is the game's own, and phase 2's whole rise was no larger than that.
- **The LOD's time on the render thread, flying and standing.** Flying a whole horizon for 30 minutes it did not grow: 0.137 to 0.138 ms at the median in every lap. Standing still was not timed.
- **Chunks waiting for their light when a world is left.** Both flights and the loop left the world flying, with 0 waiting; the loop had copied 6 as they unloaded. Closed unless it is seen.
- **Joining a whole horizon.** Answered above: 0 to 2 more late frames a join, 21 against 18 in four plays each, the 4 that only the LOD has likely its pass on the GPU.
- **The hitches over a whole horizon, and the heap.** At the cap of 128 MB no hitch was the collector's in the flight, and 2 of 64 in the loop; nearly all the rest are the pass at the paced clock. The heap's committed bytes peaked at 3.1 GB in the flight and 2.8 GB in the loop, against 4 GB at 512 MB.
- **The footprint from an empty store.** Session 2 and 3's flights committed 2.75 to 2.79 GB of heap with 790 MB of Metal; session 1's did not record the heap, so the difference cannot be split.
- **The disk cap during a write.** It acted once in the loop, during a write, and cost no file but those it deleted.

### What this session did not do

- **A loop with the LOD off** was not flown by the session. One of 20 minutes was flown after it, under "What memory the process takes".
- **The GPU's clock** was not read beside any play, so every GPU time here is the paced one, at the lowest clock most of the time.
- **A slow disk** was not forced. The I/O thread's reads took 300 to 470 µs a section on this Mac's disk; what a disk ten times slower does to joining and to the reads of a flight is not known.
- **Standing still over a whole horizon** was not timed: the scene `join` writes no CSV, and its stop takes no picture, so the LOD's time on the render thread while standing is not in its log.
- **Only one flight at each RAM cap.** The choice rests on the heap and the collector, which move together from cap to cap; a hitch more or less in one flight is within the spread.

### Also seen

- **The game reads its classes from a build made when it is launched.** `bench/bench.sh` builds before it starts the game, so a change to the code made while a queue plays reaches the next play of the queue. The first flight of this session's first queue ran the code before the change to the benchmark and the second ran it with the change, which touches only the benchmark's reading of the collectors.
- **A late frame 15.0 s after entering the world** came in 7 of the 8 plays of `join`, with the LOD and without it, with the render thread busy for 2.0 to 3.5 ms. What the game does then was not looked for.
- **The disk cap's "near the player at opening" spared the files near the origin in the loop,** not those near where the route starts, (640, 0): the LOD opens a world's files when the level changes, and takes the player's place then, or 0, 0 when there is no player yet. It was not there yet, checked after the session: the loop's log has the player entering at 640, 160, 0, the spared files begin 1,152 blocks from there, a deleted one, `l0.2.0`, 384, and in the game's code (`ClientPacketListener.handleLogin`) the level is set before its player is made. So in a world whose player stands far from the origin the files around the player are not spared at opening; those the game loads again are, as written in the last two minutes. It is in STATUS.md under "Open".
- **In a scene the wait for the drawable reads 0**, so a scene cannot tell a frame late on the GPU from one late in the driver; only a flight records both.

### Runs

- The RAM cap: `20261217-040333-lod-s4fh-r128`, `20261217-040725-lod-s4fh-r256`.
- Joining: `20261217-041151`, `041329`, `041505` and `041641-lod-s4join`; `20261217-041242`, `041418`, `041554` and `041730-baseline`.
- The checks of the debug build: `20261217-041817-lod-s4dbg`.
- With the LOD off, after the session: `20261217-050022-baseline`.
- The loop: `20261217-042126-lod-s4loop`, with the samples of its files taken outside the game, which are in the session's scratch folder and not kept.

The logs and raw files are in `run/bench/results/`, which Git ignores.

### The exit criteria, one by one

Row 3 of the plan's table of phases, with the limits of DESIGN.md that the phases before it take over, now with the land on disk.

| Criterion, as the plan writes it | Figure | Run | Measured or worked out | Met? |
|---|---|---|---|---|
| RAM ≤ cap in the same loop | 62.78 MB at most against a cap of 64 MB, half the default of 128, in every one of 218,289 frames over 30 minutes | `20261217-042126-lod-s4loop` | Measured | Met |
| Disk ≤ cap in the same loop | A cap of 648 MB, 5 MB above a whole horizon: the CSV's figure was 593 to 607 MB in every recorded frame and the samples outside at most 646 MB. Once, 7 s after joining, a write took the files to 650 MB, and the I/O thread deleted 37 level-0 files at once, down to 582 MB, none of them land the loop's camera sees at level 0 (worked out) | `20261217-042126-lod-s4loop`, and the files sampled outside the game every 15 s | Measured | Met in every recorded frame and every sample. The cap is checked after each write, so the files can pass it by one write until the deletion that follows. It acted once in the loop, in its lap, and not again, since it deletes down to 90% and the files of a loop over the same land hardly grow |
| Restart adds no hitch | Late frames in the first 30 s after joining a whole horizon: 5, 5, 6 and 5 with the LOD, 4, 5, 4 and 5 without it; 21 against 18. The 3 more are 4 frames in which the render thread waited, likely on the LOD's pass, and one more at 15 s, less two of the collector's | The `join` plays above | Measured; what the 4 frames wait on is worked out | Met as the frame limits read them, by the middle plays: 5 against 4.5, and 0.75 more on average; one pair of plays had 2 more. Not met if "no hitch" means none at all: a whole horizon adds 0 to 2 in a join |
| Dimension change adds no hitch | Over the End and back and the Nether and back, 0 to 2 late frames a change with the LOD against 0 to 1 without it; 1.0 to 1.6 ms of the render thread a change, nearly all of it the renderer letting go of its meshes. With the debug build's checks on and the cap of 128 MB: 0, 1, 1 and 3 | Session 3's `031249`, `031908-lod-s3-change`, `031459`, `032118-baseline`; `20261217-041817-lod-s4dbg` | Measured | Met, give or take one, as session 3 found. The debug play has no play without the LOD beside it |
| Capture ≤ 0.3 ms per frame (p99) | 0.003 ms a frame, 0.053 ms at p99; one copy of 6.69 ms in 30 minutes | `20261217-042126-lod-s4loop` | Measured | Met |
| LOD ≤ 3 ms per frame (p99) | As phase 1 read it, the pass's GPU time and the LOD's render-thread time at p99, paced: 4.58 ms and 0.22 ms, 4.80 ms together, over a whole horizon in the loop; 4.46 and 0.21 ms in the flight at 128 MB. From an empty store, 2.2 to 2.4 ms with 0.1 (session 3) | `20261217-042126-lod-s4loop`, `040333-lod-s4fh-r128`, session 3's `033306` and `033657-lod-s3e` | Measured paced. At the top clock worked out with phase 2's ratio | Over a whole horizon not met as measured paced, by about 1.8 ms; met from the benchmark's own land. At the top clock, by the ratio session 7 read for the benchmark's land, the pass would take about 1.1 ms at p99 (worked out, assumed ratio) |
| Hitches ≤ baseline + 1 | In the loop 64 late frames in 30 minutes, 2.1 a minute, against 0.30 a minute with the LOD off in session 7's count over 13 flights and 0.45 in the 20 minutes flown after the session (`20261217-050022-baseline`); 57 of them with the pass at 6.9 to 10.6 ms on the GPU, 2 with a collection. Flights over a whole horizon: 3 at 128 MB and 2 at 256. From an empty store: 1 and 1 against the game's own 1, 1 and 0 (session 3) | `20261217-042126-lod-s4loop`; the flights at 128 and 256 MB; session 7's count with the LOD off | Measured | Met over the benchmark's own land. Over a whole horizon not met as measured paced: 5 to 7 times the game's own rate, nearly all of it the pass's long frames at the paced clock |
| Debug build asserts no disk access on the render thread | Each open, read, write, list and delete of a file calls `ThreadRules.offRenderThread`, and a trial in session 1 showed it fires. A play of `change` over a whole horizon with the checks on, at the cap of 128 MB, through the End, the Nether and the title, logged none | `20261217-041817-lod-s4dbg`; session 1's trial `20261217-010521-lod-p3trial` | Checked | Met as far as the checks reach. What they do not see is as phase 2 wrote: a wait on a lock or a future written without the checks |
| The pass's GPU time | Over a whole horizon 2.65 ms at the median and 4.58 at p99 in the loop, against 1.75 to 1.78 at the median over the benchmark's own land; at the median, paced. Its reading, paced or at the top clock, is already with you from phase 2 | `20261217-042126-lod-s4loop` | Measured paced | For you, with phase 2's judgement |
| What the player sees: the horizon is back after a restart | Joining a whole horizon, the view is complete 5.5 to 5.9 s after entering; session 1 found the land the same to the pixel before and after a restart | The `join` plays; session 1's `005140-lod-p3ra` and `005313-lod-p3rb` | Measured | Met |
| What the player sees: dimension changes do not stall | A change takes 1.0 to 1.6 ms of the render thread with a whole horizon held, and the horizon is complete again 4.6 to 6.0 s after coming back | Session 3's `change` plays | Measured | Met |

**The risks the plan names.** Corrupt files: each kind was forced once in session 1 (a file cut inside its header and in its blocks, a changed byte, an empty file, versions 0 and 2, a block that no longer exists, another world's `world.txt`, a kill in a write), and each cost only its own land. Disk trouble: a folder that cannot be written and a full disk were forced in session 1, before the RAM cap; with the cap, a failed write and a full disk were read in the code and built, not forced (session 2). A slow disk was never forced: every play read from this Mac's own disk at 300 to 470 µs a section.

### The judgement, for you

**What phase 3 was for.** The horizon is kept on disk, is back after a restart and across changes of world, and the LOD stays inside its caps on RAM and disk while it does so. Those criteria are met as measured, with the notes in the table: the RAM counted stayed under its halved cap in every frame of 30 minutes, the files under theirs in every frame and every sample, joining and changing world add at most one late frame to the game's own by the middle plays, and the render thread touches no file.

**What does not close by itself.** Over a whole horizon the LOD draws 1.7 million quads a frame against 0.62 million over the benchmark's own land, and at the paced clock its pass now and then takes 8 to 10 ms of GPU time. Those frames are late: 64 in the 30-minute loop, 57 of them the pass's, against 9 in 20 minutes for the game alone. Its p99 is about 4.6 ms paced, over the 3 ms that the limit "LOD at most 3 ms" allows. None of it is the disk or the caps: it is the GPU cost of far land, which a whole horizon shows for the first time, and the clock the GPU runs at while the display paces the game, whose reading you have from phase 2.

**The options.**

1. **Close phase 3 on its own criteria,** and judge the late frames over a whole horizon with the GPU cost, as phase 2's judgement proposes: the pass's time at the GPU's top clock. Worked out with session 7's ratio, the pass over a whole horizon would take about 0.6 ms at the median and 1.1 at p99 there, so no frame of 8 to 10 ms; that needs the clock read beside a flight to be measured. Both are still over the limit of 0.5 ms that DESIGN.md gives the pass on this Mac, so a whole horizon is over it by either reading. And the late frames are real ones: the player sees them at the clock the GPU runs at. In the game nothing changes now; phase 4 starts.
2. **Hold phase 3 until a flight over a whole horizon has no more hitches than the game alone.** That means drawing fewer quads far away, which is the renderer's work and not persistence: a coarser level sooner, or a shorter reach, both of which you ruled out on 2026-12-11, or a pass built another way. In the game far land would be coarser, or the same at a cost of work no phase has planned.
3. **Close phase 3 on the benchmark's own land,** where every criterion is met, and leave the whole horizon unjudged until the GPU limit is decided. In the game nothing changes; the question waits.

**Recommended: 1.** The phase's own work holds: the caps, the files, the restart and the changes of world. The late frames over a whole horizon come with the pass at the paced clock, which phase 2's judgement already puts to you; judging them there keeps one answer for one cause. What a slower Mac does with 1.7 million quads is the question of the GPU limit, and phase 2's judgement says what is known of it.

Also yours, and assumed until you say otherwise: the RAM cap of 128 MB (step 23, in STATUS.md under "Yours to say", with what the player sees at each cap).

The phase is ready for you to judge.

### After the session: your answers, 2026-12-22

- **You flew a whole horizon by hand** before judging, for two and a half minutes, over a clone of the test land, and took ten pictures (`run/screenshots/2026-12-22_17.3*.png` on the dev Mac, which Git ignores). You noticed no late frame. What you saw was the ring where the game's terrain ends and the LOD begins: the game's fog over its own terrain, the LOD's flat colours beside the game's textures, and chunks fading in as they load. None of it is phase 3's: the LOD has no fog, textures or band yet, and phase 4 builds them. You also saw one mountain repeated and mirrored along the horizon, which is the test land's copies and not something the LOD draws wrong; where you came near, the play captured the seed's own land over them, 8,244 chunks.
- **The phase is closed,** on its own criteria, which is option 1 of the judgement above in substance. The late frames over a whole horizon are left as a known issue, to verify: 64 late frames in the 30-minute loop, 2.1 a minute, against 0.45 a minute for the game alone, 57 of them with the LOD's pass at 6.9 to 10.6 ms on the GPU at the paced clock. That you saw none in two and a half minutes does not take the measurement away; it says they are hard to see. What is left to verify is whether a player sees them and whether the GPU's low clock makes them. It is in STATUS.md, "Carried over".
- **Not said, and assumed until you say:** the RAM cap of 128 MB, and the other assumptions of this phase in STATUS.md, "Yours to say".
- **The branch** `jefers/phase-3-persistence` was pushed the same day, at your word, and pull request 7 takes it into `develop`. The merge is yours.
