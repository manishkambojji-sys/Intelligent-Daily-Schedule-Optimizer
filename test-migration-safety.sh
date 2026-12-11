#!/bin/sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
TEST_TMP=$(mktemp -d "${TMPDIR:-/tmp}/migration-safety.XXXXXX")
trap 'rm -rf "$TEST_TMP"' EXIT HUP INT TERM
FAKE_BIN="$TEST_TMP/bin"
mkdir -p "$FAKE_BIN"

# These shims never invoke a real MySQL client or server.
cat > "$FAKE_BIN/mysql" <<'SH'
#!/bin/sh
printf 'mysql ' >> "$FAKE_LOG"
case "$*" in
    *"--execute"*"table_name='schema_migrations'"*) printf 'schema-history\n' >> "$FAKE_LOG"; printf '%s\n' "$FAKE_HISTORY" ;;
    *"--execute"*"FROM schema_migrations WHERE version=1"*) printf 'v1-check\n' >> "$FAKE_LOG"; printf '%s\n' "$FAKE_V1" ;;
    *"--execute"*"table_name IN ('user_settings','schedule_plans','schedule_items')"*) printf 'unified-check\n' >> "$FAKE_LOG"; printf '%s\n' "$FAKE_UNIFIED" ;;
    *"--execute"*"SELECT IF(EXISTS"*) printf 'legacy-check\n' >> "$FAKE_LOG"; printf '%s\n' "$FAKE_LEGACY" ;;
    *) printf 'apply\n' >> "$FAKE_LOG"; cat >/dev/null ;;
esac
SH
cat > "$FAKE_BIN/mysqldump" <<'SH'
#!/bin/sh
printf 'mysqldump\n' >> "$FAKE_LOG"
printf 'stub backup payload\n'
SH
chmod +x "$FAKE_BIN/mysql" "$FAKE_BIN/mysqldump"

fail() { echo "FAIL: $*" >&2; exit 1; }
run_case() {
    name=$1 history=$2 v1=$3 unified=$4 legacy=$5 db_name=$6 approval=$7 pass=$8
    case_dir="$TEST_TMP/$name"
    mkdir -p "$case_dir"
    : > "$case_dir/calls"
    if env PATH="$FAKE_BIN:/usr/bin:/bin" \
        FAKE_LOG="$case_dir/calls" FAKE_HISTORY="$history" FAKE_V1="$v1" \
        FAKE_UNIFIED="$unified" FAKE_LEGACY="$legacy" \
        MIGRATION_DB_USER=migrator MIGRATION_DB_PASS="$pass" \
        DB_NAME="$db_name" ALLOW_PRODUCTION_MIGRATION="$approval" \
        BACKUP_DIR="$case_dir/backups" "$SCRIPT_DIR/migrate.sh" \
        >"$case_dir/output" 2>&1; then
        CASE_STATUS=0
    else
        CASE_STATUS=$?
    fi
}

assert_refused_before_backup() {
    name=$1 expected=$2
    [ "$CASE_STATUS" -ne 0 ] || fail "$name should refuse migration"
    grep -E -q "$expected" "$TEST_TMP/$name/output" || fail "$name should explain refusal"
    ! grep -E -q 'mysqldump|mysql apply' "$TEST_TMP/$name/calls" || fail "$name reached backup or migration"
    [ ! -d "$TEST_TMP/$name/backups" ] || fail "$name created a backup directory before schema approval"
    ! grep -E -q 'migration-safety-secret' "$TEST_TMP/$name/output" || fail "$name exposed a password"
}

run_case empty_pass 0 0 0 1 sample_dev '' ''
[ "$CASE_STATUS" -ne 0 ] || fail "empty MIGRATION_DB_PASS must be rejected"
[ ! -s "$TEST_TMP/empty_pass/calls" ] || fail "empty password reached a database client"
! grep -E -q 'migration-safety-secret' "$TEST_TMP/empty_pass/output" || fail "empty-password error exposed a password"

run_case already_applied 1 1 0 1 sample_dev '' migration-safety-secret
assert_refused_before_backup already_applied 'V1 is already recorded'

run_case partial_history 1 0 0 1 sample_dev '' migration-safety-secret
assert_refused_before_backup partial_history 'partial or unknown migration state'

run_case unified_schema 0 0 1 1 sample_dev '' migration-safety-secret
assert_refused_before_backup unified_schema 'unified-schema markers already exist'

run_case unknown_schema 0 0 0 0 sample_dev '' migration-safety-secret
assert_refused_before_backup unknown_schema 'not the recognized legacy users/tasks schema'

run_case production_gate 0 0 0 1 scheduler_db '' migration-safety-secret
[ "$CASE_STATUS" -ne 0 ] || fail "production target must require explicit approval"
[ ! -s "$TEST_TMP/production_gate/calls" ] || fail "production gate reached a database client"
grep -E -q 'separate \*_dev database first' "$TEST_TMP/production_gate/output" || fail "production gate message missing"

run_case recognized_legacy 0 0 0 1 sample_dev '' migration-safety-secret
[ "$CASE_STATUS" -eq 0 ] || { cat "$TEST_TMP/recognized_legacy/output" >&2; fail "recognized legacy schema should proceed"; }
grep -E -q '^mysqldump$' "$TEST_TMP/recognized_legacy/calls" || fail "valid legacy migration should back up first"
grep -E -q '^mysql apply$' "$TEST_TMP/recognized_legacy/calls" || { cat "$TEST_TMP/recognized_legacy/calls" >&2; cat "$TEST_TMP/recognized_legacy/output" >&2; fail "valid legacy migration should apply V1 after backup"; }
dump_line=$(grep -nE '^mysqldump$' "$TEST_TMP/recognized_legacy/calls" | cut -d: -f1)
apply_line=$(grep -nE '^mysql apply$' "$TEST_TMP/recognized_legacy/calls" | cut -d: -f1)
history_line=$(grep -nE '^mysql schema-history$' "$TEST_TMP/recognized_legacy/calls" | cut -d: -f1)
[ "$history_line" -lt "$dump_line" ] || fail "schema migration history must be inspected before backup"
[ "$dump_line" -lt "$apply_line" ] || fail "migration must run only after backup"
[ -s "$TEST_TMP/recognized_legacy/backups/sample_dev-before-v1-"*.sql.* ] || fail "backup file should exist and be non-empty"
! grep -E -q 'migration-safety-secret' "$TEST_TMP/recognized_legacy/output" || fail "successful output exposed a password"

run_case approved_production 0 0 0 1 scheduler_db YES migration-safety-secret
[ "$CASE_STATUS" -eq 0 ] || { cat "$TEST_TMP/approved_production/output" >&2; fail "explicit approval should permit recognized legacy target"; }
grep -E -q '^mysqldump$' "$TEST_TMP/approved_production/calls" || fail "approved production flow should retain backup-first behavior"
grep -E -q '^mysql apply$' "$TEST_TMP/approved_production/calls" || fail "approved production flow should apply after backup"

echo "Migration safety checks passed: 8 scenarios (stub MySQL clients only)."
