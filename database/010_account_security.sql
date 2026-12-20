-- Short-lived email verification codes. Store only a hash, never the six digits.
CREATE TABLE IF NOT EXISTS account_verification (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  kind ENUM('EMAIL','PASSWORD') NOT NULL,
  target_value VARCHAR(255) NOT NULL,
  code_hash CHAR(64) CHARACTER SET ascii NOT NULL,
  attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
  expires_at DATETIME(3) NOT NULL,
  used_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_account_verification (user_id, kind, created_at),
  CONSTRAINT fk_account_verification_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
