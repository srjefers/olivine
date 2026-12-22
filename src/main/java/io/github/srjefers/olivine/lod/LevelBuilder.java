package io.github.srjefers.olivine.lod;

import java.util.Arrays;

/**
 * Builds the coarser levels of a chunk from its level 0: four columns that
 * share a corner become one column of the level above, again and again. One
 * builder per worker thread, because it keeps its working arrays.
 *
 * <p>Land, and anything built, is solid in a coarser column at every height
 * where one of its four is. So land never gets lower or thinner with
 * distance, a peak is never lost, and what floats goes on floating.
 *
 * <p>Trees have a rule of their own, or a far wood would close into one
 * mass and every tree would be as wide as the column. Leaves are solid only
 * where at least two of the four have them, so a wood keeps its gaps. A
 * trunk is kept by itself in level 1, two blocks wide, and from level 2 up
 * it thins like the leaves: there a real trunk is about a pixel wide. Level
 * 0 marks the spans in which only leaves stand and those in which only logs
 * do. A coarser span is marked as a tree's, and thins in the level above,
 * when every span it was made of was a tree's. Anything else in it, a block
 * of earth or a plank, and it is land. Open decision 18 of docs/PLAN.md.
 *
 * <p>Which block a column shows is a vote by colour, since blocks of one
 * colour look the same here. The top of a run shows the colour that most of
 * the four have on top of theirs in that run; when they are level, the one
 * that reaches highest wins.
 *
 * <p>Under the top, a span is sure of its colour only where it begins. Level
 * 0 cuts a span where the colour changes in sight and lets it run on through
 * rock that is closed in, whatever that rock is. So at each height the vote
 * is among the spans that began last on the way down: they are the ones
 * that were looked at there. A column on a cliff knows it is stone, and
 * outvotes the three behind it that only know their grass. A tie keeps the
 * colour above it. Of the block states with the winning colour, the lowest
 * number is kept.
 *
 * <p>Under the top, a colour that lasts for fewer blocks than the column is
 * wide is left out, and the colour above it goes on: a seam of ore, or the
 * dirt under the grass from level 2 up. Without this the columns along a
 * chunk's edge, which level 0 cuts at every change of colour, would give
 * every coarser column its sixteen spans.
 *
 * <p>Debug: with {@code -Dolivine.debug.solidTrees=true} no span is marked,
 * and trees are solid wherever one of the four is, like the land: the rule
 * the tree rule was compared with.
 */
public final class LevelBuilder {
	/** False only with the debug switch that keeps trees solid like the land. Level 0 then marks no span. */
	public static final boolean THIN_TREES = !Boolean.getBoolean("olivine.debug.solidTrees");
	/** Heights at which the spans of four columns start or end, at most. */
	private static final int MAX_HEIGHTS = 4 * ChunkColumns.MAX_SPANS * 2;

	private final int[] heights = new int[MAX_HEIGHTS];
	/** For each stretch between two heights, and each of the four columns: the index of the span that covers it, or -1. */
	private final int[] cover = new int[MAX_HEIGHTS * 4];
	private final int[] first = new int[4];
	private final int[] end = new int[4];
	private final int[] at = new int[4];
	private final long[] column = new long[ChunkColumns.MAX_SPANS];
	private long[] out = new long[1024];
	/** The spans the merge in hand reads. */
	private long[] from;

	// The vote in hand.
	private final int[] voteColor = new int[4];
	private final int[] voteState = new int[4];
	private final int[] voteCount = new int[4];
	private final int[] voteTop = new int[4];
	private int votes;
	private int wonColor;
	private int wonState;
	/** What each stretch of the run in hand voted for. */
	private final int[] stretchColor = new int[MAX_HEIGHTS];
	private final int[] stretchState = new int[MAX_HEIGHTS];

	/**
	 * @param start0 level 0: the index of each column's first span, and one more entry for the end
	 * @param spans0 level 0: the spans
	 * @param colors the colour of each block state
	 */
	public ChunkColumns build(int chunkX, int chunkZ, short[] start0, long[] spans0, int[] colors) {
		short[][] start = new short[ChunkColumns.LEVELS][];
		long[][] spans = new long[ChunkColumns.LEVELS][];
		start[0] = start0;
		spans[0] = spans0;
		for (int level = 1; level < ChunkColumns.LEVELS; level++) {
			int side = ChunkColumns.SIZE >> level;
			int sideBelow = side * 2;
			short[] to = new short[side * side + 1];
			int total = 0;
			for (int z = 0; z < side; z++) {
				for (int x = 0; x < side; x++) {
					to[z * side + x] = (short) total;
					int corner = 2 * z * sideBelow + 2 * x;
					int count = this.merge(
						start[level - 1], spans[level - 1], corner, corner + 1, corner + sideBelow, corner + sideBelow + 1, colors, 1 << level);
					if (this.out.length < total + count) {
						this.out = Arrays.copyOf(this.out, Math.max(this.out.length * 2, total + count));
					}
					System.arraycopy(this.column, 0, this.out, total, count);
					total += count;
				}
			}
			to[side * side] = (short) total;
			start[level] = to;
			spans[level] = Arrays.copyOf(this.out, total);
		}
		return new ChunkColumns(chunkX, chunkZ, start, spans);
	}

	/**
	 * Builds one column out of four into {@link #column} and returns how many spans it has.
	 *
	 * @param wide how many blocks wide the new column is
	 */
	private int merge(short[] start, long[] spans, int c0, int c1, int c2, int c3, int[] colors, int wide) {
		this.from = spans;
		this.first[0] = start[c0];
		this.end[0] = start[c0 + 1];
		this.first[1] = start[c1];
		this.end[1] = start[c1 + 1];
		this.first[2] = start[c2];
		this.end[2] = start[c2 + 1];
		this.first[3] = start[c3];
		this.end[3] = start[c3 + 1];

		// Every height at which one of the four changes, from the top down, each height once.
		int[] heights = this.heights;
		int n = 0;
		for (int k = 0; k < 4; k++) {
			for (int i = this.first[k]; i < this.end[k]; i++) {
				n = insert(heights, n, Spans.top(spans[i]));
				n = insert(heights, n, Spans.bottom(spans[i]));
			}
		}
		if (n < 2) {
			return 0;
		}

		// Which span of each column covers each stretch between two heights. The spans run from the top down too.
		int stretches = n - 1;
		System.arraycopy(this.first, 0, this.at, 0, 4);
		for (int s = 0; s < stretches; s++) {
			int high = heights[s];
			for (int k = 0; k < 4; k++) {
				while (this.at[k] < this.end[k] && Spans.bottom(spans[this.at[k]]) >= high) {
					this.at[k]++;
				}
				this.cover[s * 4 + k] = this.at[k] < this.end[k] && Spans.top(spans[this.at[k]]) >= high ? this.at[k] : -1;
			}
		}

		int count = 0;
		int s = 0;
		while (s < stretches) {
			if (!this.covered(s)) {
				s++;
				continue;
			}
			// A run: the stretches from here down that are solid in the new column.
			int last = s;
			while (last + 1 < stretches && this.covered(last + 1)) {
				last++;
			}
			// The top is voted by what each of the four has highest in the run.
			this.votes = 0;
			int light = 0;
			for (int k = 0; k < 4; k++) {
				int top = this.cover[s * 4 + k];
				if (top >= 0) {
					light = Math.max(light, Spans.light(spans[top]));
				}
				for (int i = s; i <= last; i++) {
					int span = this.cover[i * 4 + k];
					if (span >= 0) {
						this.vote(spans[span], colors);
						break;
					}
				}
			}
			this.settle(0, false);
			this.stretchColor[s] = this.wonColor;
			this.stretchState[s] = this.wonState;
			for (int i = s + 1; i <= last; i++) {
				// Only the spans that began lowest vote: see the note on the class.
				int began = Integer.MAX_VALUE;
				for (int k = 0; k < 4; k++) {
					int span = this.cover[i * 4 + k];
					if (span >= 0) {
						began = Math.min(began, Spans.top(spans[span]));
					}
				}
				this.votes = 0;
				for (int k = 0; k < 4; k++) {
					int span = this.cover[i * 4 + k];
					if (span >= 0 && Spans.top(spans[span]) == began) {
						this.vote(spans[span], colors);
					}
				}
				this.settle(this.stretchColor[i - 1], true);
				this.stretchColor[i] = this.wonColor;
				this.stretchState[i] = this.wonState;
			}
			// Cut the run into spans. A span ends where a tree gives way to land or land to a tree, whatever the
			// colours, so that land never carries a tree's mark and a tree is not kept as land. Between two of a
			// kind it ends where the colour changes for at least as many blocks as the column is wide.
			int spanTop = heights[s];
			int shownColor = this.stretchColor[s];
			int shownState = this.stretchState[s];
			boolean tree = this.treesOnly(s);
			for (int i = s + 1; i <= last; ) {
				boolean nextTree = this.treesOnly(i);
				int next = i + 1;
				while (next <= last && this.stretchColor[next] == this.stretchColor[i] && this.treesOnly(next) == nextTree) {
					next++;
				}
				boolean cut = nextTree != tree || this.stretchColor[i] != shownColor && heights[i] - heights[next] >= wide;
				if (cut && count < ChunkColumns.MAX_SPANS - 1) {
					this.column[count++] = Spans.pack(heights[i], spanTop, shownState, light, tree ? Spans.TREE : 0L);
					spanTop = heights[i];
					shownColor = this.stretchColor[i];
					shownState = this.stretchState[i];
					tree = nextTree;
				} else {
					// It joins the span in hand: more of the same, a colour too thin to show, or what there is no
					// room to give a span of its own. With land in it the span is land.
					tree = tree && nextTree;
				}
				i = next;
			}
			this.column[count++] = Spans.pack(heights[last + 1], spanTop, shownState, light, tree ? Spans.TREE : 0L);
			if (count == ChunkColumns.MAX_SPANS) {
				return count;
			}
			s = last + 1;
		}
		return count;
	}

	/** Puts a height into a list that is sorted from the top down, unless it is there already. Returns the new length. */
	private static int insert(int[] heights, int n, int height) {
		int i = n;
		while (i > 0 && heights[i - 1] < height) {
			i--;
		}
		if (i > 0 && heights[i - 1] == height) {
			return n;
		}
		System.arraycopy(heights, i, heights, i + 1, n - i);
		heights[i] = height;
		return n + 1;
	}

	/** True when every span that covers a stretch is a tree's. */
	private boolean treesOnly(int stretch) {
		for (int i = stretch * 4, end = i + 4; i < end; i++) {
			if (this.cover[i] >= 0 && !Spans.ofTree(this.from[this.cover[i]])) {
				return false;
			}
		}
		return true;
	}

	/**
	 * True when the new column is solid in a stretch. A span that does not
	 * thin is enough by itself: land, or a trunk of level 0. Spans that thin
	 * need to be two.
	 */
	private boolean covered(int stretch) {
		int i = stretch * 4;
		int thin = 0;
		for (int k = 0; k < 4; k++) {
			int span = this.cover[i + k];
			if (span >= 0) {
				if (!Spans.thins(this.from[span])) {
					return true;
				}
				thin++;
			}
		}
		return thin >= 2;
	}

	/** One of the four votes for the colour of a span of its own. */
	private void vote(long span, int[] colors) {
		int state = Spans.state(span);
		int color = colors[state];
		int top = Spans.top(span);
		for (int v = 0; v < this.votes; v++) {
			if (this.voteColor[v] == color) {
				this.voteCount[v]++;
				this.voteState[v] = Math.min(this.voteState[v], state);
				this.voteTop[v] = Math.max(this.voteTop[v], top);
				return;
			}
		}
		int v = this.votes++;
		this.voteColor[v] = color;
		this.voteState[v] = state;
		this.voteCount[v] = 1;
		this.voteTop[v] = top;
	}

	/**
	 * Counts the vote into {@link #wonColor} and {@link #wonState}. Among colours
	 * with the same number of votes, the one given to keep wins if it is one of
	 * them; then the one whose span reaches highest; then the one voted first.
	 */
	private void settle(int keepColor, boolean keep) {
		int best = 0;
		for (int v = 1; v < this.votes; v++) {
			if (this.voteCount[v] > this.voteCount[best]
				|| this.voteCount[v] == this.voteCount[best] && this.voteTop[v] > this.voteTop[best]) {
				best = v;
			}
		}
		if (keep) {
			for (int v = 0; v < this.votes; v++) {
				if (this.voteColor[v] == keepColor && this.voteCount[v] == this.voteCount[best]) {
					best = v;
					break;
				}
			}
		}
		this.wonColor = this.voteColor[best];
		this.wonState = this.voteState[best];
	}
}
