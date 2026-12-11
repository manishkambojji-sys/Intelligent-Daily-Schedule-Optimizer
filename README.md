# Intelligent Daily Schedule Optimizer

The main application is the unified, authenticated Java/JDBC/MySQL web application with a server-rendered responsive interface. It uses one canonical task model and scheduling engine and includes Evaluation 1 task-management and schedule features. The Swing application is retained temporarily behind `run-eval1.sh` for compatibility and final feature-parity review.

## Problem and objectives

People often plan work without accounting for priority, estimated duration, breaks, or deadlines. This project stores task details, makes workload status visible, and builds a greedy day plan that explains which tasks do not fit.

Objectives:

- Demonstrate object-oriented programming, collections, validation, sorting, date/time calculations, and modular design.
- Provide usable task management in both a desktop and a browser interface.
- Preserve Evaluation 1's ability to run without a database.
- Provide durable, per-user task storage in Evaluation 2.

## Features

### Retained Swing compatibility application

- Premium dark dashboard with live task totals, completion, pending, and overdue counts.
- Add, edit, complete, and confirmed delete actions.
- Search by title; filter by priority and status; sort by priority, deadline, or duration.
- Separate dashboard, all, pending, completed, overdue, schedule, and summary views.
- Greedy priority/deadline/duration ordering, 09:00–21:00 work window, five-minute start alignment, and ten-minute breaks.
- Deadline and work-window checks, conflict prevention, explanations for unplaced tasks, and next-day planning when launched after hours.
- In-memory task storage; tasks reset when the application closes.

### Unified browser application · Java + JDBC + MySQL

- Account registration and login, logout, CSRF-protected forms, expiring sessions, and PBKDF2 password hashes.
- Per-user task CRUD, title search, status and priority filters, sorting, completion, and delete confirmation.
- Live productivity statistics, upcoming deadlines, overdue visibility, and a time-blocked daily schedule.
- Per-user workday start/end and break settings, defaulting to 09:00–21:00 and 10 minutes.
- Parameterized JDBC statements, transaction-based schedule persistence, environment-based database configuration, and server-side validation.
- Responsive dark dashboard for desktop, tablet, and mobile widths.

## Architecture

```text
Retained compatibility application
eval1.SchedulerGUI → eval1.TaskManager → eval1.Task / eval1.Priority
                                   └──→ eval1.ScheduleGenerator

Main unified application
Browser → scheduler.server.Server → scheduler.dao.Dao (JDBC) → MySQL
                       └─────────→ scheduler.service.Scheduler
                                      └────────→ scheduler.model.Task
```

`./run.sh` is the single official launcher for the unified browser application. The Swing compatibility implementation remains separate and is launched only with `./run-eval1.sh` while feature parity is being verified.

## Technology stack

- Java 17 or newer
- JDBC and Oracle MySQL Server 9.7.1 locally (the schema requires MySQL 8.0.16 or newer for enforced SQL CHECK constraints)
- MySQL Connector/J 26.10.0
- HTML5 and CSS; no Maven or external frontend framework

## Project structure

```text
src/main/java/scheduler/model/   Canonical web task and settings models
src/main/java/scheduler/dao/     JDBC persistence and ownership checks
src/main/java/scheduler/service/ Central schedule generation
src/main/java/scheduler/server/  HTTP server, routes, and rendering
src/test/java/scheduler/         Web test suites, grouped by package
evaluation1/src/main/java/eval1/ Independent Swing application
evaluation1/src/test/java/eval1/ Dependency-free Evaluation 1 tests
web/style.css                Evaluation 2 responsive dashboard styles
sql/schema.sql               MySQL schema for Evaluation 2
src/test/java/scheduler/server/Evaluation2Tests.java Dependency-free web tests
src/test/java/scheduler/server/DatabaseIntegrationTests.java Guarded MySQL tests
run.sh                       Compile and launch the unified web application
run-eval1.sh                 Compile and launch the retained Swing application
run-eval2.sh                 Compatibility alias for the unified web application
migrate.sh                   Back up MySQL then apply versioned migration V1
sql/migrations/               Additive schema migrations
test.sh                      Compile and run both dependency-free test suites
test-integration.sh          Run integration checks against scheduler_integration_dev
README.md                    Setup and demonstration guide
```

The web application uses the `scheduler` package root with `model`, `dao`, `service`, and `server` subpackages. Evaluation 1 remains independent in package `eval1`. Compilation uses the JDK directly; Maven and external frameworks are not required. Connector/J remains a local, git-ignored JAR under `lib/` and is found by the web launcher or `MYSQL_CONNECTOR_JAR`.

## Run the unified application

Requirements: JDK 17+ with `java` and `javac` on `PATH`. From the project directory:

```sh
export DB_URL='jdbc:mysql://127.0.0.1:3306/scheduler_db'
export DB_USER='scheduler_app'
read -s 'DB_PASS?Enter database password: '
printf '\n'
export DB_PASS
./run.sh
```

The password is entered privately at the terminal prompt. The launcher automatically detects Connector/J 26.10.0 in the git-ignored `lib/` directory. The app runs at [http://127.0.0.1:8080](http://127.0.0.1:8080) by default; set `PORT` or `BIND_ADDRESS` to change that. Credentials belong in environment variables, not source files or Git.

Task entry accepts a title (up to 150 characters), an optional description (up to 500 characters), priority, deadline, and duration from 1 to 720 minutes. Use the dashboard search, task views, filters, and sort selector. The scheduler is a greedy heuristic, not an exhaustive search over every task permutation.

## Retained Swing application

The Core Java GUI remains available while web parity is verified. It uses in-memory data and does not require MySQL:

```sh
./run-eval1.sh
```

## Database setup

The local setup uses Oracle MySQL Server 9.7.1, database `scheduler_db`, the restricted application account `scheduler_app`, and official MySQL Connector/J 26.10.0. The driver JAR is in the git-ignored `lib/` directory and is detected automatically by `./run.sh`. Do not commit driver files or credentials.

For a fresh database only, create the database and tables once:

```sh
mysql -u root -p < sql/schema.sql
```

Then create the restricted application account in the MySQL prompt if it does not already exist. Choose and keep your own password:

```sql
CREATE USER 'scheduler_app'@'localhost' IDENTIFIED BY 'CHOOSE_A_LOCAL_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE ON scheduler_db.* TO 'scheduler_app'@'localhost';
```

Configure the environment variables in the terminal that will run the server, using the private password prompt in “Run the unified application” above. Then launch with `./run.sh`. `run-eval2.sh` remains only as a compatibility alias; `run.sh` is the official launcher. The server checks its MySQL connection before listening and reports a setup error without printing credentials. Then open [http://127.0.0.1:8080](http://127.0.0.1:8080) and register an account through the application. There are no built-in test credentials.

`DB_URL` defaults to the local `scheduler_db` URL; `DB_USER` and `DB_PASS` must be set. Set `COOKIE_SECURE=true` only when HTTPS is provided by a trusted reverse proxy; the development server itself uses HTTP and does not terminate TLS.

Only an existing legacy database needs the V1 migration. A fresh database created from the current `sql/schema.sql` already has the current schema: **do not run `migrate.sh` on it**. For a legacy database, first run `./test-migration.sh` with `MIGRATION_DB_USER`, `MIGRATION_DB_PASS`, and a distinct unused development name such as `scheduler_db_phase2_dev`. The script creates a restrictive-permission dump, restores it into a newly created `_dev` schema without overwriting any existing schema, compares user/task data using a digest that is not printed, applies V1 twice, and confirms the version and source data are unchanged. The dev schema contains a copy of real account/password-hash/task records and is retained for inspection. After reviewing that result, `ALLOW_PRODUCTION_MIGRATION=YES DB_NAME=scheduler_db ./migrate.sh` makes a fresh backup and applies V1 to the legacy target. Use an administrative migration account for backup/DDL; never give that account to the running application. V1 is additive: it adds nullable `completed_at`, seeds default settings for existing users, creates schedule plan/item tables, and copies legacy scheduled starts into marked legacy schedule rows. It does not modify or delete user/password/task records. Historical completed rows remain `NULL` for their completion time. MySQL DDL implicitly commits, so schema changes cannot be fully transactional; runtime registration and schedule writes are transactional.

On macOS/zsh, enter migration credentials without placing the password in shell history or command arguments, then test the isolated copy first:

```zsh
export MIGRATION_DB_USER='root'
read -s 'MIGRATION_DB_PASS?MySQL admin password: '
printf '\n'
export MIGRATION_DB_PASS
export SOURCE_DB_NAME='scheduler_db'
export DEV_DB_NAME='scheduler_db_phase2_dev'
./test-migration.sh
```

Only after reviewing the development result, apply to the project database (this makes a fresh backup first):

```zsh
ALLOW_PRODUCTION_MIGRATION='YES' DB_NAME='scheduler_db' ./migrate.sh
```

### V2 task description migration

Fresh databases created with `sql/schema.sql` already include V2. An existing unified database at V1 needs a fresh, verified backup before applying `sql/migrations/V2__task_description.sql`. The V1 launcher `migrate.sh` is for legacy schemas.

- On MySQL 9.7.1, V2 was applied twice to `scheduler_integration_dev` after a verified backup. The second run succeeded, and existing row counts matched.
- Before applying V2 to `scheduler_db`, a fresh dump was saved to `~/Desktop/mysql-backups/scheduler_db_before_v2_20261211_114733.sql`. Verification checked the dump completion marker, all six table definitions, and the expected row counts. The SHA-256 checksum was saved in the adjacent `.sql.sha256` file.
- V2 added `tasks.description` as `VARCHAR(500) NOT NULL DEFAULT ''` and recorded version 2 in `schema_migrations`. Existing tasks received empty descriptions. Row fingerprints matched before and after V2 for 2 users, 2 settings rows, 4 tasks, 66 schedule plans, 51 schedule items, and the existing V1 migration row.

## Tests and verification

Run the dependency-free tests:

```sh
./test.sh
```

The suites compile each source tree independently and cover task validation and operations, web search/filter/sort views, ordering, breaks, deadline acceptance and rejection, work-window boundaries, after-hours planning, unscheduled explanations, overlap detection, password hashing and legacy-hash verification, form parsing, and loopback HTTP security behavior.

### Separate MySQL integration test

`test-integration.sh` is an opt-in database test. It refuses to run unless `DB_URL` points to `localhost`, `127.0.0.1`, or `::1` and names exactly `scheduler_integration_dev`. It also requires `INTEGRATION_DB_BACKUP` to point to a non-empty SQL dump containing `CREATE TABLE`. It registers uniquely named test users and leaves their records in that development database; it does not delete rows or run migrations. The test checks task ownership, separate generated plans, scoped plan retrieval, saved slot/reason reload through a fresh DAO instance, and task/settings changes followed by regeneration. The fresh-DAO check is not a server-process restart test.

The verified `scheduler_integration_dev` database already exists. Do not recreate or initialize it. For any new setup, check whether the schema exists first; if it does, inspect it read-only and do not apply the fresh-schema commands below to it. The commands below document fresh setup only; no database setup or migration was performed as part of this README update.

For a new isolated development schema, first check whether the name is already in use. An empty result means it was not found. If a schema name is returned, inspect it read-only and stop before initializing or changing it.

```sh
mysql -u root -p --batch --skip-column-names -e "SELECT SCHEMA_NAME FROM INFORMATION_SCHEMA.SCHEMATA WHERE SCHEMA_NAME='scheduler_integration_dev';"
```

If the schema exists, inspect its tables without modifying them:

```sh
mysql -u root -p -e "SHOW TABLES FROM scheduler_integration_dev;"
```

Only when the first command returns no row, create the separate schema from the existing schema definition. The altered `CREATE DATABASE` statement intentionally lacks `IF NOT EXISTS`, so a concurrent/pre-existing schema causes the command to stop rather than reuse it.

```sh
sed -e 's/^CREATE DATABASE IF NOT EXISTS scheduler_db /CREATE DATABASE scheduler_integration_dev /' \
    -e 's/^USE scheduler_db;$/USE scheduler_integration_dev;/' sql/schema.sql | mysql -u root -p
```

Create an application account restricted to that development schema. Replace the placeholder only when entering the statement in the interactive MySQL client; do not put the chosen password in source files or Git.

```sql
CREATE USER 'scheduler_test_app'@'localhost' IDENTIFIED BY 'CHOOSE_A_UNIQUE_LOCAL_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE ON scheduler_integration_dev.* TO 'scheduler_test_app'@'localhost';
```

Before running the test, make a private-permission backup. `mysqldump -p` prompts for the administrative password without putting it in the command line.

```sh
umask 077
mkdir -p backups
mysqldump -u root -p --single-transaction scheduler_integration_dev > "backups/scheduler_integration_dev_before_test_$(date +%Y%m%d_%H%M%S).sql"
```

The latest integration run used the verified pre-V2 backup at `~/Desktop/mysql-backups/scheduler_integration_dev_before_v2.LJd4PK`. The earlier integration backup remains at `~/Desktop/mysql-backups/scheduler_integration_dev_backup.sql`. Before a future run, make a fresh backup and set `INTEGRATION_DB_BACKUP` to its exact path (relative to the project directory is accepted). The test launcher checks that the configured file is non-empty and contains a table definition.

Then configure only the development URL/account and run the integration suite:

```zsh
export DB_URL='jdbc:mysql://127.0.0.1:3306/scheduler_integration_dev'
export DB_USER='scheduler_test_app'
export INTEGRATION_DB_BACKUP="$HOME/Desktop/mysql-backups/scheduler_integration_dev_backup.sql"
read -s 'DB_PASS?Development database password: '
printf '\n'
export DB_PASS
./test-integration.sh
```

The suite creates fresh uniquely named accounts on each run and intentionally leaves the fixture records for inspection. It does not drop schemas, delete data, or migrate anything. To exercise browser flows after the integration test, use `./run.sh` with the same development-only environment.

### Browser verification checklist

**Manual browser checks completed:** The main application pages were checked in Chrome using responsive device emulation at 390 × 844. Dashboard data and previously saved schedules loaded after browser refresh. Previously saved schedules also loaded after a full Java server restart; this manual restart test used the normal `scheduler_db`. No horizontal overflow or overlapping elements were observed at that viewport.

Manual checks covered registration, login/logout, task operations, navigation and task views, search/filters/sorting, settings, schedule generation and retrieval, and summary. Schedule persistence after a full Java server restart was checked manually against `scheduler_db`; the automated MySQL integration suite used only `scheduler_integration_dev`.

**V2 browser verification:** The updated Desktop app was launched with `./run.sh` against `scheduler_integration_dev`. A new task description survived a browser refresh and appeared in the edit form. An updated description was still present when All Tasks was reopened. A manual move from 12:40–13:10 to 15:00–15:30 remained in the schedule after a refresh and after navigating away and back. This was a browser-driven verification session. The Java HTTP smoke tests run separately.

Remaining browser work: test other browsers and physical devices, including their responsive layouts, and inspect their browser consoles.

### Phase 4 verification status

Automated checks passed:

- `./test.sh`: **93 local checks passed** (25 Evaluation 1 and 68 Evaluation 2).
- `./test-integration.sh`: **25 checks passed** on MySQL 9.7.1 against `scheduler_integration_dev`.
- The earlier migration safety run passed 8 scenarios using stub MySQL clients.

The latest integration suite used the local MySQL admin account with the connection restricted to `scheduler_integration_dev` by the test runner. That development schema retains uniquely named test records. An earlier manual test verified that saved schedules loaded after a full server restart against `scheduler_db`. The real V2 migration was verified as described above. V1 migration on a real legacy database remains unverified.


## Screenshots

No application screenshots are checked in yet. Capture the retained Swing dashboard and the unified browser application after login; do not use fabricated task data or credentials in portfolio screenshots.

## Demonstration checklists

### Evaluation 1

1. Launch with `./run-eval1.sh` and show the preserved in-memory Swing dashboard.
2. Add High, Medium, and Low priority tasks with different durations and deadlines.
3. Search for one task, filter by status or priority, and show deadline and duration sorting.
4. Generate a schedule and explain the ten-minute break, time blocks, and any deadline/work-window rejection.
5. Demonstrate the next-day plan by generating after 21:00 (or with a test-clock run).
6. Complete, edit, and delete tasks; show the summary and empty-state behavior.

### Unified browser application

1. Start MySQL and configure the database using the setup and migration sections above. Set the environment variables, then run `./run.sh`.
2. Register a fresh local account and sign out/in; no sample password is shipped.
3. Add, edit, complete, and delete tasks; search and filter the list.
4. Generate the schedule and explain a deadline rejection.
5. Restart the server and show that task records remain in MySQL.
6. Demonstrate invalid-input feedback and an expired or missing CSRF token rejection.

## Important Java classes

| Class | Responsibility |
| --- | --- |
| `eval1.Task` | Validated Evaluation 1 task model and schedule slot fields |
| `eval1.TaskManager` | In-memory CRUD, filters, and sorted task copies |
| `eval1.ScheduleGenerator` | Evaluation 1 day planning, deadline checks, and rejection reasons |
| `eval1.SchedulerGUI` | Swing navigation, forms, tables, dashboard, timeline, and summary |
| `eval1.SchedulerApp` | Swing application entry point |
| `scheduler.server.Server` | Unified HTTP routes, authentication, page rendering, and sessions |
| `scheduler.dao.Dao` | Unified JDBC persistence and password hash verification |
| `scheduler.model.Task` / `scheduler.service.Scheduler` | Canonical task model and centralized schedule generation |

## Database tables

- `users`: unique usernames and PBKDF2 encoded password hashes.
- `tasks`: task fields, nullable scheduled start, and nullable completion time, with a foreign key to `users.id`; deleting an account cascades to its tasks.
- `user_settings`: per-user workday start/end and break length, seeded to the former fixed defaults.
- `schedule_plans` and `schedule_items`: generated schedules, placement times, and unscheduled explanations.
- `schema_migrations`: applied migration versions.

Application queries bind input values with `PreparedStatement`. SQL CHECK constraints cover username/title length, priority rank, and duration range for newly created schemas.

## Short viva explanation

“The final application is a browser-based Java scheduler. The JDK HTTP server handles authenticated requests, the DAO stores each user's tasks in MySQL, and a centralized greedy scheduler orders work by priority, deadline, and duration. It respects the configured project work window and breaks, and explains tasks that cannot fit or meet their deadlines. The preserved Swing implementation demonstrates the original Core Java evaluation during parity verification.”

## Known limitations and future scope

- The retained Swing application keeps its in-memory data separate from the unified web application.
- The scheduler is a deterministic greedy heuristic and can leave a task unscheduled even when a different permutation might fit more work.
- Final Swing-to-web feature-parity review remains pending.
- Cross-browser and physical-device testing have not been completed; the Chrome responsive check covered 390 × 844 only.
- Application screenshots have not yet been added.
- A real legacy-database migration has not been tested; migration safety checks used stubs.
- Future improvements could include exported calendar files, real legacy V1 migration testing, and GUI/browser screenshots captured from a live configured instance.
