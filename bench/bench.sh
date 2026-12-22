#!/bin/zsh
# Development benchmark of docs/PLAN.md. Run it from anywhere:
#
#   bench/bench.sh prepare                 write the benchmark's game options
#   bench/bench.sh generate [-P...]        create the test world and archive it
#   bench/bench.sh extend [-P...]          generate around viewpoints added later
#   bench/bench.sh shots <variant> [-P...] screenshots at the fixed viewpoints
#   bench/bench.sh scene <name> <variant>  screenshots of a scene: platforms, end, levels, zoom,
#                                          far, nether, strip, stripzoom, leave, still, restart
#                                          horizon (with -Polivine.lodDir at a whole horizon)
#                                          look (one picture from -Polivine.bench.pose=x,y,z,yaw,pitch),
#                                          change or hops (changes of world), join (35 s after joining)
#   bench/bench.sh run <variant> [-P...]   one measured flight, one CSV
#
# A variant is baseline (nothing of Olivine's runs), lod (the LOD is on), or one
# of phase 0's: probe, route1, route3 or planb, with -1000 or -10000 added to
# draw the test mesh as that many separate draws.
#
# Extra arguments are passed to Gradle; -Polivine.x=y reaches the game as -Dolivine.x=y.
#
# A flight, a scene or the viewpoints start with no LOD files of the bench world: its
# folder run/olivine/lod/olivine-bench is deleted first. OLIVINE_STORE=keep starts
# from the files an earlier play left. The CSV header and the .env.txt say which.
# The world archive and the results live under run/bench/, which git ignores.
set -e
setopt null_glob
cd "$(dirname "$0")/.."
ROOT=$PWD
WORLD=olivine-bench
SAVE=$ROOT/run/saves/$WORLD
# The LOD's files of the bench world, and nothing else, may be deleted by this script.
STORE=$ROOT/run/olivine/lod/olivine-bench
# OLIVINE_BENCH_ARCHIVE names another archived world, to fly in the world as it was before it was extended.
ARCHIVE=${OLIVINE_BENCH_ARCHIVE:-$ROOT/run/bench/world}
RESULTS=$ROOT/run/bench/results

# The benchmark runs on Java 25, the version the game requires. macOS's
# java_home tool answers with a newer JDK when one is installed, so look
# for a 25 by its version string.
is_java_25() { [ -x "$1/bin/java" ] && "$1/bin/java" -version 2>&1 | grep -q 'version "25'; }
if ! is_java_25 "$JAVA_HOME"; then
	JAVA_HOME=
	for home in /opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home \
		/Library/Java/JavaVirtualMachines/*/Contents/Home "$HOME"/Library/Java/JavaVirtualMachines/*/Contents/Home; do
		if is_java_25 "$home"; then JAVA_HOME=$home; break; fi
	done
fi
[ -n "$JAVA_HOME" ] || { echo "no Java 25 found; set JAVA_HOME to one"; exit 1; }
export JAVA_HOME

count_chunks() {
	# Chunks stored in a save: non-empty entries in the region files' location tables.
	python3 - "$1" <<'PY'
import glob, os, sys
n = 0
for f in glob.glob(os.path.join(sys.argv[1], '**', 'region', '*.mca'), recursive=True):
    with open(f, 'rb') as h:
        table = h.read(4096)
    n += sum(1 for i in range(0, len(table), 4) if table[i:i + 4] != b'\0\0\0\0')
print(n)
PY
}

game() {
	local log=$1; shift
	# caffeinate keeps the display and the machine awake for the length of the run.
	caffeinate -d -i ./gradlew runClient "$@" > "$log" 2>&1 || true
	if grep -q "BENCH FAILED" "$log"; then
		grep "BENCH FAILED" "$log"
		exit 1
	fi
}

mode=$1
[ -n "$mode" ] || { sed -n '2,16p' "$0"; exit 1; }
shift
mkdir -p "$RESULTS"
stamp=$(date +%Y%m%d-%H%M%S)

case $mode in
prepare)
	game "$RESULTS/$stamp-prepare.log" -Polivine.bench.mode=prepare "$@"
	grep "BENCH PREPARED" "$RESULTS/$stamp-prepare.log"
	;;
generate)
	rm -rf "$SAVE"
	game "$RESULTS/$stamp-generate.log" -Polivine.bench.mode=generate -Polivine.bench.world=$WORLD "$@"
	grep "BENCH GENERATED" "$RESULTS/$stamp-generate.log"
	mkdir -p "$ARCHIVE"
	rsync -a --delete --exclude session.lock "$SAVE/" "$ARCHIVE/"
	echo "archived $(count_chunks "$ARCHIVE") chunks in $ARCHIVE"
	;;
extend)
	# Visit the fixed viewpoints again in the archived world, for one that moved.
	[ -d "$ARCHIVE" ] || { echo "no archived world; run: bench/bench.sh generate"; exit 1; }
	rsync -a --delete "$ARCHIVE/" "$SAVE/"
	game "$RESULTS/$stamp-extend.log" -Polivine.bench.mode=generate -Polivine.bench.extend=true -Polivine.bench.world=$WORLD "$@"
	grep "BENCH GENERATED" "$RESULTS/$stamp-extend.log"
	rsync -a --delete --exclude session.lock "$SAVE/" "$ARCHIVE/"
	echo "archived $(count_chunks "$ARCHIVE") chunks in $ARCHIVE"
	;;
shots|run|scene)
	scene=
	if [ "$mode" = scene ]; then
		# A scene is played like the fixed viewpoints, in a copy of the archived world that is thrown away.
		scene=$1
		[ -n "$scene" ] || { echo "which scene?"; exit 1; }
		shift
		mode=shots
	fi
	variant=$1
	[ -n "$variant" ] || { echo "which variant?"; exit 1; }
	shift
	[ -d "$ARCHIVE" ] || { echo "no archived world; run: bench/bench.sh generate"; exit 1; }
	# The variant says what runs: baseline (nothing of Olivine's), lod (the LOD), or
	# phase 0's probe, route1, route3 and planb, with -N at the end to draw the
	# test mesh as N separate draws.
	experiment=${variant%%-*}
	draws=1
	[[ $variant == *-* ]] && draws=${variant##*-}
	case $experiment in
	baseline) props=(-Polivine.lod=off) ;;
	lod) props=() ;;
	*) props=(-Polivine.experiment=$experiment -Polivine.experiment.draws=$draws) ;;
	esac
	# A measured flight comes after one lap of the route that is not recorded, so that
	# it looks at land the game has already left. Every variant flies it.
	[ "$mode" = run ] && props+=(-Polivine.bench.prelap=true)
	[ -n "$scene" ] && props+=(-Polivine.bench.scene=$scene)
	if [ "${OLIVINE_STORE:-empty}" = keep ]; then
		store_state=kept
	else
		# Only the bench world's own folder of LOD files, by its exact path, and only a real folder.
		[ "$STORE" = "$ROOT/run/olivine/lod/olivine-bench" ] || { echo "refusing to delete $STORE"; exit 1; }
		if [ -e "$STORE" ] || [ -L "$STORE" ]; then
			{ [ -d "$STORE" ] && [ ! -L "$STORE" ]; } || { echo "$STORE is not a folder; not deleted"; exit 1; }
			rm -rf "$STORE"
		fi
		store_state=empty
	fi
	props+=(-Polivine.bench.store=$store_state)
	rsync -a --delete "$ARCHIVE/" "$SAVE/"
	before=$(count_chunks "$SAVE")
	out=bench/results/$stamp-$variant.csv
	{
		sw_vers | tr '\n' ' '; echo
		sysctl -n machdep.cpu.brand_string
		pmset -g batt | head -1
		pmset -g | grep -E 'lowpowermode|powermode' || true
		system_profiler SPDisplaysDataType 2>/dev/null | grep -E 'Resolution|Refresh|ProMotion|UI Looks like' || true
		"$JAVA_HOME/bin/java" -version 2>&1 | head -1
		echo "lod store at start: $store_state, $( [ -d "$STORE" ] && du -sk "$STORE" | cut -f1 || echo 0) KB"
	} > "$RESULTS/$stamp-$variant.env.txt" 2>&1
	game "$RESULTS/$stamp-$variant.log" -Polivine.bench.mode=$mode -Polivine.bench.variant=$variant \
		-Polivine.bench.world=$WORLD -Polivine.bench.out=$out "${props[@]}" "$@"
	after=$(count_chunks "$SAVE")
	if [ "$mode" = run ]; then
		[ -f "$ROOT/run/$out" ] || { echo "no results written; see $RESULTS/$stamp-$variant.log"; exit 1; }
		echo "chunks in the save before=$before after=$after" >> "$RESULTS/$stamp-$variant.env.txt"
		[ "$before" = "$after" ] || echo "WARNING: $((after - before)) chunks were generated during the run"
		# A run is no good when the window lost focus or the display stopped pacing the game: fly it again.
		state=$(python3 -I "$ROOT/bench/check_run.py" "$ROOT/run/$out")
		[ "$state" = clean ] || echo "WARNING: disturbed run, fly it again: $state"
		echo "$ROOT/run/$out"
	else
		grep "BENCH SHOTS DONE" "$RESULTS/$stamp-$variant.log"
	fi
	;;
*)
	echo "unknown mode: $mode"; exit 1
	;;
esac
