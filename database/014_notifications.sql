-- Replies and notifications for works/comments.
ALTER TABLE work_comment
  ADD COLUMN parent_id BIGINT UNSIGNED NULL AFTER work_id,
  ADD KEY idx_comment_parent (parent_id),
  ADD CONSTRAINT fk_comment_parent FOREIGN KEY (parent_id) REFERENCES work_comment(id) ON DELETE CASCADE;

CREATE TABLE IF NOT EXISTS notification (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  actor_id BIGINT UNSIGNED NULL,
  actor_name VARCHAR(80) NOT NULL,
  actor_role VARCHAR(16) NOT NULL DEFAULT 'USER',
  type ENUM('COMMENT','LIKE','REPLY') NOT NULL,
  work_id BIGINT UNSIGNED NOT NULL,
  comment_id BIGINT UNSIGNED NULL,
  read_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_notification_user (user_id, read_at, id),
  CONSTRAINT fk_notification_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE,
  CONSTRAINT fk_notification_actor FOREIGN KEY (actor_id) REFERENCES app_user(id) ON DELETE SET NULL,
  CONSTRAINT fk_notification_work FOREIGN KEY (work_id) REFERENCES design_work(id) ON DELETE CASCADE,
  CONSTRAINT fk_notification_comment FOREIGN KEY (comment_id) REFERENCES work_comment(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
