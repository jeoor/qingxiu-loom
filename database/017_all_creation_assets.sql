-- 017: ensure all 50 creation assets are present as approved DB patterns.
-- Idempotent: inserts only missing asset_key rows and fills missing DNA/current_dna_id.
-- The 34 formerly workbench-only AI extraction assets are included at the user's direction
-- (2026-12-18); they are current AI extraction redraws, not newly invented historical originals.
-- Portability fix (2026-12-20): on a brand-new database there is no pattern yet to inherit the
-- project/source from, so this header resolves the curated AHP 36 source and 民和土族传统刺绣 project
-- and creates them if missing (same provenance rows as the curated import). On databases that already
-- contain minhe-pillow-flower the resolved ids are reused unchanged and no extra rows are created.
SET NAMES utf8mb4;
SET @project_id := (SELECT project_id FROM pattern WHERE asset_key='minhe-pillow-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
SET @source_id := (SELECT source_id FROM pattern WHERE asset_key='minhe-pillow-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);

-- Curated source: AHP 36 "Mangghuer Embroidery: A Vanishing Tradition" (2015).
INSERT INTO data_source (title, source_type, source_url, license_note, retrieved_at)
SELECT 'Mangghuer Embroidery: A Vanishing Tradition（2015）','REAL',
       'https://archive.org/download/AHP36MappingTheMonguor/AHP36Mapping%20the%20Monguor.pdf#page=199',
       'CC BY-NC 3.0，署名、非商业使用；图片经裁取和颜色背景分离；不代表作者认可本站设计。',
       '2026-12-07 00:00:00'
FROM DUAL
WHERE @source_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM data_source WHERE title='Mangghuer Embroidery: A Vanishing Tradition（2015）');
SET @source_id := COALESCE(@source_id, (SELECT id FROM data_source WHERE title='Mangghuer Embroidery: A Vanishing Tradition（2015）' ORDER BY id LIMIT 1));

INSERT INTO region (parent_id, code, name)
SELECT NULL, 'QH', '青海' FROM DUAL
WHERE @project_id IS NULL AND NOT EXISTS (SELECT 1 FROM region WHERE code='QH');
SET @region_qh := (SELECT id FROM region WHERE code='QH' ORDER BY id LIMIT 1);

INSERT INTO region (parent_id, code, name)
SELECT @region_qh, 'QH-MH-FIELD', '青海·民和（文献田野范围）' FROM DUAL
WHERE @project_id IS NULL AND @region_qh IS NOT NULL AND NOT EXISTS (SELECT 1 FROM region WHERE code='QH-MH-FIELD');
SET @region_minhe := (SELECT id FROM region WHERE code='QH-MH-FIELD' ORDER BY id LIMIT 1);

INSERT INTO heritage_project (name, category, region_id, source_id, intro, source_type, review_status)
SELECT '民和土族传统刺绣','刺绣',@region_minhe,@source_id,
       'Aila Pullinen 2015 AHP 36 民和土族刺绣研究图版；用于课程展示，不代表传承人认证。','REAL','APPROVED'
FROM DUAL
WHERE @project_id IS NULL AND @region_minhe IS NOT NULL AND @source_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM heritage_project WHERE name='民和土族传统刺绣' AND deleted_at IS NULL);
SET @project_id := COALESCE(@project_id, (SELECT id FROM heritage_project WHERE name='民和土族传统刺绣' AND deleted_at IS NULL ORDER BY id LIMIT 1));
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'枕端花卉局部','花卉','minhe-pillow-flower','从研究图32的花蝶枕端照片裁取。图注记为蒲巴村、作者收藏。编辑素材与研究原图同时保留，不把该局部自动命名为五瓣梅或其他传统名称。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pillow-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":["花卉"],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'菱格鞋垫取样','几何','minhe-insole-diamonds','从研究图28的六只十字绣鞋垫照片中，取左起第二只的菱格局部。图注记朱家村、作者收藏；只记录可见组织与配色。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-insole-diamonds' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-insole-diamonds' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何（图像观察）","elements":["菱格","十字绣"],"colors":["湖蓝","深红","米白"],"composition":["交错菱格"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'十字花鞋垫取样','几何','minhe-insole-cross','从研究图28的六只十字绣鞋垫照片中，取左起第四只的十字花局部。图注记朱家村、作者收藏；不推断该组合的名称或寓意。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-insole-cross' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-insole-cross' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何（图像观察）","elements":["十字花","十字绣"],"colors":["深绿","湖蓝","紫红"],"composition":["四方连续"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'粉格鞋垫取样','几何','minhe-insole-pink-grid','从研究图28的六只十字绣鞋垫照片中，取左起第五只的粉色细格局部。图注记朱家村、作者收藏；只记录可见的细密格纹。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-insole-pink-grid' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-insole-pink-grid' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何（图像观察）","elements":["细格纹","十字绣"],"colors":["粉色","墨绿"],"composition":["细密满铺"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'圆花格鞋垫取样','几何','minhe-insole-roundels','从研究图28的六只十字绣鞋垫照片中，取左起第六只的圆花格局部。图注记朱家村、作者收藏；名称描述可见的圆形单元。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-insole-roundels' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-insole-roundels' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何（图像观察）","elements":["圆花","十字绣"],"colors":["橘红","靛蓝","米白"],"composition":["圆形单元重复"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'孔雀莲花绣片','鸟兽','minhe-pocket-peacock-lotus','从研究图37的无袖褂口袋绣片取样，取上方右侧的孔雀与莲花局部。只记录实物照片中可见的孔雀、花叶与针脚关系。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pocket-peacock-lotus' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pocket-peacock-lotus' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"鸟兽（图像观察）","elements":["孔雀","莲花"],"colors":["洋红","翠绿","橙黄"],"composition":["主体偏中","枝蔓穿插"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'蝴蝶牡丹绣片','花蝶','minhe-pocket-butterfly-peony','从研究图37的口袋绣片取样，取下方左二的蝴蝶与牡丹局部。图注把该小片描述为蝴蝶与牡丹；单看图像不追加品种或寓意判断。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pocket-butterfly-peony' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pocket-butterfly-peony' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花蝶（图像观察）","elements":["蝴蝶","牡丹"],"colors":["洋红","橙黄","翠绿"],"composition":["蝶花相对"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'蝴蝶莲花绣片','花蝶','minhe-pocket-butterfly-lotus','从研究图37的口袋绣片取样，取下方左三的蝴蝶与莲花局部。图注把该小片描述为蝴蝶与莲花；只记录可见对象与配色。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pocket-butterfly-lotus' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pocket-butterfly-lotus' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花蝶（图像观察）","elements":["蝴蝶","莲花"],"colors":["洋红","橙红","翠绿"],"composition":["蝶花相对"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'凤凰金鱼绣片','鸟兽','minhe-vest-phoenix-fish','从研究图38的未完成无袖褂口袋局部取样，保留凤凰、金鱼与花蝶。图注说明该口袋为 K. Stuart 收藏、尚未完成；图版原尺寸较小，仅作研究取样。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-vest-phoenix-fish' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-vest-phoenix-fish' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"鸟兽（图像观察）","elements":["凤凰","金鱼","花卉","蝶形"],"colors":["洋红","橙黄","翠绿","湖蓝"],"composition":["上下分层"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'围腰牡丹团花','花卉','minhe-apron-peony-medallion','从研究图16的围腰可拆口袋取样，取中央牡丹团花。图注说明口袋以 sa 技法绣牡丹、蝴蝶、桃、石榴与佛手等吉祥题材；名称只描述可见花形，不认定品种或寓意。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-apron-peony-medallion' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-apron-peony-medallion' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":["牡丹","团花"],"colors":["洋红","翠绿","金黄"],"composition":["中心团花","枝蔓对称"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'黑地对称团花绣片','花卉','minhe-wallet-symmetrical-floral','从研究图44的旧三折钱包取样，取中折黑地对称团花。图注说明钱包由李保寿制作，含两面牡丹与中央石榴；名称只描述可见对称花形。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-wallet-symmetrical-floral' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-wallet-symmetrical-floral' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":["团花","石榴"],"colors":["洋红","翠绿","米白"],"composition":["左右对称"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'灰地折枝花绣片','花卉','minhe-wallet-grey-floral','从同一件三折钱包的上折取样，保留灰地折枝花与果。矩形取样含灰布底与磨损边缘；不是完整钱包展开图。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-wallet-grey-floral' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-wallet-grey-floral' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":["折枝花","果实"],"colors":["灰","洋红","翠绿","橙黄"],"composition":["折枝横向"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'花篮团花取样','花卉','minhe-basket-bouquet','从图33的现代花篮枕套中央取完整花篮花簇，保留白布底。不把整件枕套重复计为新纹样，也不推断花名。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-basket-bouquet' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-basket-bouquet' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":["花篮","团花","蝶"],"colors":["洋红","朱红","叶绿","靛蓝"],"composition":["花篮式","不对称折枝"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'童帽黄花取样','花卉','minhe-hat-yellow-flower','从图47的六瓣结构儿童帽取一块完整黑色三角花片，保留盘金边、红地与黄色花朵。没有把整顶帽拆成六件新原物。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-hat-yellow-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-hat-yellow-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":["五瓣花","盘金边","黑地彩绣"],"colors":["藤黄","朱红","松绿","藏青"],"composition":["三角开光","对称帽片"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'枕端折枝花卉','花卉','minhe-pillow-end-flower','从图58左侧枕端取完整折枝花卉与蝶纹，保留深色布地和白色边饰。右侧另一枕端不并入本项。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-end-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pillow-end-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":["菊科花","蝶","折枝"],"colors":["洋红","翠绿","藏青","月白"],"composition":["两方连续枕端","中心折枝"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'枕端折枝花卉（右）','花卉','minhe-pillow-end-flower-right','从图58右侧枕端取完整折枝花卉与蝶纹，保留深色布地和白色边饰。左侧另一枕端不并入本项。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-end-flower-right' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pillow-end-flower-right' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":["菊科花","蝶","折枝"],"colors":["洋红","翠绿","藏青","月白"],"composition":["两方连续枕端","中心折枝"],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'针垫梅花绣枝','花卉','minhe-pincushion-plum-spray','仅左上红色针垫上的整组粉白梅花、黄色花心、绿色枝叶及蓝色小鸟形绣线；去掉红底、黑包边、挂绳、右侧针垫、针和流苏。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pincushion-plum-spray' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pincushion-plum-spray' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'护踝结形蝶纹','几何与蝶形','minhe-ankle-knot-butterfly','上方护踝左侧蓝色区域内完整黑线结形与蝶形图案，不提取蓝布、黑包边或其他三个相似图案。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-ankle-knot-butterfly' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-ankle-knot-butterfly' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何与蝶形（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'后跟片粉花折枝','花卉','minhe-heel-twin-pink-flowers','左上后跟片的完整两朵粉红花、花苞、叶片与浅色连接枝条；去掉黑布和后跟片形状。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-heel-twin-pink-flowers' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-heel-twin-pink-flowers' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'后跟片橙粉双花','花卉','minhe-heel-orange-pink-pair','右上后跟片完整橙花与粉花及花苞、叶和细枝，不含红边或黑布。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-heel-orange-pink-pair' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-heel-orange-pink-pair' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'鞋垫粉花双枝','花卉','minhe-duoke-pink-pair','最右鞋垫上半部两朵粉花、直接相连的绿色叶片与完整上方花苞；不含黄色绣底或下部紫色花簇。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-duoke-pink-pair' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-duoke-pink-pair' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'鞋垫杯形粉花','花卉','minhe-duoke-cup-flower','左起第二只鞋垫最上方完整粉红杯形花头及蓝色花萼，取花头，不含绿色地绣、叶片或其他花头。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-duoke-cup-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-duoke-cup-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'鞋垫橙线蝶形绣纹','蝶形','minhe-sa-orange-butterfly','左侧鞋垫中上部完整橙线蝶形大纹样，仅保留轮廓、内部彩线和点饰，不含枝叶、布底、上方小蝶或下方鸟形。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-sa-orange-butterfly' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-sa-orange-butterfly' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"蝶形（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'枕套粉花蝶枝','花蝶','minhe-pillow-duoke-plum-butterfly','左半部完整粉红花枝与左侧彩蝶、底部绿色叶形绣线；不含右半花枝、白底或枕套褶边。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-duoke-plum-butterfly' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pillow-duoke-plum-butterfly' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花蝶（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'围腰中心层瓣团花','团花','minhe-apron-round-floral','下方围腰口袋中央完整圆形层瓣大花，仅花头与瓣间原有绿色细节，不含外围小花、红地、边框或布底。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-apron-round-floral' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-apron-round-floral' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"团花（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'头饰粉红花形','花卉','minhe-head-ornament-pink-flower','头饰左半部靠中间的一朵完整粉红花头与黄色花心；不含布带、珠穗、金属装饰、叶和相邻纹样。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-head-ornament-pink-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-head-ornament-pink-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'钱包水仙花枝','花卉','minhe-wallet-narcissus-spray','最上方红地面板内完整水仙花枝：两朵黄橙花、绿叶、花苞与枝条；不含红底、钱包形状或缝边。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-wallet-narcissus-spray' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-wallet-narcissus-spray' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'鞋垫红花折枝','花卉','minhe-duoke-red-floral-spray','最左鞋垫上半部完整红花、上方小花与相连绿叶、枝条；不含黄色地、下方蓝紫花簇与白边。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-duoke-red-floral-spray' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-duoke-red-floral-spray' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'鞋垫蓝紫花簇','花卉形态','minhe-duoke-blue-flower-cluster','最左鞋垫下半部完整蓝紫花簇、原有小花苞和绿色连接枝叶；名称为视觉描述，不认证花种。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-duoke-blue-flower-cluster' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-duoke-blue-flower-cluster' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉形态（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'鞋垫彩色鸟形绣纹','鸟形','minhe-sa-bird-curve','左侧鞋垫下半部完整彩色鸟形及弯曲尾羽，不含上方蝶纹、外部枝叶、黑布或鞋垫缝边；鸟种不确定。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-sa-bird-curve' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-sa-bird-curve' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"鸟形（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'枕套黄边花蝶枝','花蝶','minhe-pillow-yellow-edge-blossom','右半完整黄边粉红花枝、右侧彩蝶和基部绿叶形绣线；不含左半粉花枝、白布或枕套形状。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-yellow-edge-blossom' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pillow-yellow-edge-blossom' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花蝶（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'钱包金彩蝶形花枝','花蝶与物形','minhe-wallet-gold-butterfly-spray','钱包中间黑地面板内完整金彩蝶形与物形花枝、小花苞及叶片，不含黑布、面板边线或钱包；具体物形依原图保留。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-wallet-gold-butterfly-spray' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-wallet-gold-butterfly-spray' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花蝶与物形（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'钱包猫与水仙绣纹','鸟兽与花卉','minhe-wallet-cat-narcissus','最下红地面板内完整黑白猫形、水仙状黄橙花及相连绿叶枝条，去掉红布、边框与钱包形状。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-wallet-cat-narcissus' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-wallet-cat-narcissus' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"鸟兽与花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'节庆腰带红花蝶纹','花蝶','minhe-sash-red-flower-butterfly','左侧腰带端部下方面板完整红花、浅蓝蝶、花苞绿叶和原有蓝色卷线；不含白腰带、黑底或上下边带。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-sash-red-flower-butterfly' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-sash-red-flower-butterfly' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花蝶（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'节庆腰带粉花蝶纹','花蝶','minhe-sash-pink-flower-butterfly','右侧腰带端部下方面板完整粉花、橙黄蝶、花苞和相连绿叶枝条，不含白腰带、黑底或边带。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-sash-pink-flower-butterfly' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-sash-pink-flower-butterfly' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花蝶（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'枕套双人花瓶绣景','人物与花卉','minhe-duoke-vase-attendants','取枕套中央完整绣景：左侧粉衣人物、中央花瓶与莲状花枝及底座、右侧蓝黑衣人物；不保留白布枕套、荷叶边、摄影背景。只据图注记录为礼俗用枕套，不推定人物身份或寓意。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-duoke-vase-attendants' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-duoke-vase-attendants' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"人物与花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'绣鞋紫花黄叶折枝','花卉','minhe-shoe-purple-flower-spray','仅取照片右上方正置绣鞋朝向镜头的外侧紫花、紫色小苞、黄褐色叶与连接枝；不含鞋口其他花卉、红带、白色包边、鞋底、鞋体或左下反置鞋。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-shoe-purple-flower-spray' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-shoe-purple-flower-spray' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'圆形托枕端面粉花','花卉','minhe-chin-rest-pink-flower','仅取左侧圆形端面中央的完整粉红花头及其原有绿色花心细节；不取被圆形边缘截断的枝叶、紫色长枝、白布、红包边、托枕外形或右侧花头。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-chin-rest-pink-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-chin-rest-pink-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'绣鞋浅粉花叶纹','花卉','minhe-bound-shoe-pale-flower','仅取照片左下绣鞋鞋头上的浅粉色完整花卉与直接相连的绿色小叶、黄色花心；不取鞋口蓝带、周边彩色弧线、白色鞋底、系带、鞋体及右侧鞋。保留原有透视形状，不补不可见部分。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-bound-shoe-pale-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-bound-shoe-pale-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'sa层瓣花卉','花卉','minhe-layered-flower','完整图版下半部的大型粉红/米黄层瓣花头，保留原有非对称层瓣，不含周围枝叶与其他花朵。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-layered-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-layered-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'枕端彩蝶','蝶形','minhe-pillow-butterfly','红色面板右上方完整彩蝶，包括左下翼、斑纹、触须与附属绣线，不含花枝或边框。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-butterfly' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pillow-butterfly' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"蝶形（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'海棠猫刺绣组合','鸟兽与花卉','minhe-pocket-begonia-cat','下排最右面板完整海棠与橙色猫形及完整相连枝叶，不含黑底、金色分隔缝或邻片。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pocket-begonia-cat' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pocket-begonia-cat' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"鸟兽与花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'佛手石榴刺绣组合','果实','minhe-pocket-fruits','下排最左面板内完整可见的佛手与石榴及其枝叶；严格沿可见绣线提取，不补出缝边遮住的线头。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pocket-fruits' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pocket-fruits' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"果实（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'凤凰牡丹刺绣组合','鸟兽与花卉','minhe-pocket-phoenix-flower','上排左片完整凤凰、层瓣牡丹、蝶形与附属花叶枝条，保留完整尾羽；不含黑底和口袋缝边。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pocket-phoenix-flower' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pocket-phoenix-flower' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"鸟兽与花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'枕端鹤蝶花卉刺绣','鸟兽与花卉','minhe-pillow-crane-butterfly','红色方补内的完整鹤蝶花卉场景，含原图可见的鹤脚趾；去掉布底、边饰和枕头外形。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-pillow-crane-butterfly' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-pillow-crane-butterfly' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"鸟兽与花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'衣领中心彩线团花','花卉','minhe-collar-floral-band','衣领中央完整的粉/黄/紫/绿色团花及直接相连的完整小叶，不含两侧独立花蝶、黄布、包边或衣服。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-collar-floral-band' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-collar-floral-band' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"花卉（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'十字绣心形单元','几何与心形','minhe-cross-heart','画面上半部右侧完整心形重复单元，含原有白色轮廓、粉红渐层、深色中心与可见交叉针脚，不含周围绿地和邻接花格。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-cross-heart' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-cross-heart' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何与心形（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'竹片针法黄色阶梯单元','几何针脚','minhe-bamboo-bands','中部黄色叠阶单元（约原图x340–410、y435–505），仅取这一完整绣线单元，不把连续绣带当作缺失的独立花形。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-bamboo-bands' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-bamboo-bands' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何针脚（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'红蓝白十字绣重复单元','几何针脚','minhe-insole-red-lattice','左起第一只鞋垫中段一周期完整红蓝白格纹，作为重复单元记录，不声称是完整鞋垫或独立传统图式。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-insole-red-lattice' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-insole-red-lattice' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何针脚（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
INSERT INTO pattern (project_id,source_id,name,category,asset_key,description,source_type,review_status) SELECT @project_id,@source_id,'阶梯十字绣重复单元','几何针脚','minhe-insole-stepped','左起第三只鞋垫中段完整阶梯十字绣重复单元，保留白色阶梯线及原有红、绿、紫交叉针脚；不含鞋垫边缘或人为补边。','REAL','APPROVED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM pattern WHERE asset_key='minhe-insole-stepped' AND deleted_at IS NULL) LIMIT 1;
SET @pid := (SELECT id FROM pattern WHERE asset_key='minhe-insole-stepped' AND deleted_at IS NULL ORDER BY id LIMIT 1);
INSERT INTO pattern_dna (pattern_id,source_id,dna_version,schema_version,dna_json,source_type,review_status) SELECT @pid,@source_id,1,1,'{"category":"几何针脚（图像观察）","elements":[],"colors":[],"composition":[],"meaning":[],"region":"民和；不是从图像推断的原产地认证"}','REAL','APPROVED' WHERE @pid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pattern_dna WHERE pattern_id=@pid) LIMIT 1;
SET @dnaid := (SELECT id FROM pattern_dna WHERE pattern_id=@pid ORDER BY id LIMIT 1);
UPDATE pattern SET current_dna_id=@dnaid WHERE id=@pid AND current_dna_id IS NULL AND @dnaid IS NOT NULL;
-- Promote the historical pending rows (the 11 reassessment assets) and ensure all 50 are approved.
UPDATE pattern SET review_status='APPROVED', source_type='REAL' WHERE deleted_at IS NULL AND asset_key IN ('minhe-pillow-flower','minhe-insole-diamonds','minhe-insole-cross','minhe-insole-pink-grid','minhe-insole-roundels','minhe-pocket-peacock-lotus','minhe-pocket-butterfly-peony','minhe-pocket-butterfly-lotus','minhe-vest-phoenix-fish','minhe-apron-peony-medallion','minhe-wallet-symmetrical-floral','minhe-wallet-grey-floral','minhe-basket-bouquet','minhe-hat-yellow-flower','minhe-pillow-end-flower','minhe-pillow-end-flower-right','minhe-pincushion-plum-spray','minhe-ankle-knot-butterfly','minhe-heel-twin-pink-flowers','minhe-heel-orange-pink-pair','minhe-duoke-pink-pair','minhe-duoke-cup-flower','minhe-sa-orange-butterfly','minhe-pillow-duoke-plum-butterfly','minhe-apron-round-floral','minhe-head-ornament-pink-flower','minhe-wallet-narcissus-spray','minhe-duoke-red-floral-spray','minhe-duoke-blue-flower-cluster','minhe-sa-bird-curve','minhe-pillow-yellow-edge-blossom','minhe-wallet-gold-butterfly-spray','minhe-wallet-cat-narcissus','minhe-sash-red-flower-butterfly','minhe-sash-pink-flower-butterfly','minhe-duoke-vase-attendants','minhe-shoe-purple-flower-spray','minhe-chin-rest-pink-flower','minhe-bound-shoe-pale-flower','minhe-layered-flower','minhe-pillow-butterfly','minhe-pocket-begonia-cat','minhe-pocket-fruits','minhe-pocket-phoenix-flower','minhe-pillow-crane-butterfly','minhe-collar-floral-band','minhe-cross-heart','minhe-bamboo-bands','minhe-insole-red-lattice','minhe-insole-stepped');
SELECT COUNT(*) AS approved_patterns FROM pattern WHERE deleted_at IS NULL AND review_status='APPROVED';
