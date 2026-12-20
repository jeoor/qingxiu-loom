-- Public work gallery: publish metadata, likes and flat comments.
ALTER TABLE design_work
  ADD COLUMN description VARCHAR(800) NULL AFTER title,
  ADD COLUMN published_at DATETIME(3) NULL AFTER visibility,
  ADD KEY idx_work_gallery (visibility, published_at, deleted_at);

CREATE TABLE IF NOT EXISTS work_like (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  work_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_work_like (work_id, user_id),
  KEY idx_like_work (work_id),
  FOREIGN KEY (work_id) REFERENCES design_work(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS work_comment (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  work_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  body VARCHAR(500) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  deleted_at DATETIME(3) NULL,
  KEY idx_comment_work (work_id, created_at),
  FOREIGN KEY (work_id) REFERENCES design_work(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
