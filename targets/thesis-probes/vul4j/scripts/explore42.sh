#!/bin/bash
# Style-1 explorations of entry 42: nosa, sa, sa + rank-distance, both versions, all at once.
# Inputs: the compiled driver in $W/explore/cls/42a (from drivers/legacy/swatprobe/), driver graphs in $W/sa/42-<ver>/.
# Outputs: $W/explore/runs/VUL4J-42-<ver>-<tag>/ (explore.py).
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
p=18041
for ver in vuln fixed; do
  g=$W/sa/42-$ver/Drive42_drive_interprocedural.json
  python3 scripts/explore.py VUL4J-42 $ver swatprobe.Drive42 swatprobe/Drive42:drive org/codehaus/plexus/util:swatprobe $p nosa-assert --cls 42a --time 300 > /dev/null 2>&1 &
  python3 scripts/explore.py VUL4J-42 $ver swatprobe.Drive42 swatprobe/Drive42:drive org/codehaus/plexus/util:swatprobe $((p+1)) sa --cls 42a --sa $g --time 300 > /dev/null 2>&1 &
  python3 scripts/explore.py VUL4J-42 $ver swatprobe.Drive42 swatprobe/Drive42:drive org/codehaus/plexus/util:swatprobe $((p+2)) sarank --cls 42a --sa $g --rank --time 300 > /dev/null 2>&1 &
  p=$((p+3))
done
wait
echo DONE42
