-- Guest interactions keyed by a server-side device fingerprint hash, not a browser cookie.
-- Work likes need an independent id because the old primary key was (user_id, work_id).
CREATE TABLE work_like_new (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  work_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NULL,
  guest_hash CHAR(64) CHARACTER SET ascii NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_work_like_user (work_id, user_id),
  UNIQUE KEY uk_work_like_guest (work_id, guest_hash),
  KEY idx_like_work (work_id),
  CONSTRAINT fk_like_work_new FOREIGN KEY (work_id) REFERENCES design_work(id) ON DELETE CASCADE,
  CONSTRAINT fk_like_user_new FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO work_like_new(work_id,user_id,created_at)
SELECT work_id,user_id,created_at FROM work_like;

DROP TABLE work_like;
RENAME TABLE work_like_new TO work_like;

ALTER TABLE work_comment
  MODIFY user_id BIGINT UNSIGNED NULL,
  ADD COLUMN guest_name VARCHAR(40) NOT NULL DEFAULT '游客' AFTER user_id,
  ADD COLUMN guest_hash CHAR(64) CHARACTER SET ascii NULL AFTER guest_name,
  ADD KEY idx_comment_guest (work_id, guest_hash);

-- Promote the first registered account once; future first registrations are handled in AuthService.
SET @first_user := (SELECT id FROM app_user WHERE deleted_at IS NULL ORDER BY id ASC LIMIT 1);
SET @has_admin := (SELECT COUNT(*) FROM app_user WHERE role='ADMIN' AND deleted_at IS NULL);
UPDATE app_user SET role='ADMIN' WHERE id=@first_user AND @has_admin=0;
