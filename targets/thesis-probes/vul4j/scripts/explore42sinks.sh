#!/bin/bash
# Entry 42 with SWAT's sink checks instead of the hand-written oracle (drivers/swatprobe/Drive42, --sinks default):
# no SA, SA, SA + rank-distance, both versions, all at once. TargetDriver runs the extractor itself
# (--sa-path; with sinks it needs the prepared classes, which explore.py --sinks asks for). The
# oracle's line ("SWAT sink violation") is a violation whatever the marker is.
# Runs the explore.py next to this script (PROBE_DIR, SWAT_DIR as there).
# Inputs: the compiled driver in $PROBE_DIR/explore/cls/42s (javac --release 8 against
# builds/VUL4J-42/vuln/classes), a cfg-extraction checkout with its jars built ($CFG_DIR).
# Outputs: $PROBE_DIR/explore/runs/VUL4J-42-<ver>-{nosa,sa,sarank}-sinks/ (explore.py).
SWAT_DIR=${SWAT_DIR:-$(cd "$(dirname "$0")/../../../.." && pwd)}
CFG_DIR=${CFG_DIR:-$SWAT_DIR/../cfg-extraction}
T=${TIME:-600}
cd "$(dirname "$0")/.."
p=${PORT:-18061}
for ver in vuln fixed; do
  a="VUL4J-42 $ver swatprobe.Drive42 swatprobe/Drive42:drive org/codehaus/plexus/util:swatprobe"
  o="--cls 42s --time $T --sinks default"
  python3 scripts/explore.py $a $p nosa-sinks $o > /dev/null 2>&1 &
  python3 scripts/explore.py $a $((p+1)) sa-sinks $o --sa-path $CFG_DIR > /dev/null 2>&1 &
  python3 scripts/explore.py $a $((p+2)) sarank-sinks $o --sa-path $CFG_DIR --rank > /dev/null 2>&1 &
  p=$((p+3))
done
wait
echo DONE42SINKS
