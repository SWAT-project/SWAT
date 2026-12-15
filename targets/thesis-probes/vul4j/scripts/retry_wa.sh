#!/bin/bash
# Retry PoVs that do not reproduce on JDK 17 with --add-opens (cfg/opens2.txt, 22 packages) and JAXB on the classpath.
# usage: retry_wa.sh VUL4J-<n>. Outputs: $W/runs/VUL4J-<n>/{vuln,fixed}-plain_wa/.
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
V=$1
export PROBE_JVM="$(cat cfg/opens2.txt)"
export PROBE_JAXB=1
for ver in vuln fixed; do python3 scripts/run_pov.py $V $ver plain --tag=_wa --timeout 600 > /dev/null 2>&1; done
echo "$V wa done"
