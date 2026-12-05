# Olivine plan

Draft 1, 2026-12-04. Sizes are relative (S, M, L) and there are no dates. Design, routes and budgets are in [DESIGN.md](DESIGN.md). **TV** means "to verify".

## The benchmark

The same in every phase.

- **World.** Seed `-4801110353838028514`, world type Default, the game's own world generation with no world generation mods (decided 2026-12-04). The chunks along the route are generated once on 26.4 and the save is archived. Every run starts from a copy of it, so world generation never runs during a measurement.
- **Route.** A fixed camera path flown in spectator mode by a dev-only driver: 20 s warm-up, then 120 s.
- **Settings.** Vulkan backend, 2560 × 1600 window, render distance 12, simulation distance 8, Fancy preset (Improved Fog on, Improved Transparency off), vsync off, no frame limit, 4 GB heap, only Fabric API installed.
- **Recorded per frame.** Frame time, LOD time on the render thread, LOD GPU time (Metal timestamps, read without waiting), RAM, Metal allocated bytes, disk bytes.
- **Reported.** Median, p99 and maximum frame time; hitches (frames over twice the median); peak RAM and VRAM. Three runs, the middle one counts, next to a baseline with the renderer off.
- **Phase 0 notes.** The route is one circle of radius 640 around the origin at y 160, 144 s per lap. On the dev Mac these settings do not free the frame rate: the display holds the game at 120 frames per second (the submit waits for the window's next drawable), and the three baseline runs differ by 0.23 ms in median frame time, so frame time cannot show an added cost of 0.2 ms. The driver therefore also records, per frame, the CPU time the render thread used, the wait for the next drawable, and the GPU time of all the frame's command buffers. A run is flown again when the game window loses focus or the display stops pacing the game, which then runs at 200 to 300 frames per second for a while. CPU time per frame is about 0.1 ms higher on battery than on mains power.
- **Decided 2026-12-05.** With the benchmark as it is, added cost is judged by the render thread's CPU time and the GPU time, measured directly; frame time is still reported. Phase 1 also evaluates a change to the benchmark, such as a larger render distance, that takes the game under 120 frames per second so that frame time shows an added cost.
- **Phase 1 notes.** Before the warm-up, every run now flies one lap of the route at twice the route's speed, not recorded. A run covers less than one lap, so without it the flight never looks at land it has left and the LOD has nothing to draw. The CSV gains the main-thread time spent copying chunks in each frame. The change to the benchmark was evaluated with the game alone, standing at four points of the route: it holds 120 frames per second at render distance 12, 16 and 24, and 116 to 120 at 32, the highest the game offers. A larger render distance does not take the game under 120 on the dev Mac.
- **Decided 2026-12-05, phase 1.** The benchmark stays as it is. A later phase looks for another way to make frame time show a cost: something that takes the game under 120 frames per second, or lets it run above them.

## Phase 0: foundations and the Metal experiment (M)

1. Toolchain: Java 25, Loom 1.19.7, Loader 0.20.1, Fabric API 0.168.1+26.4, Minecraft 26.4-rc-1 (26.4 once released). An empty client mod that loads. Hold the `olivine` id with a draft project on each store (free on both on 2026-12-04).
2. The benchmark driver, its CSV output and the vanilla baseline.
3. The experiment: load the native library, get the Metal device, queue and main colour and depth textures from MoltenVK, and draw one fixed mesh with route 1: a large checkerboard box a few hundred blocks away, beyond render distance and inside the vanilla far plane.
4. The plan B baseline: the same mesh drawn through the game's own `RenderPass` at Fabric's `AFTER_OPAQUE_TERRAIN`, measured the same way. Both renderers also draw it as 1,000 and as 10,000 separate draws, to get the cost per draw.

**It passes when** the mesh shows in the game's frame; at four fixed viewpoints near terrain, entities, water and clouds hide it and it hides the sky and clouds behind it; there is no full-frame copy and no synchronous GPU wait (no `waitUntilCompleted`, no extra game submit); and the added frame time is at most 0.2 ms median on the dev Mac, with no extra hitches.

**It is abandoned when** three weeks of spare time go by without a pass, or the added cost is over the interop budget in DESIGN.md. Route 3 is then put to you (open decision 3). If you reject it, or it fails too, the project moves to plan B before any other phase.

Also recorded: which MoltenVK export path worked, and what route 3 and the plan B baseline cost.

**Result, 2026-12-04.** Route 1 meets each written criterion on the dev Mac. The box shows in the game's frame and is hidden and hides as required at the four viewpoints. There is no full-frame copy, no `waitUntilCompleted` and no extra submit. Median frame time is 8.265 ms against 8.245 ms for the baseline, with 0 hitches in the middle run of each. Measured directly, route 1 adds 0.02 ms on the render thread and about 0.1 ms of GPU time per frame. Three things are left to your judgement:

- The frame-time criterion could not tell a pass from a fail (see the benchmark's phase 0 notes); the direct measures stand in for it.
- Hitches are too few to compare: 1 in the baseline's three runs, 2 in route 1's, and 10 in the twelve runs that draw with Metal against 4 in the fifteen that do not. All are single frames of 16.5 to 21.4 ms.
- With route 1 a screenshot taken the way the game's screenshot key takes it saves the LOD alone. Route 3 and plan B do not have this.

The export path that worked is `vkExportMetalObjectsEXT` found with `vkGetInstanceProcAddr`. Route 3 and plan B costs, and the cost per draw, are in DESIGN.md, section 3.

**Decided 2026-12-05.** The project goes on with route 1. Plan B is not needed, and route 3 stays a fallback (open decision 3). The direct measures are accepted in place of the frame-time criterion (see the benchmark). Hitches are counted again in phase 1, whose exit criteria include them. The fix for route 1's effect on screenshots is built at the start of phase 1.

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

**Phase 1 result, 2026-12-05.** Land that has been left stays visible beyond the render distance, in flat colours, out to the game's far plane. Three clean runs each of the baseline, the probe and the LOD on the dev Mac; the figures are the middle run's unless a range is given.

- Capture: 0.003 ms per frame, 0.06 at p99, 0.11 at most. Inside the limit.
- LOD on the render thread: 0.07 ms per frame, 0.15 to 0.23 at p99. Inside the limit.
- LOD on the GPU: 1.98 ms for its own pass, 2.45 at p99, drawing 0.80 million quads per frame; the GPU time of the whole frame goes from 3.28 to 6.50 ms. With the render thread's part that is 2.7 ms at p99, under 3 ms as measured on the M4 Max. Against the gate DESIGN.md sets for this Mac (3 ms on the design target divided by 6, an assumed factor) the GPU part is four to five times too much.
- Hitches: 0, 0 and 1 in the LOD's runs, 0 in each of the baseline's. Median frame time is 8.268 ms against 8.245, and p99 9.504 against 9.480.
- The debug build checks that meshes are stored and pipelines compiled off the render thread, and that capture runs on it; the checks did not fire. The build refuses native code that waits for the GPU. This phase's code does not touch the disk.

**Decided 2026-12-05.** Phase 1 is closed with the GPU limit not met. It is judged at the exit of phase 2, whose levels are the means to meet it.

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
