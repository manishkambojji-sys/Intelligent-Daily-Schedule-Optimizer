#!/bin/sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"

if ! command -v java >/dev/null 2>&1 || ! command -v javac >/dev/null 2>&1; then
    echo "Error: Java and javac are required. Install a JDK (Java 17 or newer) and try again." >&2
    exit 1
fi

echo "Using Java:"
java -version

OUTPUT_DIR="$SCRIPT_DIR/evaluation1/out"
mkdir -p "$OUTPUT_DIR"
echo "Compiling Evaluation 1 Core Java sources..."
if ! javac -encoding UTF-8 -d "$OUTPUT_DIR" "$SCRIPT_DIR"/evaluation1/src/eval1/*.java; then
    echo "Compilation failed. Fix the errors above, then run ./run.sh again." >&2
    exit 1
fi

echo "Starting Intelligent Daily Schedule Optimizer..."
exec java -cp "$OUTPUT_DIR" eval1.SchedulerApp
