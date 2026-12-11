package io.github.srjefers.olivine.lod;

import java.util.Arrays;

/**
 * Builds the coarser levels of a chunk from its level 0: four columns that
 * share a corner become one column of the level above, again and again. One
 * builder per worker thread, because it keeps its working arrays.
 *
 * <p>A column of a coarser level is solid at every height where one of its
 * four is. So land never gets lower or thinner with distance, a peak is
 * never lost, and what floats goes on floating.
 *
 * <p>Which block it shows is a vote by colour, since blocks of one colour
 * look the same here. The top of a run shows the colour that most of the
 * four have on top of theirs in that run; when they are level, the one that
 * reaches highest wins.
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
 * <p>Debug: with {@code -Dolivine.debug.mergeAtLeast=n} a column is solid
 * only where at least n of its four are, to compare that rule with this one.
 * From 2 up, land can be lower and thinner than the land it stands for.
 * With 0, one of the four stands for all of them and the other three are
 * not looked at: the one at the lowest x and z.
 *
 * <p>Debug: with {@code -Dolivine.debug.thinTrees=true} the rule as built
 * holds for everything but trees. Where only leaves and logs stand, the
 * column is solid when at least two of its four are, so a wood keeps its
 * gaps and a lone tree is not as wide as the column. Level 0 marks the
 * spans that are trees only, and a coarser span keeps the mark when every
 * span it was made of had it. With {@code leaves} in place of {@code true},
 * only leaves thin out: a trunk stays under the rule as built, so a far
 * tree keeps it.
 */
public final class LevelBuilder {
	/** A coarser column is solid where at least this many of its four are. 1 is the rule as built; 0 keeps one of the four as it is. */
	public static final int AT_LEAST = Math.max(0, Math.min(4, Integer.getInteger("olivine.debug.mergeAtLeast", 1)));
	/** Debug: with {@code olivine.debug.thinTrees=leaves} only leaves thin out, and trunks stay under the rule as built. */
	public static final boolean THIN_LEAVES_ONLY = "leaves".equals(System.getProperty("olivine.debug.thinTrees"));
	/** Debug: trees are solid only where at least two of the four have them. */
	public static final boolean THIN_TREES = THIN_LEAVES_ONLY || Boolean.getBoolean("olivine.debug.thinTrees");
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
		if (AT_LEAST == 0) {
			// Only the first of the four is looked at.
			this.end[1] = this.first[1];
			this.end[2] = this.first[2];
			this.end[3] = this.first[3];
		}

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
			// A run: the stretches from here down that at least one of the four covers.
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
			// Cut the run into spans where the colour changes for at least as many blocks as the column is wide.
			int spanTop = heights[s];
			int shownColor = this.stretchColor[s];
			int shownState = this.stretchState[s];
			boolean tree = THIN_TREES && this.treesOnly(s, s + 1);
			for (int i = s + 1; i <= last; ) {
				if (this.stretchColor[i] == shownColor) {
					tree = tree && this.treesOnly(i, i + 1);
					i++;
					continue;
				}
				int next = i + 1;
				while (next <= last && this.stretchColor[next] == this.stretchColor[i]) {
					next++;
				}
				if (heights[i] - heights[next] >= wide && count < ChunkColumns.MAX_SPANS - 1) {
					this.column[count++] = Spans.pack(heights[i], spanTop, shownState, light, tree);
					spanTop = heights[i];
					shownColor = this.stretchColor[i];
					shownState = this.stretchState[i];
					tree = THIN_TREES && this.treesOnly(i, next);
				} else {
					tree = tree && this.treesOnly(i, next);
				}
				i = next;
			}
			this.column[count++] = Spans.pack(heights[last + 1], spanTop, shownState, light, tree);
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

	/** True when every span that covers the stretches from one to another, the last left out, is of trees only. */
	private boolean treesOnly(int from, int to) {
		for (int i = from * 4; i < to * 4; i++) {
			if (this.cover[i] >= 0 && !Spans.tree(this.from[this.cover[i]])) {
				return false;
			}
		}
		return true;
	}

	private boolean covered(int stretch) {
		int i = stretch * 4;
		if (THIN_TREES) {
			// Anything but a tree is enough by itself; trees need two of the four.
			int trees = 0;
			for (int k = 0; k < 4; k++) {
				int span = this.cover[i + k];
				if (span >= 0) {
					if (!Spans.tree(this.from[span])) {
						return true;
					}
					trees++;
				}
			}
			return trees >= 2;
		}
		if (AT_LEAST <= 1) {
			return (this.cover[i] & this.cover[i + 1] & this.cover[i + 2] & this.cover[i + 3]) >= 0;
		}
		int solid = 0;
		for (int k = 0; k < 4; k++) {
			if (this.cover[i + k] >= 0) {
				solid++;
			}
		}
		return solid >= AT_LEAST;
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
