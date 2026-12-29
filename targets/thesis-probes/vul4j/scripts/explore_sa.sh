#!/bin/bash
# Style-1 explorations of entries 14 and 17: nosa, sa, sa + rank-distance, both versions, all at once.
# Inputs: compiled drivers in $W/explore/cls/{14a,17a} (from drivers/legacy/swatprobe/), driver graphs in $W/sa/<n>-<ver>/ (cfg-extraction,
# entry <driver> drive inter). Outputs: $W/explore/runs/VUL4J-<n>-<ver>-<tag>/ (explore.py).
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
p=18021
for n in 14 17; do
  inc=$([ $n = 14 ] && echo org/apache/commons/io:swatprobe || echo org/apache/http:swatprobe)
  for ver in vuln fixed; do
    g=$W/sa/$n-$ver/Drive${n}_drive_interprocedural.json
    python3 scripts/explore.py VUL4J-$n $ver swatprobe.Drive$n swatprobe/Drive$n:drive $inc $p sa --cls ${n}a --sa $g --time 300 > /dev/null 2>&1 &
    p=$((p+1))
    python3 scripts/explore.py VUL4J-$n $ver swatprobe.Drive$n swatprobe/Drive$n:drive $inc $p sarank --cls ${n}a --sa $g --rank --time 300 > /dev/null 2>&1 &
    p=$((p+1))
    python3 scripts/explore.py VUL4J-$n $ver swatprobe.Drive$n swatprobe/Drive$n:drive $inc $p nosa-assert --cls ${n}a --time 300 > /dev/null 2>&1 &
    p=$((p+1))
  done
done
wait
echo SADONE
