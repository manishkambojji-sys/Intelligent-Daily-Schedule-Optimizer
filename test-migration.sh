#!/bin/sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"
: "${MIGRATION_DB_USER:?Set MIGRATION_DB_USER for a database migration account.}"
: "${MIGRATION_DB_PASS:?Set a non-empty MIGRATION_DB_PASS for a database migration account.}"
SOURCE_DB_NAME=${SOURCE_DB_NAME:-scheduler_db}
DEV_DB_NAME=${DEV_DB_NAME:-scheduler_db_phase2_dev}
DB_HOST=${DB_HOST:-127.0.0.1}
DB_PORT=${DB_PORT:-3306}
BACKUP_DIR=${BACKUP_DIR:-"$SCRIPT_DIR/backups"}
for name in "$SOURCE_DB_NAME" "$DEV_DB_NAME"; do
    case "$name" in ''|*[!A-Za-z0-9_]*) echo "Error: database names may contain only letters, numbers, and underscores." >&2; exit 1 ;; esac
done
if [ "$SOURCE_DB_NAME" = "$DEV_DB_NAME" ] || [ "${DEV_DB_NAME%_dev}" = "$DEV_DB_NAME" ]; then
    echo "Error: choose a distinct DEV_DB_NAME ending in _dev; no database was changed." >&2
    exit 1
fi
for tool in mysql mysqldump shasum; do
    command -v "$tool" >/dev/null 2>&1 || { echo "Error: $tool is required; no database was changed." >&2; exit 1; }
done

mysql_db() {
    db_name=$1
    shift
    MYSQL_PWD=${MIGRATION_DB_PASS-} mysql --no-defaults --host="$DB_HOST" --port="$DB_PORT" \
        --user="$MIGRATION_DB_USER" --database="$db_name" "$@"
}

# Never overwrite a prior development database. A restored copy contains real account/task data.
exists=$(MYSQL_PWD=${MIGRATION_DB_PASS-} mysql --no-defaults --host="$DB_HOST" --port="$DB_PORT" \
    --user="$MIGRATION_DB_USER" --batch --skip-column-names -e \
    "SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='${DEV_DB_NAME}'")
if [ "$exists" != "0" ]; then
    echo "Error: development schema $DEV_DB_NAME already exists; no database was changed." >&2
    exit 1
fi

mkdir -p "$BACKUP_DIR"
umask 077
STAMP=$(date +%Y%m%d-%H%M%S)
BACKUP_FILE=$(mktemp "$BACKUP_DIR/${SOURCE_DB_NAME}-phase2-${STAMP}.sql.XXXXXX")
BACKUP_READY=0
cleanup() { if [ "$BACKUP_READY" -eq 0 ]; then rm -f "$BACKUP_FILE"; fi; }
trap cleanup EXIT HUP INT TERM
MYSQL_PWD=${MIGRATION_DB_PASS-} mysqldump --no-defaults --single-transaction --set-gtid-purged=OFF --routines --triggers --events \
    --host="$DB_HOST" --port="$DB_PORT" --user="$MIGRATION_DB_USER" "$SOURCE_DB_NAME" > "$BACKUP_FILE"
if [ ! -s "$BACKUP_FILE" ] || ! head -n 5 "$BACKUP_FILE" | grep -q 'MySQL dump'; then
    echo "Error: source backup is empty or does not look like a MySQL dump; no migration was run." >&2
    exit 1
fi
chmod 600 "$BACKUP_FILE"
BACKUP_READY=1
echo "Source backup verified as a non-empty MySQL dump: $BACKUP_FILE"

# Hash only selected row values; user names, password hashes and task titles never go to the terminal.
SOURCE_HAS_COMPLETION=$(mysql_db "$SOURCE_DB_NAME" --batch --skip-column-names -e \
    "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='${SOURCE_DB_NAME}' AND table_name='tasks' AND column_name='completed_at'")
task_extra="'legacy-no-timestamp'"
if [ "$SOURCE_HAS_COMPLETION" = "1" ]; then task_extra="COALESCE(DATE_FORMAT(completed_at,'%Y-%m-%d %H:%i:%s'),'NULL')"; fi
snapshot() {
    db=$1
    mysql_db "$db" --batch --skip-column-names -e \
        "SELECT CONCAT_WS('|','U',id,HEX(username),HEX(password)) FROM users ORDER BY id; SELECT CONCAT_WS('|','T',id,user_id,HEX(title),priority,DATE_FORMAT(deadline,'%Y-%m-%d %H:%i:%s'),duration,done,COALESCE(DATE_FORMAT(scheduled_start,'%Y-%m-%d %H:%i:%s'),'NULL'),${task_extra}) FROM tasks ORDER BY id" \
        | shasum -a 256 | awk '{print $1}'
}
SOURCE_BEFORE=$(snapshot "$SOURCE_DB_NAME")

MYSQL_PWD=${MIGRATION_DB_PASS-} mysql --no-defaults --host="$DB_HOST" --port="$DB_PORT" \
    --user="$MIGRATION_DB_USER" -e "CREATE DATABASE \`${DEV_DB_NAME}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
mysql_db "$DEV_DB_NAME" < "$BACKUP_FILE"
DEV_RESTORED=$(snapshot "$DEV_DB_NAME")
if [ "$SOURCE_BEFORE" != "$DEV_RESTORED" ]; then
    echo "Error: restored development copy does not match source user/task records; migration was not run." >&2
    exit 1
fi
echo "Development restore verified against source user/task data (digest only)."

DB_NAME="$DEV_DB_NAME" MIGRATION_DB_USER="$MIGRATION_DB_USER" MIGRATION_DB_PASS=${MIGRATION_DB_PASS-} \
    DB_HOST="$DB_HOST" DB_PORT="$DB_PORT" BACKUP_DIR="$BACKUP_DIR" "$SCRIPT_DIR/migrate.sh"
DB_NAME="$DEV_DB_NAME" MIGRATION_DB_USER="$MIGRATION_DB_USER" MIGRATION_DB_PASS=${MIGRATION_DB_PASS-} \
    DB_HOST="$DB_HOST" DB_PORT="$DB_PORT" BACKUP_DIR="$BACKUP_DIR" "$SCRIPT_DIR/migrate.sh"

DEV_AFTER=$(snapshot "$DEV_DB_NAME")
VERSION_COUNT=$(mysql_db "$DEV_DB_NAME" --batch --skip-column-names -e "SELECT COUNT(*) FROM schema_migrations WHERE version=1")
if [ "$SOURCE_BEFORE" != "$DEV_AFTER" ] || [ "$VERSION_COUNT" != "1" ]; then
    echo "Error: V1 data-preservation or retry verification failed. Development copy retained at $DEV_DB_NAME." >&2
    exit 1
fi
echo "V1 passed on $DEV_DB_NAME and was safely retried; source user/task records match."
echo "Development database retained for inspection. No source database migration was performed."
