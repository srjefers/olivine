package io.github.srjefers.olivine.bench;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceInfo;
import io.github.srjefers.olivine.Olivine;
import io.github.srjefers.olivine.game.FrameHooks;
import io.github.srjefers.olivine.game.Hooks;
import io.github.srjefers.olivine.game.LateScreenshots;
import java.io.File;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.GraphicsPreset;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;

/**
 * Development driver for the benchmark in docs/PLAN.md.
 *
 * <p>It opens the test world, flies the fixed route in spectator mode, records
 * every frame and quits. It can also create the world and take screenshots at
 * fixed viewpoints. Everything runs from the client tick; the per-frame part
 * only stores numbers in arrays.
 */
public final class BenchDriver implements ClientTickEvents.EndTick, FrameHooks.FrameListener {
	private enum Phase { BOOT, ENTERING, STOPS, PRELAP, SETTLE, FLY, SHOTS, LEFT, FINISHING, DONE }

	/**
	 * One place the driver goes to and waits at.
	 *
	 * @param shot whether SHOTS takes a screenshot here
	 * @param use whether the use key is held down here, which looks through a spyglass the player holds
	 * @param hud whether the HUD is shown here, and with it the hand of a player who is not a spectator
	 * @param passing whether SHOTS only passes through: it goes on as soon as the chunks here are loaded and the LOD has copied them
	 * @param leave whether the world is left here for the title screen, for LEAVE_TICKS, and then opened again
	 * @param holdTicks how long the camera stands here once the chunks have settled, writing the LOD's state every 5 s; 0 for the usual wait
	 * @param commands run on the server once the chunks here have settled
	 */
	record Stop(String name, Route.Pose pose, boolean shot, boolean use, boolean hud, boolean passing, boolean leave, int holdTicks,
		String... commands) {
		Stop(String name, Route.Pose pose) {
			this(name, pose, true);
		}

		Stop(String name, Route.Pose pose, boolean shot, String... commands) {
			this(name, pose, shot, false, commands);
		}

		Stop(String name, Route.Pose pose, boolean shot, boolean use, String... commands) {
			this(name, pose, shot, use, false, false, false, 0, commands);
		}

		/** The same stop with the HUD shown. */
		Stop withHud() {
			return new Stop(this.name, this.pose, this.shot, this.use, true, this.passing, this.leave, this.holdTicks, this.commands);
		}

		/** A stop on the way to somewhere else: no picture, no commands, and no wait beyond the chunks. */
		static Stop passing(String name, Route.Pose pose) {
			return new Stop(name, pose, false, false, false, true, false, 0);
		}

		/** A stop at which the world is left for the title screen, and opened again after LEAVE_TICKS. */
		static Stop leaving(String name, Route.Pose pose) {
			return new Stop(name, pose, false, false, false, false, true, 0);
		}

		/** A stop at which the camera stands still for a while, with no picture. */
		static Stop standing(String name, Route.Pose pose, int seconds) {
			return new Stop(name, pose, false, false, false, false, false, seconds * 20);
		}
	}

	/** After a stop's commands the driver waits this many ticks: a change of dimension or of light has to reach the client. */
	private static final int COMMAND_WAIT_TICKS = 200;
	/** At a stop that leaves the world, the driver stays on the title screen this long, writing the LOD's memory each second. */
	private static final int LEAVE_TICKS = 20 * 15;

	/** Frames recorded per run at most; about 30 MB of arrays for 400,000. */
	private static final int LOG_CAPACITY = BenchConfig.FRAME_CAPACITY;
	private static final int ENTER_TIMEOUT_TICKS = 20 * 300;

	/** Set by the renderer: bytes the Metal device has allocated, or -1. */
	public static volatile LongSupplier metalBytes = () -> -1L;
	/** Bytes of the LOD's files of the world being played. */
	public static volatile LongSupplier lodDiskBytes = () -> 0L;
	/** Set by the renderer: GPU time of the LOD pass per recorded frame, or null. */
	public static volatile Supplier<long[]> lodGpuNsByFrame = () -> null;
	/**
	 * Set by the renderer: for the command buffers of each recorded frame, their summed GPU time, the time during
	 * which at least one of them was running, and how many there were, as MetalNative.queueTimesByFrame gives them; or null.
	 */
	public static volatile Supplier<long[][]> queueGpuNsByFrame = () -> null;
	/** Set by the renderer: told the index of the recorded frame being drawn, or -1 when none is. */
	public static volatile IntConsumer frameIndexSink = index -> { };
	/**
	 * Set by the renderer: nanoseconds the frame that just ended spent waiting
	 * for the window's next drawable, or -1 when nothing measures it.
	 */
	public static volatile LongSupplier drawableWaitNs = () -> -1L;
	/** Set by the LOD: false while chunks wait to be copied, built or meshed. */
	public static volatile BooleanSupplier lodIdle = () -> true;
	/** Set by the LOD: false while a chunk the client has loaded waits to be copied. */
	public static volatile BooleanSupplier lodCaptured = () -> true;
	/** Set by the LOD: the borders between levels that the frame in hand looks at from the coarser side. */
	public static volatile IntSupplier lodCoarseSideBorders = () -> 0;
	/**
	 * Set by the LOD: writes its state to the log. The line gives the GPU time of the passes finished since the
	 * line before it, so the driver asks for one when it begins to stand at a stop and one when it takes the picture.
	 */
	public static volatile Runnable lodLog = () -> { };
	/** Set by the renderer: extra header lines for the CSV. */
	public static volatile Supplier<Map<String, String>> rendererInfo = Map::of;
	/** Set by the renderer: fills in the LOD's figures for a recorded frame, in the order of FrameLog.LOD_COLUMNS. */
	public static volatile Consumer<long[]> lodCapCounts = values -> java.util.Arrays.fill(values, -1L);
	/** Fills the RAM cap's columns of a frame, from index 7: see Lod.ramCounts. */
	public static volatile Consumer<long[]> lodRamCounts = values -> java.util.Arrays.fill(values, 7, 14, -1L);
	private final long[] lodValues = new long[FrameLog.LOD_COLUMNS.length];
	/** True while the world that a stop left is being opened again. */
	private boolean reentering;

	private final ProcessMemory memory = new ProcessMemory();
	private final ThreadClock renderThreadClock = new ThreadClock();
	private long lastRenderCpuNs;
	private final FrameLog log = BenchConfig.MODE == BenchConfig.Mode.RUN ? new FrameLog(LOG_CAPACITY) : null;

	private Phase phase = Phase.BOOT;
	private int phaseTicks;
	private String settingsAtStart = "";

	private final List<Stop> stops = new ArrayList<>();
	private int stopIndex;
	private int settleTicks;
	private int stableTicks;
	private int lastChunkCount = -1;
	private int afterSettleTicks;

	/** The lap before the measured flight is flown at this many times the route's speed. */
	private static final int PRELAP_SPEED = 2;
	private int prelapTick;
	/** How many of the pictures asked for at given ticks of the lap have been taken. */
	private int tickShots;
	private int flyTick;
	private long flyStartNs;
	/** Frames drawn since the chunks settled at the current viewpoint, and the time the LOD took of the render thread in them. */
	private int stillFrames;
	private long stillStartNs;
	private long stillLodCpuNs;
	/** The file name of a screenshot to take at the end of the current frame, or null. */
	private String pendingShot;
	/** Pictures taken during the lap so far, and the frames since the last of them. */
	private int lapShots;
	private int framesSinceLapShot = LAP_SHOT_GAP;
	/** At least this many frames lie between two pictures of the lap, so that they spread over it. */
	private static final int LAP_SHOT_GAP = 30;
	private long lastFrameNs;
	/** The frames of the first 30 seconds in a world, to compare joining with the LOD's files and without them. */
	private static final long JOIN_WATCH_NS = 30_000_000_000L;
	private long joinWatchStartNs = -1L;
	private int joinFrames;
	private int joinLate;
	private long joinLongestNs;
	private long joinLongestAtNs;
	private long joinLodCpuMaxNs;
	/** The frames from a stop that changes the world, by a command or by leaving, until the next such stop or for 30 s. */
	private long changeStartNs = -1L;
	private String changeName = "";
	private int changeFrames;
	private int changeLate;
	private long changeLongestNs;
	private long changeLongestAtNs;
	private long changeLodCpuMaxNs;
	/** Of the longest frame of the change: the render thread's CPU time, the LOD's part of it, the wait for the drawable. */
	private long changeLongestCpuNs;
	private long changeLongestLodNs;
	private long changeLongestDrawableNs;
	/**
	 * The JVM's collectors, read at the end of every frame: the collections that ended since the frame before, and the
	 * time the collectors give for them, in ms. G1's three beans count its pauses, the concurrent cycle's included.
	 */
	private final GarbageCollectorMXBean[] collectors = ManagementFactory.getGarbageCollectorMXBeans().toArray(new GarbageCollectorMXBean[0]);
	private long lastGcCount;
	private long lastGcMs;
	/** What reading the collectors cost the render thread, over every frame, and the longest read. */
	private long gcReadNs;
	private long gcReadMaxNs;
	private long gcReads;
	/** The collections in the first 30 s in a world, and the frames they ended in. */
	private int joinGcFrames;
	private long joinGcCount;
	private long joinGcMs;
	/** Each late frame of the first 30 s: when, how long, the render thread's CPU, the LOD's part, the drawable's wait, collections, their ms. */
	private static final int JOIN_LATE_KEPT = 64;
	private final long[][] joinLateFrames = new long[JOIN_LATE_KEPT][7];

	private BenchDriver() {
		this.readCollectors();
	}

	/** The collections that ended between the last two reads of the collectors, and their ms. */
	private final long[] gcSinceLast = new long[2];

	/** Reads the collectors' totals, keeps them, and puts what came since the read before in gcSinceLast. */
	private void readCollectors() {
		long start = System.nanoTime();
		long count = 0L;
		long ms = 0L;
		for (GarbageCollectorMXBean collector : this.collectors) {
			count += Math.max(0L, collector.getCollectionCount());
			ms += Math.max(0L, collector.getCollectionTime());
		}
		long took = System.nanoTime() - start;
		this.gcReadNs += took;
		this.gcReadMaxNs = Math.max(this.gcReadMaxNs, took);
		this.gcReads++;
		this.gcSinceLast[0] = count - this.lastGcCount;
		this.gcSinceLast[1] = ms - this.lastGcMs;
		this.lastGcCount = count;
		this.lastGcMs = ms;
	}

	public static void install() {
		BenchDriver driver = new BenchDriver();
		instance = driver;
		ClientTickEvents.END_CLIENT_TICK.register(driver);
		FrameHooks.setListener(driver);
		Olivine.LOG.info("Benchmark driver on: mode={} variant={} world={}", BenchConfig.MODE, BenchConfig.VARIANT, BenchConfig.WORLD);
	}

	private static volatile BenchDriver instance;

	/**
	 * The index the frame being drawn will have in the CSV, or -1 when frames
	 * are not being recorded. The renderer tags its GPU timings with it.
	 */
	public static int currentFrameIndex() {
		BenchDriver driver = instance;
		return driver != null && driver.phase == Phase.FLY ? driver.log.count() : -1;
	}

	@Override
	public void onFrameEnd(long nowNs) {
		long lodCpu = FrameHooks.takeLodCpuNs();
		long capture = FrameHooks.takeCaptureNs();
		// This runs on the render thread, so the difference is the CPU time that thread used in the frame.
		long renderCpuNow = this.renderThreadClock.nowNs();
		long renderCpu = renderCpuNow - this.lastRenderCpuNs;
		this.lastRenderCpuNs = renderCpuNow;
		long drawableWait = drawableWaitNs.getAsLong();
		this.readCollectors();
		long gcCount = this.gcSinceLast[0];
		long gcMs = this.gcSinceLast[1];
		this.stillFrames++;
		this.stillLodCpuNs += lodCpu;
		if (this.joinWatchStartNs >= 0L) {
			long frame = nowNs - this.lastFrameNs;
			this.joinFrames++;
			if (gcCount > 0L) {
				this.joinGcFrames++;
				this.joinGcCount += gcCount;
				this.joinGcMs += gcMs;
			}
			if (frame > 16_667_000L) {
				if (this.joinLate < JOIN_LATE_KEPT) {
					long[] late = this.joinLateFrames[this.joinLate];
					late[0] = nowNs - this.joinWatchStartNs;
					late[1] = frame;
					late[2] = renderCpu;
					late[3] = lodCpu;
					late[4] = drawableWait;
					late[5] = gcCount;
					late[6] = gcMs;
				}
				this.joinLate++;
			}
			if (frame > this.joinLongestNs) {
				this.joinLongestNs = frame;
				this.joinLongestAtNs = nowNs - this.joinWatchStartNs;
			}
			this.joinLodCpuMaxNs = Math.max(this.joinLodCpuMaxNs, lodCpu);
			if (nowNs - this.joinWatchStartNs >= JOIN_WATCH_NS) {
				Olivine.LOG.info("The first {} s in the world: {} frames, {} over 16.7 ms, the longest {} ms at {} s; the LOD's longest on the render thread {} us",
					JOIN_WATCH_NS / 1_000_000_000L, this.joinFrames, this.joinLate, String.format("%.2f", this.joinLongestNs / 1e6),
					String.format("%.1f", this.joinLongestAtNs / 1e9), this.joinLodCpuMaxNs / 1000L);
				this.logJoinLateFrames();
				this.joinWatchStartNs = -1L;
			}
		}
		if (this.changeStartNs >= 0L) {
			long frame = nowNs - this.lastFrameNs;
			this.changeFrames++;
			if (frame > 16_667_000L) {
				this.changeLate++;
			}
			if (frame > this.changeLongestNs) {
				this.changeLongestNs = frame;
				this.changeLongestAtNs = nowNs - this.changeStartNs;
				this.changeLongestCpuNs = renderCpu;
				this.changeLongestLodNs = lodCpu;
				this.changeLongestDrawableNs = drawableWait;
			}
			this.changeLodCpuMaxNs = Math.max(this.changeLodCpuMaxNs, lodCpu);
			if (nowNs - this.changeStartNs >= JOIN_WATCH_NS) {
				this.endChangeWatch(nowNs);
			}
		}
		if (this.phase == Phase.FLY) {
			Minecraft mc = Minecraft.getInstance();
			this.log.add(
				nowNs - this.flyStartNs,
				this.flyTick,
				nowNs - this.lastFrameNs,
				lodCpu,
				this.memory.footprintBytes(),
				metalBytes.getAsLong(),
				mc.getWindow().isFocused(),
				FrameHooks.acquireNs,
				FrameHooks.submitNs,
				FrameHooks.presentNs,
				FrameHooks.queueSubmitNs,
				FrameHooks.awaitNs,
				renderCpu,
				drawableWait,
				capture);
			lodCapCounts.accept(this.lodValues);
			lodRamCounts.accept(this.lodValues);
			Runtime runtime = Runtime.getRuntime();
			long committed = runtime.totalMemory();
			this.lodValues[14] = committed - runtime.freeMemory();
			this.lodValues[15] = committed;
			this.lodValues[16] = gcCount;
			this.lodValues[17] = gcMs;
			this.log.setLod(this.lodValues);
			this.log.setDisk(lodDiskBytes.getAsLong());
			frameIndexSink.accept(this.log.count());
		}
		this.lastFrameNs = nowNs;
	}

	/**
	 * Screenshots are copied here, when the whole frame has been recorded, so
	 * they show the frame as it is presented. A copy recorded earlier in the
	 * frame, as the game's screenshot key does, runs before the game's main
	 * pass but after a Metal pass committed for the same frame.
	 */
	@Override
	public void onBeforeSubmit() {
		String file = this.pendingShot;
		if (file != null) {
			this.pendingShot = null;
			Minecraft mc = Minecraft.getInstance();
			Screenshot.grab(mc.gameDirectory, file, mc.gameRenderer.mainRenderTarget(), 1, message -> { });
		}
		if (this.phase == Phase.PRELAP && this.tickShots < BenchConfig.LAP_SHOT_TICKS.length
			&& this.prelapTick >= BenchConfig.LAP_SHOT_TICKS[this.tickShots]) {
			Minecraft mc = Minecraft.getInstance();
			String shot = BenchConfig.VARIANT + "-tick-" + BenchConfig.LAP_SHOT_TICKS[this.tickShots++] + ".png";
			Screenshot.grab(mc.gameDirectory, shot, mc.gameRenderer.mainRenderTarget(), 1, message -> { });
			Olivine.LOG.info("Lap screenshot {} at tick {} of the lap, asked for: {} borders seen from the coarser side",
				shot, this.prelapTick, lodCoarseSideBorders.getAsInt());
			lodLog.run();
		}
		if (this.phase == Phase.PRELAP && this.lapShots < BenchConfig.LAP_SHOTS && this.framesSinceLapShot++ >= LAP_SHOT_GAP) {
			// The LOD's pass for this frame is already encoded, so the count is this frame's.
			int borders = lodCoarseSideBorders.getAsInt();
			if (borders > 0) {
				this.framesSinceLapShot = 0;
				Minecraft mc = Minecraft.getInstance();
				String shot = BenchConfig.VARIANT + "-lap-" + String.format("%02d", ++this.lapShots) + ".png";
				Screenshot.grab(mc.gameDirectory, shot, mc.gameRenderer.mainRenderTarget(), 1, message -> { });
				Olivine.LOG.info("Lap screenshot {} at tick {} of the lap: {} borders seen from the coarser side", shot, this.prelapTick, borders);
				lodLog.run();
			}
		}
	}

	@Override
	public void onEndTick(Minecraft mc) {
		this.phaseTicks++;
		switch (this.phase) {
			case BOOT -> this.boot(mc);
			case ENTERING -> this.entering(mc);
			case STOPS -> this.visitStops(mc);
			case PRELAP -> this.prelap(mc);
			case SETTLE -> this.settleBeforeFlight(mc);
			case FLY -> this.fly(mc);
			case SHOTS -> this.takeShots(mc);
			case LEFT -> this.awayFromTheWorld(mc);
			case FINISHING -> {
				// The last frames' GPU times arrive a little after the frames themselves.
				if (this.phaseTicks == 20 && BenchConfig.MODE == BenchConfig.Mode.RUN && this.flyTick >= Route.TOTAL_TICKS) {
					this.writeResults(mc);
				}
				if (this.phaseTicks > 40) {
					this.to(Phase.DONE);
					mc.stop();
				}
			}
			case DONE -> { }
		}
	}

	private void to(Phase next) {
		this.phase = next;
		this.phaseTicks = 0;
	}

	private void fail(Minecraft mc, String why) {
		Olivine.LOG.error("BENCH FAILED: {}", why);
		this.to(Phase.DONE);
		mc.stop();
	}

	// ---- start-up -------------------------------------------------------

	private void boot(Minecraft mc) {
		if (!mc.isGameLoadFinished() || mc.gui.overlay() != null || this.phaseTicks < 40) {
			return;
		}
		String before = settingsSnapshot(mc);
		applySettings(mc);
		this.settingsAtStart = settingsSnapshot(mc);
		boolean changed = !before.equals(this.settingsAtStart);
		Olivine.LOG.info("Benchmark settings: {}", this.settingsAtStart);

		if (BenchConfig.MODE == BenchConfig.Mode.PREPARE) {
			mc.options.save();
			Olivine.LOG.info("BENCH PREPARED: options written (changed={})", changed);
			this.to(Phase.FINISHING);
			return;
		}
		if (changed) {
			mc.options.save();
			this.fail(mc, "game options were not the benchmark's; they are written now, start again");
			return;
		}
		DeviceInfo device = RenderSystem.getDevice().getDeviceInfo();
		if (!"Vulkan".equals(device.backendName())) {
			this.fail(mc, "the graphics backend is " + device.backendName() + ", not Vulkan");
			return;
		}
		if (BenchConfig.MODE == BenchConfig.Mode.RUN && Hooks.failure() != null) {
			// Frames are counted and timed by the hooks.
			this.fail(mc, "no frame can be recorded: " + Hooks.failure());
			return;
		}

		File saveDir = new File(new File(mc.gameDirectory, "saves"), BenchConfig.WORLD);
		if (BenchConfig.MODE == BenchConfig.Mode.GENERATE && !BenchConfig.EXTEND) {
			if (saveDir.exists()) {
				this.fail(mc, "the world " + saveDir + " already exists; delete it to generate it again");
				return;
			}
			LevelSettings settings = new LevelSettings(
				BenchConfig.WORLD, GameType.SPECTATOR, LevelSettings.DifficultySettings.DEFAULT, true, WorldDataConfiguration.DEFAULT);
			WorldOptions worldOptions = new WorldOptions(Route.SEED, true, false);
			mc.createWorldOpenFlows().createFreshLevel(
				BenchConfig.WORLD, settings, worldOptions, WorldPresets::createNormalWorldDimensions, mc.gui.screen());
		} else {
			if (!saveDir.isDirectory()) {
				this.fail(mc, "the world " + saveDir + " does not exist; generate it first");
				return;
			}
			mc.createWorldOpenFlows().openWorld(BenchConfig.WORLD, () -> this.fail(mc, "opening the world was cancelled"));
		}
		this.to(Phase.ENTERING);
	}

	/** What the late frames of the first 30 s in a world were made of, one line each, and the collections in that time. */
	private void logJoinLateFrames() {
		int withGc = 0;
		for (int i = 0; i < Math.min(this.joinLate, JOIN_LATE_KEPT); i++) {
			long[] late = this.joinLateFrames[i];
			if (late[5] > 0L) {
				withGc++;
			}
			Olivine.LOG.info("Late frame {} of the first 30 s: at {} s, {} ms; render thread CPU {} us, the LOD {} us, drawable wait {} us; collections {}, {} ms",
				i + 1, String.format("%.2f", late[0] / 1e9), String.format("%.2f", late[1] / 1e6), late[2] / 1000L, late[3] / 1000L,
				late[4] / 1000L, late[5], late[6]);
		}
		Olivine.LOG.info("The first 30 s in the world: {} collections in {} frames, {} ms by the collectors; {} of the {} late frames had one. "
				+ "Reading the collectors took {} ns a frame on average, {} us at most",
			this.joinGcCount, this.joinGcFrames, this.joinGcMs, withGc, this.joinLate,
			this.gcReads == 0L ? 0L : this.gcReadNs / this.gcReads, this.gcReadMaxNs / 1000L);
		Runtime runtime = Runtime.getRuntime();
		Olivine.LOG.info("After the first 30 s in the world: the process's footprint {} MB, the Java heap {} MB used of {} MB committed, Metal {} MB",
			this.memory.footprintBytes() >> 20, (runtime.totalMemory() - runtime.freeMemory()) >> 20, runtime.totalMemory() >> 20,
			metalBytes.getAsLong() >> 20);
	}

	/** Starts counting the frames of a change of world, and ends the count of the one before. */
	private void startChangeWatch(String name) {
		long now = System.nanoTime();
		if (this.changeStartNs >= 0L) {
			this.endChangeWatch(now);
		}
		this.changeStartNs = now;
		this.changeName = name;
		this.changeFrames = 0;
		this.changeLate = 0;
		this.changeLongestNs = 0L;
		this.changeLongestAtNs = 0L;
		this.changeLodCpuMaxNs = 0L;
	}

	private void endChangeWatch(long now) {
		Olivine.LOG.info("After the change at stop {}: {} frames in {} s, {} over 16.7 ms, the longest {} ms at {} s (render thread CPU {} us, "
				+ "the LOD's part {} us, drawable wait {} us); the LOD's longest on the render thread {} us",
			this.changeName, this.changeFrames, String.format("%.1f", (now - this.changeStartNs) / 1e9), this.changeLate,
			String.format("%.2f", this.changeLongestNs / 1e6), String.format("%.1f", this.changeLongestAtNs / 1e9), this.changeLongestCpuNs / 1000L,
			this.changeLongestLodNs / 1000L, this.changeLongestDrawableNs / 1000L, this.changeLodCpuMaxNs / 1000L);
		this.changeStartNs = -1L;
	}

	private void entering(Minecraft mc) {
		if (this.phaseTicks > ENTER_TIMEOUT_TICKS) {
			this.fail(mc, "the world did not load; screen=" + mc.gui.screen());
			return;
		}
		if (mc.player == null || mc.level == null || mc.gui.screen() != null || mc.gui.overlay() != null) {
			return;
		}
		LocalPlayer player = mc.player;
		Olivine.LOG.info("Entered the world at {} {} {}", player.getX(), player.getY(), player.getZ());
		this.joinWatchStartNs = System.nanoTime();
		this.joinFrames = 0;
		this.joinLate = 0;
		this.joinLongestNs = 0L;
		this.joinLodCpuMaxNs = 0L;
		this.joinGcFrames = 0;
		this.joinGcCount = 0L;
		this.joinGcMs = 0L;
		if (this.reentering) {
			// Back in the world a stop left: the stops go on after it.
			this.reentering = false;
			lodLog.run();
			this.stopIndex++;
			this.startStop(mc);
			this.to(Phase.SHOTS);
			return;
		}
		String heightmapFile = System.getProperty("olivine.bench.heightmap", "");
		if (!heightmapFile.isBlank()) {
			this.dumpHeightmap(mc, heightmapFile);
		}

		switch (BenchConfig.MODE) {
			case GENERATE -> {
				this.runServerCommands(mc,
					"gamerule advance_time false",
					"gamerule advance_weather false",
					"gamerule player_movement_check false",
					"time set noon",
					"weather clear");
				if (!BenchConfig.SKIP_ROUTE && !BenchConfig.EXTEND) {
					// One stop in every chunk the route crosses, over the whole circle,
					// so later phases can loop it. What the server loads depends only on
					// the chunk the player is in, so a flight then finds everything on disk.
					long lastChunk = Long.MIN_VALUE;
					for (int t = 0; t <= Route.LOOP_TICKS; t++) {
						Route.Pose pose = Route.at(t);
						long chunk = ChunkPos.pack(Mth.floor(pose.x()) >> 4, Mth.floor(pose.z()) >> 4);
						if (chunk != lastChunk) {
							lastChunk = chunk;
							this.stops.add(new Stop("route-" + t, pose));
						}
					}
				}
				this.stops.addAll(poses());
				// End where a flight starts, so opening the world loads the right place.
				this.stops.add(new Stop("route-start", Route.at(0)));
				this.startStop(mc);
				this.to(Phase.STOPS);
			}
			case RUN -> {
				place(player, Route.at(0), true);
				this.resetSettle();
				this.prelapTick = 0;
				this.to(BenchConfig.PRELAP ? Phase.PRELAP : Phase.SETTLE);
			}
			case SHOTS -> {
				if (!mc.gui.hud.isHidden()) {
					mc.gui.hud.toggle();
				}
				this.stops.addAll(poses());
				if (BenchConfig.PRELAP) {
					place(player, Route.at(0), true);
					this.resetSettle();
					this.prelapTick = 0;
					this.to(Phase.PRELAP);
				} else {
					this.startStop(mc);
					this.to(Phase.SHOTS);
				}
			}
			default -> this.fail(mc, "nothing to do in mode " + BenchConfig.MODE);
		}
	}

	// ---- world generation and screenshots -------------------------------

	private void startStop(Minecraft mc) {
		if (this.stopIndex < this.stops.size()) {
			place(mc.player, this.stops.get(this.stopIndex).pose(), true);
		}
		this.resetSettle();
	}

	private void visitStops(Minecraft mc) {
		if (this.stopIndex >= this.stops.size()) {
			Olivine.LOG.info("BENCH GENERATED: {} stops visited", this.stops.size());
			this.to(Phase.FINISHING);
			return;
		}
		// Keep the player where the stop is: nothing else moves a spectator, but be exact.
		place(mc.player, this.stops.get(this.stopIndex).pose(), true);
		if (this.chunksSettled(mc, 10, 6, 20 * 180, false)) {
			Stop stop = this.stops.get(this.stopIndex);
			if (this.stopIndex % 20 == 0 || this.settleTicks > 60) {
				Olivine.LOG.info("Stop {} ({}/{}) done after {} ticks, {} chunks missing",
					stop.name(), this.stopIndex + 1, this.stops.size(), this.settleTicks, this.lastChunkCount);
			}
			if (stop.name().equals(Viewpoints.ENTITIES_VIEWPOINT) && BenchConfig.POSES.isBlank() && !BenchConfig.EXTEND) {
				this.runServerCommands(mc, Viewpoints.ENTITY_COMMANDS);
			}
			this.stopIndex++;
			this.startStop(mc);
		}
	}

	private void takeShots(Minecraft mc) {
		if (this.stopIndex >= this.stops.size()) {
			if (this.changeStartNs >= 0L) {
				this.endChangeWatch(System.nanoTime());
			}
			Olivine.LOG.info("BENCH SHOTS DONE: {} screenshots, {} put off to the end of their frame",
				this.stops.size(), LateScreenshots.putOffCount());
			this.to(Phase.FINISHING);
			return;
		}
		if (mc.player == null || mc.level == null || mc.gui.screen() != null) {
			// Between two dimensions.
			return;
		}
		Stop stop = this.stops.get(this.stopIndex);
		place(mc.player, stop.pose(), true);
		if (mc.player.getAbilities().mayfly && !mc.player.getAbilities().flying) {
			// A scene took the player out of spectator mode, and a player who does not fly falls.
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
		}
		// Held down, the key uses what the player holds for as long as the stop lasts, as a finger on the mouse would.
		mc.options.keyUse.setDown(stop.use());
		if (mc.gui.hud.isHidden() == stop.hud()) {
			mc.gui.hud.toggle();
		}
		if (this.afterSettleTicks == 0) {
			// A stop that is only passed through waits for its chunks and for the LOD's copies of them, and for nothing
			// that is drawn. Any other waits until the game and the LOD have built all there is to see.
			boolean settled = stop.passing()
				? this.chunksSettled(mc, 10, 6, 20 * 90, false) && (lodCaptured.getAsBoolean() || this.settleTicks >= 20 * 90)
				: this.chunksSettled(mc, 60, 40, 20 * 90, true) && (lodIdle.getAsBoolean() || this.settleTicks >= 20 * 90);
			if (!settled) {
				return;
			}
		}
		this.afterSettleTicks++;
		if (stop.leave()) {
			Olivine.LOG.info("Stop {}: leaving the world", stop.name());
			this.startChangeWatch(stop.name());
			lodLog.run();
			mc.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
			this.to(Phase.LEFT);
			return;
		}
		if (this.afterSettleTicks == 1) {
			this.stillFrames = 0;
			this.stillLodCpuNs = 0L;
			this.stillStartNs = System.nanoTime();
			if (stop.shot()) {
				lodLog.run();
			}
			if (stop.commands().length > 0) {
				Olivine.LOG.info("Stop {}: running {} commands", stop.name(), stop.commands().length);
				if (String.join(" ", stop.commands()).contains("execute in ")) {
					this.startChangeWatch(stop.name());
				}
				this.runServerCommands(mc, stop.commands());
			}
		}
		if (stop.holdTicks() > 0 && this.afterSettleTicks % 100 == 0) {
			Olivine.LOG.info("Standing still at {} for {} s", stop.name(), this.afterSettleTicks / 20);
			lodLog.run();
		}
		if (!stop.shot()) {
			int wait = stop.commands().length > 0 ? COMMAND_WAIT_TICKS : stop.passing() ? 1 : 20;
			if (this.afterSettleTicks >= Math.max(wait, stop.holdTicks())) {
				this.stopIndex++;
				this.startStop(mc);
			}
			return;
		}
		if (this.afterSettleTicks == 60) {
			// The frame rate standing still here, what the LOD took of the render thread, and where the far plane is.
			double seconds = (System.nanoTime() - this.stillStartNs) / 1e9;
			int frames = Math.max(1, this.stillFrames);
			Olivine.LOG.info("Standing at {}: {} frames in {} s, {} per second, {} ms each, LOD on the render thread {} us each, far plane {}",
				stop.name(), this.stillFrames, String.format("%.2f", seconds), String.format("%.1f", this.stillFrames / seconds),
				String.format("%.3f", seconds * 1000.0 / frames), String.format("%.1f", this.stillLodCpuNs / 1000.0 / frames),
				mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState.depthFar);
			lodLog.run();
		}
		if (this.afterSettleTicks == 60) {
			String file = BenchConfig.VARIANT + "-" + stop.name() + ".png";
			if (BenchConfig.EARLY_SHOTS || Hooks.failure() != null) {
				// The way the game's own screenshot key does it: the copy is recorded before this frame's level is drawn.
				// It is also the only way left when Olivine's hooks are not in the game.
				Screenshot.grab(mc.gameDirectory, file, mc.gameRenderer.mainRenderTarget(), 1, message -> { });
			} else {
				this.pendingShot = file;
			}
			Olivine.LOG.info("Screenshot {} at {}", file, stop.pose());
			// Ground heights at the camera and ten blocks ahead, for choosing viewpoints.
			double yawRad = Math.toRadians(stop.pose().yaw());
			int x0 = (int) Math.floor(stop.pose().x());
			int z0 = (int) Math.floor(stop.pose().z());
			int x1 = (int) Math.floor(stop.pose().x() - Math.sin(yawRad) * 10.0);
			int z1 = (int) Math.floor(stop.pose().z() + Math.cos(yawRad) * 10.0);
			Olivine.LOG.info("Heights at {}: here blocking={} surface={}; ahead ({}, {}) blocking={} surface={}",
				stop.name(),
				mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x0, z0),
				mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, x0, z0),
				x1, z1,
				mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x1, z1),
				mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, x1, z1));
		}
		if (this.afterSettleTicks >= 80) {
			this.stopIndex++;
			this.startStop(mc);
		}
	}

	/** On the title screen after a stop left the world: the LOD's memory once a second, then the world again. */
	private void awayFromTheWorld(Minecraft mc) {
		if (this.phaseTicks % 20 == 0) {
			Olivine.LOG.info("Away from the world for {} s", this.phaseTicks / 20);
			lodLog.run();
		}
		if (this.phaseTicks >= LEAVE_TICKS && mc.level == null && mc.gui.screen() instanceof TitleScreen) {
			Olivine.LOG.info("Opening the world again");
			this.reentering = true;
			mc.createWorldOpenFlows().openWorld(BenchConfig.WORLD, () -> this.fail(mc, "opening the world again was cancelled"));
			this.to(Phase.ENTERING);
		}
	}

	private void resetSettle() {
		this.settleTicks = 0;
		this.stableTicks = 0;
		this.lastChunkCount = -1;
		this.afterSettleTicks = 0;
	}

	/**
	 * True once every chunk the server will send around the player is loaded
	 * and has stayed loaded for a while. With {@code needMeshes} it also waits
	 * until every visible section is built.
	 *
	 * <p>The client's own chunk count cannot be used: after a teleport it keeps
	 * counting chunks of the place the player left.
	 */
	private boolean chunksSettled(Minecraft mc, int minTicks, int stableNeeded, int timeoutTicks, boolean needMeshes) {
		int missing = missingChunks(mc);
		this.settleTicks++;
		this.lastChunkCount = missing;
		IntegratedServer server = mc.getSingleplayerServer();
		ServerLevel serverLevel = server == null ? null : server.getLevel(mc.level.dimension());
		// A count read from another thread; good enough to see that the server has no chunk work left.
		boolean serverIdle = serverLevel == null || serverLevel.getChunkSource().getPendingTasksCount() == 0;
		if (missing == 0 && serverIdle) {
			this.stableTicks++;
		} else {
			this.stableTicks = 0;
		}
		if (this.settleTicks >= timeoutTicks) {
			Olivine.LOG.warn("Chunks did not settle in {} ticks ({} missing); going on", timeoutTicks, missing);
			return true;
		}
		boolean meshes = !needMeshes || mc.levelRenderer.hasRenderedAllSections();
		return this.settleTicks >= minTicks && this.stableTicks >= stableNeeded && meshes;
	}

	/** Chunks the server sends to a player at this place that the client does not have yet. */
	private static int missingChunks(Minecraft mc) {
		int view = mc.options.getEffectiveRenderDistance();
		int cx = mc.player.chunkPosition().x();
		int cz = mc.player.chunkPosition().z();
		int missing = 0;
		for (int dz = -view - 1; dz <= view + 1; dz++) {
			for (int dx = -view - 1; dx <= view + 1; dx++) {
				if (ChunkTrackingView.isInViewDistance(cx, cz, view, cx + dx, cz + dz)
					&& !mc.level.getChunkSource().hasChunk(cx + dx, cz + dz)) {
					missing++;
				}
			}
		}
		return missing;
	}

	// ---- the measured flight --------------------------------------------

	/** One lap of the route, not recorded, so that the measured flight, or the pictures, look at land that was visited. */
	private void prelap(Minecraft mc) {
		if (!this.chunksAround(mc)) {
			// Wait at the start until the chunks there are loaded, as a flight does.
			return;
		}
		this.prelapTick += PRELAP_SPEED;
		if (this.prelapTick >= Route.LOOP_TICKS) {
			Olivine.LOG.info("Lap of the route done in {} ticks", this.phaseTicks);
			if (BenchConfig.MODE == BenchConfig.Mode.SHOTS) {
				this.startStop(mc);
				this.to(Phase.SHOTS);
				return;
			}
			place(mc.player, Route.at(0), true);
			this.resetSettle();
			this.to(Phase.SETTLE);
			return;
		}
		place(mc.player, Route.at(this.prelapTick), false);
	}

	/** True once the chunks around the start have loaded; after that the lap does not wait again. */
	private boolean chunksAround(Minecraft mc) {
		if (this.prelapTick > 0) {
			return true;
		}
		place(mc.player, Route.at(0), true);
		return this.chunksSettled(mc, 40, 20, 20 * 120, false);
	}

	private void settleBeforeFlight(Minecraft mc) {
		place(mc.player, Route.at(0), true);
		if (this.chunksSettled(mc, 100, 60, 20 * 120, true) && (lodIdle.getAsBoolean() || this.settleTicks >= 20 * 120)) {
			Olivine.LOG.info("Starting the route after {} ticks, {} chunks missing", this.settleTicks, this.lastChunkCount);
			this.flyTick = 0;
			this.flyStartNs = System.nanoTime();
			this.to(Phase.FLY);
			frameIndexSink.accept(0);
		}
	}

	private void fly(Minecraft mc) {
		this.flyTick++;
		if (this.flyTick >= Route.TOTAL_TICKS) {
			this.to(Phase.FINISHING);
			frameIndexSink.accept(-1);
			return;
		}
		place(mc.player, Route.at(this.flyTick), false);
	}

	private void writeResults(Minecraft mc) {
		Map<String, String> header = new LinkedHashMap<>();
		DeviceInfo device = RenderSystem.getDevice().getDeviceInfo();
		header.put("variant", BenchConfig.VARIANT);
		header.put("date", java.time.OffsetDateTime.now().toString());
		header.put("game", SharedConstants.getCurrentVersion().name());
		header.put("mod", FabricLoader.getInstance().getModContainer(Olivine.MOD_ID)
			.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
		header.put("java", Runtime.version().toString());
		header.put("max_heap_bytes", Long.toString(Runtime.getRuntime().maxMemory()));
		StringBuilder collectorNames = new StringBuilder();
		for (GarbageCollectorMXBean collector : this.collectors) {
			collectorNames.append(collectorNames.isEmpty() ? "" : ";").append(collector.getName());
		}
		header.put("collectors", collectorNames.toString());
		header.put("collectors_read", "mean_ns=" + (this.gcReads == 0L ? 0L : this.gcReadNs / this.gcReads) + " max_ns=" + this.gcReadMaxNs
			+ " reads=" + this.gcReads);
		header.put("backend", device.backendName());
		header.put("gpu", device.name());
		header.put("driver", device.driverInfo());
		header.put("render_target", mc.gameRenderer.mainRenderTarget().width + "x" + mc.gameRenderer.mainRenderTarget().height);
		header.put("window", mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight()
			+ " screen=" + mc.getWindow().getScreenWidth() + "x" + mc.getWindow().getScreenHeight());
		header.put("present_mode", mc.windowSurface().currentConfiguration().map(c -> c.presentMode().toString()).orElse("?")
			+ " supported=" + mc.windowSurface().supportedPresentModes());
		header.put("settings", this.settingsAtStart);
		header.put("settings_at_end", settingsSnapshot(mc));
		header.put("seed", Long.toString(Route.SEED));
		header.put("route", Route.describe());
		header.put("warmup_ticks", Integer.toString(Route.WARMUP_TICKS));
		header.put("measured_ticks", Integer.toString(Route.MEASURED_TICKS));
		header.put("prelap", BenchConfig.PRELAP ? "one lap at " + PRELAP_SPEED + "x" : "none");
		// Whether the play began with the LOD's files of an earlier play, which the launcher empties unless asked not to.
		header.put("lod_store_at_start", System.getProperty("olivine.bench.store", "not said"));
		header.putAll(rendererInfo.get());
		long[][] queue = queueGpuNsByFrame.get();
		if (queue != null) {
			long most = 0L;
			int unknown = 0;
			for (int i = 0; i < this.log.count() && i < queue[0].length; i++) {
				most = Math.max(most, queue[2][i]);
				if (queue[0][i] >= 0L && queue[1][i] < 0L) {
					unknown++;
				}
			}
			header.put("queue_buffers", "most_per_frame=" + most + " frames_without_busy_time=" + unknown);
		}
		Path out = mc.gameDirectory.toPath().resolve(BenchConfig.OUT);
		try {
			this.log.write(out, header, lodGpuNsByFrame.get(), queue == null ? null : queue[0], queue == null ? null : queue[1]);
			Olivine.LOG.info("BENCH DONE: {} frames written to {}", this.log.count(), out);
		} catch (Exception e) {
			Olivine.LOG.error("BENCH FAILED: could not write " + out, e);
		}
	}

	// ---- helpers --------------------------------------------------------

	/**
	 * Moves the player. With {@code snap} the old position is moved too, so the
	 * camera jumps; without it the game interpolates from the last tick's pose.
	 */
	private static void place(LocalPlayer player, Route.Pose p, boolean snap) {
		if (snap) {
			player.snapTo(p.x(), p.y(), p.z(), p.yaw(), p.pitch());
			player.setYHeadRot(p.yaw());
			player.yHeadRotO = p.yaw();
		} else {
			player.setPos(p.x(), p.y(), p.z());
			player.setYRot(p.yaw());
			player.setXRot(p.pitch());
			player.setYHeadRot(p.yaw());
		}
		player.setDeltaMovement(Vec3.ZERO);
	}

	private void runServerCommands(Minecraft mc, String... commands) {
		IntegratedServer server = mc.getSingleplayerServer();
		if (server == null) {
			return;
		}
		server.execute(() -> {
			CommandSourceStack source = server.createCommandSourceStack(server.overworld());
			for (String command : commands) {
				server.getCommands().performPrefixedCommand(source, command);
			}
		});
	}

	/**
	 * Writes ground and surface heights on a coarse grid, straight from the
	 * world generator, without generating chunks. Used once to choose the
	 * route and the viewpoints.
	 */
	private void dumpHeightmap(Minecraft mc, String file) {
		IntegratedServer server = mc.getSingleplayerServer();
		if (server == null) {
			return;
		}
		Path out = mc.gameDirectory.toPath().resolve(file);
		server.execute(() -> {
			ServerLevel level = server.overworld();
			ChunkGenerator generator = level.getChunkSource().getGenerator();
			RandomState random = level.getChunkSource().randomState();
			StringBuilder sb = new StringBuilder("x,z,floor,surface\n");
			// 1,024 blocks each way from the origin, every 16, unless told otherwise.
			int reach = Integer.getInteger("olivine.bench.heightmapReach", 1024);
			int step = Integer.getInteger("olivine.bench.heightmapStep", 16);
			for (int z = -reach; z <= reach; z += step) {
				for (int x = -reach; x <= reach; x += step) {
					int floor = generator.getFirstFreeHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
					int surface = generator.getFirstFreeHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, random);
					sb.append(x).append(',').append(z).append(',').append(floor).append(',').append(surface).append('\n');
				}
			}
			try {
				java.nio.file.Files.createDirectories(out.getParent());
				java.nio.file.Files.writeString(out, sb);
				Olivine.LOG.info("Heightmap written to {}", out);
			} catch (Exception e) {
				Olivine.LOG.error("Could not write " + out, e);
			}
		});
	}

	private static List<Stop> poses() {
		List<Stop> list = new ArrayList<>();
		if (!BenchConfig.SCENE.isBlank() && (BenchConfig.MODE == BenchConfig.Mode.SHOTS || BenchConfig.EXTEND)) {
			list.addAll(Scenes.stops(BenchConfig.SCENE));
			return list;
		}
		if (BenchConfig.ROUTE_POSES > 0) {
			for (int i = 0; i < BenchConfig.ROUTE_POSES; i++) {
				list.add(new Stop("route-" + i, Route.at(i * Route.LOOP_TICKS / BenchConfig.ROUTE_POSES)));
			}
			return list;
		}
		String spec = BenchConfig.POSES.isBlank() ? Viewpoints.SPEC : BenchConfig.POSES;
		for (String item : spec.split(";")) {
			String[] f = item.trim().split(",");
			if (f.length != 6) {
				continue;
			}
			list.add(new Stop(f[0].trim(), new Route.Pose(
				Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]),
				Float.parseFloat(f[4]), Float.parseFloat(f[5]))));
		}
		return list;
	}

	/** The benchmark settings of docs/PLAN.md. */
	private static void applySettings(Minecraft mc) {
		Options o = mc.options;
		GraphicsPreset.FANCY.apply(mc);
		o.graphicsPreset().set(GraphicsPreset.FANCY);
		o.renderDistance().set(BenchConfig.RENDER_DISTANCE);
		o.simulationDistance().set(8);
		o.enableVsync().set(false);
		o.framerateLimit().set(260);
		o.fov().set(70);
		// The game's default lowers the frame rate after a minute without input.
		o.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
		o.pauseOnLostFocus = false;
		o.onboardAccessibility = false;
		// The preset has set these two; a play that photographs the other setting says so.
		o.improvedTransparency().set(BenchConfig.IMPROVED_TRANSPARENCY);
		o.improvedFog().set(BenchConfig.IMPROVED_FOG);
	}

	private static String settingsSnapshot(Minecraft mc) {
		Options o = mc.options;
		return "preset=" + o.graphicsPreset().get()
			+ " renderDistance=" + o.renderDistance().get()
			+ " simulationDistance=" + o.simulationDistance().get()
			+ " vsync=" + o.enableVsync().get()
			+ " framerateLimit=" + o.framerateLimit().get()
			+ " fov=" + o.fov().get()
			+ " improvedFog=" + o.improvedFog().get()
			+ " improvedTransparency=" + o.improvedTransparency().get()
			+ " clouds=" + o.cloudStatus().get()
			+ " cloudRange=" + o.cloudRange().get()
			+ " mipmapLevels=" + o.mipmapLevels().get()
			+ " textureFiltering=" + o.textureFiltering().get()
			+ " biomeBlend=" + o.biomeBlendRadius().get()
			+ " particles=" + o.particles().get()
			+ " entityShadows=" + o.entityShadows().get()
			+ " ambientOcclusion=" + o.ambientOcclusion().get()
			+ " guiScale=" + o.guiScale().get()
			+ " chunkFade=" + o.chunkSectionFadeInTime().get()
			+ " inactivityFpsLimit=" + o.inactivityFpsLimit().get()
			+ " pauseOnLostFocus=" + o.pauseOnLostFocus
			+ " fullscreen=" + o.fullscreen().get();
	}
}
