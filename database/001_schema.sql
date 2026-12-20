-- Qingxiu DNA / MySQL 8.0.16+ (8.4 recommended).
-- Run in a NEW, selected database. No DROP / TRUNCATE or implicit demo accounts.
SET NAMES utf8mb4;
SET time_zone = '+00:00';

CREATE TABLE app_user (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  public_id CHAR(36) CHARACTER SET ascii NOT NULL UNIQUE,
  username VARCHAR(64) NULL UNIQUE,
  password_hash VARCHAR(255) NULL,
  display_name VARCHAR(80) NOT NULL,
  avatar_key VARCHAR(64) NULL,
  avatar_updated_at DATETIME(3) NULL,
  role ENUM('VISITOR','USER','ADMIN') NOT NULL DEFAULT 'VISITOR',
  status ENUM('ACTIVE','DISABLED') NOT NULL DEFAULT 'ACTIVE',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  deleted_at DATETIME(3) NULL,
  CONSTRAINT ck_user_credentials CHECK (role = 'VISITOR' OR password_hash IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE region (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  parent_id BIGINT UNSIGNED NULL,
  code VARCHAR(32) NOT NULL UNIQUE COMMENT 'Internal code; not an official administrative code',
  name VARCHAR(80) NOT NULL,
  CONSTRAINT fk_region_parent FOREIGN KEY (parent_id) REFERENCES region(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE data_source (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  title VARCHAR(200) NOT NULL,
  source_type ENUM('REAL','SIMULATED','AI_GENERATED') NOT NULL,
  source_url VARCHAR(1000) NULL,
  license_note VARCHAR(500) NOT NULL,
  retrieved_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE heritage_project (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  name VARCHAR(150) NOT NULL,
  category VARCHAR(60) NOT NULL,
  region_id BIGINT UNSIGNED NOT NULL,
  source_id BIGINT UNSIGNED NOT NULL,
  intro TEXT NOT NULL,
  source_type ENUM('REAL','SIMULATED','AI_GENERATED') NOT NULL,
  review_status ENUM('DRAFT','PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'DRAFT',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  deleted_at DATETIME(3) NULL,
  KEY idx_project_filter (region_id, category, review_status),
  FOREIGN KEY (region_id) REFERENCES region(id),
  FOREIGN KEY (source_id) REFERENCES data_source(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE media_resource (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  owner_id BIGINT UNSIGNED NULL,
  source_id BIGINT UNSIGNED NOT NULL,
  storage_key VARCHAR(255) NOT NULL UNIQUE,
  mime_type VARCHAR(80) NOT NULL,
  byte_size BIGINT UNSIGNED NOT NULL,
  sha256 CHAR(64) CHARACTER SET ascii NOT NULL,
  width INT UNSIGNED NOT NULL,
  height INT UNSIGNED NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT ck_media_size CHECK (byte_size > 0 AND width > 0 AND height > 0),
  KEY idx_media_owner (owner_id, created_at),
  FOREIGN KEY (owner_id) REFERENCES app_user(id),
  FOREIGN KEY (source_id) REFERENCES data_source(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE pattern (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  project_id BIGINT UNSIGNED NOT NULL,
  source_id BIGINT UNSIGNED NOT NULL,
  preview_media_id BIGINT UNSIGNED NULL,
  name VARCHAR(120) NOT NULL,
  category VARCHAR(60) NOT NULL,
  asset_key VARCHAR(64) NOT NULL COMMENT 'Controlled builtin asset ID, never arbitrary executable SVG',
  description TEXT NOT NULL,
  source_type ENUM('REAL','SIMULATED','AI_GENERATED') NOT NULL,
  review_status ENUM('DRAFT','PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'DRAFT',
  current_dna_id BIGINT UNSIGNED NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  deleted_at DATETIME(3) NULL,
  KEY idx_pattern_filter (category, review_status, id),
  KEY idx_pattern_project (project_id, id),
  FOREIGN KEY (project_id) REFERENCES heritage_project(id),
  FOREIGN KEY (source_id) REFERENCES data_source(id),
  FOREIGN KEY (preview_media_id) REFERENCES media_resource(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE pattern_dna (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  pattern_id BIGINT UNSIGNED NOT NULL,
  source_id BIGINT UNSIGNED NOT NULL,
  dna_version INT UNSIGNED NOT NULL,
  schema_version SMALLINT UNSIGNED NOT NULL DEFAULT 1,
  dna_json JSON NOT NULL,
  source_type ENUM('REAL','SIMULATED','AI_GENERATED') NOT NULL,
  review_status ENUM('DRAFT','PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'PENDING',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_dna_version (pattern_id, dna_version),
  UNIQUE KEY uk_dna_owner (pattern_id, id),
  FOREIGN KEY (pattern_id) REFERENCES pattern(id),
  FOREIGN KEY (source_id) REFERENCES data_source(id),
  CONSTRAINT ck_dna_object CHECK (JSON_TYPE(dna_json) = 'OBJECT' AND dna_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
ALTER TABLE pattern ADD CONSTRAINT fk_pattern_current_dna
  FOREIGN KEY (id, current_dna_id) REFERENCES pattern_dna(pattern_id, id);

CREATE TABLE tag (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  dimension ENUM('CATEGORY','ELEMENT','COLOR','COMPOSITION','MEANING','REGION') NOT NULL,
  value VARCHAR(100) NOT NULL,
  UNIQUE KEY uk_tag (dimension, value)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE dna_tag (
  dna_id BIGINT UNSIGNED NOT NULL,
  tag_id BIGINT UNSIGNED NOT NULL,
  weight DECIMAL(5,4) NULL,
  PRIMARY KEY (dna_id, tag_id),
  KEY idx_dna_tag_reverse (tag_id, dna_id),
  FOREIGN KEY (dna_id) REFERENCES pattern_dna(id),
  FOREIGN KEY (tag_id) REFERENCES tag(id),
  CONSTRAINT ck_tag_weight CHECK (weight IS NULL OR weight BETWEEN 0 AND 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE knowledge_relation (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  from_tag_id BIGINT UNSIGNED NOT NULL,
  to_tag_id BIGINT UNSIGNED NOT NULL,
  relation_type VARCHAR(40) NOT NULL,
  source_id BIGINT UNSIGNED NOT NULL,
  source_type ENUM('REAL','SIMULATED','AI_GENERATED') NOT NULL,
  review_status ENUM('DRAFT','PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'PENDING',
  UNIQUE KEY uk_relation (from_tag_id, to_tag_id, relation_type, source_id),
  KEY idx_relation_to (to_tag_id),
  FOREIGN KEY (from_tag_id) REFERENCES tag(id),
  FOREIGN KEY (to_tag_id) REFERENCES tag(id),
  FOREIGN KEY (source_id) REFERENCES data_source(id),
  CONSTRAINT ck_relation_nodes CHECK (from_tag_id <> to_tag_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE ai_task (
  id CHAR(36) CHARACTER SET ascii PRIMARY KEY,
  owner_id BIGINT UNSIGNED NOT NULL,
  pattern_id BIGINT UNSIGNED NULL,
  task_type ENUM('TEXT_EXPLAIN','CREATIVE_ADVICE','DEMO_ANALYSIS','VISION_ANALYSIS') NOT NULL,
  provider VARCHAR(40) NOT NULL,
  model VARCHAR(80) NULL,
  status ENUM('QUEUED','RUNNING','SUCCEEDED','FAILED','TIMED_OUT','CANCELLED') NOT NULL DEFAULT 'QUEUED',
  source_type ENUM('REAL','SIMULATED','AI_GENERATED') NOT NULL,
  input_json JSON NOT NULL,
  result_json JSON NULL,
  error_code VARCHAR(80) NULL,
  idempotency_key CHAR(36) CHARACTER SET ascii NOT NULL,
  retry_of_id CHAR(36) CHARACTER SET ascii NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at DATETIME(3) NULL,
  finished_at DATETIME(3) NULL,
  UNIQUE KEY uk_ai_idempotency (owner_id, idempotency_key),
  KEY idx_ai_queue (status, created_at),
  KEY idx_ai_owner (owner_id, created_at),
  FOREIGN KEY (owner_id) REFERENCES app_user(id),
  FOREIGN KEY (pattern_id) REFERENCES pattern(id),
  FOREIGN KEY (retry_of_id) REFERENCES ai_task(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE design_work (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  owner_id BIGINT UNSIGNED NOT NULL,
  pattern_id BIGINT UNSIGNED NULL,
  title VARCHAR(120) NOT NULL,
  design_json JSON NOT NULL,
  schema_version SMALLINT UNSIGNED NOT NULL DEFAULT 1,
  revision INT UNSIGNED NOT NULL DEFAULT 1,
  last_version_no INT UNSIGNED NOT NULL DEFAULT 0,
  visibility ENUM('PRIVATE','PUBLIC') NOT NULL DEFAULT 'PRIVATE',
  review_status ENUM('DRAFT','PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'DRAFT',
  source_type ENUM('REAL','SIMULATED','AI_GENERATED') NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  deleted_at DATETIME(3) NULL,
  KEY idx_work_owner (owner_id, deleted_at, updated_at),
  KEY idx_work_public (visibility, review_status, created_at),
  FOREIGN KEY (owner_id) REFERENCES app_user(id),
  FOREIGN KEY (pattern_id) REFERENCES pattern(id),
  CONSTRAINT ck_design_object CHECK (JSON_TYPE(design_json) = 'OBJECT' AND revision > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE work_version (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  work_id BIGINT UNSIGNED NOT NULL,
  version_no INT UNSIGNED NOT NULL,
  design_json JSON NOT NULL,
  schema_version SMALLINT UNSIGNED NOT NULL DEFAULT 1,
  note VARCHAR(200) NOT NULL,
  kind ENUM('SNAPSHOT','RESTORE') NOT NULL DEFAULT 'SNAPSHOT',
  restored_from_id BIGINT UNSIGNED NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_work_version (work_id, version_no),
  UNIQUE KEY uk_work_version_owner (work_id, id),
  FOREIGN KEY (work_id) REFERENCES design_work(id),
  CONSTRAINT fk_restore_same_work FOREIGN KEY (work_id, restored_from_id) REFERENCES work_version(work_id, id),
  CONSTRAINT ck_version_number CHECK (version_no > 0 AND JSON_TYPE(design_json) = 'OBJECT'),
  CONSTRAINT ck_version_restore CHECK ((kind = 'SNAPSHOT' AND restored_from_id IS NULL) OR (kind = 'RESTORE' AND restored_from_id IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE favorite (
  user_id BIGINT UNSIGNED NOT NULL,
  pattern_id BIGINT UNSIGNED NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id, pattern_id),
  KEY idx_favorite_pattern (pattern_id),
  FOREIGN KEY (user_id) REFERENCES app_user(id),
  FOREIGN KEY (pattern_id) REFERENCES pattern(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE work_like (
  user_id BIGINT UNSIGNED NOT NULL,
  work_id BIGINT UNSIGNED NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id, work_id),
  KEY idx_like_work (work_id),
  FOREIGN KEY (user_id) REFERENCES app_user(id),
  FOREIGN KEY (work_id) REFERENCES design_work(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE visit_event (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NULL,
  pattern_id BIGINT UNSIGNED NULL,
  region_id BIGINT UNSIGNED NULL,
  event_type ENUM('PAGE_VIEW','PATTERN_VIEW','AI_SUBMIT','WORK_SAVE','EXPORT') NOT NULL,
  source_type ENUM('REAL','SIMULATED','AI_GENERATED') NOT NULL,
  occurred_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_visit_time (source_type, occurred_at, event_type),
  KEY idx_visit_region (region_id, occurred_at),
  FOREIGN KEY (user_id) REFERENCES app_user(id),
  FOREIGN KEY (pattern_id) REFERENCES pattern(id),
  FOREIGN KEY (region_id) REFERENCES region(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE audit_log (
  id BIGINT UNSIGNED PRIMARY KEY AUTO_INCREMENT,
  actor_id BIGINT UNSIGNED NULL,
  request_id CHAR(36) CHARACTER SET ascii NOT NULL,
  action VARCHAR(60) NOT NULL,
  entity_type VARCHAR(60) NOT NULL,
  entity_id VARCHAR(80) NOT NULL,
  detail_json JSON NOT NULL COMMENT 'Sanitized metadata only; never credentials',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_audit_entity (entity_type, entity_id, created_at),
  KEY idx_audit_actor (actor_id, created_at),
  FOREIGN KEY (actor_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
