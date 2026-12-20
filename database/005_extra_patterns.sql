-- Four reviewed motifs added after the initial 23-pattern import.
-- Idempotent: safe to re-run against the demo database.
-- Portability fix (2026-12-20): resolve the project/source from existing data instead of hard-coding
-- project_id=1/source_id=1. When the database has no project/source yet (brand-new install) the four
-- pattern inserts are skipped safely; 017_all_creation_assets.sql then inserts these same four motifs
-- together with the rest of the 50 curated assets. On databases that already contain the curated
-- project (for example the production database), the resolved ids are the same ones as before.
SET @project_id := COALESCE(
  (SELECT project_id FROM pattern WHERE asset_key='minhe-pillow-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1),
  (SELECT id FROM heritage_project WHERE deleted_at IS NULL ORDER BY id LIMIT 1));
SET @source_id := COALESCE(
  (SELECT source_id FROM pattern WHERE asset_key='minhe-pillow-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1),
  (SELECT id FROM data_source WHERE source_type='REAL' ORDER BY id LIMIT 1),
  (SELECT id FROM data_source ORDER BY id LIMIT 1));
START TRANSACTION;
INSERT INTO pattern (project_id,source_id,preview_media_id,name,category,asset_key,description,source_type,review_status)
SELECT @project_id,@source_id,NULL,'花篮团花取样','花卉','minhe-basket-bouquet','从图33的现代花篮枕套中央取完整花篮花簇，保留白布底。不把整件枕套重复计为新纹样，也不推断花名。','REAL','APPROVED'
WHERE @project_id IS NOT NULL AND @source_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-basket-bouquet');
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,dna_json,source_type,review_status)
SELECT p.id,@source_id,1,CAST('{"category":"花卉（图像观察）","elements":["花篮","团花","蝶"],"colors":["洋红","朱红","叶绿","靛蓝"],"composition":["花篮式","不对称折枝"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}' AS JSON),'REAL','APPROVED'
FROM pattern p WHERE p.asset_key='minhe-basket-bouquet' AND NOT EXISTS (SELECT 1 FROM pattern_dna d WHERE d.pattern_id=p.id);
UPDATE pattern p SET current_dna_id=(SELECT d.id FROM pattern_dna d WHERE d.pattern_id=p.id ORDER BY d.id DESC LIMIT 1) WHERE p.asset_key='minhe-basket-bouquet';

INSERT INTO pattern (project_id,source_id,preview_media_id,name,category,asset_key,description,source_type,review_status)
SELECT @project_id,@source_id,NULL,'童帽黄花取样','花卉','minhe-hat-yellow-flower','从图47的六瓣结构儿童帽取一块完整黑色三角花片，保留盘金边、红地与黄色花朵。没有把整顶帽拆成六件新原物。','REAL','APPROVED'
WHERE @project_id IS NOT NULL AND @source_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-hat-yellow-flower');
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,dna_json,source_type,review_status)
SELECT p.id,@source_id,1,CAST('{"category":"花卉（图像观察）","elements":["五瓣花","盘金边","黑地彩绣"],"colors":["藤黄","朱红","松绿","藏青"],"composition":["三角开光","对称帽片"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}' AS JSON),'REAL','APPROVED'
FROM pattern p WHERE p.asset_key='minhe-hat-yellow-flower' AND NOT EXISTS (SELECT 1 FROM pattern_dna d WHERE d.pattern_id=p.id);
UPDATE pattern p SET current_dna_id=(SELECT d.id FROM pattern_dna d WHERE d.pattern_id=p.id ORDER BY d.id DESC LIMIT 1) WHERE p.asset_key='minhe-hat-yellow-flower';

INSERT INTO pattern (project_id,source_id,preview_media_id,name,category,asset_key,description,source_type,review_status)
SELECT @project_id,@source_id,NULL,'枕端折枝花卉','花卉','minhe-pillow-end-flower','从图58左侧枕端取完整折枝花卉与蝶纹，保留深色布地和白色边饰。右侧另一枕端不并入本项。','REAL','APPROVED'
WHERE @project_id IS NOT NULL AND @source_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-end-flower');
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,dna_json,source_type,review_status)
SELECT p.id,@source_id,1,CAST('{"category":"花卉（图像观察）","elements":["菊科花","蝶","折枝"],"colors":["洋红","翠绿","藏青","月白"],"composition":["两方连续枕端","中心折枝"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}' AS JSON),'REAL','APPROVED'
FROM pattern p WHERE p.asset_key='minhe-pillow-end-flower' AND NOT EXISTS (SELECT 1 FROM pattern_dna d WHERE d.pattern_id=p.id);
UPDATE pattern p SET current_dna_id=(SELECT d.id FROM pattern_dna d WHERE d.pattern_id=p.id ORDER BY d.id DESC LIMIT 1) WHERE p.asset_key='minhe-pillow-end-flower';

INSERT INTO pattern (project_id,source_id,preview_media_id,name,category,asset_key,description,source_type,review_status)
SELECT @project_id,@source_id,NULL,'枕端折枝花卉（右）','花卉','minhe-pillow-end-flower-right','从图58右侧枕端取完整折枝花卉与蝶纹，保留深色布地和白色边饰。左侧另一枕端不并入本项。','REAL','APPROVED'
WHERE @project_id IS NOT NULL AND @source_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-end-flower-right');
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,dna_json,source_type,review_status)
SELECT p.id,@source_id,1,CAST('{"category":"花卉（图像观察）","elements":["菊科花","蝶","折枝"],"colors":["洋红","翠绿","藏青","月白"],"composition":["两方连续枕端","中心折枝"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}' AS JSON),'REAL','APPROVED'
FROM pattern p WHERE p.asset_key='minhe-pillow-end-flower-right' AND NOT EXISTS (SELECT 1 FROM pattern_dna d WHERE d.pattern_id=p.id);
UPDATE pattern p SET current_dna_id=(SELECT d.id FROM pattern_dna d WHERE d.pattern_id=p.id ORDER BY d.id DESC LIMIT 1) WHERE p.asset_key='minhe-pillow-end-flower-right';
COMMIT;
