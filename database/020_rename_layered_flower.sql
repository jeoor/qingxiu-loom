-- Rename the layered-flower creation asset: the "sa" prefix in 017 was an accidental label artifact.
-- Idempotent; safe on existing databases and fresh installs (017 keeps its original checksum).
UPDATE pattern
SET name = '层瓣花卉局部'
WHERE asset_key = 'minhe-layered-flower'
  AND deleted_at IS NULL
  AND name <> '层瓣花卉局部';