#!/bin/bash
# Style-1 explorations of entry 38: nosa, sa, sa + rank-distance, both versions, all at once.
# Inputs: the compiled driver in $W/explore/cls/38a (from drivers/legacy/), driver graphs in $W/sa/38-<ver>/.
# Outputs: $W/explore/runs/VUL4J-38-<ver>-<tag>/ (explore.py).
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
p=18081
D=org.jasig.cas.client.validation.Drive38; S=org/jasig/cas/client/validation/Drive38:drive; I=org/jasig/cas/client
for ver in vuln fixed; do
  g=$W/sa/38-$ver/Drive38_drive_interprocedural.json
  python3 scripts/explore.py VUL4J-38 $ver $D $S $I $p nosa-assert --cls 38a --time 300 > /dev/null 2>&1 &
  python3 scripts/explore.py VUL4J-38 $ver $D $S $I $((p+1)) sa --cls 38a --sa $g --time 300 > /dev/null 2>&1 &
  python3 scripts/explore.py VUL4J-38 $ver $D $S $I $((p+2)) sarank --cls 38a --sa $g --rank --time 300 > /dev/null 2>&1 &
  p=$((p+3))
done
wait
echo DONE38
