#!/bin/sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"
if [ -z "${DB_URL:-}" ] || [ -z "${DB_USER:-}" ] || [ "${DB_PASS+x}" != x ] || [ -z "$DB_PASS" ]; then
    echo "Set DB_URL, DB_USER, and DB_PASS for the isolated integration database." >&2
    exit 2
fi
if [ -z "${INTEGRATION_DB_BACKUP:-}" ] || [ ! -s "$INTEGRATION_DB_BACKUP" ]; then
    echo "Set INTEGRATION_DB_BACKUP to a non-empty backup of scheduler_integration_dev before testing." >&2
    exit 2
fi
if ! grep -q 'CREATE TABLE' "$INTEGRATION_DB_BACKUP"; then
    echo "The configured integration backup does not look like a MySQL schema dump." >&2
    exit 2
fi

CONNECTOR_JAR=${MYSQL_CONNECTOR_JAR:-}
if [ -z "$CONNECTOR_JAR" ]; then
    for candidate in "$SCRIPT_DIR"/lib/mysql-connector-j-*.jar; do
        if [ -f "$candidate" ]; then CONNECTOR_JAR=$candidate; break; fi
    done
fi
if [ -z "$CONNECTOR_JAR" ] || [ ! -f "$CONNECTOR_JAR" ]; then
    echo "MySQL Connector/J was not found in lib/ or MYSQL_CONNECTOR_JAR." >&2
    exit 2
fi

TEST_OUT=$(mktemp -d "${TMPDIR:-/tmp}/scheduler-integration.XXXXXX")
trap 'rm -rf "$TEST_OUT"' EXIT HUP INT TERM
find "$SCRIPT_DIR/src/main/java" -type f -name '*.java' -print > "$TEST_OUT/sources.txt"
javac -encoding UTF-8 -cp "$CONNECTOR_JAR" -d "$TEST_OUT" @"$TEST_OUT/sources.txt" \
    "$SCRIPT_DIR/src/test/java/scheduler/server/DatabaseIntegrationTests.java"
java -ea -cp "$TEST_OUT:$CONNECTOR_JAR" scheduler.server.DatabaseIntegrationTests
