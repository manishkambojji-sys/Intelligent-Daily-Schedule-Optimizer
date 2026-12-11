#!/bin/sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$SCRIPT_DIR"

: "${MIGRATION_DB_USER:?Set MIGRATION_DB_USER for the temporary database backup/migration account.}"
: "${MIGRATION_DB_PASS:?Set a non-empty MIGRATION_DB_PASS for the temporary database backup/migration account.}"
DB_HOST=${DB_HOST:-127.0.0.1}
DB_PORT=${DB_PORT:-3306}
DB_NAME=${DB_NAME:-scheduler_db}
BACKUP_DIR=${BACKUP_DIR:-"$SCRIPT_DIR/backups"}
case "$DB_NAME" in
    ''|*[!A-Za-z0-9_]*) echo "Error: DB_NAME may contain only letters, numbers, and underscores." >&2; exit 1 ;;
esac
if [ "$DB_NAME" = "mysql" ] || [ "$DB_NAME" = "information_schema" ] || [ "$DB_NAME" = "performance_schema" ] || [ "$DB_NAME" = "sys" ]; then
    echo "Error: refusing to migrate a MySQL system schema." >&2
    exit 1
fi
case "$DB_NAME" in
    *_dev) ;;
    *)
        if [ "${ALLOW_PRODUCTION_MIGRATION:-}" != "YES" ]; then
            echo "Error: test V1 on a separate *_dev database first. After reviewing that test, set ALLOW_PRODUCTION_MIGRATION=YES explicitly." >&2
            exit 1
        fi
        ;;
esac

for tool in mysql mysqldump; do
    command -v "$tool" >/dev/null 2>&1 || { echo "Error: $tool is required; no migration was run." >&2; exit 1; }
done

# Refuse to guess the schema. This read-only inspection must finish before a backup is created.
HAS_MIGRATION_TABLE=$(MYSQL_PWD="$MIGRATION_DB_PASS" mysql --no-defaults --host="$DB_HOST" --port="$DB_PORT" \
    --user="$MIGRATION_DB_USER" --database="$DB_NAME" --batch --skip-column-names \
    --execute "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='schema_migrations'")
if [ "$HAS_MIGRATION_TABLE" = "1" ]; then
    V1_APPLIED=$(MYSQL_PWD="$MIGRATION_DB_PASS" mysql --no-defaults --host="$DB_HOST" --port="$DB_PORT" \
        --user="$MIGRATION_DB_USER" --database="$DB_NAME" --batch --skip-column-names \
        --execute "SELECT COUNT(*) FROM schema_migrations WHERE version=1")
    if [ "$V1_APPLIED" != "0" ]; then
        echo "Refusing migration: V1 is already recorded in schema_migrations for $DB_NAME. No backup or migration was run." >&2
        exit 1
    fi
    echo "Refusing migration: schema_migrations exists but V1 is not recorded; this may be a partial or unknown migration state. No backup or migration was run." >&2
    exit 1
fi

UNIFIED_MARKERS=$(MYSQL_PWD="$MIGRATION_DB_PASS" mysql --no-defaults --host="$DB_HOST" --port="$DB_PORT" \
    --user="$MIGRATION_DB_USER" --database="$DB_NAME" --batch --skip-column-names \
    --execute "SELECT (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('user_settings','schedule_plans','schedule_items')) + (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tasks' AND column_name='completed_at')")
if [ "$UNIFIED_MARKERS" != "0" ]; then
    echo "Refusing migration: unified-schema markers already exist in $DB_NAME. V1 is only for the recognized legacy schema. No backup or migration was run." >&2
    exit 1
fi

IS_RECOGNIZED_LEGACY=$(MYSQL_PWD="$MIGRATION_DB_PASS" mysql --no-defaults --host="$DB_HOST" --port="$DB_PORT" \
    --user="$MIGRATION_DB_USER" --database="$DB_NAME" --batch --skip-column-names \
    --execute "SELECT IF(EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='users' AND engine='InnoDB') AND EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='tasks' AND engine='InnoDB') AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='users')=3 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='users' AND column_name IN ('id','username','password'))=3 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tasks')=8 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tasks' AND column_name IN ('id','user_id','title','priority','deadline','duration','done','scheduled_start'))=8,1,0)")
if [ "$IS_RECOGNIZED_LEGACY" != "1" ]; then
    echo "Refusing migration: $DB_NAME is not the recognized legacy users/tasks schema. No backup or migration was run." >&2
    exit 1
fi

mkdir -p "$BACKUP_DIR"
umask 077
STAMP=$(date +%Y%m%d-%H%M%S)
BACKUP_FILE=$(mktemp "$BACKUP_DIR/${DB_NAME}-before-v1-${STAMP}.sql.XXXXXX")
BACKUP_READY=0
cleanup() {
    if [ "$BACKUP_READY" -eq 0 ]; then rm -f "$BACKUP_FILE"; fi
}
trap cleanup EXIT HUP INT TERM

# The password is passed only in the client process environment, never as a CLI argument or log text.
MYSQL_PWD=${MIGRATION_DB_PASS-} mysqldump --single-transaction --routines --triggers --events \
    --host="$DB_HOST" --port="$DB_PORT" --user="$MIGRATION_DB_USER" "$DB_NAME" > "$BACKUP_FILE"
if [ ! -s "$BACKUP_FILE" ]; then
    echo "Error: database backup is empty; migration was not run." >&2
    exit 1
fi
chmod 600 "$BACKUP_FILE"
BACKUP_READY=1
echo "Database backup created: $BACKUP_FILE"

MYSQL_PWD=${MIGRATION_DB_PASS-} mysql --host="$DB_HOST" --port="$DB_PORT" --user="$MIGRATION_DB_USER" \
    "$DB_NAME" < "$SCRIPT_DIR/sql/migrations/V1__unified_schedule_records.sql"
echo "Migration V1 applied. Keep the backup until the application is verified."
