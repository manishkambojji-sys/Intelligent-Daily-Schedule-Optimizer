#!/bin/sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"

if ! command -v java >/dev/null 2>&1 || ! command -v javac >/dev/null 2>&1; then
    echo "Error: install JDK 17 or newer before running Evaluation 2." >&2
    exit 1
fi
CONNECTOR=${MYSQL_CONNECTOR_JAR:-}
if [ -z "$CONNECTOR" ]; then
    for candidate in "$SCRIPT_DIR"/lib/mysql-connector-j-*.jar "$SCRIPT_DIR"/lib/mysql-connector-java-*.jar; do
        if [ -f "$candidate" ]; then CONNECTOR=$candidate; break; fi
    done
fi
OUTPUT_DIR="$SCRIPT_DIR/out/evaluation2"
mkdir -p "$OUTPUT_DIR"
echo "Compiling unified scheduler Java application..."
javac -encoding UTF-8 -d "$OUTPUT_DIR" \
    "$SCRIPT_DIR"/src/main/java/scheduler/model/*.java \
    "$SCRIPT_DIR"/src/main/java/scheduler/dao/*.java \
    "$SCRIPT_DIR"/src/main/java/scheduler/service/*.java \
    "$SCRIPT_DIR"/src/main/java/scheduler/server/*.java
mkdir -p "$OUTPUT_DIR/web"
cp "$SCRIPT_DIR/web/style.css" "$OUTPUT_DIR/web/style.css"

if [ -z "${DB_USER:-}" ] || [ "${DB_PASS+x}" != x ]; then
    echo "Compilation succeeded. To launch the web application, set DB_USER and DB_PASS." >&2
    exit 1
fi
if [ -z "$CONNECTOR" ] || [ ! -f "$CONNECTOR" ]; then
    echo "Compilation succeeded. To launch the web application, add MySQL Connector/J to lib/ or set MYSQL_CONNECTOR_JAR." >&2
    exit 1
fi

echo "Starting unified scheduler web application..."
exec java -cp "$OUTPUT_DIR:$CONNECTOR" scheduler.server.Server
