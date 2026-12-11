-- V1 is additive and safe to retry after interruption. Back up first with ./migrate.sh.
-- Existing completed rows intentionally retain completed_at = NULL.
CREATE TABLE IF NOT EXISTS schema_migrations (
  version INT PRIMARY KEY,
  description VARCHAR(200) NOT NULL,
  applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

SET @has_completed_at = (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'tasks' AND column_name = 'completed_at'
);
SET @ddl = IF(@has_completed_at = 0,
  'ALTER TABLE tasks ADD COLUMN completed_at DATETIME NULL AFTER scheduled_start',
  'SELECT 1');
PREPARE migration_stmt FROM @ddl;
EXECUTE migration_stmt;
DEALLOCATE PREPARE migration_stmt;

CREATE TABLE IF NOT EXISTS user_settings (
  user_id INT PRIMARY KEY,
  workday_start TIME NOT NULL DEFAULT '09:00:00',
  workday_end TIME NOT NULL DEFAULT '21:00:00',
  break_minutes INT NOT NULL DEFAULT 10,
  CONSTRAINT chk_workday_range CHECK (workday_start < workday_end),
  CONSTRAINT chk_break_minutes CHECK (break_minutes BETWEEN 0 AND 120),
  CONSTRAINT fk_settings_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT IGNORE INTO user_settings(user_id) SELECT id FROM users;

CREATE TABLE IF NOT EXISTS schedule_plans (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id INT NOT NULL,
  plan_date DATE NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  legacy_import_key VARCHAR(32) NULL,
  CONSTRAINT fk_schedule_plan_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  UNIQUE KEY uq_legacy_plan (user_id, plan_date, legacy_import_key),
  INDEX idx_schedule_plan_owner_date (user_id, plan_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS schedule_items (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  schedule_id BIGINT NOT NULL,
  task_id INT NOT NULL,
  scheduled_start DATETIME NULL,
  scheduled_end DATETIME NULL,
  unscheduled_reason VARCHAR(300) NULL,
  CONSTRAINT fk_schedule_item_plan FOREIGN KEY (schedule_id) REFERENCES schedule_plans(id) ON DELETE CASCADE,
  CONSTRAINT fk_schedule_item_task FOREIGN KEY (task_id) REFERENCES tasks(id) ON DELETE CASCADE,
  UNIQUE KEY uq_schedule_task (schedule_id, task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Preserve the legacy scheduled_start values as a marked import, without replacing them.
INSERT IGNORE INTO schedule_plans(user_id, plan_date, legacy_import_key)
SELECT DISTINCT user_id, DATE(scheduled_start), 'legacy'
FROM tasks WHERE scheduled_start IS NOT NULL;

INSERT IGNORE INTO schedule_items(schedule_id, task_id, scheduled_start, scheduled_end)
SELECT p.id, t.id, t.scheduled_start, TIMESTAMPADD(MINUTE, t.duration, t.scheduled_start)
FROM tasks t
JOIN schedule_plans p ON p.user_id=t.user_id
  AND p.plan_date=DATE(t.scheduled_start) AND p.legacy_import_key='legacy'
WHERE t.scheduled_start IS NOT NULL;

INSERT IGNORE INTO schema_migrations(version, description)
VALUES (1, 'Unified schedule records; nullable true completion timestamps');
