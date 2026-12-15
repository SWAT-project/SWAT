#!/bin/bash
# Spring probe: startup time of a SUT without the SWAT agent (the "without agent" column of the
# startup table).
#   startup_noagent.sh <name> <jar> <port> [java opts...]
# Output: one line on stdout (wall time and Spring's "Started ... in N seconds"); the SUT's log in
# $TMPDIR (default /tmp). Environment: PROBE_CPUS as for emb_run.py.
NAME=$1; JAR=$2; PORT=$3; shift 3
LOG=${TMPDIR:-/tmp}/noagent-$NAME.log
PIN=${PROBE_CPUS:+taskset -c $PROBE_CPUS}
start=$(date +%s.%N)
$PIN java -Xmx4g "$@" -jar $JAR --server.port=$PORT > $LOG 2>&1 &
PID=$!
for i in $(seq 1 600); do grep -q "Started \|startup failed\|APPLICATION FAILED" $LOG && break; kill -0 $PID 2>/dev/null || break; sleep 0.2; done
echo "$NAME noagent startup: $(echo "$(date +%s.%N) - $start" | bc) s; $(grep -o 'Started [A-Za-z]* in [0-9.]* seconds' $LOG | head -1)"
kill $PID 2>/dev/null; wait $PID 2>/dev/null
