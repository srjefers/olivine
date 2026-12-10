package io.github.srjefers.olivine.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import io.github.srjefers.olivine.Olivine;
import io.github.srjefers.olivine.ThreadRules;
import io.github.srjefers.olivine.bench.BenchConfig;
import io.github.srjefers.olivine.bench.BenchDriver;
import io.github.srjefers.olivine.game.FrameHooks;
import io.github.srjefers.olivine.game.MainPass;
import io.github.srjefers.olivine.game.MoltenVkExport;
import io.github.srjefers.olivine.lod.LodStore;
import io.github.srjefers.olivine.lod.QuadList;
import io.github.srjefers.olivine.metal.LodNative;
import io.github.srjefers.olivine.metal.MetalNative;
import io.github.srjefers.olivine.mixin.FrontendGpuDeviceAccessor;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector4fc;

/**
 * Draws the LOD: one Metal pass into the game's main colour and depth
 * textures, right before the game's own main pass.
 *
 * <p>Workers hand over finished meshes through a queue. Each frame the render
 * thread takes what has arrived, picks the sections that can be seen and
 * lists them in a buffer; one native call draws the list. Nothing here waits
 * for a worker, the disk or the GPU.
 *
 * <p>Sections closer than the game's own render distance are left to the
 * game. A section that crosses that distance is drawn with a per-pixel test,
 * so the LOD starts on a circle around the camera.
 */
public final class LodRenderer implements MainPass.Drawer {
	/** A finished mesh from a worker. A null range means the section has nothing to draw. */
	public record MeshUpdate(
		long key, long generation, long stamp, QuadArena.Range range, int[] faceEnd, int minHeight, int maxHeight) { }

	private static final class SectionMesh {
		long key;
		long stamp;
		QuadArena.Range range;
		/** Where each face's run of quads ends, counted from the start of the range. */
		int[] faceEnd;
		int minHeight;
		int maxHeight;
		/** Where it is in the list that is walked every frame. */
		int index;
	}

	private record Retired(QuadArena.Range range, long lastPass) { }

	/** GPU times are kept for this many recorded frames. */
	private static final int GPU_TIME_CAPACITY = 400_000;
	/**
	 * Depth is reversed, so this moves the LOD back by about a two-thousandth
	 * of its distance. Where LOD and real terrain show the same surface, the
	 * real terrain wins.
	 */
	private static final float DEPTH_SCALE = 1.0F - 1.0F / 2048.0F;
	/** The game draws real terrain at least this many blocks short of its render distance, wherever the camera is in its chunk. */
	private static final int CLIP_MARGIN = 16;
	/** Debug: with {@code -Dolivine.debug.failPass=n} the n-th pass drawn is counted as failed, to see the LOD turn itself off. */
	private static final long FAIL_PASS = Long.getLong("olivine.debug.failPass", 0L);

	private final Runnable onReady;

	// Set up once, on first use.
	private boolean setupTried;
	private volatile String failure;
	private MoltenVkExport export;
	private volatile long context;
	private volatile QuadArena arena;
	private String exportReport = "";
	private String deviceDescription = "";
	private String colorDescription = "";
	private String depthDescription = "";
	private String timerReport = "off";

	// The game's main target, as last seen, and the Metal textures behind it.
	private GpuTexture colorTexture;
	private GpuTexture depthTexture;
	private long mtlColor;
	private long mtlDepth;

	private final ConcurrentLinkedQueue<MeshUpdate> arrived = new ConcurrentLinkedQueue<>();
	private final Long2ObjectOpenHashMap<SectionMesh> byKey = new Long2ObjectOpenHashMap<>();
	private final ArrayList<SectionMesh> meshes = new ArrayList<>();
	/** Ranges no longer drawn, waiting for the GPU to finish the last pass that could use them. */
	private final ArrayDeque<Retired> retired = new ArrayDeque<>();
	private long generation = -1L;
	/** The height of the dimension's lowest block; quad heights count from it. */
	private int lowestBlock;
	private long lastPass;
	private long quadsHeld;

	private ByteBuffer frame = newFrame(1024);
	private final Matrix4f matrix = new Matrix4f();
	private final FrustumIntersection frustum = new FrustumIntersection();
	private boolean fogWarned;
	private int drawFailures;

	// For the debug log.
	private int lastSections;
	private int lastDraws;
	private long lastQuads;
	private final long[] gpuStats = new long[3];
	// For the benchmark: what was drawn in the recorded frames.
	private long recordedFrames;
	private long recordedSections;
	private long recordedDraws;
	private long recordedQuads;
	private int mostDraws;
	private long mostQuads;

	/** @param onReady runs once, on some thread, when meshes can be stored */
	public LodRenderer(Runnable onReady) {
		this.onReady = onReady;
		BenchDriver.metalBytes = () -> this.export == null ? -1L : MetalNative.deviceAllocatedBytes(this.export.mtlDevice);
		BenchDriver.lodGpuNsByFrame = () -> {
			long ctx = this.context;
			if (ctx == 0L) {
				return null;
			}
			long[] times = new long[GPU_TIME_CAPACITY];
			LodNative.gpuTimes(ctx, times);
			return times;
		};
	}

	/** Where workers store meshes; null until the Metal side is ready. */
	public QuadArena arena() {
		return this.arena;
	}

	/** Why the renderer cannot work, or null. */
	public String failure() {
		return this.failure;
	}

	/** Hands over a finished mesh. Any thread. */
	public void publish(MeshUpdate update) {
		this.arrived.add(update);
	}

	/** Drops every mesh and starts over for another world. Render thread. */
	public void reset(long newGeneration, int lowestBlock) {
		ThreadRules.onRenderThread("resetting the LOD renderer");
		for (SectionMesh mesh : this.meshes) {
			this.retire(mesh.range);
		}
		this.meshes.clear();
		this.byKey.clear();
		this.quadsHeld = 0L;
		this.generation = newGeneration;
		this.lowestBlock = lowestBlock;
	}

	public int sectionCount() {
		return this.meshes.size();
	}

	public long quadCount() {
		return this.quadsHeld;
	}

	public int lastSections() {
		return this.lastSections;
	}

	public int lastDraws() {
		return this.lastDraws;
	}

	/** GPU time of the passes finished since the last call: sum in nanoseconds, count, longest. */
	public long[] takeGpuTimes() {
		long ctx = this.context;
		if (ctx != 0L) {
			LodNative.takeGpuStats(ctx, this.gpuStats);
		}
		return this.gpuStats;
	}

	public long lastQuads() {
		return this.lastQuads;
	}

	@Override
	public boolean beforeMainPass(LevelRenderState state, GpuTexture color, GpuTexture depth, Vector4fc clearColor) {
		long start = System.nanoTime();
		try {
			this.lastSections = 0;
			this.lastDraws = 0;
			this.lastQuads = 0L;
			if (this.failure != null || !this.ready(color, depth)) {
				return false;
			}
			long ctx = this.context;
			if (ctx == 0L) {
				return false;
			}
			if (LodNative.failedPasses(ctx) > 0L) {
				// The GPU reports a failure after the frame is gone, so the game has loaded what that pass
				// should have drawn. Nothing more is drawn: from this frame on the game's pass clears again.
				String why = LodNative.passFailure(ctx);
				this.fail("a Metal pass failed on the GPU: " + (why == null ? "the reason is not known yet" : why));
				return false;
			}
			this.takeArrived();
			this.freeRetired(ctx);
			if (this.meshes.isEmpty()) {
				return false;
			}
			OptionsRenderState options = Minecraft.getInstance().gameRenderer.gameRenderState().optionsRenderState;
			if (!options.improvedFog) {
				// Without Improved Fog the game draws the sky over everything that is already there: open decision 6 of docs/PLAN.md.
				if (!this.fogWarned) {
					this.fogWarned = true;
					Olivine.LOG.warn("The LOD is not drawn while Improved Fog is off.");
				}
				return false;
			}
			int draws = this.listVisible(state.cameraRenderState, options.renderDistance);
			if (draws == 0) {
				return false;
			}
			if (FAIL_PASS > 0L && this.lastPass + 1L == FAIL_PASS) {
				LodNative.failNextPass(ctx);
			}
			long pass = LodNative.drawPass(
				ctx, this.mtlColor, this.mtlDepth, this.frame, draws,
				clearColor.x(), clearColor.y(), clearColor.z(), clearColor.w(), BenchDriver.currentFrameIndex());
			if (pass <= 0L) {
				if (this.drawFailures++ < 5) {
					Olivine.LOG.warn("The LOD pass was not drawn: code {}", pass);
				}
				return false;
			}
			this.lastPass = pass;
			this.lastDraws = draws;
			return true;
		} finally {
			if (BenchDriver.currentFrameIndex() >= 0) {
				// The benchmark is recording: note how much this frame drew.
				long quads = this.lastDraws == 0 ? 0L : this.lastQuads;
				this.recordedFrames++;
				this.recordedSections += this.lastDraws == 0 ? 0 : this.lastSections;
				this.recordedDraws += this.lastDraws;
				this.recordedQuads += quads;
				this.mostDraws = Math.max(this.mostDraws, this.lastDraws);
				this.mostQuads = Math.max(this.mostQuads, quads);
			}
			FrameHooks.addLodCpuNs(System.nanoTime() - start);
		}
	}

	/** Takes the meshes that workers finished since the last frame. */
	private void takeArrived() {
		for (MeshUpdate update = this.arrived.poll(); update != null; update = this.arrived.poll()) {
			if (update.generation != this.generation) {
				// Built for a world that is gone, and never drawn.
				this.freeNow(update.range);
				continue;
			}
			SectionMesh mesh = this.byKey.get(update.key);
			if (mesh != null && mesh.stamp > update.stamp) {
				// Two workers meshed the same section and the older result came last.
				this.freeNow(update.range);
				continue;
			}
			if (mesh != null) {
				this.quadsHeld -= mesh.range.count();
				this.retire(mesh.range);
				if (update.range == null) {
					this.remove(mesh);
					continue;
				}
			} else {
				if (update.range == null) {
					continue;
				}
				mesh = new SectionMesh();
				mesh.key = update.key;
				mesh.index = this.meshes.size();
				this.meshes.add(mesh);
				this.byKey.put(update.key, mesh);
			}
			mesh.stamp = update.stamp;
			mesh.range = update.range;
			mesh.faceEnd = update.faceEnd;
			mesh.minHeight = update.minHeight;
			mesh.maxHeight = update.maxHeight;
			this.quadsHeld += update.range.count();
		}
	}

	private void remove(SectionMesh mesh) {
		SectionMesh last = this.meshes.remove(this.meshes.size() - 1);
		if (last != mesh) {
			last.index = mesh.index;
			this.meshes.set(mesh.index, last);
		}
		this.byKey.remove(mesh.key);
	}

	/** A pass already committed may still read the range, so it is freed when the GPU has finished that pass. */
	private void retire(QuadArena.Range range) {
		if (this.lastPass == 0L) {
			this.freeNow(range);
		} else {
			this.retired.add(new Retired(range, this.lastPass));
		}
	}

	private void freeNow(QuadArena.Range range) {
		QuadArena a = this.arena;
		if (range != null && a != null) {
			a.free(range);
		}
	}

	private void freeRetired(long ctx) {
		if (this.retired.isEmpty()) {
			return;
		}
		long finished = LodNative.completedSerial(ctx);
		while (!this.retired.isEmpty() && this.retired.peek().lastPass <= finished) {
			this.freeNow(this.retired.poll().range);
		}
	}

	/**
	 * Writes the frame buffer: the header, then the draw records of every
	 * section that is in view, beyond the game's own terrain and short of the
	 * far plane. A section's quads are stored face by face, and the runs whose
	 * faces all look away from the camera are left out, so a section takes up
	 * to three records.
	 *
	 * @return how many draw records are listed
	 */
	private int listVisible(CameraRenderState camera, int renderDistance) {
		int needed = LodNative.HEADER_BYTES + this.meshes.size() * 3 * LodNative.DRAW_BYTES;
		if (this.frame.capacity() < needed) {
			this.frame = newFrame(this.meshes.size() * 6);
		}
		ByteBuffer out = this.frame;
		double cameraX = camera.pos.x;
		double cameraY = camera.pos.y;
		double cameraZ = camera.pos.z;
		// Everything is drawn relative to the camera, so the game's view rotation is all the view there is.
		this.matrix.set(camera.projectionMatrix).mul(camera.viewRotationMatrix);
		this.frustum.set(this.matrix);
		float clipRadius = Math.max(0, renderDistance * 16 - CLIP_MARGIN);
		float clipSquared = clipRadius * clipRadius;
		float farSquared = camera.depthFar * camera.depthFar;
		float originY = (float) (this.lowestBlock - cameraY);
		int size = LodStore.SECTION_SIZE;

		int at = LodNative.HEADER_BYTES;
		int sections = 0;
		int draws = 0;
		long quads = 0L;
		for (int i = 0, n = this.meshes.size(); i < n; i++) {
			SectionMesh mesh = this.meshes.get(i);
			float x0 = (float) ((double) LodStore.sectionX(mesh.key) * size - cameraX);
			float z0 = (float) ((double) LodStore.sectionZ(mesh.key) * size - cameraZ);
			float x1 = x0 + size;
			float z1 = z0 + size;
			// Across the ground, the section's nearest and farthest points from the camera.
			float nearX = x0 > 0.0F ? x0 : x1 < 0.0F ? -x1 : 0.0F;
			float nearZ = z0 > 0.0F ? z0 : z1 < 0.0F ? -z1 : 0.0F;
			float farX = Math.max(-x0, x1);
			float farZ = Math.max(-z0, z1);
			float nearSquared = nearX * nearX + nearZ * nearZ;
			if (farX * farX + farZ * farZ <= clipSquared || nearSquared >= farSquared) {
				continue;
			}
			if (!this.frustum.testAab(x0, originY + mesh.minHeight, z0, x1, originY + mesh.maxHeight, z1)) {
				continue;
			}
			// A face can only be seen from its own side: tops from above the lowest of them, east faces from east of
			// the section's west edge, and so on. Bit f is set when faces of kind f may be seen.
			int seen = (originY + mesh.minHeight < 0.0F ? 1 : 0)
				| (originY + mesh.maxHeight > 0.0F ? 2 : 0)
				| (x0 < 0.0F ? 4 : 0)
				| (x1 > 0.0F ? 8 : 0)
				| (z0 < 0.0F ? 16 : 0)
				| (z1 > 0.0F ? 32 : 0);
			int flags = nearSquared < clipSquared ? LodNative.DRAW_CLIPPED : 0;
			int[] faceEnd = mesh.faceEnd;
			boolean any = false;
			for (int face = 0; face < QuadList.FACES; ) {
				if ((seen >> face & 1) == 0) {
					face++;
					continue;
				}
				// Join this run with the runs after it that are seen too.
				int from = face == 0 ? 0 : faceEnd[face - 1];
				while (face < QuadList.FACES && (seen >> face & 1) != 0) {
					face++;
				}
				int count = faceEnd[face - 1] - from;
				if (count == 0) {
					continue;
				}
				out.putInt(at, mesh.range.block());
				out.putInt(at + 4, mesh.range.first() + from);
				out.putInt(at + 8, count);
				out.putInt(at + 12, flags);
				out.putFloat(at + 16, x0);
				out.putFloat(at + 20, originY);
				out.putFloat(at + 24, z0);
				out.putFloat(at + 28, 0.0F);
				at += LodNative.DRAW_BYTES;
				draws++;
				quads += count;
				any = true;
			}
			if (any) {
				sections++;
			}
		}
		this.lastSections = sections;
		this.lastQuads = quads;
		if (draws == 0) {
			return 0;
		}
		// The game draws with OpenGL's clip space into Vulkan images, which leaves its picture
		// upside down in memory; a Metal pass must land the same way round, so clip-space Y is negated.
		this.matrix.m01(-this.matrix.m01());
		this.matrix.m11(-this.matrix.m11());
		this.matrix.m21(-this.matrix.m21());
		this.matrix.m31(-this.matrix.m31());
		this.matrix.get(0, out);
		out.putFloat(64, clipSquared);
		out.putFloat(68, DEPTH_SCALE);
		out.putFloat(72, 0.0F);
		out.putFloat(76, 0.0F);
		return draws;
	}

	private static ByteBuffer newFrame(int draws) {
		return ByteBuffer.allocateDirect(LodNative.HEADER_BYTES + draws * LodNative.DRAW_BYTES).order(ByteOrder.nativeOrder());
	}

	// ---- setup -----------------------------------------------------------

	/** Sets everything up on first use and follows the main target when the game replaces its textures. */
	private boolean ready(GpuTexture color, GpuTexture depth) {
		if (!this.setupTried) {
			this.setupTried = true;
			this.setUp(color, depth);
		}
		if (this.export == null) {
			return false;
		}
		if (color != this.colorTexture || depth != this.depthTexture) {
			if (!(color instanceof VulkanGpuTexture vkColor) || !(depth instanceof VulkanGpuTexture vkDepth)) {
				return false;
			}
			this.mtlColor = this.export.texture(vkColor.vkImage());
			this.mtlDepth = this.export.texture(vkDepth.vkImage());
			this.colorTexture = color;
			this.depthTexture = depth;
			this.colorDescription = String.valueOf(MetalNative.describeTexture(this.mtlColor));
			this.depthDescription = String.valueOf(MetalNative.describeTexture(this.mtlDepth));
			Olivine.LOG.info("Main colour texture: {}", this.colorDescription);
			Olivine.LOG.info("Main depth texture: {}", this.depthDescription);
		}
		return this.mtlColor != 0L && this.mtlDepth != 0L;
	}

	private void setUp(GpuTexture color, GpuTexture depth) {
		GpuDevice device = RenderSystem.getDevice();
		if (!"Vulkan".equals(device.getDeviceInfo().backendName())) {
			this.fail("the graphics backend is " + device.getDeviceInfo().backendName());
			return;
		}
		if (!(device instanceof FrontendGpuDeviceAccessor accessor)) {
			this.fail("the device is " + device.getClass().getName());
			return;
		}
		GpuDeviceBackend backend = accessor.olivine$backend();
		if (!(backend instanceof VulkanDevice vulkanDevice)) {
			this.fail("the device backend is " + backend.getClass().getName());
			return;
		}
		if (!(color instanceof VulkanGpuTexture vkColor) || !(depth instanceof VulkanGpuTexture vkDepth)) {
			this.fail("the main target's textures are " + color.getClass().getName());
			return;
		}
		MoltenVkExport.Result result = MoltenVkExport.open(vulkanDevice);
		this.exportReport = result.report();
		Olivine.LOG.info("MoltenVK export: {}", this.exportReport);
		if (result.export() == null) {
			this.fail("MoltenVK did not hand over its Metal device and queue");
			return;
		}
		MoltenVkExport opened = result.export();
		int synchronous = MoltenVkExport.synchronousSubmits();
		this.exportReport += "; synchronous submits=" + (synchronous == 1 ? "on" : synchronous == 0 ? "off" : "not read");
		Olivine.LOG.info("MoltenVK submits: {}", synchronous == 1 ? "synchronous" : synchronous == 0 ? "from a queue of its own" : "not read");
		if (synchronous == 0) {
			this.fail("MoltenVK is set to submit from a queue of its own (MVK_CONFIG_SYNCHRONOUS_QUEUE_SUBMITS is off), "
				+ "so the LOD could be drawn after the game's frame instead of before it");
			return;
		}
		if (synchronous < 0) {
			this.fail("how MoltenVK submits could not be read, so the LOD could be drawn after the game's frame instead of before it");
			return;
		}
		long firstColor = opened.texture(vkColor.vkImage());
		long firstDepth = opened.texture(vkDepth.vkImage());
		if (firstColor == 0L || firstDepth == 0L) {
			this.fail("MoltenVK did not hand over the main target's textures");
			return;
		}
		this.deviceDescription = String.valueOf(MetalNative.describeDevice(opened.mtlDevice, opened.mtlQueue));
		Olivine.LOG.info("Metal device: {}", this.deviceDescription);
		if (BenchConfig.MODE == BenchConfig.Mode.RUN) {
			// The benchmark times every command buffer on the game's queue, ours included.
			int wrapped = MetalNative.startQueueTimer(opened.mtlQueue, GPU_TIME_CAPACITY);
			boolean drawables = MetalNative.startDrawableTimer();
			this.timerReport = "on, " + wrapped + " of 3 factory methods wrapped, drawable wait " + (drawables ? "timed" : "not timed");
			if (drawables) {
				BenchDriver.drawableWaitNs = MetalNative::takeDrawableWaitNs;
			}
			BenchDriver.frameIndexSink = MetalNative::setTimerFrame;
			BenchDriver.queueGpuNsByFrame = () -> MetalNative.queueTimesByFrame(GPU_TIME_CAPACITY);
			Olivine.LOG.info("Benchmark GPU timer: {}", this.timerReport);
		}
		int colorFormat = MetalNative.pixelFormat(firstColor);
		int depthFormat = MetalNative.pixelFormat(firstDepth);
		this.export = opened;

		// Compiling shaders takes milliseconds; keep it off the render thread.
		Thread thread = new Thread(() -> {
			long started = System.nanoTime();
			ThreadRules.offRenderThread("compiling the LOD pipelines");
			long created = LodNative.create(opened.mtlDevice, opened.mtlQueue, colorFormat, depthFormat, GPU_TIME_CAPACITY);
			String error = created == 0L ? "null device or queue" : LodNative.error(created);
			if (error != null) {
				this.fail("the Metal pipelines were not built: " + error);
				return;
			}
			this.arena = new QuadArena(created);
			this.context = created;
			Olivine.LOG.info("LOD pipelines ready in {} ms", (System.nanoTime() - started) / 1_000_000L);
			this.onReady.run();
		}, "Olivine setup");
		thread.setDaemon(true);
		thread.start();
	}

	private void fail(String why) {
		this.failure = why;
		Olivine.LOG.warn("Olivine is inactive: {}", why);
	}

	/** Lines for the benchmark's CSV header. */
	public Map<String, String> describe() {
		Map<String, String> info = new LinkedHashMap<>();
		String why = this.failure;
		info.put("lod", why == null ? "on" : "inactive: " + why);
		info.put("moltenvk_export", this.exportReport);
		info.put("metal_device", this.deviceDescription);
		info.put("main_color_texture", this.colorDescription);
		info.put("main_depth_texture", this.depthDescription);
		info.put("queue_timer", this.timerReport);
		long ctx = this.context;
		if (ctx != 0L) {
			long[] counts = new long[3];
			LodNative.passCounts(ctx, counts);
			info.put("metal_passes", "committed=" + counts[0] + " completed=" + counts[1] + " failed=" + counts[2]);
		}
		QuadArena a = this.arena;
		if (a != null) {
			info.put("lod_meshes", "sections=" + this.meshes.size() + " quads=" + this.quadsHeld
				+ " arena_bytes=" + a.bytesReserved() + " refused=" + a.refused());
			long frames = Math.max(1L, this.recordedFrames);
			info.put("lod_drawn", "frames=" + this.recordedFrames + " sections_mean=" + this.recordedSections / frames
				+ " draws_mean=" + this.recordedDraws / frames + " draws_max=" + this.mostDraws
				+ " quads_mean=" + this.recordedQuads / frames + " quads_max=" + this.mostQuads);
		}
		return info;
	}
}
