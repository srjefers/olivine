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
import io.github.srjefers.olivine.lod.ChunkColumns;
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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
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
 * so the LOD starts on a circle around the camera. It ends on a circle too,
 * at the LOD distance, cut the same way; the game's far plane is moved out
 * beyond it, see FarPlane.
 *
 * <p>The sections of all levels make a tree: a section of one level lies
 * over four of the level below. Each frame the tree is walked from the top,
 * and a section is drawn in place of its four while it is far enough away,
 * so every place is drawn once, at one level. Where a section has finer
 * land drawn beside it, it also draws its seam wall on that side, which
 * closes what the different heights of the two levels would leave open.
 *
 * <p>The walk leaves a section, and everything under it, as soon as none of
 * it can be in view, so a frame looks at the sections in front of the camera
 * and not at all the land there is. Whether a section is split does not
 * depend on the view: a section in view asks it of the one beside it, in
 * view or not, to know whether to draw its seam wall.
 *
 * <p>The meshes are kept under the arena's budget, which the VRAM cap sets.
 * Each section has a rank: how far its nearest point is, against how far its
 * level is drawn, the level distance times 2 to the power of its level. A
 * frame ranks a slice of the sections, so that every one is ranked about
 * four times a second, and adds what each mesh takes, or would take, into a
 * table by rank. Once all are ranked, the table gives the rank under which
 * the meshes fit in the budget; while every mesh fits, there is none. A mesh
 * ranked at or over it is dropped when the slice comes to it, or as soon as
 * it arrives, and the section above it is drawn in its place, with wider
 * columns. So far land gives up its meshes first, and fine ones before
 * coarse ones: a section's rank is at most half of any section's under it.
 * A mesh is dropped only when the section above it has had a mesh, so that
 * a dropped section is never reached by the walk; the top level is never
 * dropped.
 *
 * <p>One exception to the order: closer than the render distance plus 48
 * blocks only level 0 is drawn, since coarser land can stand above the real
 * land there. While everything the walk needs for that fits in the budget, it
 * is kept and asked for before anything else, and the cap draws only level 0
 * there too. When it does not fit, it is ranked like the rest, and coarser
 * land can then be drawn there.
 *
 * <p>A section that lost its mesh, or whose mesh found no room, is asked for
 * again once its rank is under a lower mark, three steps of the table below,
 * and while the arena has room for it. The table counts the meshes that are
 * missing as well as those held, so the rank under which meshes are kept
 * depends on where the camera is and not on which meshes are there. A mesh
 * dropped at one mark is asked for again only after the camera has come
 * nearer to it by the gap between the two marks, so meshes are not dropped
 * and asked for again without end.
 *
 * <p>Land kept on disk is known before it is meshed: when a world is opened
 * the I/O thread hands over the list of sections its files hold, a part of
 * it each frame, and each becomes a section that lacks its mesh, with a size
 * worked out from its bytes in the file. The ranking asks for those as for a
 * dropped mesh, nearest first, under the cap. A worker answers every request:
 * with a mesh, or with word that there is no land, after which the section
 * is not asked for again and the section above is drawn in its place.
 */
public final class LodRenderer implements MainPass.Drawer {
	/**
	 * A finished mesh from a worker. A null range means the section has nothing to draw.
	 *
	 * @param runEnd where each run of quads ends, as QuadList.runEnds gives it
	 * @param chunks how many chunks the section had when it was meshed
	 * @param quarterChunks how many chunks each quarter of the section had then, as LodStore.quarterChunks gives them; 0 at level 0
	 */
	public record MeshUpdate(
		long key, long generation, long stamp, QuadArena.Range range, int[] runEnd, int minHeight, int maxHeight, int seamMinHeight, int chunks,
		long quarterChunks, int quads, boolean refused, boolean noLand) { }

	/** Part of the list of sections that the files hold: their keys, and each one's length before compression. */
	private static final class Known {
		final long generation;
		final long[] keys;
		final int[] rawBytes;
		int at;

		Known(long generation, long[] keys, int[] rawBytes) {
			this.generation = generation;
			this.keys = keys;
			this.rawBytes = rawBytes;
		}
	}

	/** One section of one level: its place in the tree, and its mesh once a worker has made it. */
	private static final class Node {
		final long key;
		final int level;
		final int x;
		final int z;
		/** The section of the level above that this one lies under; null at the top level. */
		final Node parent;
		/** The sections of the level below that lie under this one, in the order of LodStore.quarters; null where none is known. */
		final Node[] children;

		/** False until a worker has meshed this section once. A section with nothing to draw is meshed, with a null range. */
		boolean meshed;
		/** Known from the files and never meshed: it lacks its mesh as a dropped one does, but is not held back by the cap. */
		boolean fresh;
		/** A worker found no land for it, in memory or in the files: it is not asked for again until a mesh comes. */
		boolean noLand;
		/** When it was last asked for, on System.nanoTime. */
		long askedNs;
		/** The mesh was dropped at the cap. The section had one, so the section above it counts it in its quarters. */
		boolean dropped;
		/** The section lacks a mesh it should have, dropped or refused for want of room: it is asked for again when there is room. */
		boolean wanted;
		/** Quads of the last mesh made of the section, kept when the mesh is dropped or refused: what having it would take. */
		int knownQuads;
		/** The ranking frame at which the renderer asked for the mesh, or a worker refused it; 0 when neither has happened. */
		long askedFrame;
		/** Quads counted in askedBytes while the mesh is asked for and has not come. */
		int askedQuads;
		long stamp;
		/** The highest stamp of a mesh of this section that found no room; 0 when none did. */
		long refusedStamp;
		QuadArena.Range range;
		/** Where each run of quads ends, counted from the start of the range. */
		int[] runEnd;
		int minHeight;
		int maxHeight;
		int seamMinHeight;
		/** Which quarters had a chunk when the mesh was made, bit 0 for the first, and how many chunks the section and each quarter had. */
		int quarters;
		int chunks;
		long quarterChunks;
		/** The frame from which this mesh has had fewer chunks than the section above counted in its quarter; 0 while it has not. */
		long shortSince;

		/**
		 * The lowest and highest height of any mesh this section or one under it has had, seam walls included.
		 * They only widen, so they may be wider than what is there now. Low is above high while there is no mesh.
		 */
		int treeLow = Integer.MAX_VALUE;
		int treeHigh = Integer.MIN_VALUE;

		/** The frame for which the fields below were worked out. */
		long judgedFrame;
		/** Whether any of the section lies between the game's own terrain and the end of the LOD, so that it or what is under it is drawn. */
		boolean inRange;
		/** Whether the sections under this one are drawn in its place. */
		boolean split;
		// Its corner from the camera, and how far its nearest and its farthest point are.
		float x0;
		float z0;
		float nearSquared;
		float farthestSquared;

		Node(long key, int level, int x, int z, Node parent) {
			this.key = key;
			this.level = level;
			this.x = x;
			this.z = z;
			this.parent = parent;
			this.children = level == 0 ? null : new Node[4];
		}
	}

	private record Retired(QuadArena.Range range, long lastPass) { }

	/** GPU times are kept for this many recorded frames. */
	private static final int GPU_TIME_CAPACITY = BenchConfig.FRAME_CAPACITY;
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
	private static final int TOP_LEVEL = ChunkColumns.LEVELS - 1;
	/**
	 * The shortest level distance there is, and the default. Nearer than
	 * this, coarser columns change how far land looks: open decision 16 of
	 * docs/PLAN.md.
	 */
	public static final int MIN_LEVEL_DISTANCE = 512;
	/**
	 * Level 0 is drawn out to this many blocks, level 1 out to twice as far,
	 * and so on: a section is drawn in place of its four while its nearest
	 * point is farther than this times 2 to the power of their level. The
	 * player's setting for it comes with the other settings; until then
	 * {@code -Dolivine.debug.levelDistance=n} stands in for it, and like the
	 * setting it cannot go under the shortest.
	 */
	public static final int LEVEL_DISTANCE =
		Math.max(MIN_LEVEL_DISTANCE, Integer.getInteger("olivine.debug.levelDistance", MIN_LEVEL_DISTANCE));
	/**
	 * How far the LOD reaches, in blocks across the ground: it ends on a
	 * circle of this radius around the camera, and the game's far plane is
	 * moved out to it. The player's setting for it comes with the other
	 * settings; until then {@code -Dolivine.debug.lodDistance=n} stands in
	 * for it. With 0 the far plane is left where the game puts it and the
	 * LOD ends there, as it did before the plane was moved.
	 */
	public static final int LOD_DISTANCE = Math.max(0, Integer.getInteger("olivine.debug.lodDistance", 4096));
	/**
	 * The far plane lies this much beyond the end of the LOD. The plane cuts
	 * by depth along the view and the LOD ends by distance across the
	 * ground, and land at the end of the LOD is that far or farther when
	 * the camera is well above or below it. With this margin the plane cuts
	 * nothing of the LOD until the camera is some 2,000 blocks over the land.
	 */
	private static final int FAR_MARGIN = 512;
	/**
	 * The level distance is for a view this wide from top to bottom, the
	 * game's default, as the tangent of half of it. A narrower view shows far
	 * land larger, and the level distance grows by as much.
	 */
	private static final float REFERENCE_VIEW = (float) Math.tan(Math.toRadians(70.0 / 2.0));
	/** Debug: with {@code -Dolivine.debug.zoom=off} the level is picked by distance alone, whatever the view. */
	private static final boolean FOLLOW_ZOOM = !"off".equalsIgnoreCase(System.getProperty("olivine.debug.zoom", "on"));
	/**
	 * The chunks the server sends reach less than this many blocks beyond the
	 * render distance (ChunkTrackingView.isWithinDistance). Out to there the
	 * game may draw real terrain, and a coarser level stands higher than the
	 * real land, so only level 0 is drawn there whatever the level distance.
	 */
	private static final int LOADED_MARGIN = 48;
	/**
	 * Debug: with {@code -Dolivine.debug.anyCount=true} a section is split as soon as each quarter with land has a
	 * mesh below, whatever number of chunks it holds, as before phase 3, session 3. For pictures of the difference.
	 */
	private static final boolean SPLIT_ANY_COUNT = Boolean.getBoolean("olivine.debug.anyCount");
	/**
	 * A split section stays split while a finer mesh has fewer chunks than it counted for this many frames in a
	 * row, 5 s at 120 frames a second; past it the section is drawn whole. While land is captured the finer mesh is
	 * often behind by chunks the game has just loaded, inside its own terrain, where nothing of the LOD is drawn.
	 */
	private static final int SHORT_LIMIT_FRAMES = 600;
	/** Debug: with {@code -Dolivine.debug.levelTint=true} each level above 0 is tinted with a colour of its own. */
	private static final boolean LEVEL_TINT = Boolean.getBoolean("olivine.debug.levelTint");
	/** Debug: with {@code -Dolivine.debug.noSeams=true} no seam wall is drawn, to see what the seam walls close. */
	private static final boolean NO_SEAMS = Boolean.getBoolean("olivine.debug.noSeams");
	/**
	 * Debug: with {@code -Dolivine.debug.showHoles=true} the faces that look away from the camera are drawn too, in
	 * magenta. Seen from outside, a closed surface never shows one, so magenta in a picture is a hole: the eye went
	 * in through a face that is missing. The sections that cross the clip radius are then drawn whole, because
	 * cutting them there opens the surface where nothing is missing.
	 */
	private static final boolean SHOW_HOLES = Boolean.getBoolean("olivine.debug.showHoles");
	/**
	 * Debug: with {@code -Dolivine.debug.forceLevel=n} every place beyond the loaded chunks is drawn at level n,
	 * whatever its distance, to look at one level alone.
	 */
	private static final int FORCE_LEVEL = Integer.getInteger("olivine.debug.forceLevel", -1);
	/**
	 * Debug, for the benchmark: with {@code -Dolivine.debug.gpuLoad=n} a fixed piece of GPU arithmetic, n rounds per
	 * thread, runs after every pass and once the pass has finished. Its own GPU time tells how fast the GPU runs, and
	 * a large one keeps the GPU busy while the display still paces the game. Off by default.
	 */
	private static final int GPU_LOAD = Integer.getInteger("olivine.debug.gpuLoad", 0);
	/** Debug: with {@code -Dolivine.debug.walkAll=true} the walk goes into sections that are out of view too, to see what leaving them saves. */
	private static final boolean WALK_ALL = Boolean.getBoolean("olivine.debug.walkAll");
	/** A section's runs join into this many draw records at most. */
	private static final int MAX_RECORDS = 5;
	/** A frame ranks this share of the sections, and at least SWEEP_LEAST of them. */
	private static final int SWEEP_FRAMES = 32;
	private static final int SWEEP_LEAST = 64;
	// The table by rank. Ranks are kept squared, in steps of an eighth of each power of two from 2^-20 up to 2^12.
	private static final int RANK_LOWEST_EXPONENT = -20;
	private static final int RANK_HIGHEST_EXPONENT = 12;
	private static final int RANK_STEPS = 8;
	private static final int RANK_BUCKETS = (RANK_HIGHEST_EXPONENT - RANK_LOWEST_EXPONENT) * RANK_STEPS;
	/** A missing mesh is asked for once its rank is this many steps under the rank at which meshes are dropped. */
	private static final int ASK_GAP = 3;
	/**
	 * Finer land is drawn only where it is ranked this many steps under the rank at which missing meshes are asked
	 * for, so that a mesh asked for has come before the walk needs it, as long as the camera does not move by more
	 * than that in the time a ranking and a mesh take.
	 */
	private static final int DRAW_GAP = 2;
	/**
	 * Beyond the distance inside which only level 0 is drawn, the sections the walk needs there are asked for first
	 * from this many blocks farther out, a section of level 0, so that their meshes have come before the camera is
	 * there; and they are kept first out to KEEP_MARGIN, so that a camera that goes back and forth by less than
	 * the difference does not drop and ask for the same meshes again and again.
	 */
	private static final int ASK_MARGIN = 64;
	private static final int KEEP_MARGIN = 96;
	/** After a mesh was refused, it is asked for again no sooner than this many frames later. */
	private static final int RETRY_FRAMES = 120;
	/** A mesh asked for that has not come in this many frames is taken to be lost, and can be asked for again. */
	private static final int ASK_TIMEOUT_FRAMES = 600;
	/** While no world is drawn, the GPU memory left is looked at once in this many frames. */
	private static final int RELEASE_EVERY_FRAMES = 60;
	/** Sections of the files' list taken in one frame, so that a long list does not make one frame late. */
	private static final int KNOWN_PER_FRAME = 256;
	/** Heap bytes of a section's node, its entry in the map and the list, and its four children's slots (estimated). */
	private static final long NODE_BYTES = 200L;
	/** A section's mesh is estimated at this many bytes of the file's section before compression for each quad. */
	private static final int RAW_BYTES_PER_QUAD = QuadList.BYTES;

	private final Runnable onReady;
	/** Runs a chore on a worker thread. */
	private final Consumer<Runnable> chores;
	/** Asks a worker for a section's mesh, without taking a lock. */
	private final LongConsumer ask;
	private long framesWithoutWorld;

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
	private final ConcurrentLinkedQueue<Known> known = new ConcurrentLinkedQueue<>();
	/** Heap bytes of the nodes, for the RAM cap. */
	private volatile long indexBytes;
	/** Sections asked for whose answer has not come; wanted sections under the mark for asking left unasked in the last full ranking. */
	private int askedNodes;
	private int wantedUnasked;
	private int wantedUnaskedInRound;
	// From asking for a mesh to having it, or word that there is no land, since the game started.
	private long answers;
	private long answerNsSum;
	private long answerNsMax;
	private long noLandSeen;
	private long knownTaken;
	private final Long2ObjectOpenHashMap<Node> byKey = new Long2ObjectOpenHashMap<>();
	/** The sections of the top level; every other section is reached from one of them. */
	private final ArrayList<Node> roots = new ArrayList<>();
	/** Every section, in the order it was first known; the ranking goes through it a slice a frame. */
	private final ArrayList<Node> all = new ArrayList<>();
	private int sweepAt;
	/** Frames in which a slice was ranked, whether anything was drawn or not. */
	private long rankFrame;
	/** Bytes of the meshes held or wanted, by rank, over the ranking in hand. */
	private final long[] bytesByRank = new long[RANK_BUCKETS];
	/** Meshes ranked at or over this, squared, are dropped; infinite while all of them fit. */
	private float dropFromSquared = Float.POSITIVE_INFINITY;
	/** Missing meshes ranked under this, squared, are asked for again. */
	private float askUnderSquared = Float.POSITIVE_INFINITY;
	/**
	 * The walk draws sections ranked under this, squared, and no others below the top level. Held meshes ranked
	 * between this and the rank at which meshes are dropped are kept but not drawn: what is drawn then ends at one
	 * distance for each level, and a section is never drawn whole in front of finer land behind it.
	 */
	private float drawUnderSquared = Float.POSITIVE_INFINITY;
	/**
	 * The mark the walk uses: the lower of the last two rankings' marks for drawing. When the mark rises, the meshes
	 * under it are asked for in the ranking that follows, and the walk draws out to it only after that ranking.
	 */
	private float walkDrawUnderSquared = Float.POSITIVE_INFINITY;
	/**
	 * The floor: closer than the render distance plus LOADED_MARGIN only level 0 is drawn, as without the cap, while
	 * everything the walk needs for it fits in the budget. The sections it needs there are those under a section
	 * that comes that close, at every level. While the floor holds, those within ASK_MARGIN beyond it are asked for
	 * before all others and those within KEEP_MARGIN are kept before all others. When they do not all fit, they are
	 * ranked like any other section, and the cap's mark for drawing may then fall inside that distance.
	 */
	private boolean floorHolds;
	/**
	 * Whether the walk draws only level 0 inside that distance: from a ranking after the floor came to hold that found
	 * none of the meshes asked for first missing, for as long as the floor holds. Until the meshes are there, a section
	 * whose four the walk would want would be drawn whole, beside finer land, as the cap's mark had it before.
	 */
	private boolean floorDrawn;
	/** Sections asked for first whose mesh is missing for want of room, over the ranking in hand. */
	private int firstMissing;
	/** Squared: the distance inside which only level 0 is drawn, and the two out to which sections are asked for and kept first. */
	private float floorSquared;
	private float askedFirstSquared;
	private float keptFirstSquared;
	/** Bytes of the meshes held or wanted that are kept first, by rank, over the ranking in hand. */
	private final long[] keptFirstByRank = new long[RANK_BUCKETS];
	/** Bytes of the meshes asked for that have not come yet. */
	private long askedBytes;
	/** Sections whose mesh was dropped or refused and has not come back yet. */
	private int wantedNodes;
	// What the last full ranking found: all the meshes held or wanted, those ranked under 1, those under the mark,
	// and those the floor keeps first.
	private long rankedBytes;
	private long nearBytes;
	private long keptBytes;
	private long keptFirstBytes;
	private long rankings;
	// Counts since the game started.
	private long dropped;
	private long droppedOnArrival;
	private long askedAgain;
	private long refusedSeen;
	/** The most the LOD's Metal buffers held at the end of a frame. */
	private long peakBytesHeld;
	/** The sections chosen for the frame in hand. */
	private final ArrayList<Node> chosen = new ArrayList<>();
	private long frameNumber;
	/** A section of each level is split into its four when it is nearer than this, squared. */
	private final float[] splitSquared = new float[ChunkColumns.LEVELS];
	/** The same, from the cap: under the rank to which the walk draws, for the four under a section of each level. */
	private final float[] capSplitSquared = new float[ChunkColumns.LEVELS];
	/** How many times larger the frame in hand shows far land than the reference view does; 1 at the least. */
	private float zoom = 1.0F;
	// The camera and the limits of the frame in hand.
	private double cameraX;
	private double cameraZ;
	private float clipSquared;
	private float farSquared;
	/** Sections that have quads, and their quads, by level. */
	private final int[] heldSections = new int[ChunkColumns.LEVELS];
	private final long[] heldQuads = new long[ChunkColumns.LEVELS];
	/** Ranges no longer drawn, waiting for the GPU to finish the last pass that could use them. */
	private final ArrayDeque<Retired> retired = new ArrayDeque<>();
	private long generation = -1L;
	/** The height of the dimension's lowest block; quad heights count from it. */
	private int lowestBlock;
	private long lastPass;
	private long quadsHeld;
	private int sectionsHeld;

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
	/** Sections the walk looked at in the frame in hand, and those it left because nothing under them was in view. */
	private int walked;
	private int leftOutOfView;
	/** Sections drawn coarser than their distance asks for in the frame in hand, because a mesh under them is not there yet. */
	private int heldBack;
	/** The part of them held back because a mesh under them was dropped or refused at the cap. */
	private int heldBackByCap;
	/** Borders with finer land that the frame in hand looks at from the coarser side, where no seam wall can close them. */
	private int coarseSideBorders;
	/** Sections above level 0 that the frame in hand draws closer than the render distance plus LOADED_MARGIN. */
	private int coarseNear;
	private long recordedFramesCoarseNear;
	private long playFramesCoarseNear;
	private long recordedWalked;
	private long recordedLeft;
	private long recordedHeldBack;
	/** Split sections kept split this frame with a finer mesh that was short; frames with one, recorded and of the play; the longest run. */
	private int shortKeptNow;
	private long recordedFramesShortKept;
	private long playFramesShortKept;
	private long longestShortRun;
	private long recordedCoarseSide;
	private long framesWithCoarseSide;
	/**
	 * The same two counts over every frame since the world was entered, recorded or not. A benchmark flies a
	 * lap before it records, and that lap is when land is new and a mesh can be late.
	 */
	private long playFrames;
	private long playHeldBackByCap;
	private long playFramesHeldBackByCap;
	/** Frames since the world was entered in which each level was drawn. */
	private final long[] playLevelFrames = new long[ChunkColumns.LEVELS];
	private long playHeldBack;
	private long playFramesHeldBack;
	private long playCoarseSide;
	private long playFramesCoarseSide;
	private final int[] frameSections = new int[ChunkColumns.LEVELS];
	private final long[] frameQuads = new long[ChunkColumns.LEVELS];
	private final long[] recordedLevelSections = new long[ChunkColumns.LEVELS];
	private final long[] recordedLevelQuads = new long[ChunkColumns.LEVELS];

	/**
	 * @param onReady runs once, on some thread, when meshes can be stored
	 * @param chores runs a chore on a worker thread, without taking a lock
	 * @param ask asks a worker for a section's mesh, without taking a lock
	 */
	public LodRenderer(Runnable onReady, Consumer<Runnable> chores, LongConsumer ask) {
		this.onReady = onReady;
		this.chores = chores;
		this.ask = ask;
		BenchDriver.metalBytes = () -> this.export == null ? -1L : MetalNative.deviceAllocatedBytes(this.export.mtlDevice);
		BenchDriver.lodCapCounts = this::capCounts;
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

	/** How far the game's far plane must reach while the LOD is drawn; 0 when the game's own will do. */
	public static double farPlaneNeeded() {
		return LOD_DISTANCE > 0 ? LOD_DISTANCE + FAR_MARGIN : 0.0;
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

	/** Hands over part of the list of sections the files hold. Any thread; taken a part each frame. */
	public void known(long forGeneration, long[] keys, int[] rawBytes) {
		this.known.add(new Known(forGeneration, keys, rawBytes));
	}

	/** Heap bytes of the sections known, for the RAM cap. Any thread. */
	public long indexBytes() {
		return this.indexBytes;
	}

	/**
	 * Whether the view has what it asked for: the files' list is all taken, no answer is awaited, the last full
	 * ranking left nothing it wanted unasked, and the last frame held no section back for a mesh under it. Render
	 * thread.
	 */
	public boolean viewComplete() {
		return this.known.isEmpty() && this.askedNodes == 0 && this.wantedUnasked == 0 && this.heldBack == 0;
	}

	/** For the log: how long an answer took, on average and at most, and how many said there was no land. */
	public String askNow() {
		return "answers " + this.answers + " in " + (this.answers == 0 ? 0L : this.answerNsSum / this.answers / 1000L) + " us on average, "
			+ this.answerNsMax / 1000L + " us at most, no land " + this.noLandSeen + ", awaited " + this.askedNodes + ", known from the files "
			+ this.knownTaken;
	}

	/** Takes part of the files' list: each section becomes one that lacks its mesh. */
	private void takeKnown() {
		int budget = KNOWN_PER_FRAME;
		for (Known k = this.known.peek(); k != null && budget > 0; k = this.known.peek()) {
			if (k.generation != this.generation) {
				this.known.poll();
				continue;
			}
			for (; k.at < k.keys.length && budget > 0; k.at++, budget--) {
				long key = k.keys[k.at];
				Node node = this.node(LodStore.sectionLevel(key), LodStore.sectionX(key), LodStore.sectionZ(key));
				if (!node.meshed && !node.wanted && !node.noLand) {
					node.fresh = true;
					node.knownQuads = Math.max(1, k.rawBytes[k.at] / RAW_BYTES_PER_QUAD);
					node.askedFrame = 0L;
					this.setWanted(node, true);
				}
				this.knownTaken++;
			}
			if (k.at == k.keys.length) {
				this.known.poll();
			}
		}
		this.indexBytes = this.byKey.size() * NODE_BYTES;
	}

	/** An answer came: what was counted for it as asked is taken off, and the time it took noted. */
	private void answered(Node node) {
		if (node.askedQuads > 0) {
			this.askedBytes -= (long) node.askedQuads * QuadList.BYTES;
			node.askedQuads = 0;
			this.askedNodes--;
			long took = System.nanoTime() - node.askedNs;
			this.answers++;
			this.answerNsSum += took;
			this.answerNsMax = Math.max(this.answerNsMax, took);
		}
	}

	/** Drops every mesh and starts over for another world. Render thread. */
	public void reset(long newGeneration, int lowestBlock) {
		ThreadRules.onRenderThread("resetting the LOD renderer");
		for (Node node : this.byKey.values()) {
			if (node.range != null) {
				this.retire(node.range);
			}
		}
		this.byKey.clear();
		this.roots.clear();
		this.all.clear();
		this.known.clear();
		this.indexBytes = 0L;
		this.askedNodes = 0;
		this.wantedUnasked = 0;
		this.wantedUnaskedInRound = 0;
		this.chosen.clear();
		this.sweepAt = 0;
		Arrays.fill(this.bytesByRank, 0L);
		Arrays.fill(this.keptFirstByRank, 0L);
		this.dropFromSquared = Float.POSITIVE_INFINITY;
		this.askUnderSquared = Float.POSITIVE_INFINITY;
		this.drawUnderSquared = Float.POSITIVE_INFINITY;
		this.walkDrawUnderSquared = Float.POSITIVE_INFINITY;
		this.floorHolds = false;
		this.floorDrawn = false;
		this.firstMissing = 0;
		this.askedBytes = 0L;
		this.wantedNodes = 0;
		this.quadsHeld = 0L;
		this.sectionsHeld = 0;
		Arrays.fill(this.heldSections, 0);
		Arrays.fill(this.heldQuads, 0L);
		this.playFrames = 0L;
		this.playHeldBackByCap = 0L;
		this.playFramesHeldBackByCap = 0L;
		Arrays.fill(this.playLevelFrames, 0L);
		this.playHeldBack = 0L;
		this.playFramesHeldBack = 0L;
		this.playCoarseSide = 0L;
		this.playFramesCoarseSide = 0L;
		this.playFramesCoarseNear = 0L;
		this.playFramesShortKept = 0L;
		this.longestShortRun = 0L;
		this.generation = newGeneration;
		this.lowestBlock = lowestBlock;
	}

	/** Sections that have quads, of every level. */
	public int sectionCount() {
		return this.sectionsHeld;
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

	/** Borders with finer land that the last frame listed looks at from the coarser side. Render thread. */
	public int coarseSideBordersNow() {
		return this.coarseSideBorders;
	}

	/** For the debug log: the sections and quads held of each level, and those the last frame drew. Render thread. */
	public String levelsNow() {
		StringBuilder text = new StringBuilder("reach " + (int) Math.sqrt(this.farSquared) + " level distance " + LEVEL_DISTANCE + " zoom " + String.format("%.2f", this.zoom));
		if (FORCE_LEVEL >= 0) {
			text.append(", level ").append(FORCE_LEVEL).append(" forced");
		}
		text.append(", walk ").append(this.walked).append(" left ").append(this.leftOutOfView).append(" held back ").append(this.heldBack)
			.append(" (by the cap ").append(this.heldBackByCap).append(") coarse-side borders ").append(this.coarseSideBorders)
			.append(", in the play's ").append(this.playFrames).append(" frames: held back ").append(this.playHeldBack)
			.append(" in ").append(this.playFramesHeldBack).append(" frames, coarse-side borders ").append(this.playCoarseSide)
			.append(" in ").append(this.playFramesCoarseSide).append(" frames, coarser than level 0 within the render distance plus ")
			.append(LOADED_MARGIN).append(" blocks ").append(this.coarseNear).append(" now and in ").append(this.playFramesCoarseNear).append(" frames,");
		for (int level = 0; level < ChunkColumns.LEVELS; level++) {
			text.append(" L").append(level).append("=").append(this.heldSections[level]).append('/').append(this.heldQuads[level])
				.append(" drawn ").append(this.frameSections[level]).append('/').append(this.frameQuads[level]);
		}
		return text.toString();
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
			this.cameraX = state.cameraRenderState.pos.x;
			this.cameraZ = state.cameraRenderState.pos.z;
			long t0 = System.nanoTime();
			this.takeKnown();
			long t1 = System.nanoTime();
			this.takeArrived();
			this.freeRetired(ctx);
			long t2 = System.nanoTime();
			this.rankSlice();
			long t3 = System.nanoTime();
			this.partNs[0] = t1 - t0;
			this.partNs[1] = t2 - t1;
			this.partNs[2] = t3 - t2;
			this.partNs[3] = 0L;
			this.partNs[4] = 0L;
			if (this.sectionsHeld == 0) {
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
			long t4 = System.nanoTime();
			int draws = this.listVisible(state.cameraRenderState, options.renderDistance);
			this.partNs[3] = System.nanoTime() - t4;
			if (draws == 0) {
				return false;
			}
			if (FAIL_PASS > 0L && this.lastPass + 1L == FAIL_PASS) {
				LodNative.failNextPass(ctx);
			}
			long t5 = System.nanoTime();
			long pass = LodNative.drawPass(
				ctx, this.mtlColor, this.mtlDepth, this.frame, draws,
				clearColor.x(), clearColor.y(), clearColor.z(), clearColor.w(), BenchDriver.currentFrameIndex());
			this.partNs[4] = System.nanoTime() - t5;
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
				this.recordedWalked += this.walked;
				this.recordedLeft += this.leftOutOfView;
				this.recordedHeldBack += this.heldBack;
				this.recordedFramesShortKept += this.shortKeptNow > 0 ? 1 : 0;
				this.recordedCoarseSide += this.coarseSideBorders;
				this.framesWithCoarseSide += this.coarseSideBorders > 0 ? 1 : 0;
				this.recordedFramesCoarseNear += this.lastDraws > 0 && this.coarseNear > 0 ? 1 : 0;
				this.mostDraws = Math.max(this.mostDraws, this.lastDraws);
				this.mostQuads = Math.max(this.mostQuads, quads);
				if (this.lastDraws > 0) {
					for (int level = 0; level < ChunkColumns.LEVELS; level++) {
						this.recordedLevelSections[level] += this.frameSections[level];
						this.recordedLevelQuads[level] += this.frameQuads[level];
					}
				}
			}
			FrameHooks.addLodCpuNs(System.nanoTime() - start);
			long took = System.nanoTime() - start;
			if (ThreadRules.DEBUG && took > SLOW_FRAME_NS && this.slowFramesLogged < 20) {
				// What a long frame of the LOD's went into, for the debug log.
				this.slowFramesLogged++;
				Olivine.LOG.info("A long frame of the LOD's: {} us; list of land {} us, meshes taken {} us, ranking {} us, walk {} us, pass {} us; "
						+ "{} sections known, {} drawn",
					took / 1000L, this.partNs[0] / 1000L, this.partNs[1] / 1000L, this.partNs[2] / 1000L, this.partNs[3] / 1000L,
					this.partNs[4] / 1000L, this.all.size(), this.lastSections);
			}
		}
	}

	/**
	 * Once a frame on the render thread, after the frame, whether a world is drawn or not. Without a world nothing
	 * calls beforeMainPass, so this hands back the ranges the GPU has finished with and the meshes that came for
	 * a world that is gone. Once all of them are back it lets go of the draw tables, and has a worker let go of the
	 * blocks: the arena's lock is one the render thread never takes.
	 */
	public void afterFrame(boolean worldDrawn) {
		long ctx = this.context;
		QuadArena a = this.arena;
		if (ctx != 0L) {
			this.peakBytesHeld = Math.max(this.peakBytesHeld, LodNative.bytesHeld(ctx));
		}
		if (worldDrawn || ctx == 0L || a == null) {
			this.framesWithoutWorld = 0L;
			return;
		}
		this.takeArrived();
		this.freeRetired(ctx);
		if (this.framesWithoutWorld++ % RELEASE_EVERY_FRAMES != 0L || !this.retired.isEmpty()) {
			return;
		}
		long tables = LodNative.releaseTables(ctx);
		if (tables > 0L) {
			Olivine.LOG.info("LOD draw tables let go of: {} KB", tables >> 10);
		}
		if (a.blockCount() > 0 && a.quadsInUse() == 0L) {
			long device = this.export.mtlDevice;
			this.chores.accept(() -> {
				int blocks = a.blockCount();
				long released = a.releaseIfUnused();
				if (released > 0L) {
					Olivine.LOG.info("LOD memory let go of: {} blocks, {} MB; the LOD holds {} KB, the device {} MB",
						blocks, released >> 20, LodNative.bytesHeld(ctx) >> 10, MetalNative.deviceAllocatedBytes(device) >> 20);
				}
			});
		}
	}

	/** Bytes of the Metal buffers the LOD holds: blocks, index buffer and draw tables; -1 before they can be made. */
	public long bytesHeld() {
		long ctx = this.context;
		return ctx == 0L ? -1L : LodNative.bytesHeld(ctx);
	}

	/**
	 * For the benchmark's frames, into {@code out}: the bytes the LOD's Metal buffers hold, the bytes of the meshes
	 * in the arena, and since the game started the meshes dropped at the cap, asked for again, and refused for want
	 * of room. Render thread.
	 */
	public void capCounts(long[] out) {
		QuadArena a = this.arena;
		out[0] = this.bytesHeld();
		out[1] = a == null ? 0L : a.quadsInUse() * QuadList.BYTES;
		out[2] = this.dropped;
		out[3] = this.askedAgain;
		out[4] = a == null ? 0L : a.refused();
		out[5] = -1L;
		out[6] = -1L;
		long ctx = this.context;
		if (GPU_LOAD > 0 && ctx != 0L) {
			LodNative.loadStats(ctx, this.loadStats);
			out[5] = this.loadStats[0];
			out[6] = this.loadStats[1];
		}
	}

	private final long[] loadStats = new long[2];
	/** The parts of the frame in hand: the files' list, meshes taken, ranking, walk, pass. Debug log only. */
	private final long[] partNs = new long[5];
	private int slowFramesLogged;
	private static final long SLOW_FRAME_NS = 2_000_000L;

	/** For the debug log: the cap, and what the last ranking found. Render thread. */
	public String capNow() {
		QuadArena a = this.arena;
		float keptOut = (float) Math.sqrt(this.dropFromSquared) * LEVEL_DISTANCE;
		float drawnOut = Math.max((float) Math.sqrt(this.walkDrawUnderSquared) * LEVEL_DISTANCE,
			this.floorDrawn ? (float) Math.sqrt(this.floorSquared) : 0.0F);
		long device = this.export == null ? -1L : MetalNative.deviceAllocatedBytes(this.export.mtlDevice);
		return "cap " + (QuadArena.CAP_BYTES >> 20) + " MB, budget " + (QuadArena.MESH_BUDGET >> 20) + " MB, device " + (device >> 10)
			+ " KB, LOD held " + (this.bytesHeld() >> 10)
			+ " KB (peak " + (this.peakBytesHeld >> 10) + " KB) in " + (a == null ? 0 : a.blockCount()) + " blocks, meshes " + (a == null ? 0L : a.quadsInUse() * QuadList.BYTES >> 10)
			+ " KB; ranked " + (this.rankedBytes >> 10) + " KB, under rank 1 " + (this.nearBytes >> 10) + " KB, kept " + (this.keptBytes >> 10)
			+ " KB; level 0 alone near the camera "
			+ (this.rankings == 0 ? "not ranked" : "needs " + (this.keptFirstBytes >> 10) + " KB") + ", "
			+ (this.floorDrawn ? "kept first and drawn" : this.floorHolds ? "kept first, drawn once its meshes are there"
				: Float.isInfinite(this.dropFromSquared) ? "drawn, as everything fits" : "more than fits")
			+ "; level 0 kept out to " + (Float.isInfinite(keptOut) ? "everywhere" : Math.round(keptOut) + " blocks")
			+ " and drawn out to " + (Float.isInfinite(drawnOut) ? LEVEL_DISTANCE + " blocks" : Math.round(Math.min(drawnOut, LEVEL_DISTANCE)) + " blocks")
			+ "; dropped " + this.dropped + " (" + this.droppedOnArrival + " as they came), asked again " + this.askedAgain
			+ ", refused " + (a == null ? 0L : a.refused()) + " (" + this.refusedSeen + " seen), held back by the cap " + this.heldBackByCap
			+ " now and " + this.playHeldBackByCap + " in " + this.playFramesHeldBackByCap + " frames of the play, rankings " + this.rankings
			+ ", let go of " + (a == null ? 0 : a.releases()) + " times";
	}

	/** Takes the meshes that workers finished since the last frame. */
	private void takeArrived() {
		for (MeshUpdate update = this.arrived.poll(); update != null; update = this.arrived.poll()) {
			if (update.generation != this.generation) {
				// Built for a world that is gone, and never drawn.
				this.freeNow(update.range);
				continue;
			}
			if (update.noLand) {
				this.takeNoLand(update);
				continue;
			}
			Node node = this.node(LodStore.sectionLevel(update.key), LodStore.sectionX(update.key), LodStore.sectionZ(update.key));
			this.answered(node);
			if (node.meshed && node.stamp > update.stamp) {
				// Two workers meshed the same section and the older result came last.
				this.freeNow(update.range);
				continue;
			}
			if (update.refused) {
				// No room for it. The section keeps what it had, and the mesh is asked for again when there is room.
				this.setWanted(node, true);
				node.knownQuads = update.quads;
				node.askedFrame = this.rankFrame;
				node.refusedStamp = Math.max(node.refusedStamp, update.stamp);
				this.refusedSeen++;
				continue;
			}
			if (node.range != null) {
				this.count(node, -1);
				this.retire(node.range);
			}
			node.dropped = false;
			node.fresh = false;
			node.noLand = false;
			// A mesh that read the store before one that was refused lacks what that one saw: the section takes it,
			// and is still asked for again. The refused mesh's size stays what having it would take.
			boolean older = update.stamp < node.refusedStamp;
			this.setWanted(node, older);
			if (!older) {
				node.knownQuads = update.quads;
			}
			node.meshed = true;
			node.stamp = update.stamp;
			node.range = update.range;
			node.runEnd = update.runEnd;
			node.minHeight = update.minHeight;
			node.maxHeight = update.maxHeight;
			node.seamMinHeight = update.seamMinHeight;
			node.quarters = LodStore.quarters(update.quarterChunks);
			node.chunks = update.chunks;
			node.quarterChunks = update.quarterChunks;
			if (node.range != null) {
				this.count(node, 1);
				int low = Math.min(update.minHeight, update.seamMinHeight);
				for (Node above = node; above != null; above = above.parent) {
					above.treeLow = Math.min(above.treeLow, low);
					above.treeHigh = Math.max(above.treeHigh, update.maxHeight);
				}
				if (this.keepRankSquared(node) >= this.dropFromSquared && droppable(node)) {
					// Ranked where meshes are dropped: it goes at once. No pass has drawn it, so its range is free now.
					this.drop(node, true);
					this.droppedOnArrival++;
				}
			}
		}
	}

	/**
	 * A worker found no land for a section, in memory or in the files: the files lost it, as to the disk cap, or
	 * never had it. A section known only by the request is left alone. One that still holds a mesh keeps it, and is
	 * no longer asked for. One without a mesh is no longer wanted: the section above, which counts it among its
	 * quarters, is drawn in its place, as while a mesh is late.
	 */
	private void takeNoLand(MeshUpdate update) {
		Node node = this.byKey.get(update.key);
		if (node == null) {
			return;
		}
		this.answered(node);
		if (node.meshed && node.stamp > update.stamp) {
			return;
		}
		this.noLandSeen++;
		this.setWanted(node, false);
		node.fresh = false;
		if (node.range != null) {
			return;
		}
		node.meshed = false;
		node.dropped = false;
		node.noLand = true;
		node.knownQuads = 0;
		node.stamp = update.stamp;
	}

	// ---- the cap -----------------------------------------------------------

	/**
	 * A section's rank, squared: the distance across the ground to the nearest point of the section above it, over
	 * the distance out to which the section's own level is drawn. Under 1 the walk splits the section above, and so
	 * draws this one or finer ones. The four sections under one share a rank, so the cap keeps or drops them
	 * together, as the walk draws them only all together: were one of them dropped alone, the section above would be
	 * drawn whole in its place, the other three would be held for nothing, and the border with the land beside it
	 * would be seen from the coarser side. Doing so, the cap draws as a shorter level distance would, the same at
	 * every level. A section of the top level is ranked by its own square.
	 */
	private float rankSquared(Node node) {
		return this.squareNearSquared(node) / reachSquared(node.level);
	}

	/**
	 * The rank that the mark for dropping is held against. While the floor holds, a section the walk needs near the
	 * camera, see keptFirstSquared, is ranked before all others.
	 */
	private float keepRankSquared(Node node) {
		float near = this.squareNearSquared(node);
		return this.floorHolds && near < this.keptFirstSquared ? 0.0F : near / reachSquared(node.level);
	}

	/** Squared, the distance across the ground to the nearest point of the section above; of its own at the top level. */
	private float squareNearSquared(Node node) {
		Node square = node.parent != null ? node.parent : node;
		int size = LodStore.SECTION_SIZE << square.level;
		float x0 = (float) ((double) square.x * size - this.cameraX);
		float z0 = (float) ((double) square.z * size - this.cameraZ);
		float nearX = x0 > 0.0F ? x0 : x0 + size < 0.0F ? -(x0 + size) : 0.0F;
		float nearZ = z0 > 0.0F ? z0 : z0 + size < 0.0F ? -(z0 + size) : 0.0F;
		return nearX * nearX + nearZ * nearZ;
	}

	/** Squared, the distance out to which a level is drawn. */
	private static float reachSquared(int level) {
		float reach = (float) LEVEL_DISTANCE * (1 << level);
		return reach * reach;
	}

	private static int rankBucket(float rankSquared) {
		if (!(rankSquared >= 0x1p-20F)) {
			return 0;
		}
		int exponent = Math.getExponent(rankSquared);
		if (exponent >= RANK_HIGHEST_EXPONENT) {
			return RANK_BUCKETS - 1;
		}
		// The three highest bits of the mantissa: which eighth of the power of two.
		return (exponent - RANK_LOWEST_EXPONENT) * RANK_STEPS + (Float.floatToRawIntBits(rankSquared) >>> 20 & 7);
	}

	/** The lowest rank, squared, that falls in a bucket. */
	private static float rankFloor(int bucket) {
		return Math.scalb(1.0F + (float) (bucket % RANK_STEPS) / RANK_STEPS, bucket / RANK_STEPS + RANK_LOWEST_EXPONENT);
	}

	/**
	 * Whether a section's mesh may be dropped: the section above it has had a mesh, and counts this section among
	 * its quarters. That section is then drawn instead, and the walk never reaches this one. The top level stays.
	 */
	private static boolean droppable(Node node) {
		Node parent = node.parent;
		return parent != null && parent.meshed && (parent.quarters >> ((node.z & 1) << 1 | node.x & 1) & 1) != 0;
	}

	/**
	 * Whether a section under this one holds a mesh ranked where meshes are dropped that cannot go, because this
	 * section has no mesh that covers it. In a burst of chunks the finer meshes are stored first and can take the
	 * room that the coarser ones, meshed later, would need.
	 */
	private boolean holdsDropBack(Node node) {
		if (node.children == null) {
			return false;
		}
		for (Node child : node.children) {
			if (child != null && child.range != null && !droppable(child)) {
				// The four share a rank.
				return this.keepRankSquared(child) >= this.dropFromSquared;
			}
		}
		return false;
	}

	private void setWanted(Node node, boolean wanted) {
		if (node.wanted != wanted) {
			node.wanted = wanted;
			this.wantedNodes += wanted ? 1 : -1;
		}
	}

	private void drop(Node node, boolean neverDrawn) {
		this.count(node, -1);
		node.knownQuads = node.range.count();
		if (neverDrawn) {
			this.freeNow(node.range);
		} else {
			this.retire(node.range);
		}
		node.range = null;
		node.dropped = true;
		this.setWanted(node, true);
		this.dropped++;
	}

	/**
	 * Ranks a slice of the sections: drops the meshes ranked where they are dropped, asks again for missing ones
	 * ranked low enough while the arena has room, and adds each into the table. When every section has been
	 * ranked, the table gives the marks for the next round. Render thread; touches nothing a worker holds.
	 */
	private void rankSlice() {
		QuadArena a = this.arena;
		int n = this.all.size();
		if (a == null || n == 0) {
			return;
		}
		this.rankFrame++;
		if (this.sweepAt == 0 && Float.isInfinite(this.dropFromSquared) && this.wantedNodes == 0
			&& a.quadsInUse() * QuadList.BYTES < QuadArena.MESH_BUDGET / 2) {
			// Everything fits with room to spare and nothing is missing, so there is nothing to rank for. The meshes
			// grow by a few MB a second at most: a ranking starts again long before they could reach the budget.
			return;
		}
		int slice = Math.max(SWEEP_LEAST, (n + SWEEP_FRAMES - 1) / SWEEP_FRAMES);
		long room = QuadArena.MESH_BUDGET - a.quadsInUse() * QuadList.BYTES - this.askedBytes;
		for (int i = 0; i < slice && this.sweepAt < n; i++) {
			Node node = this.all.get(this.sweepAt++);
			float near = this.squareNearSquared(node);
			float rank = near / reachSquared(node.level);
			boolean keptFirst = near < this.keptFirstSquared;
			// While the floor holds, what the walk needs near the camera is kept and asked for before anything else.
			float keepRank = this.floorHolds && keptFirst ? 0.0F : rank;
			boolean askedFirst = near < this.askedFirstSquared;
			float askRank = this.floorHolds && askedFirst ? 0.0F : rank;
			if (askedFirst && node.wanted && !hasMesh(node)) {
				this.firstMissing++;
			}
			if (node.askedQuads > 0 && this.rankFrame - node.askedFrame > ASK_TIMEOUT_FRAMES) {
				// Nothing came of it: the work was forgotten, as when the world changed. Every request is answered.
				this.askedBytes -= (long) node.askedQuads * QuadList.BYTES;
				node.askedQuads = 0;
				this.askedNodes--;
			}
			if (node.range != null && keepRank >= this.dropFromSquared && droppable(node)) {
				// The three beside it share its rank: they go now too, so that the section above is not drawn
				// whole in their place for the rest of the round with them still held.
				for (Node sibling : node.parent.children) {
					if (sibling != null && sibling.range != null && droppable(sibling)) {
						this.drop(sibling, false);
					}
				}
			}
			if (node.wanted && node.askedQuads == 0
				&& (node.askedFrame == 0L || this.rankFrame - node.askedFrame >= RETRY_FRAMES)) {
				int quads = Math.max(1, node.knownQuads);
				long bytes = (long) quads * QuadList.BYTES;
				// It is also asked for, wherever it lies and without room, when its mesh is what lets the meshes under
				// it be dropped: otherwise those could fill the budget for good, and nothing would be asked for again.
				// Ranked where meshes are dropped, it is dropped as it arrives, and has then covered them.
				if (askRank < this.askUnderSquared && bytes <= room || this.holdsDropBack(node)) {
					room -= bytes;
					this.askedBytes += bytes;
					node.askedQuads = quads;
					node.askedFrame = this.rankFrame;
					node.askedNs = System.nanoTime();
					this.askedNodes++;
					this.askedAgain++;
					this.ask.accept(node.key);
				} else if (askRank < this.askUnderSquared) {
					this.wantedUnaskedInRound++;
				}
			}
			int quads = node.range != null ? node.range.count() : node.wanted ? node.knownQuads : 0;
			if (quads > 0) {
				(keptFirst ? this.keptFirstByRank : this.bytesByRank)[rankBucket(rank)] += (long) quads * QuadList.BYTES;
			}
		}
		if (this.sweepAt < n) {
			return;
		}
		// Every section is ranked: the meshes ranked lowest that fit in the budget are kept, the rest are dropped.
		// When all that the floor keeps first fits, it goes first; otherwise it takes its place by rank like the rest.
		long first = 0L;
		for (int b = 0; b < RANK_BUCKETS; b++) {
			first += this.keptFirstByRank[b];
		}
		// It comes to hold with an eighth of the budget to spare and stops when it no longer fits, so that it does not
		// come and go with every section that the camera brings near or leaves.
		long fitsFirst = this.floorHolds ? QuadArena.MESH_BUDGET : QuadArena.MESH_BUDGET - QuadArena.MESH_BUDGET / 8;
		this.floorHolds = this.floorSquared > 0.0F && first <= fitsFirst;
		this.floorDrawn = this.floorHolds && (this.floorDrawn || this.firstMissing == 0);
		this.firstMissing = 0;
		long sum = this.floorHolds ? first : 0L;
		long near = 0L;
		long total = first;
		int one = rankBucket(1.0F);
		int fits = RANK_BUCKETS;
		for (int b = 0; b < RANK_BUCKETS; b++) {
			long bytes = this.bytesByRank[b] + (this.floorHolds ? 0L : this.keptFirstByRank[b]);
			total += this.bytesByRank[b];
			if (b < one) {
				near += this.bytesByRank[b] + this.keptFirstByRank[b];
			}
			if (fits == RANK_BUCKETS) {
				if (sum + bytes > QuadArena.MESH_BUDGET) {
					fits = b;
				} else {
					sum += bytes;
				}
			}
		}
		this.wantedUnasked = this.wantedUnaskedInRound;
		this.wantedUnaskedInRound = 0;
		this.rankedBytes = total;
		this.nearBytes = near;
		this.keptBytes = sum;
		this.keptFirstBytes = first;
		this.dropFromSquared = fits == RANK_BUCKETS ? Float.POSITIVE_INFINITY : rankFloor(fits);
		this.askUnderSquared = fits == RANK_BUCKETS ? Float.POSITIVE_INFINITY : rankFloor(Math.max(0, fits - ASK_GAP));
		float drawUnder = fits == RANK_BUCKETS ? Float.POSITIVE_INFINITY : rankFloor(Math.max(0, fits - ASK_GAP - DRAW_GAP));
		this.walkDrawUnderSquared = Math.min(this.drawUnderSquared, drawUnder);
		this.drawUnderSquared = drawUnder;
		Arrays.fill(this.bytesByRank, 0L);
		Arrays.fill(this.keptFirstByRank, 0L);
		this.sweepAt = 0;
		this.rankings++;
	}

	private void count(Node node, int sign) {
		int quads = node.range.count();
		this.quadsHeld += sign * quads;
		this.sectionsHeld += sign;
		this.heldQuads[node.level] += sign * quads;
		this.heldSections[node.level] += sign;
	}

	/** The section at a place, made now if it is not known yet, together with the sections above it. */
	private Node node(int level, int x, int z) {
		long key = LodStore.sectionKey(level, x, z);
		Node node = this.byKey.get(key);
		if (node == null) {
			Node parent = level == TOP_LEVEL ? null : this.node(level + 1, x >> 1, z >> 1);
			node = new Node(key, level, x, z, parent);
			this.byKey.put(key, node);
			this.all.add(node);
			if (parent == null) {
				this.roots.add(node);
			} else {
				parent.children[(z & 1) << 1 | x & 1] = node;
			}
		}
		return node;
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
	 * Works out, once a frame, where a section lies from the camera and
	 * whether it is split: whether the sections under it are drawn in its
	 * place. A section nearer than its level's distance is split, and one
	 * farther away is drawn itself.
	 *
	 * <p>A section is split only when every quarter of it that has land has
	 * its mesh at the level below, made of at least as many chunks as the
	 * section counted in that quarter. Until then it stays, coarser than asked
	 * for, so nothing is missing while a worker is still at it, or while a
	 * mesh under it is dropped at the cap, or where the level below holds
	 * only part of the land, as after the disk cap deleted its file and the
	 * game loaded a few of its chunks again. A section that has no mesh of
	 * its own is split, and shows what there is under it.
	 *
	 * <p>The answer depends on where the camera is and not on where it
	 * looks, so it is the same for a section out of view. A section whose
	 * parent is not split is not drawn at all, and neither is one that lies
	 * wholly inside the game's own terrain or beyond the end of the LOD:
	 * none of them is split.
	 */
	private boolean judge(Node node) {
		if (node.judgedFrame == this.frameNumber) {
			return node.split;
		}
		node.judgedFrame = this.frameNumber;
		node.inRange = false;
		boolean wasSplit = node.split;
		node.split = false;
		if (node.parent != null && !this.judge(node.parent)) {
			return false;
		}
		int size = LodStore.SECTION_SIZE << node.level;
		float x0 = (float) ((double) node.x * size - this.cameraX);
		float z0 = (float) ((double) node.z * size - this.cameraZ);
		float x1 = x0 + size;
		float z1 = z0 + size;
		// Across the ground, the section's nearest and farthest points from the camera.
		float nearX = x0 > 0.0F ? x0 : x1 < 0.0F ? -x1 : 0.0F;
		float nearZ = z0 > 0.0F ? z0 : z1 < 0.0F ? -z1 : 0.0F;
		float farX = Math.max(-x0, x1);
		float farZ = Math.max(-z0, z1);
		float nearSquared = nearX * nearX + nearZ * nearZ;
		node.x0 = x0;
		node.z0 = z0;
		node.nearSquared = nearSquared;
		node.farthestSquared = farX * farX + farZ * farZ;
		if (node.farthestSquared <= this.clipSquared || nearSquared >= this.farSquared) {
			// All of it is the game's own terrain, or all of it is beyond the end of the LOD. The same holds for what is under it.
			return false;
		}
		node.inRange = true;
		if (node.level > 0) {
			boolean near = nearSquared < this.splitSquared[node.level] && nearSquared < this.capSplitSquared[node.level];
			int missing = near ? this.missingBelow(node, this.known.isEmpty(), wasSplit) : 0;
			boolean present = hasMesh(node);
			if (present && missing != 0 && missing != 3) {
				this.heldBack++;
				if (missing == 2) {
					this.heldBackByCap++;
				}
			}
			node.split = !present || near && missing == 0;
		}
		return node.split;
	}

	/**
	 * Chooses what to draw of a section and of everything under it: the
	 * section itself, or, when it is split, what each of its four chooses.
	 * Nothing is chosen of a section that has no part in view.
	 */
	private void choose(Node node, float originY) {
		this.walked++;
		boolean split = this.judge(node);
		if (!node.inRange || node.treeLow > node.treeHigh) {
			return;
		}
		int size = LodStore.SECTION_SIZE << node.level;
		if (!WALK_ALL && !this.frustum.testAab(
			node.x0, originY + node.treeLow, node.z0, node.x0 + size, originY + node.treeHigh, node.z0 + size)) {
			// No mesh of this section or under it reaches outside this box, so none of them is in view.
			this.leftOutOfView++;
			return;
		}
		if (split) {
			for (Node child : node.children) {
				if (child != null) {
					this.choose(child, originY);
				}
			}
		} else if (node.range != null) {
			this.chosen.add(node);
		}
	}

	/** Whether the section has its mesh now, which may have nothing to draw. */
	private static boolean hasMesh(Node node) {
		return node.meshed && !node.dropped;
	}

	/**
	 * 0 when every quarter of the section that has land has its mesh at the level below, with as many chunks as
	 * the section counted there; 2 when one of them was dropped or refused at the cap; 1 when one is late; 3 when
	 * the only ones missing will never come: the files do not hold them and nothing was captured there, as when
	 * the disk cap deleted their file, or the mesh below has fewer chunks than the section, as when the game
	 * loaded a few chunks of such a file's land again. The section is drawn whole in each case other than 0.
	 *
	 * <p>A mesh below with fewer chunks is not waited for. A section drawn whole the last time it was judged, or
	 * new, is split only once every quarter with land has all its chunks below. One that is split stays split
	 * while a mesh below is short for up to {@link #SHORT_LIMIT_FRAMES} frames in a row: while land is captured
	 * the finer mesh is often behind by chunks inside the game's own terrain.
	 *
	 * @param allKnown whether the files' list has all been taken, so that a section not known is not in the files
	 */
	private int missingBelow(Node node, boolean allKnown, boolean wasSplit) {
		int missing = 0;
		for (int quarter = 0; quarter < 4; quarter++) {
			Node child = node.children[quarter];
			if ((node.quarters >> quarter & 1) == 0) {
				continue;
			}
			if (child != null && hasMesh(child)) {
				if (!SPLIT_ANY_COUNT && child.chunks < LodStore.quarterCount(node.quarterChunks, quarter)) {
					if (child.shortSince == 0L) {
						child.shortSince = this.frameNumber;
					}
					long run = this.frameNumber - child.shortSince + 1;
					if (!wasSplit || run > SHORT_LIMIT_FRAMES) {
						missing = missing == 0 ? 3 : missing;
					} else {
						this.shortKeptNow++;
						this.longestShortRun = Math.max(this.longestShortRun, run);
					}
				} else {
					child.shortSince = 0L;
				}
			} else {
				if (child != null && child.wanted && !child.fresh) {
					return 2;
				}
				if (child == null ? allKnown : child.noLand) {
					missing = missing == 0 ? 3 : missing;
				} else {
					missing = 1;
				}
			}
		}
		return missing;
	}

	/** True when the section at a place is split in this frame, so that finer land is drawn there, in view or not. */
	private boolean isSplit(int level, int x, int z) {
		Node node = this.byKey.get(LodStore.sectionKey(level, x, z));
		return node != null && this.judge(node);
	}

	/**
	 * Writes the frame buffer: the header, then the draw records of every
	 * chosen section that is in view. A section's quads are stored run by run.
	 * The runs whose faces all look away from the camera are left out, and a
	 * seam wall is drawn only beside finer land, so a section takes up to
	 * five records.
	 *
	 * @return how many draw records are listed
	 */
	private int listVisible(CameraRenderState camera, int renderDistance) {
		this.frameNumber++;
		this.chosen.clear();
		this.walked = 0;
		this.leftOutOfView = 0;
		this.heldBack = 0;
		this.shortKeptNow = 0;
		this.heldBackByCap = 0;
		this.coarseSideBorders = 0;
		this.coarseNear = 0;
		Arrays.fill(this.frameSections, 0);
		Arrays.fill(this.frameQuads, 0L);
		this.cameraX = camera.pos.x;
		this.cameraZ = camera.pos.z;
		double cameraY = camera.pos.y;
		// Everything is drawn relative to the camera, so the game's view rotation is all the view there is.
		this.matrix.set(camera.projectionMatrix).mul(camera.viewRotationMatrix);
		this.frustum.set(this.matrix);
		float clipRadius = Math.max(0, renderDistance * 16 - CLIP_MARGIN);
		this.clipSquared = clipRadius * clipRadius;
		// The LOD ends on a circle, so its edge does not turn with the camera as the far plane does. The far plane
		// has been moved out beyond that circle; where it has not, the LOD ends at the plane.
		float reach = LOD_DISTANCE > 0 ? Math.min(LOD_DISTANCE, camera.depthFar) : camera.depthFar;
		this.farSquared = reach * reach;
		float loaded = renderDistance * 16 + LOADED_MARGIN;
		// For the next rankings, which run before the walk.
		this.floorSquared = loaded * loaded;
		this.askedFirstSquared = (loaded + ASK_MARGIN) * (loaded + ASK_MARGIN);
		this.keptFirstSquared = (loaded + KEEP_MARGIN) * (loaded + KEEP_MARGIN);
		// In a perspective projection this entry is one over the tangent of half the view's height. Through the
		// spyglass the view is a tenth as high, far land shows about eleven times larger, and so would its columns:
		// each level then reaches that much farther, and land looked at through it keeps its shape. A view wider
		// than the reference shows land smaller, and the level distance stays as it is.
		this.zoom = FOLLOW_ZOOM ? Math.max(1.0F, camera.projectionMatrix.m11() * REFERENCE_VIEW) : 1.0F;
		for (int level = 1; level <= TOP_LEVEL; level++) {
			float split = Math.max(LEVEL_DISTANCE * this.zoom * (1 << (level - 1)), loaded);
			if (FORCE_LEVEL >= 0) {
				split = level > FORCE_LEVEL ? Float.POSITIVE_INFINITY : loaded;
			}
			this.splitSquared[level] = split * split;
			float reachBelow = (float) LEVEL_DISTANCE * (1 << (level - 1));
			this.capSplitSquared[level] = this.walkDrawUnderSquared * reachBelow * reachBelow;
			if (this.floorDrawn) {
				// The meshes needed for it are kept and asked for first, so the cap draws only level 0 there too.
				this.capSplitSquared[level] = Math.max(this.capSplitSquared[level], this.floorSquared);
			}
		}
		float originY = (float) (this.lowestBlock - cameraY);
		for (int i = 0, n = this.roots.size(); i < n; i++) {
			this.choose(this.roots.get(i), originY);
		}
		int needed = LodNative.HEADER_BYTES + this.chosen.size() * MAX_RECORDS * LodNative.DRAW_BYTES;
		if (this.frame.capacity() < needed) {
			this.frame = newFrame(this.chosen.size() * MAX_RECORDS * 2);
		}
		ByteBuffer out = this.frame;

		int at = LodNative.HEADER_BYTES;
		int sections = 0;
		int draws = 0;
		long quads = 0L;
		for (int i = 0, n = this.chosen.size(); i < n; i++) {
			Node node = this.chosen.get(i);
			int level = node.level;
			float x0 = node.x0;
			float z0 = node.z0;
			float x1 = x0 + (LodStore.SECTION_SIZE << level);
			float z1 = z0 + (LodStore.SECTION_SIZE << level);
			// A seam wall is seen from outside the section only: the east one from east of its east side, and so on.
			int seams = 0;
			if (level > 0 && !NO_SEAMS) {
				int finer = (this.isSplit(level, node.x + 1, node.z) ? 1 : 0)
					| (this.isSplit(level, node.x - 1, node.z) ? 2 : 0)
					| (this.isSplit(level, node.x, node.z + 1) ? 4 : 0)
					| (this.isSplit(level, node.x, node.z - 1) ? 8 : 0);
				seams = finer & ((x1 < 0.0F ? 1 : 0) | (x0 > 0.0F ? 2 : 0) | (z1 < 0.0F ? 4 : 0) | (z0 > 0.0F ? 8 : 0));
				// A border looked at from the coarser side has no wall of this section's to close it. It needs none
				// while the finer land's own faces are enough, which a tree that thinned out on this side can undo.
				// Finer land is the nearer land, so this only comes up while a mesh is late.
				this.coarseSideBorders += Integer.bitCount(finer & ~seams);
			}
			int low = seams == 0 ? node.minHeight : Math.min(node.minHeight, node.seamMinHeight);
			if (!this.frustum.testAab(x0, originY + low, z0, x1, originY + node.maxHeight, z1)) {
				continue;
			}
			// A face can only be seen from its own side: tops from above the lowest of them, east faces from east of
			// the section's west edge, and so on. Bit r is set when run r is drawn.
			int runs = (originY + node.minHeight < 0.0F ? 1 : 0)
				| (originY + node.maxHeight > 0.0F ? 2 : 0)
				| (x0 < 0.0F ? 4 : 0)
				| (x1 > 0.0F ? 8 : 0)
				| (z0 < 0.0F ? 16 : 0)
				| (z1 > 0.0F ? 32 : 0)
				| seams << QuadList.SEAM;
			if (SHOW_HOLES) {
				// Every face of the section, so that the ones that look away are there to be seen through a hole.
				runs |= (1 << QuadList.SEAM) - 1;
			}
			// A section that crosses either end of the LOD is cut there pixel by pixel.
			int flags = (node.nearSquared < this.clipSquared || node.farthestSquared > this.farSquared ? LodNative.DRAW_CLIPPED : 0)
				| level << LodNative.DRAW_LEVEL_SHIFT;
			int[] runEnd = node.runEnd;
			long drawn = 0L;
			for (int run = 0; run < QuadList.RUNS; ) {
				if ((runs >> run & 1) == 0) {
					run++;
					continue;
				}
				// Join this run with the runs after it that are drawn too.
				int from = run == 0 ? 0 : runEnd[run - 1];
				while (run < QuadList.RUNS && (runs >> run & 1) != 0) {
					run++;
				}
				int count = runEnd[run - 1] - from;
				if (count == 0) {
					continue;
				}
				out.putInt(at, node.range.block());
				out.putInt(at + 4, node.range.first() + from);
				out.putInt(at + 8, count);
				out.putInt(at + 12, flags);
				out.putFloat(at + 16, x0);
				out.putFloat(at + 20, originY);
				out.putFloat(at + 24, z0);
				out.putFloat(at + 28, 0.0F);
				at += LodNative.DRAW_BYTES;
				draws++;
				drawn += count;
			}
			if (drawn > 0L) {
				if (level > 0 && node.nearSquared < this.floorSquared) {
					this.coarseNear++;
				}
				sections++;
				quads += drawn;
				this.frameSections[level]++;
				this.frameQuads[level] += drawn;
			}
		}
		this.lastSections = sections;
		this.lastQuads = quads;
		// Every section and every border of the frame has been judged by now.
		this.playFrames++;
		this.playHeldBackByCap += this.heldBackByCap;
		this.playFramesHeldBackByCap += this.heldBackByCap > 0 ? 1 : 0;
		for (int level = 0; level < ChunkColumns.LEVELS; level++) {
			this.playLevelFrames[level] += this.frameSections[level] > 0 ? 1 : 0;
		}
		this.playHeldBack += this.heldBack;
		this.playFramesShortKept += this.shortKeptNow > 0 ? 1 : 0;
		this.playFramesHeldBack += this.heldBack > 0 ? 1 : 0;
		this.playCoarseSide += this.coarseSideBorders;
		this.playFramesCoarseSide += this.coarseSideBorders > 0 ? 1 : 0;
		this.playFramesCoarseNear += draws > 0 && this.coarseNear > 0 ? 1 : 0;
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
		out.putFloat(64, SHOW_HOLES ? 0.0F : this.clipSquared);
		out.putFloat(68, DEPTH_SCALE);
		out.putFloat(72, (LEVEL_TINT ? 1.0F : 0.0F) + (SHOW_HOLES ? 2.0F : 0.0F));
		out.putFloat(76, this.farSquared);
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
			if (GPU_LOAD > 0) {
				Olivine.LOG.info("GPU load after each pass, {} rounds a thread: {}", GPU_LOAD,
					LodNative.startGpuLoad(created, GPU_LOAD) ? "on" : "not made");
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
			info.put("lod_meshes", "sections=" + this.sectionsHeld + " quads=" + this.quadsHeld
				+ " arena_bytes=" + a.bytesReserved() + " refused=" + a.refused());
			info.put("lod_cap", "cap_bytes=" + QuadArena.CAP_BYTES + " block_bytes=" + QuadArena.BLOCKS_BYTES + " budget_bytes=" + QuadArena.MESH_BUDGET
				+ " held_bytes=" + this.bytesHeld() + " peak_held_bytes=" + this.peakBytesHeld
				+ " ranked_bytes=" + this.rankedBytes + " under_rank_1_bytes=" + this.nearBytes + " kept_bytes=" + this.keptBytes
				+ " needed_near_bytes=" + this.keptFirstBytes + " floor_holds=" + this.floorHolds + " floor_drawn=" + this.floorDrawn
				+ " dropped=" + this.dropped + " dropped_as_they_came=" + this.droppedOnArrival + " asked_again=" + this.askedAgain
				+ " refused=" + a.refused() + " refused_seen=" + this.refusedSeen + " rankings=" + this.rankings
				+ " held_back_by_cap_play_total=" + this.playHeldBackByCap + " frames_held_back_by_cap_play=" + this.playFramesHeldBackByCap
				+ " released=" + a.releases() + " released_bytes=" + a.releasedBytes());
			long frames = Math.max(1L, this.recordedFrames);
			info.put("lod_drawn", "frames=" + this.recordedFrames + " sections_mean=" + this.recordedSections / frames
				+ " draws_mean=" + this.recordedDraws / frames + " draws_max=" + this.mostDraws
				+ " quads_mean=" + this.recordedQuads / frames + " quads_max=" + this.mostQuads);
			info.put("lod_walk", "sections_looked_at_mean=" + this.recordedWalked / frames + " left_out_of_view_mean=" + this.recordedLeft / frames
				+ " walk_all=" + WALK_ALL + " frames_short_kept_split=" + this.recordedFramesShortKept
				+ " held_back_total=" + this.recordedHeldBack
				+ " borders_from_the_coarse_side_total=" + this.recordedCoarseSide + " frames_with_one=" + this.framesWithCoarseSide
				+ " frames_coarse_near=" + this.recordedFramesCoarseNear);
			// The recorded frames come after a lap of the route, so they see land that was captured before. These
			// count from the moment the world was entered, the lap included.
			StringBuilder levelFrames = new StringBuilder();
			for (int level = 0; level < ChunkColumns.LEVELS; level++) {
				levelFrames.append(level == 0 ? "" : "/").append(this.playLevelFrames[level]);
			}
			info.put("lod_walk_play", "frames=" + this.playFrames + " frames_short_kept_split=" + this.playFramesShortKept
				+ " longest_short_run=" + this.longestShortRun + " held_back_total=" + this.playHeldBack
				+ " frames_with_one_held_back=" + this.playFramesHeldBack + " borders_from_the_coarse_side_total=" + this.playCoarseSide
				+ " frames_with_one=" + this.playFramesCoarseSide + " frames_coarse_near=" + this.playFramesCoarseNear
				+ " frames_drawing_each_level=" + levelFrames);
			StringBuilder levels = new StringBuilder(
				"lod_distance=" + LOD_DISTANCE + " level_distance=" + LEVEL_DISTANCE + " follow_zoom=" + FOLLOW_ZOOM + " force_level=" + FORCE_LEVEL);
			for (int level = 0; level < ChunkColumns.LEVELS; level++) {
				levels.append(" L").append(level).append("=held ").append(this.heldSections[level]).append(" sections ")
					.append(this.heldQuads[level]).append(" quads, drawn ")
					.append(String.format("%.1f", (double) this.recordedLevelSections[level] / frames)).append(" sections ")
					.append(this.recordedLevelQuads[level] / frames).append(" quads");
			}
			info.put("lod_levels", levels.toString());
		}
		return info;
	}
}
