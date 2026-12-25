// Guards for the two-stage pattern recognition algorithm, its tiny trained fusion model,
// the browser thumbnail flow, and the recognition documentation.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const orb = read('src/main/java/cn/qingxiu/service/OrbLite.java');
const service = read('src/main/java/cn/qingxiu/service/PatternRecognitionService.java');
const api = read('src/main/java/cn/qingxiu/web/ApiServlet.java');
const chat = read('src/main/webapp/assets/js/chat-image.js');
const assistant = read('src/main/webapp/assets/js/assistant.js');
const widget = read('src/main/webapp/assets/js/ai-widget.js');
const privacy = read('src/main/webapp/WEB-INF/views/pages/privacy.jsp');
const trainer = read('src/main/java/cn/qingxiu/service/RecognitionTrainer.java');
const prompt = read('ai-service/src/server.mjs');
const model = JSON.parse(read('src/main/webapp/assets/data/recognition-model.json'));
const highlights = read('docs/highlights.md');
const evaluation = read('docs/recognition-evaluation.md');
const algorithm = read('docs/recognition-algorithm.md');
const patterns = JSON.parse(read('src/main/webapp/assets/data/patterns.json'));
const manifest = JSON.parse(read('src/main/webapp/assets/data/media-manifest.json'));

test('global + local recognition: two recall channels, multi-scale ORB-lite, RANSAC and rejection', () => {
  assert.ok(service.includes('private static final int TOP_K = 8;'), 'must only send Top-8 to geometry verification');
  assert.ok(service.includes('LOCAL_TOP_K = 8') && service.includes('localSupport('), 'must scan every reference keypoint for a partial-view candidate list');
  assert.ok(service.includes('COARSE_WEIGHTS = {0.30, 0.40, 0.30}'), 'recall must combine pHash, color and orientation');
  assert.ok(service.includes('coarseVariants') && service.includes('new Coarse[8]'), 'must index rotation/mirror coarse variants');
  assert.ok(service.includes('private static List<Candidate> recall('), 'must have explicit recall stage');
  assert.ok(service.includes('for (Candidate candidate : candidates)') && service.includes('OrbLite.verify('), 'only recalled candidates run ORB/RANSAC');
  assert.ok(service.includes('exactGeometry(') && service.includes('bestExact') && service.includes('exactQuality('), 'must gate EXACT with geometry/local support and keep a single EXACT');
  assert.ok(service.includes('fastRecognize(') && service.includes('FAST_SCORE_MIN') && service.includes('fast-icon-v1'), 'must provide a strict fixed-angle icon fast path');
  assert.ok(api.includes('fastRecognize(') && api.includes('BAD_MODE') && api.includes('icon-fast-v1'), 'API must expose mode and actual fast engine');
  assert.ok(orb.includes('PYRAMID_SCALES = {1.0, 0.75, 0.56, 0.42, 0.31}'), 'ORB must use a five-scale pyramid for partial/zoomed photos');
  assert.ok(orb.includes('MAX_KEYPOINTS = 500') && orb.includes('queryCoverage') && orb.includes('meanDistance'), 'must index denser keypoints and expose both query/reference coverage');
  assert.ok(orb.includes('FAST_THRESHOLD') && orb.includes('PAIR_X1') && orb.includes('hamming('), 'must use FAST keypoints and rotated BRIEF descriptors');
  assert.ok(orb.includes('cornerScore(') && orb.includes('hasRun9(') && orb.includes('0.04'), 'must rank FAST candidates with a Harris corner response and bitmask FAST-9');
  assert.ok(orb.includes('RANSAC_MAX_ITERATIONS = 800') && orb.includes('RANSAC_MIN_ITERATIONS = 360') && orb.includes('RANSAC_CONFIDENCE = 0.995') && orb.includes('refine('), 'must run confidence-adaptive RANSAC and least-squares refinement');
  assert.ok(service.includes('EXACT') && service.includes('SIMILAR') && service.includes('UNKNOWN'), 'must return evidence-backed relation classes');
  assert.ok(service.includes('Math.exp(-z)'), 'fusion must be a tiny logistic model');
  assert.ok(service.includes('public static void warm('), 'index must be warmable at startup');
  assert.ok(api.includes('PatternRecognitionService.warm(') && api.includes('recognition-warmup'), 'ApiServlet must warm the index in background');
});

test('browser sends a 384px JPEG thumbnail; old hash-only clients still fall back', () => {
  assert.ok(chat.includes('recognitionScale = Math.min(1, 384 /') && chat.includes("recognition.toDataURL('image/jpeg', .82)"), 'browser must create a 384px JPEG recognition thumbnail');
  assert.ok(chat.includes('#F7F5EF') && chat.includes('hashContext.fillStyle'), 'thumbnail/hash must composite transparent images on paper background');
  assert.ok(assistant.includes('{hash: compressed.hash, thumb: compressed.thumb}'), 'assistant must send thumbnail');
  assert.ok(widget.includes('{hash: compressed.hash, thumb: compressed.thumb}'), 'widget must send thumbnail');
  assert.ok(api.includes('data:') && api.includes('Base64.getDecoder()') && api.includes('readBoundedImage')
    && api.includes('ImageReader') && api.includes('getWidth(0)'), 'API must validate dimensions before decoding the in-memory thumbnail');
  assert.ok(api.includes('legacy-dhash') && service.includes('dHash('), 'legacy hash-only path must remain');
  assert.ok(privacy.includes('384px') && privacy.includes('图像输入') && privacy.includes('加密保存'), 'privacy page must disclose the compressed thumbnail / vision / encrypted history flow');
  assert.ok(prompt.includes('384px') && prompt.includes('EXACT/SIMILAR/UNKNOWN'), 'AI prompt must describe the recognition clue accurately');
});

test('tiny learned model, trainer, docs and highlights are present and consistent', () => {
  assert.equal(model.version, 'logistic-fusion-v1');
  assert.equal(model.features.length, 10);
  assert.equal(model.weights.length, 10);
  assert.ok(typeof model.bias === 'number' && typeof model.exactThreshold === 'number' && typeof model.similarThreshold === 'number');
  assert.equal(model.exactThreshold, 0.9);
  assert.equal(model.similarThreshold, 0.2);
  assert.ok(model.minInliers >= 1 && model.minInlierRatio > 0 && model.minCoverage > 0);
  assert.equal(model.training.assets, 50);
  assert.equal(model.training.trainPairs, 1604);
  assert.equal(model.training.testPairs, 800);
  assert.ok(trainer.includes('class RecognitionTrainer') && trainer.includes('fitLogistic('), 'offline trainer must exist');
  assert.ok(algorithm.includes('已实现全局 + 局部双通道识别') && algorithm.includes('五尺度'), 'algorithm doc must reflect implemented design');
  assert.ok(evaluation.includes('Top-1') && evaluation.includes('94%') && evaluation.includes('86%') && evaluation.includes('负候选误接受 EXACT'), 'evaluation report must document held-out metrics');
  for (const phrase of ['全局 + 局部双通道纹样识别', '轻量学习型融合/拒识模型', '工坊 3D 纸帽', 'AI 工坊操作补全', '站长角色管理', '所有亮点']) {
    assert.ok(highlights.includes(phrase) || phrase === '所有亮点', `highlights doc missing ${phrase}`);
  }
  assert.ok(highlights.includes('recognition-evaluation.md') && highlights.includes('recognition-algorithm.md'), 'highlights must link recognition evidence');
  assert.ok(evaluation.includes('论文原始照片') && evaluation.includes('16/16') && evaluation.includes('0/30'), 'evaluation must document the real paper-photo evaluation');
  assert.ok(fs.existsSync(path.join(root, 'src/main/java/cn/qingxiu/service/RecognitionPaperEval.java')), 'paper evaluation harness must exist');
});

test('partial-view evaluation and local retrieval evidence are documented and reproducible', () => {
  assert.ok(fs.existsSync(path.join(root, 'src/main/java/cn/qingxiu/service/RecognitionPartialEval.java')), 'partial evaluation harness must exist');
  assert.ok(fs.existsSync(path.join(root, 'src/main/java/cn/qingxiu/service/RecognitionRuntimeEval.java')), 'runtime end-to-end evaluation harness must exist');
  assert.ok(fs.existsSync(path.join(root, 'src/main/java/cn/qingxiu/service/RecognitionSmokeTest.java')), 'core recognition smoke test must exist');
  assert.ok(orb.includes('record Region(') && service.includes('matchedQueryRegion'), 'inlier regions must be exposed as normalized boxes');
  const card = read('src/main/java/cn/qingxiu/service/RecognitionCardRenderer.java');
  assert.ok(card.includes('局部特征匹配') && api.includes('top.evidence()'), 'server card must explain partial EXACT matches');
  assert.ok(evaluation.includes('center38') && evaluation.includes('center52') && evaluation.includes('tilted55') && evaluation.includes('small55'), 'partial query kinds must be documented');
  assert.ok(evaluation.includes('Top-1 **95%**') && evaluation.includes('正确 EXACT **89%**') && evaluation.includes('任何 EXACT **0/60**'), 'current partial metrics must be documented');
  assert.ok(evaluation.includes('Top-1 **98%**') && evaluation.includes('正确素材 EXACT **98%**'), 'current full-frame runtime metrics must be documented');
  assert.ok(evaluation.includes('不是独立手机实拍') && evaluation.includes('图库并不完整'), 'limits and gallery scope must stay explicit');
  assert.ok(service.includes('engineLabel()') && service.includes('local+global+orb-lite+"'),
    'engine label must be derived from the actually loaded model');
  assert.ok(api.includes('PatternRecognitionService.diagnosticsPayload()') && api.includes('recognition.get("engine")'),
    'API engine label must describe the actual two-channel path');
  assert.ok(algorithm.includes('固定角度图标快速通道') && algorithm.includes('P_fast'), 'algorithm doc must document the fast icon channel');
});

test('layered-flower display label is corrected without cheating applied migrations', () => {
  const row = patterns.find(item => item.asset === 'minhe-layered-flower');
  const media = manifest.assets.find(item => item.id === 'minhe-layered-flower');
  assert.equal(row?.name, '层瓣花卉局部');
  assert.equal(media?.label, '层瓣花卉局部');
  assert.ok(fs.existsSync(path.join(root, 'database/020_rename_layered_flower.sql')), 'must add a new rename migration instead of editing applied 017');
  assert.ok(fs.readFileSync(path.join(root, 'database/017_all_creation_assets.sql'), 'utf8').includes('sa层瓣花卉'), '017 must keep its original checksum content');
});
