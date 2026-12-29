#!/bin/bash
# Compiles every task in place (.class files next to the sources, as in sv-benchmarks). A suite's
# lib-* folders (see fetch_tools.sh) are compiled first and are on its tasks' classpath. A suite's
# jar-<name> folders are compiled into <suite>/<name>.jar (also on its tasks' classpath).
# Usage: ./build.sh [suite...]   (default: all suites)
set -euo pipefail
JAVA_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../java" && pwd)"
JAVAC_FLAGS="--release 8 -g:source,lines -nowarn -Xlint:-options"

# The annotations module's sources (hand-written facts, suite user-facts), kept in step with SWAT's
ANNOTATIONS_SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)/annotations/src/main/java/de/uzl/its/swat/annotations"
mkdir -p "$JAVA_DIR/common/de/uzl/its/swat/annotations"
cp "$ANNOTATIONS_SRC"/*.java "$JAVA_DIR/common/de/uzl/its/swat/annotations/"
javac $JAVAC_FLAGS -d "$JAVA_DIR/common" $(find "$JAVA_DIR/common" -name '*.java')

if [ $# -eq 0 ]; then
    suites=$(find "$JAVA_DIR" -mindepth 1 -maxdepth 1 -type d ! -name common ! -name properties -printf '%f\n')
else
    suites="$*"
fi
for suite in $suites; do
    cp="$JAVA_DIR/common"
    for lib in $(find "$JAVA_DIR/$suite" -mindepth 1 -maxdepth 1 -type d -name 'lib-*' | sort); do
        find "$lib" -name '*.class' -delete
        javac $JAVAC_FLAGS -cp "$cp" -d "$lib" $(find "$lib" -name '*.java')
        cp="$cp:$lib"
    done
    for src in $(find "$JAVA_DIR/$suite" -mindepth 1 -maxdepth 1 -type d -name 'jar-*' | sort); do
        jar="$JAVA_DIR/$suite/$(basename "$src" | sed 's/^jar-//').jar"
        out="$(mktemp -d)"
        javac $JAVAC_FLAGS -cp "$cp" -d "$out" $(find "$src" -name '*.java')
        rm -f "$jar"
        jar cf "$jar" -C "$out" .
        rm -rf "$out"
        cp="$cp:$jar"
    done
    find "$JAVA_DIR/$suite" -mindepth 1 -maxdepth 1 -type d ! -name 'lib-*' ! -name 'jar-*' \
        | xargs -r -P 32 -I{} sh -c "find {} -name '*.class' -delete && javac $JAVAC_FLAGS -cp '$cp' -d {} \$(find {} -name '*.java')"
done
echo "Built $(find "$JAVA_DIR" -name Main.class | wc -l) tasks."
