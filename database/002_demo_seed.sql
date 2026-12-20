-- Only run once in a freshly initialized DEMO database.
-- All heritage associations, pattern descriptions and DNA below are SIMULATED.
-- These are design samples, not certified intangible heritage records.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
START TRANSACTION;
INSERT INTO data_source (id,title,source_type,license_note) VALUES
 (1,'青绣 DNA 课程设计样例','SIMULATED','仅用于课程演示；分类、地域关联和寓意未经过文化资料审核');
INSERT INTO region (id,parent_id,code,name) VALUES (1,NULL,'QH','青海');
INSERT INTO region (id,parent_id,code,name) VALUES
 (2,1,'QH-XN','西宁'),(3,1,'QH-HD','海东'),(4,1,'QH-HN','海南'),(5,1,'QH-HB','海北'),
 (6,1,'QH-HX','海西'),(7,1,'QH-HL','黄南'),(8,1,'QH-GL','果洛'),(9,1,'QH-YS','玉树');
INSERT INTO heritage_project (id,name,category,region_id,source_id,intro,source_type,review_status) VALUES
 (1,'花间绣意 · 样例专题','花卉',3,1,'花卉构图练习的课程演示专题，不代表真实非遗项目认定。','SIMULATED','APPROVED'),
 (2,'秩序与回环 · 样例专题','几何',2,1,'几何阵列构图练习，地域关联仅作筛选演示。','SIMULATED','APPROVED'),
 (3,'叶与枝 · 样例专题','卷草',7,1,'枝叶与卷草图形练习，不作为文化史结论。','SIMULATED','APPROVED');
INSERT INTO pattern (id,project_id,source_id,name,category,asset_key,description,source_type,review_status) VALUES
 (1,1,1,'绽放 · 牡丹','花卉','peony','层叠花瓣与放射构图的数字创作样例。','SIMULATED','APPROVED'),
 (2,1,1,'清和 · 莲华','花卉','lotus','莲瓣形态与中心对称的数字创作样例。','SIMULATED','APPROVED'),
 (3,2,1,'回响 · 八角','几何','star','八角与环状排列的几何数字样例。','SIMULATED','APPROVED'),
 (4,3,1,'蔓生 · 卷草','卷草','vine','连续曲线与枝叶组合的数字创作样例。','SIMULATED','APPROVED'),
 (5,1,1,'相逢 · 团花','花卉','rosette','重复花瓣与团花结构的数字创作样例。','SIMULATED','APPROVED'),
 (6,2,1,'连山 · 菱格','几何','diamond','菱格与连续重复的几何数字样例。','SIMULATED','APPROVED');
INSERT INTO pattern_dna (id,pattern_id,source_id,dna_version,dna_json,source_type,review_status) VALUES
 (1,1,1,1,JSON_OBJECT('category','花卉','elements',JSON_ARRAY('牡丹','枝叶'),'colors',JSON_ARRAY('#BC5B43','#C7A46D','#447B7D'),'composition',JSON_ARRAY('中心对称'),'meaning',JSON_ARRAY('繁盛：创作联想，非文化认定'),'region','海东：演示关联'),'SIMULATED','APPROVED'),
 (2,2,1,1,JSON_OBJECT('category','花卉','elements',JSON_ARRAY('莲瓣'),'colors',JSON_ARRAY('#C7A46D','#E4D7BD'),'composition',JSON_ARRAY('放射对称'),'meaning',JSON_ARRAY('清和：创作联想'),'region','海东：演示关联'),'SIMULATED','APPROVED'),
 (3,3,1,1,JSON_OBJECT('category','几何','elements',JSON_ARRAY('八角'),'colors',JSON_ARRAY('#447B7D','#C7A46D'),'composition',JSON_ARRAY('径向阵列'),'meaning',JSON_ARRAY('秩序：创作联想'),'region','西宁：演示关联'),'SIMULATED','APPROVED'),
 (4,4,1,1,JSON_OBJECT('category','卷草','elements',JSON_ARRAY('卷草','枝叶'),'colors',JSON_ARRAY('#447B7D','#E4D7BD'),'composition',JSON_ARRAY('连续构图'),'meaning',JSON_ARRAY('生长：创作联想'),'region','黄南：演示关联'),'SIMULATED','APPROVED'),
 (5,5,1,1,JSON_OBJECT('category','花卉','elements',JSON_ARRAY('团花'),'colors',JSON_ARRAY('#BC5B43','#C7A46D'),'composition',JSON_ARRAY('中心对称'),'meaning',JSON_ARRAY('团聚：创作联想'),'region','海东：演示关联'),'SIMULATED','APPROVED'),
 (6,6,1,1,JSON_OBJECT('category','几何','elements',JSON_ARRAY('菱格'),'colors',JSON_ARRAY('#C7A46D','#447B7D'),'composition',JSON_ARRAY('网格阵列'),'meaning',JSON_ARRAY('连绵：创作联想'),'region','西宁：演示关联'),'SIMULATED','APPROVED');
UPDATE pattern SET current_dna_id=id WHERE id BETWEEN 1 AND 6;
INSERT INTO tag (id,dimension,value) VALUES
 (1,'CATEGORY','花卉'),(2,'ELEMENT','牡丹'),(3,'ELEMENT','枝叶'),(4,'COLOR','#BC5B43'),
 (5,'COMPOSITION','中心对称'),(6,'MEANING','繁盛：创作联想，非文化认定'),(7,'REGION','海东：演示关联');
INSERT INTO dna_tag (dna_id,tag_id) VALUES (1,1),(1,2),(1,3),(1,4),(1,5),(1,6),(1,7);
INSERT INTO knowledge_relation (from_tag_id,to_tag_id,relation_type,source_id,source_type,review_status) VALUES
 (2,1,'属于',1,'SIMULATED','APPROVED'),(2,6,'创作联想',1,'SIMULATED','APPROVED'),(2,3,'组合',1,'SIMULATED','APPROVED');
COMMIT;
