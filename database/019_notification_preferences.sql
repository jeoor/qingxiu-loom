-- 019: in-app notification preferences and the NEW_WORK (new public work) notice type.
-- Idempotent: extending the ENUM to the same definition is safe to re-run, and the preference
-- table uses IF NOT EXISTS. Existing COMMENT/LIKE/REPLY rows stay valid.
-- Defaults live in NotificationService: COMMENT/REPLY/LIKE are on, NEW_WORK is off, so an absent
-- row means "default". Rows are written only when a user explicitly saves a switch.
-- The preference rows are removed explicitly by AccountDeletionService and also cascade with
-- the app_user row; no other table depends on them.
SET NAMES utf8mb4;

ALTER TABLE notification
  MODIFY COLUMN type ENUM('COMMENT','LIKE','REPLY','NEW_WORK') NOT NULL;

CREATE TABLE IF NOT EXISTS notification_preference (
  user_id BIGINT UNSIGNED NOT NULL,
  type ENUM('COMMENT','LIKE','REPLY','NEW_WORK') NOT NULL,
  enabled TINYINT(1) NOT NULL DEFAULT 1,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id, type),
  CONSTRAINT fk_notification_preference_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
