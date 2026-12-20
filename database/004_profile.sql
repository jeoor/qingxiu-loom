-- Avatar/profile migration for existing qingxiu_dna databases.
-- Idempotent: 001_schema.sql already includes both columns, while databases created before the
-- profile feature do not. Add each column only when information_schema reports it missing.
-- MySQL 8.0.16+ does not support ADD COLUMN IF NOT EXISTS, so the ALTERs are prepared dynamically.
SET @db_name := DATABASE();
SET @sql := (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE app_user ADD COLUMN avatar_key VARCHAR(64) NULL AFTER display_name',
  'SET @qingxiu_noop := 1')
  FROM information_schema.columns
  WHERE table_schema = @db_name AND table_name = 'app_user' AND column_name = 'avatar_key');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql := (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE app_user ADD COLUMN avatar_updated_at DATETIME(3) NULL AFTER avatar_key',
  'SET @qingxiu_noop := 1')
  FROM information_schema.columns
  WHERE table_schema = @db_name AND table_name = 'app_user' AND column_name = 'avatar_updated_at');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
