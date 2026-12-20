-- Guest AI trial: one question per persistent browser device. No account required.
CREATE TABLE IF NOT EXISTS ai_guest_trial (
  device_hash CHAR(64) CHARACTER SET ascii PRIMARY KEY,
  ip_hash CHAR(64) CHARACTER SET ascii NULL,
  used_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
