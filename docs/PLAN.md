# Olivine plan

Draft 1, 2026-12-04. Sizes are relative (S, M, L) and there are no dates. Design, routes and budgets are in [DESIGN.md](DESIGN.md). Where the work stands is in [STATUS.md](STATUS.md). What each finished phase measured, and what was decided on it, is in [results/](results/). **TV** means "to verify".

## Sessions

A session is one conversation with the AI coding tool, from an empty context to its end. The context has a limit. When it fills up, the tool replaces the conversation with a summary of it and goes on, and detail is lost each time. Nothing passes from one session to the next except what is written in the repository and in the tool's memory.

**Measured, 2026-12-07.** A summary comes at about 370,000 tokens of context and a new session starts at about 50,000, so a session has room for about 320,000. Phase 0 added about 720,000 tokens and phase 1 about 500,000, both in one session that was summarised five times. The figures are in [the review](results/review-2026-12-07.md).

**Rules, decided 2026-12-09.**

1. A session does one piece of work: one of the sessions that the table below gives to a phase, to a round of fixes or to a feature. It does not start a second one, even with room left.
2. A session starts by reading README.md, DESIGN.md, this plan and STATUS.md in full. From `results/` it reads only what its work needs. It reads code as it needs it.
3. A session ends when its work is done. If the tool summarises the conversation first, the session finishes the step in hand, writes down where the work stands, and stops. What is left goes to a new session, and the table below is corrected.
4. What a session finds outside its work, it writes into STATUS.md and does not fix, unless its own work cannot go on without it.
5. Each step ends with a commit that builds. Each session ends by writing what it measured and what was decided into a file in `results/`, with the names of the benchmark runs, and by rewriting STATUS.md. A phase has one results file, and so has a round of fixes and a feature. DESIGN.md and this plan change only where the session checked or changed something. Of finished work the plan keeps one line and a link to its results.
6. A phase has one branch for all its sessions, and so has a round of fixes and a feature. A session starts with the documents committed.
7. A feature that is in no phase is written into this plan before it is built: what it is, what you can see, how it is judged done, and its sessions.
8. Everything about the project is kept in the repository: what was built, measured and decided, and what comes next. The tool's memory keeps only how you want the work done. Memory belongs to one machine and is not versioned with the code, so the state of the project is never kept only there.

| Work | Sessions | What each session does |
|---|---|---|
| Fixes before phase 2 | 2 | A: the cave rule, and the frame's GPU time. B: a failed pass, the mixins and the MoltenVK setting |
| 2. Levels (M) | 9 | 1: the level pyramid and the selection by distance, drawn without holes between levels. 2: the levels measured: flights against phase 1, how far level 0 can reach without costing frames, how four columns become one without losing the land's shape, and the fixed viewpoints. 3: the level distance, the level that follows the zoom and the rule for trees, as decided, then culling and the far plane. 4: the far plane's side effects in pictures, a strip of land out to the LOD's end, and the trees and the spyglass on it. 5: the level distances flown again with the far plane raised, and the walk's counts in a flight. 6: the VRAM cap, and the 30-minute loop made ready. 6b: what the review of its code finds, in one session, and the loop in another. 7: the GPU limit carried over from phase 1, and the judgement of the phase's exit criteria, one by one |
| 3. Persistence (M) | 4 | 1: region files and the I/O thread, until the horizon is back after a restart. 2: the RAM and disk caps, with land read from the files as it is needed, put to the test on a whole horizon, which is measured for the first time. 3: what the review of session 2 found, then world and dimension change. 4: how large the RAM cap should be, the loop, what memory the process takes, and the judgement of the phase's exit criteria, one by one |
| 4. Looks (L) | 4 | 1: block textures. 2: tint and light. 3: fog and sky. 4: water, the terrain-to-LOD band and the chunk fade |
| 5. Living world (M) | 3 | 1: block changes. 2: resource reload, resize, failures and inactive mode. 3: settings, other mods, and the scripted pass over every case |
| 6. Distribution (S) | 1 | |
| 7. Beta to 1.0 (M) | One for each batch of reports | |

The counts are estimates (assumed), taken from phases 0 and 1. A phase of size M added 500,000 to 720,000 tokens, so it is planned as three sessions, each well inside the room of one. Phase 4 is larger and has four. Phase 2 has four since 2026-12-10: its first session was summarised once it had built the levels and before it had measured them, and the measuring is session 2 now. It has five since 2026-12-11: its third session was given what you decided that day on top of its own work, and was summarised once it had raised the far plane and before it had flown or photographed anything. It has six since the same day: its fourth session was summarised once it had photographed the far plane's side effects and a strip of far land, and before it had flown. It has seven since 2026-12-16: the cap with its loop and the GPU limit are two pieces of work, so session 6 was cut in two before it began. It has eight since the same day: session 6 was summarised once it had built and measured the cap, and before the review of its code and the loop. What is left is called 6b, so that session 7 keeps its number. It has nine since the same day: 6b was summarised once the review's findings were fixed and checked, and before the loop. Phase 3 began on 2026-12-17, before phase 2 was closed, as you said the day before; its branch is taken from phase 2's. It has four sessions since the same day: under a RAM cap the LOD has to read land as it needs it, which is work for one session with the disk cap beside it, so the loop and the judgement became a session of their own, after the last change to the code.

## The benchmark

The same in every phase. Phases 0 and 1 each changed it; their notes are in their results.

- **World.** Seed `-4801110353838028514`, world type Default, the game's own world generation with no world generation mods (decided 2026-12-04). The chunks along the route are generated once on 26.4 and the save is archived. Since phase 2, session 4, the archive also has a strip of land due east of the route, for the scene `strip`; session 5 flew in the world as it was and in the longer one, and a flight measures the same in both. Every run starts from a copy of it, so world generation never runs during a measurement.
- **Route.** A fixed camera path flown in spectator mode by a dev-only driver: one circle of radius 640 around the origin at y 160, 144 s per lap. A run first flies one lap at twice the route's speed, not recorded: without it the flight never looks at land it has left and the LOD has nothing to draw. Then a 20 s warm-up, then 120 s.
- **Settings.** Vulkan backend, 2560 × 1600 window, render distance 12, simulation distance 8, Fancy preset (Improved Fog on, Improved Transparency off), vsync off, no frame limit, 4 GB heap, only Fabric API installed.
- **Recorded per frame.** Frame time, LOD time on the render thread, LOD GPU time (Metal timestamps, read without waiting), RAM, Metal allocated bytes, disk bytes. Also the CPU time the render thread used, the wait for the next drawable, the GPU time of all the frame's command buffers, both added up and as the time during which at least one of them was running, and the main-thread time spent copying chunks.
- **Reported.** Median, p99 and maximum frame time; hitches (frames over twice the median); peak RAM and VRAM. Three runs, the middle one counts, next to a baseline with the renderer off.
- **What judges a cost.** On the dev Mac these settings do not free the frame rate: the display holds the game at 120 frames per second, so frame time cannot show an added cost of 0.2 ms. Added cost is judged by the render thread's CPU time and the GPU time, measured directly; frame time is still reported (decided 2026-12-05). **Phase 2, session 7:** held at 120 frames per second, the GPU runs at its lowest clock step most of the time it is on, so a GPU time measured in a flight is about four times what the same work takes at the GPU's top clock. A program outside the repository reads the clock beside a flight; see [the results](results/phase-2.md#session-7-2026-12-17-the-gpu-limit-and-the-exit-criteria). **Decided 2026-12-22:** the pass's GPU time is judged at the GPU's top clock (row 20 of the open decisions).
- **A run is flown again** when the game window loses focus or the display stops pacing the game, which then runs at 200 to 300 frames per second for a while. CPU time per frame is about 0.1 ms higher on battery than on mains power.
- **Open.** The benchmark stays as it is (decided 2026-12-05, in phase 1). A later phase looks for another way to make frame time show a cost: something that takes the game under 120 frames per second, or lets it run above them. A larger render distance does not do it.

## Phase 0: foundations and the Metal experiment (M)

1. Toolchain: Java 25, Loom 1.19.7, Loader 0.20.1, Fabric API 0.168.1+26.4, Minecraft 26.4-rc-1 (26.4 once released). An empty client mod that loads. Hold the `olivine` id with a draft project on each store (free on both on 2026-12-04).
2. The benchmark driver, its CSV output and the vanilla baseline.
3. The experiment: load the native library, get the Metal device, queue and main colour and depth textures from MoltenVK, and draw one fixed mesh with route 1: a large checkerboard box a few hundred blocks away, beyond render distance and inside the vanilla far plane.
4. The plan B baseline: the same mesh drawn through the game's own `RenderPass` at Fabric's `AFTER_OPAQUE_TERRAIN`, measured the same way. Both renderers also draw it as 1,000 and as 10,000 separate draws, to get the cost per draw.

**It passes when** the mesh shows in the game's frame; at four fixed viewpoints near terrain, entities, water and clouds hide it and it hides the sky and clouds behind it; there is no full-frame copy and no synchronous GPU wait (no `waitUntilCompleted`, no extra game submit); and the added frame time is at most 0.2 ms median on the dev Mac, with no extra hitches.

**It is abandoned when** three weeks of spare time go by without a pass, or the added cost is over the interop budget in DESIGN.md. Route 3 is then put to you (open decision 3). If you reject it, or it fails too, the project moves to plan B before any other phase.

Also recorded: which MoltenVK export path worked, and what route 3 and the plan B baseline cost.

**Done.** Route 1 met each written criterion on the dev Mac on 2026-12-04, and the project goes on with route 1 (decided 2026-12-05). The result, the three things it left to your judgement and the decisions are in [results/phase-0.md](results/phase-0.md).

## Phases 1 to 7

Exit criteria use the benchmark and the limits in DESIGN.md.

| Phase | Goal | What you can see | Exit criteria | Risks | Left out |
|---|---|---|---|---|---|
| 1. First LOD (M) | Capture loaded chunks, level 0 in memory, mesh, flat colours | Leave an area and it stays visible beyond render distance | Capture ≤ 0.3 ms and LOD ≤ 3 ms per frame (p99). Hitches ≤ baseline + 1. Debug build asserts no disk access or GPU wait on the render thread | Capture hitches, mesh size | Disk, levels, textures |
| 2. Levels (M) | Level pyramid, selection by distance, culling, far plane, VRAM cap | A horizon out to the configured distance, without holes between levels | VRAM ≤ cap in a 30-minute loop with the cap halved. Frame limits as in phase 1 | Far-plane side effects, seams | Disk, textures |
| 3. Persistence (M) | Region files, I/O thread, RAM and disk caps, world and dimension change | The horizon is back after a restart. Dimension changes do not stall | RAM and disk ≤ caps in the same loop. Restart and dimension change add no hitch | Corrupt files, slow disks | Importing saved worlds |
| 4. Looks (L) | Block textures, tint, light, fog, sky, water, the terrain-to-LOD band, the chunk fade | The LOD matches real terrain by day and night, with no line at render distance | Frame limits hold. Fixed-viewpoint screenshots accepted by you. Textures fit in the VRAM cap | Atlas access, colour mismatch | Animated textures, translucent water |
| 5. Living world (M) | Block changes, resource reload, resize, failures, inactive mode, settings, other mods | Build a tower, walk away, see it. On OpenGL the game runs and Olivine reports inactive | No crash in a scripted pass over every case. Frame limits hold with Sodium once it supports 26.4 | Launcher differences | New features |
| 6. Distribution (S) | Metadata, CI, store pages, automated uploads | A public alpha on both stores | A tag goes from CI to both stores with no manual step | Review delays | |
| 7. Beta to 1.0 (M) | Fix reports, collect numbers from players' Macs, follow 26.4.x | The 1.0 release | Every 1.0 criterion below | Few reports from slower Macs | Other platforms, servers |

**Phase 1 is done** (2026-12-05), closed with the GPU limit not met. The limit is judged at the exit of phase 2, whose levels are the means to meet it (decided 2026-12-05). What it measured is in [results/phase-1.md](results/phase-1.md).

**Phase 2, session 1 is done as far as building goes** (2026-12-10). Each chunk carries its columns at five levels, the renderer picks a level by distance, and a seam wall closes the border where a section is drawn beside finer land. It was seen in the game and not measured in a flight. What it built and checked is in [results/phase-2.md](results/phase-2.md).

**Phase 2, session 2 is done** (2026-12-11). The levels are measured: no level distance costs a frame on the dev Mac, the pass's GPU time follows the quads drawn and is over its gate at every distance, and five rules for making one column of four were compared in pictures and flights. You decided the level distance, the zoom and the rule for trees the same day (rows 16 to 18 of the open decisions). What it measured is in [results/phase-2.md](results/phase-2.md).

**Phase 2, session 3 is done as far as building goes** (2026-12-11). The level distance is 512 blocks and no shorter, the level follows the zoom, trees have their rule, the renderer leaves the sections that are out of view, and the far plane moves out to 512 blocks beyond the LOD's end, 4,096 blocks away. Each was seen in the game and the rule for trees was checked by program; nothing was flown. What it built and checked is in [results/phase-2.md](results/phase-2.md).

**Phase 2, session 4 is done except for its flights** (2026-12-11). With the far plane raised nothing of the game's was seen broken. A scene travels a strip of land 4,600 blocks long, on which levels 2 and 3 were seen, the rule for trees was photographed and the spyglass was measured. You answered the same day: the rule for trees stands and the LOD reaches 4,096 blocks (rows 18 and 19 of the open decisions). What it saw and measured is in [results/phase-2.md](results/phase-2.md).

**Phase 2, session 5 is done** (2026-12-12). Fourteen flights: the longer world measures as the world did, the default LOD costs 1.77 ms of GPU time for its pass and holds 120 frames per second, and the far plane, the rule for trees and the walk are each costed. In the frames a flight records no border is seen from the coarser side; in the lap before it, where land is new, 3 to 4% of the frames see one. Pictures of those frames, taken with a debug view that shows holes, have the gap that the rule for trees can open in 9 of 28, always beside a section held back while a mesh is late, and none in 34 with trees kept solid. Whether it is closed is yours to say. What it measured is in [results/phase-2.md](results/phase-2.md).

**Phase 2, session 6 is done** (2026-12-16), in three parts, the last two called 6b. The LOD's Metal memory has a cap, 768 MB by default: at the cap the farthest land gives up its finer meshes first and is drawn coarser, and the memory goes back to the device when no world is drawn. A review of the code found four faults, all fixed. As the phase's exit criterion is written, its loop does not put the cap to the test: half of 768 MB is 384 MB, and a flight holds 128 MB of meshes. So the loop flew a cap of 64 MB, half of what a flight holds, which keeps the cap at work all along the route. For 30 minutes the LOD held 56.2 MB in every frame, no mesh was refused, and from the fourth lap on each lap dropped 703 meshes and asked for 703 again. The process's footprint rose by 450 MB to its peak, and what that is made of is not known. Session 7 judges the exit criteria. What it built and measured is in [results/phase-2.md](results/phase-2.md).

**Phase 2, session 7 is done** (2026-12-17), and the phase is ready for you to judge. Paced, the GPU runs at its lowest clock step most of the time, so the pass's 1.78 ms is about 0.4 ms at the top clock: under the GPU limit of 0.5 ms at the median, and at it at p99. Each exit criterion is judged in a table, with its figure and its run, and the GPU limit is put to you with its options and a recommendation. What it measured is in [results/phase-2.md](results/phase-2.md).

**Phase 2 is closed** (2026-12-22). You merged pull request 6 into `develop` and judged the GPU limit at the GPU's top clock (row 20 of the open decisions), where the default meets it at the median and is at it at p99, worked out. Your answers are in [results/phase-2.md](results/phase-2.md#after-the-session-your-answers-2026-12-22).

**Phase 3, session 1 is done** (2026-12-17). A single-player world's land is kept in region files of one level each, written by one I/O thread a few seconds after capture and when the world is left, and read back when it is opened again: after a restart the horizon is back about 2.3 seconds after joining. Damaged files, a folder that cannot be written, a full disk and a kill in a write were each forced once and cost only their own land. What it built and measured is in [results/phase-3.md](results/phase-3.md).

**Phase 3, session 2 is done** (2026-12-17). The LOD reads land from its files as it needs it, and stays under a RAM cap of 512 MB and a disk cap of 2 GB per world. Over a whole horizon of 4,096 blocks the view is complete about 5.7 seconds after joining, and the land drawn is the same at RAM caps of 48 MB, 512 MB and 4 GB. What it built and measured is in [results/phase-3.md](results/phase-3.md).

**Phase 3, session 3 is done** (2026-12-17). Where the finest level holds only part of a section's land, the coarser section is drawn whole, so the trench the disk cap could leave is gone. The render thread takes no lock of a worker's in a frame or at a change of world, a change takes it 1.0 to 1.6 ms with a whole horizon held, and over a change the LOD adds no late frame that the game alone does not have, give or take one. What it built and measured is in [results/phase-3.md](results/phase-3.md).

**Phase 3, session 4 is done** (2026-12-17), and the phase is ready for you to judge. The RAM cap is 128 MB by default, chosen from flights over a whole horizon: a larger cap draws nothing more and makes the collector's pauses late frames. Joining a whole horizon adds 0 to 2 late frames to the game's own 4 or 5. The 30-minute loop over a whole horizon held the RAM counted under its halved cap in every frame and the files under a disk cap set just above them, which acted once during a write; nothing of the LOD's grew. Over a whole horizon the LOD's pass makes late frames at the paced clock, which the judgement puts to you with the GPU cost. Each exit criterion is judged in a table, with its figure and its run. What it measured is in [results/phase-3.md](results/phase-3.md).

**Phase 3 is closed** (2026-12-22), by your word. Its own criteria are met. Over a whole horizon the LOD's pass makes late frames at the paced clock; that is carried over as a known issue to verify, in STATUS.md. You flew a whole horizon by hand that day and noticed none. Your answers are in [results/phase-3.md](results/phase-3.md#after-the-session-your-answers-2026-12-22).

## Fixes before phase 2

Decided 2026-12-09, from the review of 2026-12-07. The findings are in [results/review-2026-12-07.md](results/review-2026-12-07.md), and the numbers below are its numbers. Results go to `results/fixes-before-phase-2.md`.

**Session A is done** (2026-12-10), with its screenshots accepted. The cave rule fills a dark run only when it is closed above and below and at most 64 blocks tall, and the benchmark reports the frame's GPU time both ways. What it measured is in [results/fixes-before-phase-2.md](results/fixes-before-phase-2.md).

**Session B is done** (2026-12-10). A mixin target that is not found, a Metal pass that fails and MoltenVK set not to submit synchronously each leave Olivine inactive with the reason in the log, and the game goes on. Each was forced once in the game, the failed pass by a debug switch. What it checked and measured is in [results/fixes-before-phase-2.md](results/fixes-before-phase-2.md).

## Phase 6 in detail

- **Fabric metadata.** `fabric.mod.json`: id `olivine`, `"environment": "client"`, `depends` on `fabricloader >=0.20.1`, `minecraft ~26.4-` (plain `~26.4` rejects release candidates), `java >=25`, `fabric-api`; license, icon, source link.
- **CI.** GitHub Actions on `macos-26` (arm64, free for public repositories) builds the library and the jar from source; a tag publishes. No prebuilt binaries are committed: Modrinth's reviewers ask for the source of native code and for automated builds.
- **CurseForge.** A name without the game's name, an English description, a 400 × 400 logo, a license, a changelog per file. Files are reviewed by hand until the project is whitelisted (five approved file batches and over 1,000 downloads); jars with `__MACOSX` or `.DS_Store` inside are rejected. Upload: `POST /api/projects/{id}/upload-file` with an `X-Api-Token`, tagged `Fabric`, `Client`, `Java 25` and the game version (`26.4` is not listed yet: TV).
- **Modrinth.** The description must say "macOS on Apple silicon only"; neither store has a field for it. Environment `client_only`. Upload: `POST /v2/version` with a token scoped `VERSION_CREATE`. Rule 6 limits AI-generated content (open decision 7).
- **Automation.** `mod-publish-plugin` (MIT) publishes to both from the release workflow, with tokens as repository secrets. Both pages carry the Minecraft Usage Guidelines disclaimer.

## What "ready to play" means (1.0)

1. Runs on the current 26.4.x with the Vulkan backend, needing only Fabric Loader and Fabric API.
2. Benchmark, three runs in a row on the M4 Max, the only test machine: p99 frame time ≤ baseline + the scaled LOD budget in DESIGN.md, hitches ≤ baseline + 1. The release notes say other Macs are untested.
3. In a 60-minute looped run, RAM, VRAM and disk stay under their caps and the debug build reports no disk access and no GPU wait on the render thread.
4. Textured LOD of every visited chunk in the Overworld and the End, in single player; in the Nether Olivine reports inactive. It survives restart, dimension change, resource reload and resize.
5. Block changes show in the LOD after you leave the area.
6. On OpenGL, another renderer, an Intel Mac or another OS, the game starts normally and Olivine reports inactive.
7. No known crash, and two weeks of public beta without a new one.
8. Published on CurseForge and Modrinth by CI.

## Open decisions

The plan follows the recommended option until you say otherwise.

| # | Decision | Options | Recommended (assumed) |
|---|---|---|---|
| 1 | Where LODs come from | (a) Only chunks the client has loaded. (b) Also import chunks already saved in a single-player world. (c) Also generate unexplored terrain | (a) for 1.0: the same on servers, no world generation cost, never touches the save. (b) first after 1.0. (c) stays out: world generation is the heaviest work in the game. The price is an empty horizon in a new world until you explore |
| 2 | Test hardware | | **Decided 2026-12-04:** only the M4 Max. A base M1 with 16 GB stays the design target, untested; players' reports tell how slower Macs do |
| 3 | Does route 3 (one full-screen composite draw, no CPU sync) satisfy "no full-frame copies"? | Yes, inside the same budget; no, go to plan B | Keep the rule as written. Route 3 only as a fallback, by your decision after the phase 0 numbers. Phase 0: route 3 costs 0.02 ms on the render thread, about 0.12 ms of GPU time and 33 MB, close to route 1, and leaves the game's screenshots as they are |
| 4 | Minimum macOS | 14, 15 or 26 | The oldest version that can be tested; a CI image does not set it. Mojang asks for 12 and recommends 14 |
| 5 | Native library language | Objective-C++ or Swift | Objective-C++: plain C entry points for JNI, one compiler call |
| 6 | Improved Fog off (route 1 needs it on) | Inactive with a message; or route 3 later | Inactive with a message for 1.0 |
| 7 | AI assistance and Modrinth's rule 6 | | **Decided 2026-12-04:** part of the code is written with AI. Modrinth then requires its "Contains AI-generated content" label, bans AI-made images, and does not list publicly a project that is mainly AI output. Assumed until phase 6: public on CurseForge, which has no rule on AI-written code, and unlisted on Modrinth unless you write most of the code |
| 8 | Shader packs | | **Decided 2026-12-04:** none in 1.0; Olivine goes inactive while a pack is loaded. A goal after 1.0: it needs the game-path renderer and a loader for the target version that takes another mod's far terrain through a public interface. Neither exists yet |
| 9 | Two renderers | | **Decided 2026-12-04:** Metal first, and no second renderer is kept. Phase 0 measures the game's path once, as a baseline. The game-path renderer is written if the game drops MoltenVK, or for shader packs |
| 10 | Multiplayer | | **Decided 2026-12-04:** single player first; servers later |
| 11 | The game's chunk fade | | **Decided 2026-12-04:** skipped while Olivine is active, so new chunks do not flash over the LOD. The player's setting is not changed |
| 12 | Dimensions | | **Decided 2026-12-04:** the Overworld and the End in 1.0; inactive in the Nether. Enclosed spaces (the Nether, large caves) are a later decision. The idea on record: build only part of the LOD there, not all of it |
| 13 | Game version | | **Decided 2026-12-04:** 26.4.x until 1.0. Newer versions are ported after it |
| 14 | Caves and floating land | | **Decided 2026-12-09:** dark empty space is filled only when solid blocks close it above and below within a limit, so floating land is drawn floating. Built in the fixes before phase 2, with the limit at 64 blocks (decided 2026-12-10) |
| 15 | Automated tests | | **Decided 2026-12-09:** none for now. Changes are checked in the game and with the benchmark |
| 16 | The level distance: how far land is drawn block by block | | **Decided 2026-12-11:** 512 blocks by default and at the least. The player can raise it in the settings, up to all land at level 0, so that faster Macs use what they have. No setting goes under 512: at 256 things far away change how they look. Built in phase 2, session 3, with a debug switch in place of the setting; the setting comes with the others in phase 5, session 3. Said again on 2026-12-11, after session 4: a player whose Mac can take it must be able to have the land block by block. On session 4's strip, level 0 alone drew 0.97 to 1.93 million quads a view, where the default drew 0.28 to 0.41 million |
| 17 | Zoom | | **Decided 2026-12-11:** land seen through the spyglass shows its natural shape at once, so the level follows the zoom as well as the distance. Built in phase 2, session 3: the level distance grows by as much as the view is narrower than 70 degrees, which is assumed (STATUS.md, "Yours to say") |
| 18 | How four columns become one | | **Decided 2026-12-11:** land and anything built are solid where any of the four columns is, as built. Leaves are solid where at least two of the four have them. A trunk is kept at level 1 and thins with the leaves from level 2 up. Built in phase 2, session 3, and checked by program. Where it could open a hole is reasoned in the results. Session 5 counted how often that place is in view: never in the frames that ten flights record, and in 3 to 4% of the frames of the lap before a flight, where land is new. Session 5 then found the gap in pictures of those frames: in 9 of 28, beside a section held back while a mesh is late, and in none of 34 with trees kept solid. Whether it is closed is yours to say, in STATUS.md. Session 4 photographed the rule on a strip of land out to the LOD's end, beside trees kept solid, and you kept the rule as it is (2026-12-11). Five other rules were compared and set aside |
| 19 | How far the LOD reaches | | **Decided 2026-12-11:** 4,096 blocks, with the far plane 512 beyond, as built in phase 2, session 3. Memory is not a reason to make it shorter: a player who has explored a great deal accepts that the world weighs more. Olivine tells the player what a world can come to weigh, with the figures the sessions measure. So far, as land is kept today: 12.7 KB of Metal memory and 13.7 KB of heap for each chunk, measured on session 4's strip, and 2.5 GB and 2.7 GB for a whole circle of 4,096 blocks, worked out. What it weighs on disk is not known before phase 3. Where the player reads the figures, and what the caps of DESIGN.md become, are assumed (STATUS.md, "Yours to say") |
| 20 | Which figure judges the LOD's GPU cost | | **Decided 2026-12-22:** the pass's own GPU time at the GPU's top clock: its cycles, from the clock read beside the flight, over the top step. Held at 120 frames per second the GPU runs at its lowest step most of the time, so the time a flight measures is about four times that. At the default over the benchmark's land it comes to 0.37 to 0.44 ms at the median and 0.47 to 0.56 ms at p99, against the gate of 0.5 ms: met at the median, at the gate at p99 (worked out, phase 2, session 7). Over a whole horizon it comes to about 0.6 ms at the median and 1.1 at p99, over the gate (worked out, phase 3, session 4). You want to see the figure measured, and the judgement can be corrected later if it proves wrong. For that the benchmark has to read the GPU's clock, which a program outside the repository does today. The factor of 6 to a base M1 stays assumed |
