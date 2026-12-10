package io.github.srjefers.olivine.experiment;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import io.github.srjefers.olivine.Olivine;
import io.github.srjefers.olivine.bench.BenchDriver;
import io.github.srjefers.olivine.game.FrameHooks;
import io.github.srjefers.olivine.game.LateScreenshots;
import io.github.srjefers.olivine.game.MainPass;
import io.github.srjefers.olivine.game.MoltenVkExport;
import io.github.srjefers.olivine.metal.MetalNative;
import io.github.srjefers.olivine.metal.NativeLibrary;
import io.github.srjefers.olivine.mixin.FrontendGpuDeviceAccessor;
import java.util.LinkedHashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderPassRenderContext;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector4fc;

/**
 * The phase 0 experiment of docs/PLAN.md: draw one fixed mesh inside the
 * game's frame, by one of several routes, and measure what it costs.
 *
 * <p>It is chosen with {@code -Dolivine.experiment=...} and is off by default.
 * Everything here runs on the render thread, except compiling the Metal
 * pipeline, which a short-lived thread does once.
 */
public final class Experiment {
	public enum Mode {
		/** Nothing is loaded or drawn. */
		NONE,
		/** The native library and the Metal objects are set up, nothing is drawn. Measures the game alone. */
		PROBE,
		/** Route 1: a Metal pass into the game's main colour and depth before its main pass, which then loads. */
		ROUTE1,
		/**
		 * Route 3: a Metal pass into two textures of our own, then one
		 * full-screen draw in the game's main pass that merges them by depth.
		 */
		ROUTE3,
		/** Plan B: the mesh drawn by the game's own render pass, after opaque terrain. */
		PLANB;

		boolean usesMetalPass() {
			return this == ROUTE1 || this == ROUTE3;
		}
	}

	public static final Mode MODE = parseMode(System.getProperty("olivine.experiment", "none"));
	/** The mesh is drawn as this many separate draw calls. */
	public static final int DRAWS = Math.max(1, Integer.getInteger("olivine.experiment.draws", 1));
	/** Benchmark only: time every command buffer on the game's Metal queue. */
	private static final boolean QUEUE_TIMER = Boolean.parseBoolean(System.getProperty("olivine.experiment.queueTimer", "true"));

	/** GPU times are kept for this many recorded frames. */
	private static final int GPU_TIME_CAPACITY = 400_000;

	/** The game-side pipelines, built on first use, when the game's own already exist. */
	private static final class Pipelines {
		// Route 3 merges with the shaders the game uses to merge its cloud target: copy colour
		// where alpha is not zero and write the stored depth, under the usual depth test.
		static final RenderPipeline COMPOSITE = RenderPipeline.builder()
			.withLocation(Identifier.fromNamespaceAndPath(Olivine.MOD_ID, "pipeline/phase0_composite"))
			.withVertexShader("core/screentriangle")
			.withFragmentShader("core/blit_clouds")
			.withBindGroupLayout(BindGroupLayouts.IN_SAMPLER_IN_DEPTH_SAMPLER)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withColorTargetState(ColorTargetState.DEFAULT)
			.build();

		// Plan B draws the mesh with the game's own position-and-colour shaders.
		static final RenderPipeline MESH = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath(Olivine.MOD_ID, "pipeline/phase0_mesh"))
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withVertexShader("core/position_color")
			.withFragmentShader("core/position_color")
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withCull(true)
			.build();
	}

	private static boolean setupTried;
	private static volatile String inactiveReason = "";
	private static MoltenVkExport export;
	private static String exportReport = "";
	private static String deprecatedReport = "";
	private static String deviceDescription = "";
	private static String colorDescription = "";
	private static String depthDescription = "";
	private static String queueTimerReport = "off";

	/** The native context; 0 until the pipeline is compiled. Written once by the setup thread. */
	private static volatile long context;

	// The game's main target, as last seen, and the Metal textures behind it.
	private static GpuTexture colorTexture;
	private static GpuTexture depthTexture;
	private static long mtlColor;
	private static long mtlDepth;

	// Route 3's own target.
	private static GpuTexture ownColor;
	private static GpuTexture ownDepth;
	private static GpuTextureView ownColorView;
	private static GpuTextureView ownDepthView;
	private static long mtlOwnColor;
	private static long mtlOwnDepth;
	private static boolean ownDrawnThisFrame;

	// Plan B's copy of the mesh in the game's buffers.
	private static TestMesh gameMesh;
	private static GpuBuffer gameVertices;
	private static GpuBuffer gameIndices;

	private static final Matrix4f matrix = new Matrix4f();
	private static final float[] matrixValues = new float[16];
	private static int drawFailures;

	private Experiment() { }

	public static void install() {
		if (MODE == Mode.NONE) {
			return;
		}
		Olivine.LOG.info("Phase 0 experiment on: mode={} draws={}", MODE, DRAWS);
		MainPass.setDrawer(Experiment::beforeMainPass);
		LateScreenshots.setDrawsAhead(MODE == Mode.ROUTE1 && !Boolean.getBoolean("olivine.experiment.earlyScreenshots"));
		BenchDriver.rendererInfo = Experiment::describe;
		BenchDriver.metalBytes = () -> export == null ? -1L : MetalNative.deviceAllocatedBytes(export.mtlDevice);
		BenchDriver.lodGpuNsByFrame = () -> {
			long ctx = context;
			if (ctx == 0L || !MODE.usesMetalPass()) {
				return null;
			}
			long[] times = new long[GPU_TIME_CAPACITY];
			MetalNative.gpuTimes(ctx, times);
			return times;
		};
		BenchDriver.queueGpuNsByFrame = () -> {
			if (export == null || !QUEUE_TIMER) {
				return null;
			}
			long[] times = new long[GPU_TIME_CAPACITY];
			int[] buffers = new int[GPU_TIME_CAPACITY];
			MetalNative.queueTimes(times, buffers);
			for (int i = 0; i < times.length; i++) {
				if (buffers[i] == 0) {
					times[i] = -1L;
				}
			}
			return times;
		};
		if (MODE == Mode.ROUTE3 || MODE == Mode.PLANB) {
			LevelRenderEvents.AFTER_OPAQUE_TERRAIN.register(Experiment::afterOpaqueTerrain);
		}
	}

	/**
	 * Called right before the game creates its main render pass, with the
	 * textures that pass draws into and the colour it would clear them to.
	 *
	 * @return true when a Metal pass has cleared and drawn into both textures,
	 *     so the game's pass must load them instead of clearing
	 */
	private static boolean beforeMainPass(LevelRenderState state, GpuTexture color, GpuTexture depth, Vector4fc clearColor) {
		if (MODE == Mode.NONE) {
			return false;
		}
		long start = System.nanoTime();
		try {
			ownDrawnThisFrame = false;
			if (!ready(color, depth) || !MODE.usesMetalPass() || context == 0L) {
				return false;
			}
			fillMatrix(state.cameraRenderState, true);
			int frame = BenchDriver.currentFrameIndex();
			if (MODE == Mode.ROUTE1) {
				int result = MetalNative.drawPass(
					context, mtlColor, mtlDepth, matrixValues,
					clearColor.x(), clearColor.y(), clearColor.z(), clearColor.w(), DRAWS, frame);
				noteResult(result);
				return result == 0;
			}
			if (!ownTargetReady(color)) {
				return false;
			}
			// Alpha 0 marks the pixels the mesh does not cover; the merge skips them.
			int result = MetalNative.drawPass(context, mtlOwnColor, mtlOwnDepth, matrixValues, 0.0F, 0.0F, 0.0F, 0.0F, DRAWS, frame);
			noteResult(result);
			ownDrawnThisFrame = result == 0;
			return false;
		} finally {
			FrameHooks.addLodCpuNs(System.nanoTime() - start);
		}
	}

	/** Fabric's event inside the game's main pass, after opaque terrain and before everything else. */
	private static void afterOpaqueTerrain(LevelRenderPassRenderContext event) {
		long start = System.nanoTime();
		try {
			RenderPass pass = event.renderPass();
			if (MODE == Mode.ROUTE3) {
				if (!ownDrawnThisFrame) {
					return;
				}
				GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
				pass.setUniform("InSampler", ownColorView, nearest);
				pass.setUniform("InDepthSampler", ownDepthView, nearest);
				pass.setPipeline(RenderSystem.getCompiledPipeline(Pipelines.COMPOSITE, pass.activeSubpass()));
				pass.draw(3, 1, 0, 0);
			} else if (MODE == Mode.PLANB) {
				if (gameMesh == null) {
					gameMesh = TestMesh.build();
					GpuDevice device = RenderSystem.getDevice();
					gameVertices = device.createBuffer(() -> "Olivine test mesh vertices", GpuBuffer.USAGE_VERTEX, gameMesh.vertices);
					gameIndices = device.createBuffer(() -> "Olivine test mesh indices", GpuBuffer.USAGE_INDEX, gameMesh.indices);
				}
				fillMatrix(event.levelState().cameraRenderState, false);
				GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(matrix);
				RenderSystem.bindDefaultUniforms(pass);
				pass.setPipeline(RenderSystem.getCompiledPipeline(Pipelines.MESH, pass.activeSubpass()));
				pass.setUniform("DynamicTransforms", transforms);
				pass.setVertexBuffer(0, gameVertices.slice());
				pass.setIndexBuffer(gameIndices, IndexType.INT);
				for (int i = 0; i < DRAWS; i++) {
					int first = gameMesh.firstQuad(i, DRAWS);
					int end = gameMesh.firstQuad(i + 1, DRAWS);
					if (end > first) {
						pass.drawIndexed((end - first) * 6, 1, first * 6, 0, 0);
					}
				}
			}
		} finally {
			FrameHooks.addLodCpuNs(System.nanoTime() - start);
		}
	}

	/**
	 * The mesh is in world coordinates. The game's view rotation is used as it
	 * is; the camera position is subtracted by hand because the game's view
	 * matrix has no translation.
	 *
	 * <p>For Metal the game's projection is multiplied in, so depth compares
	 * with the game's own, and the clip-space Y is negated: the game draws
	 * with OpenGL's clip space into Vulkan images, which leaves its picture
	 * upside down in memory, and a Metal pass must land the same way round.
	 * For the game's own shaders only the model-view part is needed.
	 */
	private static void fillMatrix(CameraRenderState camera, boolean forMetal) {
		if (forMetal) {
			matrix.set(camera.projectionMatrix).mul(camera.viewRotationMatrix);
		} else {
			matrix.set(camera.viewRotationMatrix);
		}
		matrix.translate((float) -camera.pos.x, (float) -camera.pos.y, (float) -camera.pos.z);
		if (forMetal) {
			matrix.m01(-matrix.m01());
			matrix.m11(-matrix.m11());
			matrix.m21(-matrix.m21());
			matrix.m31(-matrix.m31());
			matrix.get(matrixValues);
		}
	}

	private static void noteResult(int result) {
		if (result != 0 && drawFailures++ < 5) {
			Olivine.LOG.warn("The Metal pass was not drawn: code {}", result);
		}
	}

	/** Sets everything up on first use and follows the main target when the game replaces its textures. */
	private static boolean ready(GpuTexture color, GpuTexture depth) {
		if (!setupTried) {
			setupTried = true;
			setUp(color, depth);
		}
		if (export == null) {
			return false;
		}
		if (color != colorTexture || depth != depthTexture) {
			if (!(color instanceof VulkanGpuTexture vkColor) || !(depth instanceof VulkanGpuTexture vkDepth)) {
				return false;
			}
			mtlColor = export.texture(vkColor.vkImage());
			mtlDepth = export.texture(vkDepth.vkImage());
			colorTexture = color;
			depthTexture = depth;
			colorDescription = String.valueOf(MetalNative.describeTexture(mtlColor));
			depthDescription = String.valueOf(MetalNative.describeTexture(mtlDepth));
			Olivine.LOG.info("Main colour texture: {}", colorDescription);
			Olivine.LOG.info("Main depth texture: {}", depthDescription);
		}
		return mtlColor != 0L && mtlDepth != 0L;
	}

	/** Route 3's own colour and depth textures, the size of the main target, made by the game's device. */
	private static boolean ownTargetReady(GpuTexture mainColor) {
		int width = mainColor.getWidth(0);
		int height = mainColor.getHeight(0);
		if (ownColor == null || ownColor.getWidth(0) != width || ownColor.getHeight(0) != height) {
			if (ownColor != null) {
				ownColorView.close();
				ownDepthView.close();
				ownColor.close();
				ownDepth.close();
			}
			GpuDevice device = RenderSystem.getDevice();
			int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING;
			ownColor = device.createTexture("Olivine colour", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
			ownDepth = device.createTexture("Olivine depth", usage, GpuFormat.D32_FLOAT, width, height, 1, 1);
			ownColorView = device.createTextureView(ownColor);
			ownDepthView = device.createTextureView(ownDepth);
			mtlOwnColor = ownColor instanceof VulkanGpuTexture vk ? export.texture(vk.vkImage()) : 0L;
			mtlOwnDepth = ownDepth instanceof VulkanGpuTexture vk ? export.texture(vk.vkImage()) : 0L;
			Olivine.LOG.info("Own colour texture: {}", MetalNative.describeTexture(mtlOwnColor));
			Olivine.LOG.info("Own depth texture: {}", MetalNative.describeTexture(mtlOwnDepth));
		}
		return mtlOwnColor != 0L && mtlOwnDepth != 0L;
	}

	private static void setUp(GpuTexture color, GpuTexture depth) {
		GpuDevice device = RenderSystem.getDevice();
		if (!"Vulkan".equals(device.getDeviceInfo().backendName())) {
			inactive("the graphics backend is " + device.getDeviceInfo().backendName());
			return;
		}
		if (!(device instanceof FrontendGpuDeviceAccessor accessor)) {
			inactive("the device is " + device.getClass().getName());
			return;
		}
		GpuDeviceBackend backend = accessor.olivine$backend();
		if (!(backend instanceof VulkanDevice vulkanDevice)) {
			inactive("the device backend is " + backend.getClass().getName());
			return;
		}
		if (!(color instanceof VulkanGpuTexture vkColor) || !(depth instanceof VulkanGpuTexture vkDepth)) {
			inactive("the main target's textures are " + color.getClass().getName());
			return;
		}
		if (!NativeLibrary.load()) {
			inactive("the native library did not load: " + NativeLibrary.failure());
			return;
		}
		MoltenVkExport.Result result = MoltenVkExport.open(vulkanDevice);
		exportReport = result.report();
		Olivine.LOG.info("MoltenVK export: {}", exportReport);
		if (result.export() == null) {
			inactive("MoltenVK did not hand over its Metal device and queue");
			return;
		}
		MoltenVkExport opened = result.export();
		long firstColor = opened.texture(vkColor.vkImage());
		long firstDepth = opened.texture(vkDepth.vkImage());
		if (firstColor == 0L || firstDepth == 0L) {
			inactive("MoltenVK did not hand over the main target's textures");
			return;
		}
		deviceDescription = String.valueOf(MetalNative.describeDevice(opened.mtlDevice, opened.mtlQueue));
		Olivine.LOG.info("Metal device: {}", deviceDescription);
		if (Boolean.parseBoolean(System.getProperty("olivine.experiment.deprecatedGetters", "true"))) {
			deprecatedReport = opened.checkDeprecatedGetters(vulkanDevice, vkColor.vkImage(), firstColor);
			Olivine.LOG.info("MoltenVK deprecated getters: {}", deprecatedReport);
		}
		if (QUEUE_TIMER) {
			int wrapped = MetalNative.startQueueTimer(opened.mtlQueue, GPU_TIME_CAPACITY);
			boolean drawables = MetalNative.startDrawableTimer();
			queueTimerReport = "on, " + wrapped + " of 3 factory methods wrapped, drawable wait " + (drawables ? "timed" : "not timed");
			if (drawables) {
				BenchDriver.drawableWaitNs = MetalNative::takeDrawableWaitNs;
			}
			BenchDriver.frameIndexSink = MetalNative::setTimerFrame;
			Olivine.LOG.info("Benchmark GPU timer: {}", queueTimerReport);
		}
		int colorFormat = MetalNative.pixelFormat(firstColor);
		int depthFormat = MetalNative.pixelFormat(firstDepth);
		export = opened;
		if (!MODE.usesMetalPass()) {
			return;
		}

		// Compiling shaders takes milliseconds; keep it off the render thread.
		Thread thread = new Thread(() -> {
			long started = System.nanoTime();
			long created = MetalNative.create(opened.mtlDevice, opened.mtlQueue, colorFormat, depthFormat, GPU_TIME_CAPACITY);
			String error = created == 0L ? "null device or queue" : MetalNative.error(created);
			if (error != null) {
				inactive("the Metal pipeline was not built: " + error);
				return;
			}
			TestMesh mesh = TestMesh.build();
			if (!MetalNative.setMesh(created, mesh.vertices, mesh.vertices.remaining(), mesh.indices, mesh.indexCount)) {
				inactive("the test mesh was not uploaded");
				return;
			}
			context = created;
			Olivine.LOG.info("Metal pipeline and test mesh ready in {} ms: {} quads, {} draws per frame",
				(System.nanoTime() - started) / 1_000_000L, mesh.quadCount, DRAWS);
		}, "Olivine setup");
		thread.setDaemon(true);
		thread.start();
	}

	private static void inactive(String why) {
		inactiveReason = why;
		Olivine.LOG.warn("Olivine is inactive: {}", why);
	}

	/** Lines for the benchmark's CSV header. */
	private static Map<String, String> describe() {
		Map<String, String> info = new LinkedHashMap<>();
		info.put("experiment", MODE + " draws=" + DRAWS);
		info.put("experiment_inactive", inactiveReason.isEmpty() ? "no" : inactiveReason);
		info.put("moltenvk_export", exportReport);
		info.put("moltenvk_deprecated_getters", deprecatedReport);
		info.put("metal_device", deviceDescription);
		info.put("main_color_texture", colorDescription);
		info.put("main_depth_texture", depthDescription);
		info.put("queue_timer", queueTimerReport);
		long ctx = context;
		if (ctx != 0L) {
			long[] counts = new long[3];
			MetalNative.passCounts(ctx, counts);
			info.put("metal_passes", "committed=" + counts[0] + " completed=" + counts[1] + " failed=" + counts[2]);
		}
		return info;
	}

	private static Mode parseMode(String s) {
		return switch (s.toLowerCase()) {
			case "probe" -> Mode.PROBE;
			case "route1" -> Mode.ROUTE1;
			case "route3" -> Mode.ROUTE3;
			case "planb" -> Mode.PLANB;
			default -> Mode.NONE;
		};
	}
}
