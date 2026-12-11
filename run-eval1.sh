#!/bin/sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"
if ! command -v java >/dev/null 2>&1 || ! command -v javac >/dev/null 2>&1; then
    echo "Error: Java and javac are required. Install JDK 17 or newer." >&2
    exit 1
fi
OUTPUT_DIR="$SCRIPT_DIR/evaluation1/out"
mkdir -p "$OUTPUT_DIR"
javac -encoding UTF-8 -d "$OUTPUT_DIR" "$SCRIPT_DIR"/evaluation1/src/main/java/eval1/*.java
exec java -cp "$OUTPUT_DIR" eval1.SchedulerApp
