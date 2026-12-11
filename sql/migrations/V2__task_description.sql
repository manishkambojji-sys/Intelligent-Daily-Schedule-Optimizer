-- V2 is additive and safe to retry: adds tasks.description (existing rows get '').
-- Back up first (./migrate.sh style) and run against the intended database only.
SET @has_description = (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'tasks' AND column_name = 'description'
);
SET @ddl = IF(@has_description = 0,
  'ALTER TABLE tasks ADD COLUMN description VARCHAR(500) NOT NULL DEFAULT '''' AFTER title',
  'SELECT 1');
PREPARE migration_stmt FROM @ddl;
EXECUTE migration_stmt;
DEALLOCATE PREPARE migration_stmt;
INSERT IGNORE INTO schema_migrations(version, description) VALUES (2, 'Task description column');
