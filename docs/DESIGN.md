# Olivine design

Draft 1, 2026-12-04. Only the phase 0 experiment is built. What it measured, on the dev Mac on 2026-12-04, is marked **Phase 0**.

Facts were checked on 2026-12-04 against the 26.4-rc-1 client jar (class and method names come from it), Mojang's release notes, Fabric's Maven and docs, the MoltenVK docs and the Vulkan spec. **TV** means "to verify", with the phase that checks it where there is one. **Assumed** marks a decision still open in [PLAN.md](PLAN.md#open-decisions).

## 1. What the game gives us

- The GPU layer is `com.mojang.renderpearl` (`api`, `frontend`, `backend.vulkan`, `backend.opengl`). `com.mojang.blaze3d` keeps `RenderSystem`, the frame graph and the pipelines.
- That layer has had three layouts in four releases: OpenGL only in 26.1, `com.mojang.blaze3d.vulkan` in 26.2, `com.mojang.renderpearl` in 26.3, changed again in 26.4.
- `PreferredGraphicsApi.DEFAULT` tries Vulkan, then OpenGL. `DeviceInfo.backendName()` is `"Vulkan"` or `"OpenGL"`.
- On macOS the game ships MoltenVK inside LWJGL 3.4.3 and does not enable `VK_EXT_metal_objects`.
- The world is drawn offscreen (`RGBA8_UNORM`, `D32_FLOAT`) and blitted to the window. Depth is reversed: near (0.05) is 1, far is 0, clear is 0, test is `GREATER_THAN_OR_EQUAL`. `Camera` puts the far plane at four times the render distance or at the cloud range, whichever is larger.
- In `LevelRenderer`, one main pass draws opaque terrain, solid features, the sky blit (only where depth is still 0; needs Improved Fog, on by default), then translucents. With Improved Transparency (off by default) translucents get a later pass.
- The game submits once per frame. On Vulkan, `CommandEncoder.submit()` also recycles per-submit memory and blocks until the previous submit has finished on the GPU. **Phase 0:** on the dev Mac that wait is near zero (0.001 ms). The submit blocks instead inside MoltenVK, in the call for the window's next drawable, for about 7.5 ms per frame, and the game runs at the display's 120 frames per second with vsync off and no frame limit. The render thread itself uses about 1 ms of CPU per frame.

## 2. Data flow

```
loaded chunks -> capture -> column store, levels 0..n -> mesher -> GPU arena -> LOD pass
                                   |
                                  disk
```

**Source.** Chunks the client has loaded (assumed, open decision 1), from Fabric's `ClientChunkEvents.CHUNK_LOAD` and `CHUNK_UNLOAD`. The main thread only copies each section's palette (`PalettedContainer.copy()`) and biomes, and queues the copy. Light is not applied yet at `CHUNK_LOAD`, so it is captured later: TV, phase 1.

**Build.** A worker turns a chunk into columns: short, capped lists of vertical spans (bottom, top, block state, light), so cliffs and overhangs survive. Level 0 has one column per block. Each level above halves the resolution, keeping the highest surface and its most common block. Levels are cut into sections of 64 × 64 columns. Columns describe land seen from above, which suits the Overworld and the End; in the Nether Olivine is inactive in 1.0 (open decision 12).

**Store.** Sections sit in an off-heap cache with a byte cap and least-recently-used eviction. One I/O thread reads and writes LZ4-compressed region files (`lz4-java` ships with the game). Each world and dimension has its own store, with a disk cap that drops the regions visited longest ago.

**Mesh.** A worker builds quads from a section: top faces, plus side faces where neighbouring columns differ, merged greedily. A quad is a small fixed-size record with its light and biome tint baked in. Capture, store and mesher contain no Metal types.

**Upload.** The renderer owns a few large Metal buffers in shared storage, which the CPU writes directly on Apple silicon. Workers copy quads into free ranges; the render thread only swaps an offset table at the start of a frame. Old ranges are freed a few frames later, and at the VRAM cap the farthest sections go first.

**Draw.** Each frame the render thread culls sections, picks a level by distance and encodes one LOD pass. The vertex shader uses the game's own view and projection matrices, so LOD depth compares directly with the game's, and reversed float depth keeps precision far away. Beyond the vanilla far plane we raise `Camera.depthFar` with one mixin (side effects: TV, phase 2).

- *Textures.* A Metal texture array built at resource reload from the block atlas, one layer per block texture with a full mip chain. The last mip is the average colour, which covers blocks smaller than a pixel. Reading the sprite pixels: TV, phase 4.
- *Light, fog and sky.* Baked light goes through the game's lightmap texture at draw time. The render-distance fog (`FogData.renderDistanceStart`, `renderDistanceEnd`) moves out to the LOD distance, so real terrain does not fade before the LOD begins. At its far edge the LOD dithers out and the sky blit shows through. Underground, where there is no LOD to see, the fog stays where the game puts it (TV, phase 4).
- *Transparency.* The LOD is opaque and in the depth buffer before the game draws translucents, so water, glass and clouds blend over it. LOD water is opaque in 1.0.

**Transitions.** The LOD is clipped inside a radius just under the render distance, with a dithered band instead of a hard line. A per-chunk mask lets the LOD fill chunks the game has not drawn yet. Neighbouring levels overlap by one section and cross-fade with the same dither. The game fades new chunks in from the background colour (`Options.chunkSectionFadeInTime()`, 0.75 s by default), which would flash over the LOD, so Olivine skips the fade while it is active (how: TV, phase 4).

**Block changes.** A change marks its chunk dirty. The chunk is captured again when it unloads or after a quiet period, and its sections are rebuilt in the background. The client hook: TV, phase 5.

**World or dimension change.** `ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE` and `ClientPlayConnectionEvents.DISCONNECT` close the store: queued work is cancelled, pending writes go to the I/O thread, and GPU ranges are released at the next frame boundary without waiting on the GPU. Stores are keyed by save folder and dimension.

## 3. Render path

From the MoltenVK and Metal docs:

- By default MoltenVK builds one Metal command buffer per `VkSubmitInfo` and commits it on the calling thread; its own acquire and present buffers go on the same queue. Nothing exposes that buffer or its encoder, so foreign draws cannot go inside a game render pass.
- Metal runs a queue's command buffers in the order they were enqueued. A Metal pass committed on the game's queue before the game's single submit runs ahead of the whole game frame, with no CPU wait.
- The bundled `libMoltenVK.dylib` exports `vkExportMetalObjectsEXT` and the deprecated `vkGetMTLDeviceMVK`, `vkGetMTLCommandQueueMVK` and `vkGetMTLTextureMVK`. Their inputs are public getters: `VulkanDevice.vkDevice()`, `graphicsQueue()`, `VulkanGpuTexture.vkImage()`. LWJGL loads the library with `RTLD_LOCAL`, so the addresses come from `VK.getFunctionProvider()`. **Phase 0:** that lookup works, and so does `vkGetInstanceProcAddr`, which the experiment uses. `vkGetDeviceProcAddr` and LWJGL's device capabilities do not have the function, because the extension is not enabled.
- The spec wants `VK_EXT_metal_objects` enabled at device creation and each export declared at object creation. The game does neither, and the bundled MoltenVK (commit `4b715bd`, a 1.4.2 pre-release) does not check, like every release since 1.4.0. **Phase 0:** confirmed at run time. The call returns the device, the queue and the textures, and the three deprecated getters return the same objects. The strict path needs mixins in instance, device and image creation.
- MoltenVK flips Y in the shaders it converts, so ours must too. **Phase 0:** our vertex shader negates clip-space Y, and the pass takes clockwise triangles as front-facing for a mesh that is counter-clockwise seen from outside. The main colour and depth textures are private, not on a heap, and tracked by Metal (`MTLHazardTrackingModeTracked`), so Metal keeps our pass and the game's in order without help.

| Route | How | Touches in the game | Fragility | Cost per frame |
|---|---|---|---|---|
| 1. Pre-pass (recommended) | At Fabric's `LevelRenderEvents.BEFORE_RENDER_PASS` a Metal pass clears the main colour and depth and draws the LOD. The game's main pass then loads instead of clearing. | Accessor mixins for the handles; two clear arguments where `LevelRenderer` creates the main pass. | Medium: one call site. Needs Improved Fog on; with it off the sky is drawn first and would cover the LOD. | One extra pass; colour and depth stored and loaded once more than vanilla. LOD hidden behind near terrain is still shaded. |
| 2. Mid-frame | Flush the game's commands after opaque terrain, draw the LOD against real depth, continue. | Route 1's accessors, private state of `VulkanCommandEncoder` and `VulkanTransientMemory` (the public `submit()` cannot run mid-frame), and a split main pass in the default transparency mode. | High. | Two submits; up to two more store and load round trips. |
| 3. Offscreen and composite | Metal draws the LOD into its own colour and depth textures. One full-screen draw at `AFTER_OPAQUE_TERRAIN` merges them, as the game does with its cloud target. | Accessors, then public `RenderPass` calls. | Low to medium. | One extra pass, one full-screen draw, 8 bytes per pixel. It is a full-frame composite, so it fails "no full-frame copies" as written (open decision 3). |

Phase 0 builds route 1, measures route 3, which shares most of its code, and measures the plan B baseline. Route 2 is tried only if the others fail on something it alone would fix. An IOSurface or a separate layer is ruled out: it is the previous architecture, and a layer has no depth to share.

**Phase 0 results.** The test mesh is a checkerboard box of 320 × 384 × 320 blocks at the centre of the benchmark route, 10,880 quads, flat colours. Numbers are the middle of three runs of the benchmark in PLAN.md.

- Route 1 works. The box shows the right way up; terrain, entities, water and clouds hide it, and it hides the sky and the clouds behind it. Route 3 and plan B draw it too, and at the four viewpoints no pixel of the box differs in colour between the three.
- The Metal pass is encoded in the mixin that wraps the creation of the main pass, the same point as `BEFORE_RENDER_PASS`, because the change from clear to load is made there. Every pass committed was completed; none failed.
- Route 1 has a side effect the table does not list. Whatever the game records in a frame before its main pass reads the main target after our pass has cleared it and drawn into it. The game's screenshot call is such a reader: made during the tick, it saves the LOD alone on the clear colour. The screenshot key makes the same call when input is polled, before the frame is drawn; the key itself was not pressed in the test. Route 3 and plan B do not have this. One more mixin, moving that copy to the end of the frame, would fix it; it is not built.
- No route changed the frame time, because the display holds the game at 120 frames per second. The costs below are measured directly.

| Per frame | Our code on the render thread | Our Metal pass on the GPU | GPU time of the whole frame, against drawing nothing | Metal memory |
|---|---|---|---|---|
| Route 1 | 0.021 ms (p99 0.17 ms) | 0.13 ms | +0.08 ms (+0.07 to +0.15 in the three rounds) | +1 MB |
| Route 3 | 0.022 ms (p99 0.18 ms) | 0.13 ms | +0.12 ms (+0.08 to +0.17) | +33 MB |
| Plan B | 0.001 ms | none of its own | -0.05 ms (-0.08 to +0.02): no measurable change | no change |

| Per draw, from 1,000 and 10,000 separate draws | Render-thread CPU | GPU, at 10,000 draws |
|---|---|---|
| Metal (route 1) | 36 ns, all of it in our code | 17 ns in our pass; 40 ns over the whole frame |
| Plan B | 82 ns: 14 ns in the game's recording, the rest inside the driver's submit | 74 ns over the whole frame |

Plan B's draws are separate `drawIndexed` calls; multi-draw indirect was not measured. The whole-frame GPU time varies by about 0.05 ms between runs of the same variant, and the render thread's CPU time by about 0.05 ms, so smaller differences are not resolved.

**Native bridge.** One arm64 library, `libolivine.dylib`, in Objective-C++ (assumed, open decision 5), built by Gradle with `xcrun clang++` and ad-hoc signed like the game's own MoltenVK library. Fabric has no mechanism for native libraries, so the mod extracts it from the jar to a folder inside the game directory, named by content hash, and calls `System.load`; the launcher already passes `--enable-native-access=ALL-UNNAMED`. The JNI surface is coarse, with no call per draw or per quad. Shaders compile at start-up, off the render thread.

**Plan B.** Draw through the game: buffers from `GpuDevice`, a GLSL pipeline, and draws on the `RenderPass` Fabric hands out at `AFTER_OPAQUE_TERRAIN`, with multi-draw indirect where `DeviceFeatures` reports it (the bundled MoltenVK runs it on the CPU, one Metal draw per entry). Only the renderer module changes. The native library, signing and MoltenVK exports go away; uploads go through the game's command encoder on the render thread and need a byte budget per frame; and the renderer must follow every RenderPearl change. Capture, store and mesher stay as they are.

## 4. Threads and budgets

Design target: a base M1 with 16 GB, 2560 × 1600 at 60 Hz, untested: the M4 Max is the only test machine (open decision 2). Memory is unified, so the RAM and VRAM caps come out of the same 16 GB.

The render thread is the game's main thread. It copies chunks for capture, culls, encodes the LOD pass and swaps the offset table. It never touches disk, waits on the GPU or takes a lock a worker can hold. Two workers build columns, levels and meshes at utility QoS, to prefer efficiency cores (TV, phase 1). One I/O thread does all disk access. Queues are bounded and drop the farthest work first.

| Budget | Limit on the design target |
|---|---|
| LOD cost per frame | 3.0 ms of the 16.7 ms frame. Render-thread CPU: 1.0 ms average, 2.0 ms p99 |
| Interop overhead alone (the phase 0 gate) | 1.0 ms |
| Capture on the main thread | 0.3 ms per frame; the rest waits in the queue |
| RAM (heap, off-heap and native) | 512 MB |
| VRAM (Metal buffers and textures) | 768 MB |
| Disk | 2 GB per world |

These are starting values. Gates on the M4 Max are these limits divided by 6 for GPU time and 1.5 for CPU time (assumed factors, TV), which puts the phase 0 gate at 0.2 ms. **Phase 0:** route 1 measured 0.02 ms on the render thread and about 0.1 ms of GPU time per frame, inside that gate.

## 5. Compatibility

- **Fabric.** Loader 0.20.1, Loom 1.19.7 (`net.fabricmc.fabric-loom` plugin, no mappings, Gradle 9.8 or newer), Fabric API 0.168.1+26.4, `"environment": "client"`. Its level render events follow the game's renderer, which has moved in every release so far; expect them to change.
- **Performance mods.** Sodium 0.9 states experimental Vulkan support and has no 26.4 build yet. It replaces terrain drawing, so route 1's hook must be retested with it (TV, phase 5).
- **Shaders.** Iris states that Vulkan is not supported, so its users run OpenGL and Olivine stays off. Vitrail loads shader packs on the Vulkan backend (26.2 and 26.3, no 26.4 build yet). A pack replaces the game's lighting, which our shaders cannot match, so Olivine goes inactive while one is loaded (detection: TV, phase 5). No loader documents an interface for another mod's far terrain. Shader packs are out of 1.0 and a goal after it (open decision 8).
- **Single player first.** Servers are a later phase (open decision 10): one address can serve many worlds, and 26.4's spawn data carries no seed to tell them apart. 26.4 also adds a `minecraft:mod_list` payload meant to tell servers about client mods, so a server may see Olivine (TV).
- **Staying out of the way.** At start-up Olivine checks: macOS on arm64, `backendName()` is `"Vulkan"`, the device is the game's `VulkanDevice`, MoltenVK's exports resolve, the native library loads. If any check fails it logs one line, shows "inactive" in its settings, and every mixin returns the vanilla value. A run-time failure ends in the same state.

## 6. Risks, worst first

| # | Risk | Experiment that settles it |
|---|---|---|
| 1 | No Metal route meets the criteria inside the budget. | Phase 0, three-week limit, then plan B. **Phase 0:** route 1 met the written criteria on the dev Mac, with the notes in section 3. |
| 2 | Game internals move with every drop. | Stay on 26.4.x until 1.0 (open decision 13). Keep game-facing code in one small module, read each drop's notes for renderer changes, and log the hours of the first port. |
| 3 | The export relies on MoltenVK behaviour the spec does not promise. Khronos deprecated MoltenVK in October 2026 in favour of KosmicKrisp (macOS 26 or later), which will not implement `VK_EXT_metal_objects`. Neither LWJGL nor Mojang has said it will switch. | Phase 0 records which export path works and builds the plan B baseline. The risk starts with the first port after 1.0; the game-path renderer is written then if needed (open decision 9). **Phase 0:** the export works with the extension not enabled, through `vkGetInstanceProcAddr`; the plan B baseline is built and measured. |
| 4 | Budgets are extrapolated; only the M4 Max is tested. | Publish early and ask for reports from slower Macs. |
| 5 | Capture causes hitches while flying, or the caps do not hold on long flights. | Phase 1: time capture per chunk. Phases 2 and 3: loop the benchmark for 30 minutes with the caps halved. |
| 6 | Raising the far plane or moving the fog breaks clouds, the world border or transparency. | Phase 2: fixed-viewpoint screenshots in both transparency modes. |
| 7 | Orientation, winding, colour or resource tracking differ between MoltenVK's passes and ours. | Phase 0: draw the same quad through both paths and compare pixels. **Phase 0:** done with the test box at four viewpoints; see section 3. |
| 8 | The native library fails to load in some launchers (signing, library validation, quarantine: TV), or the stores question a jar with a native binary. | Phase 5: the official launcher and two third-party ones. Phase 6: CI builds the library from public source. |

## 7. Dependencies

| Dependency | License | In the jar |
|---|---|---|
| Minecraft: Java Edition 26.4 | Proprietary. The EULA allows distributing mods, not the game | No |
| Fabric Loader 0.20.1 (with Mixin and MixinExtras) | Apache-2.0 (MIT, MIT) | No |
| Fabric API 0.168.1+26.4 | Apache-2.0 | No |
| Fabric Loom 1.19.7, Gradle (build) | MIT, Apache-2.0 | No |
| LWJGL 3.4.3, MoltenVK, lz4-java, JOML, fastutil (already in the game) | BSD-3-Clause, Apache-2.0, Apache-2.0, MIT, Apache-2.0 | No |
| Metal, Foundation (macOS SDK) | Apple SDK terms, linked dynamically | No |
| mod-publish-plugin (uploads) | MIT | No |

Nothing from a third party is bundled, so the jar holds only MIT code. Everything above can be depended on from an MIT project.
