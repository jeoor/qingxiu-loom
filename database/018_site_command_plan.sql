-- 018: site-level AI command plans (v1 route/action routing).
-- One row is one single-use, short-lived plan created by the Java SiteCommandService,
-- claimed once by the browser session that owns it, then reported as APPLIED/FAILED/CANCELLED.
-- Idempotent: safe to re-run. No foreign key to app_user on purpose: guest plans have
-- owner_id NULL and plans are short-lived records independent of account lifecycle.
-- session_hash is SHA-256 hex of the server-side JSESSIONID; the raw session id is never stored.
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS ai_site_command_plan (
  id CHAR(36) CHARACTER SET ascii NOT NULL,
  owner_id BIGINT UNSIGNED NULL,
  session_hash CHAR(64) CHARACTER SET ascii NOT NULL,
  run_id CHAR(36) CHARACTER SET ascii NOT NULL,
  route_name VARCHAR(32) NOT NULL,
  target_path VARCHAR(600) NOT NULL,
  plan_json JSON NOT NULL,
  status ENUM('PLANNED','CLAIMED','APPLIED','FAILED','CANCELLED','EXPIRED') NOT NULL DEFAULT 'PLANNED',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  expires_at DATETIME(3) NOT NULL,
  claimed_at DATETIME(3) NULL,
  completed_at DATETIME(3) NULL,
  error VARCHAR(300) NULL,
  PRIMARY KEY (id),
  KEY idx_site_plan_run (run_id),
  KEY idx_site_plan_session (session_hash, created_at),
  KEY idx_site_plan_owner (owner_id, created_at),
  KEY idx_site_plan_status (status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
