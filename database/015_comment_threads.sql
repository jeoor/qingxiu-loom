-- Threaded comments: explicit root and depth alongside the existing parent_id chain.
ALTER TABLE work_comment
  ADD COLUMN root_id BIGINT UNSIGNED NULL AFTER parent_id,
  ADD COLUMN depth SMALLINT UNSIGNED NOT NULL DEFAULT 0 AFTER root_id,
  ADD KEY idx_comment_root (root_id, created_at);

UPDATE work_comment SET root_id=id, depth=0 WHERE parent_id IS NULL;
UPDATE work_comment c
JOIN work_comment p ON p.id=c.parent_id
SET c.root_id=COALESCE(p.root_id,p.id), c.depth=p.depth+1
WHERE c.parent_id IS NOT NULL;
