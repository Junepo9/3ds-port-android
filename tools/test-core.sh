#!/usr/bin/env bash
# Compiles the core loader on a plain JVM (no Android SDK) and runs its self-test.
set -euo pipefail

JDK="${JAVA_HOME:-$HOME/tools/jdk}"
export PATH="$JDK/bin:$PATH"
OUT="build/core-test"

rm -rf "$OUT"
mkdir -p "$OUT"

find app/java/com/junepo9/ports3ds/core tools/java -name '*.java' > "$OUT/sources.txt"
javac -source 8 -target 8 -Xlint:-options -d "$OUT" @"$OUT/sources.txt"

if ! java -cp "$OUT" com.junepo9.ports3ds.core.CartSelfTest; then
    echo "core self-test failed" >&2
    exit 1
fi
