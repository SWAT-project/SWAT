#!/bin/bash
# Retry PoVs that do not reproduce on JDK 17 with --add-opens (22 packages) and JAXB on the classpath.
# The opens: SWAT's standard set symbolic-explorer/driver/jdk17-compat.args (as a java @argfile), the same
# 22 flags as cfg/opens2.txt, which the probe ran with (explorer test_target_driver checks they are equal);
# cfg/opens2.txt where the SWAT checkout is not found.
# usage: retry_wa.sh VUL4J-<n>. Outputs: $W/runs/VUL4J-<n>/{vuln,fixed}-plain_wa/.
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
SWAT_DIR=${SWAT_DIR:-$(cd "$(dirname "$0")/../../../.." && pwd)}   # SWAT checkout (default: the repo of this script)
cd $W
V=$1
if [ -f "$SWAT_DIR/symbolic-explorer/driver/jdk17-compat.args" ]; then
  export PROBE_JVM="@$SWAT_DIR/symbolic-explorer/driver/jdk17-compat.args"
else
  export PROBE_JVM="$(cat cfg/opens2.txt)"
fi
export PROBE_JAXB=1
for ver in vuln fixed; do python3 scripts/run_pov.py $V $ver plain --tag=_wa --timeout 600 > /dev/null 2>&1; done
echo "$V wa done"
