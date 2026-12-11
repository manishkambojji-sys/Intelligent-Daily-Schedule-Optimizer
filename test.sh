#!/bin/sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"
TEST_OUT=$(mktemp -d "${TMPDIR:-/tmp}/scheduler-tests.XXXXXX")
trap 'rm -rf "$TEST_OUT"' EXIT HUP INT TERM

mkdir -p "$TEST_OUT/eval1" "$TEST_OUT/eval2"
echo "Compiling and testing Evaluation 1..."
javac -encoding UTF-8 -d "$TEST_OUT/eval1" "$SCRIPT_DIR"/evaluation1/src/main/java/eval1/*.java
javac -encoding UTF-8 -cp "$TEST_OUT/eval1" -d "$TEST_OUT/eval1" "$SCRIPT_DIR/evaluation1/src/test/java/eval1/Evaluation1Tests.java"
java -ea -cp "$TEST_OUT/eval1" eval1.Evaluation1Tests

echo "Compiling and testing Evaluation 2..."
find "$SCRIPT_DIR/src/main/java" "$SCRIPT_DIR/src/test/java" -type f -name '*.java' -print > "$TEST_OUT/eval2-sources.txt"
javac -encoding UTF-8 -d "$TEST_OUT/eval2" @"$TEST_OUT/eval2-sources.txt"
mkdir -p "$TEST_OUT/eval2/web"
cp "$SCRIPT_DIR/web/style.css" "$TEST_OUT/eval2/web/style.css"
java -ea -cp "$TEST_OUT/eval2" scheduler.server.Evaluation2Tests

echo "Both independent test suites completed."
