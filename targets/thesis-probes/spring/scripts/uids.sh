#!/bin/bash
# Spring probe: starts a Spring Boot jar under the SWAT agent with debug logging, prints the
# symbolic uids of the endpoint parameters (the N in the URL templates' <type_N>), and stops it.
# DTO fields get their uids only when the class is lifted, i.e. after a first request (use KEEP=1
# and send one by hand).
#   uids.sh <jar> <cfg> <port> [out dir]
# Input: the boot jar and its SWAT cfg (cfg/*.cfg). Optional environment: JAVA_OPTS and APP_ARGS
# (as in the job files, e.g. --add-opens for the JDK 8 SUTs), AGENT (agent jar), WAIT (startup
# timeout in s), KEEP=1 (leave the SUT running), SWAT_DIR, PROBE_CPUS.
# Output: the uids on stdout; the debug cfg and log in [out dir] (default $TMPDIR or /tmp).
JAR=$1; CFG=$2; PORT=$3; OUT=${4:-${TMPDIR:-/tmp}}
PROBE_DIR=$(cd "$(dirname "$0")/.." && pwd)
SWAT=${SWAT_DIR:-$(cd "$PROBE_DIR/../../.." && pwd)}
PIN=${PROBE_CPUS:+taskset -c $PROBE_CPUS}
name=$(basename $JAR .jar)
DCFG=$OUT/$name-debug.cfg
sed 's/^logging.level=.*/logging.level=debug/' $CFG > $DCFG
LOG=$OUT/$name-debug.log
start=$(date +%s.%N)
$PIN java -Xmx4g -Dconfig.path=$DCFG -Dexplorer.port=$((PORT+1)) -Dsolver.mode=HTTP -Djava.library.path=$SWAT/libs/java-library-path -javaagent:${AGENT:-$SWAT/symbolic-executor/lib/symbolic-executor.jar} -ea $JAVA_OPTS -jar $JAR --server.port=$PORT $APP_ARGS > $LOG 2>&1 &
PID=$!
for i in $(seq 1 ${WAIT:-180}); do grep -q "Started \|APPLICATION FAILED\|Application startup failed\|Halting\.\.\.\|Exception in thread \"main\"" $LOG && break; kill -0 $PID 2>/dev/null || break; sleep 1; done
echo "startup: $(echo "$(date +%s.%N) - $start" | bc) s"
grep -m3 "Started \|APPLICATION FAILED" $LOG
[ -n "$KEEP" ] || kill $PID 2>/dev/null
grep -o "Class: [a-zA-Z/\$]*\|Method: .*|\|symbolic uid [0-9]*: [A-Z_]* ([^)]*)\|Parameter #[0-9]*: [A-Z_]* ([^)]*)" $LOG | uniq
echo "log: $LOG pid: $PID"
