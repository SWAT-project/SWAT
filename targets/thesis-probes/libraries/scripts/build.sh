#!/bin/bash
# Compiles a probe suite in place: common, the Jazzer API adapter, then every task against the
# classpath its .yml lists (javac --release 8 -g:source,lines, as in swat-sa-showcase).
#
# Inputs:  the suite directory (argument, default bench/; for bench-bound/ run make_subsets.sh
#          first), with the library jars unpacked into java/libs/ by fetch_libs.sh. JDK 17.
# Outputs: .class files next to the sources (ignored by git).
#
# Usage: ./build.sh [<suite dir>]
set -euo pipefail
PROBE_DIR="${PROBE_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
JAVA_DIR="$(cd "${1:-$PROBE_DIR/bench}/java" && pwd)"
FLAGS="--release 8 -g:source,lines -nowarn -Xlint:-options"
javac $FLAGS -d "$JAVA_DIR/common" $(find "$JAVA_DIR/common/" -name '*.java')
javac $FLAGS -cp "$JAVA_DIR/common" -d "$JAVA_DIR/libs/jazzer-api" $(find "$JAVA_DIR/libs/jazzer-api/" -name '*.java')
for yml in $(find "$JAVA_DIR" -mindepth 2 -maxdepth 2 -name '*.yml' | sort); do
    suite=$(dirname "$yml"); task=$(basename "$yml" .yml); d="$suite/$task"
    cp=$(sed -n 's/^  - \(\.\.\/.*\)$/\1/p' "$yml" | sed "s|^|$suite/|" | paste -sd:)
    find "$d" -name '*.class' -delete
    javac $FLAGS -cp "$cp" -d "$d" $(find "$d" -name '*.java')
done
echo "Built $(find "$JAVA_DIR" -name Main.class | wc -l) tasks."
