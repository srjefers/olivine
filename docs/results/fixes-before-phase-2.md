# Fixes before phase 2: results

What the plan asked of this round is under "Fixes before phase 2" in [PLAN.md](../PLAN.md). The findings and their numbers are in the [review of 2026-12-07](review-2026-12-07.md). Session A is below, and session B after it.

## Session A, 2026-12-10: what is drawn and what is measured

On the branch `jefers/fixes-before-phase-2`. Every figure is from the benchmark of the plan on the dev Mac, and is the middle one of three clean runs unless it says one run.

### The cave rule (finding 1)

A run of dark empty blocks in a column is now filled only when a block lies right above it, another right below it, and the run is at most 64 blocks tall. Any other dark run stays empty. `ColumnBuilder.fillCaves` does it, and the limit is `ColumnBuilder.CAVE_LIMIT`.

**What the screenshots show.** Two scenes were added to the benchmark driver for this, `bench/bench.sh scene platforms lod` and `bench/bench.sh scene end lod`. Each was played with the old rule and with the new one. The eight pictures are in `run/screenshots/fixes/` on the dev Mac, which Git ignores.

| Scene | Before | After |
|---|---|---|
| A platform of 64 × 64 blocks, some 95 blocks above flat ground | A solid pillar from the ground up to it, under its middle | It floats, and its underside shows |
| The same platform some 45 blocks above the ground, which is under the limit | The same pillar | The same pillar: the limit leaves it |
| The End's main island, from the side and from below | A solid base down to the bottom of the world | It floats, with its rounded underside. The obsidian pillars reach down below it, as they do in the game |

**What the limit costs.** One run for each limit. The old rule's figures are phase 1's.

| Limit | Spans per column | Heap per chunk | Quads held | Quads per frame | The pass's GPU time |
|---|---|---|---|---|---|
| The old rule | 4.3 | 9.3 KB | 4.3 million | 0.80 million | 1.98 ms |
| None | 4.36 | 9.29 KB | 4.29 million | 0.802 million | 1.97 ms |
| 64 | 4.37 | 9.30 KB | 4.31 million | 0.806 million | 1.97 ms |
| 32 | 4.42 | 9.41 KB | 4.53 million | 0.843 million | 2.06 ms |
| 16 | 4.57 | 9.70 KB | 5.13 million | 0.940 million | 2.21 ms |

A limit of 64 costs nothing that the benchmark can show: half a percent more quads than no limit at all. A limit of 32 costs 5% more quads and GPU time, and 16 costs 17% more quads and 12% more GPU time. The GPU time of the pass is already over its limit, so the limit is 64. With it, a platform wider than about 30 blocks keeps a solid base under its middle when it is 64 blocks or less above the ground. A limit of 48 was not measured.

**Next to phase 1,** with the limit at 64:

| Measure | Phase 1 | Now |
|---|---|---|
| Quads per frame | 0.80 million, in 151 sections | 0.806 million, in 151 sections |
| Spans per column | 4.3 | 4.37 |
| Heap per chunk | 9.3 KB | 9.30 KB, 66.8 MB for 7,351 chunks |
| Quads held, and their Metal memory | 4.3 million, 80 MB | 4.31 million, 80 MB |
| The pass's GPU time | 1.98 ms, 2.45 at p99 | 1.97 ms, 2.73 at p99 (2.66 to 2.74) |
| The LOD on the render thread | 0.07 ms, 0.15 to 0.23 at p99 | 0.06 ms, 0.13 at p99 |
| Capture | 0.003 ms, 0.06 at p99, 0.11 at most | 0.003 ms, 0.06 at p99, 0.12 at most |
| A worker builds a chunk, and meshes a section | 0.6 ms, 1.3 ms | 0.6 ms, 1.3 ms |

The pass's p99 is 0.28 ms higher than in phase 1 and its median is the same. The rise is not tied to a stretch of the flight, and the one run with no limit measured 2.43. It is not explained.

### The frame's GPU time (finding 2)

The benchmark's timer now keeps when the GPU started and finished each command buffer of a frame. The CSV has a new column, `gpu_busy_ns`: the time during which at least one of the frame's command buffers was running. `gpu_all_ns`, the sum, stays, and `bench/summarize.py` prints both. A frame has four command buffers at most without the LOD and five with it, and the timer keeps eight.

| GPU time of the whole frame | Added up, as before | Busy time |
|---|---|---|
| The probe: Olivine draws nothing | 3.32 ms, 4.67 at p99 | 3.32 ms, 4.67 at p99 |
| The LOD | 6.44 ms, 8.32 at p99 | 4.83 ms, 6.30 at p99 |
| Difference | 3.12 ms | 1.51 ms |

The baseline of these figures is the probe, as in phases 0 and 1: with the LOD off nothing of Olivine's runs, the timer included.

The review was right. Without the LOD's pass the game's command buffers do not overlap, and the two figures agree to a thousandth of a millisecond. With it they overlap, and the sum counts the same time twice. The LOD adds 1.51 ms to the time the GPU is busy with a frame, not 3.12. That is also less than the 1.97 ms of the pass by its own timestamps, so part of the pass runs while the game's own command buffers run.

Phase 1's sums were 3.28 and 6.50 ms; today's are 3.32 and 6.44.

### Also seen

- **Hitches.** The three runs of the LOD have 0, 3 and 1, and the probe's have none. The runs with other limits have 0 (32), 1 (none) and 2 (16). Each is one frame of 17 to 24 ms. In four of the seven the GPU had been busy for 15 to 19 ms with the frame before. Two more waited 9 and 15 ms for an earlier frame to finish on the GPU, and one shows neither. Phase 1 had 1, 0 and 0. No baseline with the LOD off was flown in this session.
- **Memory.** The process's footprint peaks at 4,637 MB (4,589 to 4,669), against 4,589 MB in phase 1 (4,544 to 4,590). The columns' heap and the Metal memory did not grow. Not followed.
- **Two runs of the probe were disturbed** and do not count: the display stopped pacing the game in both.

### Decided 2026-12-10

- The eight screenshots are accepted, and session A is done.
- The limit stays at 64 blocks. At 32 the lower platform of the scene would float too, for 5% more quads and GPU time.

### Left to your judgement

- Which figure judges the LOD's GPU cost at the exit of phase 2: the pass's own time (1.97 ms) or what it adds to the frame's busy time (1.51 ms). Assumed until you say: the pass's own time, as in phase 1.

### Runs

- The LOD at limit 64: `20261210-185528-lod-cave64`, `20261210-191832-lod` and `20261210-192223-lod`.
- The probe: `20261210-190311-probe`, `20261210-192615-probe` and `20261210-193007-probe`. Disturbed and not counted: `20261210-190703-probe` and `20261210-191055-probe`.
- Other limits, one run each: `20261210-184719-lod` (32), `20261210-185136-lod-cave4095` (none) and `20261210-185920-lod-cave16` (16). A limit other than the built-in one is set with `-Polivine.debug.caveLimit`.

The raw files are in `run/bench/results/` on the dev Mac, which Git ignores.

## Session B, 2026-12-10: failing without breaking the game

On the same branch. Each case was forced once in the game on the dev Mac, standing at the benchmark's four viewpoints (`bench/bench.sh shots`). The launches are named under "Runs".

### A mixin target that is not found (finding 4)

**How Mixin allows it.** It does not, by itself. Read in the sources of the versions the game runs with, Mixin 0.8.7 (Fabric's 0.17.5) and MixinExtras 0.5.5:

- An injector that injects fewer times than its `require` throws an `Error`, which stops the game whether the configuration is `required` or not. For `@WrapOperation` the count is made after all mixins are applied.
- An injector with `require` 0 that finds nothing is skipped, and nothing reports it.
- A mixin whose target class, shadow or accessor is missing stops the game in a `required` configuration. In one that is not, it is logged and skipped.
- A configuration's plugin can name the mixins itself, and Mixin applies those.

**What was built.** `game/Hooks` is the plugin of Olivine's mixin configuration, and it names the mixins. Before any is applied it reads their annotations and looks up every class, field, method and call they target in the game's code, as Mixin reads it. If one is missing no mixin is applied, the game starts as it does without Olivine, and the mod logs `Olivine is inactive:` with what was not found. The configuration is no longer `required` and no injector is, so Mixin does not stop the game on Olivine's account.

The hooks that time the game's calls are now in mixins of their own, `MinecraftTimingMixin` and `VulkanCommandEncoderMixin`. The plugin names them only when the benchmark records frames (`bench/bench.sh run`). The log lists the mixins in use: four at the viewpoints, six in a flight.

**Forced.** A mixin was pointed at something the game does not have, for one launch, and put back.

| Changed for the launch | The log said | The game |
|---|---|---|
| `LevelRendererMixin` targets `lambda$addMainPass$9` | `no method lambda$addMainPass$9 in LevelRenderer` | Started, opened the world, took its four screenshots with no LOD in them, and quit when the driver told it to |
| Three at once: the call `submit(I)V`, the accessor's field `backendGone`, the shadow field `levelRenderStateGone` | `no field backendGone of the same type in FrontendGpuDevice; no field levelRenderStateGone of the same kind in LevelRenderer; no call to CommandEncoder.submit in Minecraft.renderFrame` | The same |

**What it does not cover.**

- The check reads the game's code before any mod's mixin has changed it. If another mod removes a call that Olivine hooks, the check passes, the hook is missing and nothing says so.
- Game code that Olivine calls outside its mixins is not checked. `fabric.mod.json` keeps Olivine out of other game versions.
- The check knows the forms of annotation Olivine uses today. A mixin written in another form fails it until the form is added to `Hooks`, on purpose.
- `LevelRendererMixin` still targets `lambda$addMainPass$0`. If the compiler gives that lambda another number, Olivine is inactive.

### A failed Metal pass (finding 3), and the deferred screenshots (finding 9)

**What was built.** The renderer asks every frame whether the GPU has finished a pass of the LOD with an error. When it has, the LOD goes inactive with Metal's reason in the log, and the game's main pass clears again from that frame on. The GPU reports a failure after the frame is gone, so the frames in between have loaded what the pass should have drawn. How many they are was not measured.

Screenshots are put off to the end of their frame only while a pass of the LOD can come ahead of the game: there is a world the LOD covers, the renderer has not given up, and Improved Fog is on. Before, they were put off whenever the LOD was installed.

**A pass could not be made to fail for real.** Six harmless misuses were tried in a Metal program outside the game: binding a buffer whose memory had been given back, drawing into a texture in that state and into a volatile one, copying out of such a texture and out of such a buffer, and loading and storing a memoryless texture. On the M4 Max every command buffer finished without an error. What is left, a pass that runs for seconds or reads memory it does not have, could disturb the game's own passes and was not tried. So the forced case starts where Metal reports the failure: `-Polivine.debug.failPass=n` counts the n-th pass as failed. What a real failure does to the game's own passes is not known. The program was not kept.

**Forced.** Both launches record their screenshots during the tick, as the screenshot key does (`-Polivine.bench.earlyShots=true`).

| Launch | The log said | Screenshots put off | The pictures |
|---|---|---|---|
| The LOD as it is | `LOD started` | 4 of 4 | Whole frames, with the LOD |
| The first pass counted as failed | `Olivine is inactive: a Metal pass failed on the GPU: counted as failed by olivine.debug.failPass`, then `LOD inactive` | 0 of 4 | Whole frames, with no LOD and nothing left over where it was |

After the failure the game went on at 120 frames per second and quit when the driver told it to.

### The MoltenVK setting (finding 5)

**How it is read.** In MoltenVK's source at the commit the game bundles (`4b715bd`, version 1.4.2):

- A queue reads `synchronousQueueSubmits` once, when it is made. With it off, every submit is handed to a dispatch queue of MoltenVK's own. This is what the review read at a newer commit.
- The setting is on by default, and the environment variable `MVK_CONFIG_SYNCHRONOUS_QUEUE_SUBMITS` sets it.
- `vkGetMoltenVKConfigurationMVK` gives the global configuration and copies as many bytes of it as it is asked for. The setting is its third 32-bit field. The bundled library exports the function.
- A game can hand MoltenVK other settings with its instance, and those would not show in the global configuration. The game's classes name no such settings.

**What was built.** The renderer reads the setting when it sets up. With it off, or when it cannot be read, the LOD is inactive. The benchmark's CSV now records the setting in its `moltenvk_export` line.

**Forced.** One launch with `MVK_CONFIG_SYNCHRONOUS_QUEUE_SUBMITS=0`. The log said `MoltenVK submits: from a queue of its own` and `Olivine is inactive: MoltenVK is set to submit from a queue of its own (MVK_CONFIG_SYNCHRONOUS_QUEUE_SUBMITS is off), so the LOD could be drawn after the game's frame instead of before it`. The game itself ran with the setting off, at 120 frames per second, and took its four screenshots with no LOD. A launch without the variable said `MoltenVK submits: synchronous`.

Whether the LOD really is drawn out of order with the setting off was not tried. The phase 0 experiment does not read the setting.

### The benchmark

Three clean flights of the LOD on mains power, as session A's were: the middle one of the three, with the lowest and highest in brackets.

| Measure | Session A | Now |
|---|---|---|
| Quads per frame | 0.806 million, in 151 sections | 0.806 million, in 151 sections |
| Quads held, and their Metal memory | 4.31 million, 80 MB | 4.31 million, 80 MB |
| Heap of the columns | 66.8 MB for 7,351 chunks | 66.8 MB for 7,351 chunks |
| The pass's GPU time | 1.97 ms (1.96 to 1.97) | 1.96 ms (1.92 to 2.00) |
| The same at p99 | 2.73 ms (2.66 to 2.74) | 2.66 ms (2.47 to 2.67) |
| The frame's GPU time, busy | 4.83 ms, 6.30 at p99 | 4.84 ms (4.71 to 4.91), 6.35 at p99 |
| The frame's GPU time, added up | 6.44 ms, 8.32 at p99 | 6.44 ms (6.23 to 6.57), 8.40 at p99 |
| The LOD on the render thread | 0.06 ms, 0.13 at p99 | 0.06 ms, 0.11 at p99 |
| Capture | 0.003 ms, 0.06 at p99, 0.12 at most | 0.003 ms, 0.06 at p99, 0.11 at most |
| A worker builds a chunk, and meshes a section | 0.61 ms, 1.27 ms | 0.61 ms, 1.25 ms |
| Hitches | 0, 3 and 1 | 0, 2 and 1 |
| Peak footprint | 4,637 MB (4,589 to 4,669) | 4,572 MB (4,501 to 4,640) |

The LOD draws what it drew, and its costs are where they were, within what one flight differs from the next. In each flight every pass committed was completed and none failed: 26,350, 26,318 and 26,299. The columns for the game's blocking calls are filled, so the timing mixins are in place in a flight.

**On battery power.** The session did not check the power source before it flew, and its first three flights were flown with the Mac unplugged. They were flown again on mains power when you asked, and those are the ones in the table. The battery flights agree with it: the pass took 1.99 ms (1.96 to 2.00) and 2.46 at p99 (2.44 to 2.47), the GPU was busy with a frame for 4.86 ms and 6.19 at p99, the LOD took 0.06 ms on the render thread, the hitches were 0, 1 and 1, and the footprint peaked at 4,605 MB. The render thread used 0.80 ms of CPU time per frame in both sets, so the 0.1 ms that the plan gives for battery power did not show in these flights.

**The pass's p99 sits at one of two levels**, about 2.45 ms or about 2.70 ms, and with the same code it changes from one flight to the next: 2.66, 2.67 and 2.47 in the three flights of the table. Phase 1's three were at 2.44 to 2.45, session A's at 2.66 to 2.74 and the battery flights at 2.44 to 2.47. The median does not move with it. What decides the level is not known. A flight of the code as it was before the session was tried twice for comparison, on battery power, and both were disturbed.

### Also seen

- **A locked screen.** One of the launches with a broken mixin ran while the Mac's screen was locked. The game drew about a frame a second, and the launch took 21 minutes in place of 45 seconds. `bench/bench.sh` does not notice a locked screen.
- **Flights the display did not pace.** One flight of the LOD was disturbed for most of its length, and the two flights of the earlier code for all of it: the game ran at about 213 frames per second. In those two the same pass, with the same quads, took 0.57 ms on the GPU, and the frame kept the GPU busy for 1.42 and 1.43 ms; paced, on the same battery power, they took 1.99 and 4.86 ms. A guess, not followed: at 120 frames per second the GPU has little to do and runs slowly, and the paced figures measure that. It bears on the GPU limit that phase 2 has to judge.
- **Three of the nine flights were disturbed** this evening, all three on battery power: one of the LOD's and the two of the earlier code. Session A names two disturbed among its eleven, on mains power. What makes the display stop pacing the game is not known.
- **The power source.** `bench/bench.sh` records it with each run and does not say when the Mac is on battery power.

### Runs

- At the viewpoints, with the LOD as it is: `20261210-201138-lod-hooks`, `20261210-220633-lod-early` (screenshots recorded during the tick) and `20261210-220847-lod-mvksync`.
- Forced: `20261210-201239-lod-notarget1` and `20261210-201329-lod-notarget2` (mixin targets), `20261210-220714-lod-failpass` (a failed pass) and `20261210-220928-lod-mvkasync` (MoltenVK).
- Flights of the LOD on mains power, the ones in the table: `20261210-224217-lod`, `20261210-224609-lod` and `20261210-225000-lod`.
- Flights of the LOD on battery power: `20261210-221021-lod`, `20261210-221804-lod` and `20261210-222207-lod`. Disturbed and not counted: `20261210-221412-lod`.
- Flights of the earlier code, commit `990cbd0`, on battery power and both disturbed: `20261210-222615-lod-before` and `20261210-223043-lod-before`.

The logs and the raw files are in `run/bench/results/` on the dev Mac, and the screenshots in `run/screenshots/` under the same names. Git ignores both.
