#!/bin/bash
# Style-1 explorations of entry 76: nosa, sa, sa + rank-distance, both versions, all at once.
# Inputs: the compiled driver in $W/explore/cls/76a (from drivers/legacy/retrofit2/), driver graphs in $W/sa/76-<ver>/.
# Outputs: $W/explore/runs/VUL4J-76-<ver>-<tag>/ (explore.py).
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
p=18051
for ver in vuln fixed; do
  g=$W/sa/76-$ver/Drive76_drive_interprocedural.json
  python3 scripts/explore.py VUL4J-76 $ver retrofit2.Drive76 retrofit2/Drive76:drive retrofit2 $p nosa-assert --cls 76a --time 300 > /dev/null 2>&1 &
  python3 scripts/explore.py VUL4J-76 $ver retrofit2.Drive76 retrofit2/Drive76:drive retrofit2 $((p+1)) sa --cls 76a --sa $g --time 300 > /dev/null 2>&1 &
  python3 scripts/explore.py VUL4J-76 $ver retrofit2.Drive76 retrofit2/Drive76:drive retrofit2 $((p+2)) sarank --cls 76a --sa $g --rank --time 300 > /dev/null 2>&1 &
  p=$((p+3))
done
wait
echo DONE76
