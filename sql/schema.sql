CREATE DATABASE IF NOT EXISTS scheduler_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE scheduler_db;
CREATE TABLE IF NOT EXISTS schema_migrations (
  version INT PRIMARY KEY,
  description VARCHAR(200) NOT NULL,
  applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS users (
  id INT AUTO_INCREMENT PRIMARY KEY,
  username VARCHAR(50) NOT NULL UNIQUE,
  password VARCHAR(200) NOT NULL,
  CONSTRAINT chk_username_length CHECK (CHAR_LENGTH(username) BETWEEN 3 AND 50)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS user_settings (
  user_id INT PRIMARY KEY,
  workday_start TIME NOT NULL DEFAULT '09:00:00',
  workday_end TIME NOT NULL DEFAULT '21:00:00',
  break_minutes INT NOT NULL DEFAULT 10,
  CONSTRAINT chk_workday_range CHECK (workday_start < workday_end),
  CONSTRAINT chk_break_minutes CHECK (break_minutes BETWEEN 0 AND 120),
  CONSTRAINT fk_settings_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS tasks (
  id INT AUTO_INCREMENT PRIMARY KEY,
  user_id INT NOT NULL,
  title VARCHAR(150) NOT NULL CHECK (CHAR_LENGTH(TRIM(title)) BETWEEN 1 AND 150),
  description VARCHAR(500) NOT NULL DEFAULT '',
  priority TINYINT NOT NULL CHECK (priority BETWEEN 1 AND 3),
  deadline DATETIME NOT NULL,
  duration INT NOT NULL CHECK (duration BETWEEN 1 AND 720),
  done BOOLEAN NOT NULL DEFAULT FALSE,
  scheduled_start DATETIME NULL,
  completed_at DATETIME NULL,
  CONSTRAINT fk_tasks_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  INDEX idx_tasks_user_deadline (user_id, deadline)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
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
INSERT IGNORE INTO schema_migrations(version, description) VALUES
  (1, 'Unified task completion and schedule records'),
  (2, 'Task description column');
