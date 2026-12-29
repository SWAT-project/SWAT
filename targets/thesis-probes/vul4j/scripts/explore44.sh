#!/bin/bash
# Style-1 explorations of entry 44: nosa, sa, sa + rank-distance, both versions, all at once.
# Inputs: the compiled driver in $W/explore/cls/44a (from drivers/legacy/swatprobe/), driver graphs in $W/sa/44-<ver>/.
# Outputs: $W/explore/runs/VUL4J-44-<ver>-<tag>/ (explore.py).
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
p=18071
for ver in vuln fixed; do
  g=$W/sa/44-$ver/Drive44_drive_interprocedural.json
  python3 scripts/explore.py VUL4J-44 $ver swatprobe.Drive44 swatprobe/Drive44:drive org/owasp/esapi:swatprobe $p nosa-assert --cls 44a --time 300 > /dev/null 2>&1 &
  python3 scripts/explore.py VUL4J-44 $ver swatprobe.Drive44 swatprobe/Drive44:drive org/owasp/esapi:swatprobe $((p+1)) sa --cls 44a --sa $g --time 300 > /dev/null 2>&1 &
  python3 scripts/explore.py VUL4J-44 $ver swatprobe.Drive44 swatprobe/Drive44:drive org/owasp/esapi:swatprobe $((p+2)) sarank --cls 44a --sa $g --rank --time 300 > /dev/null 2>&1 &
  p=$((p+3))
done
wait
echo DONE44
