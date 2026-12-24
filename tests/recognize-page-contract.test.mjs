// Contract guards for the standalone pattern recognition page:
// desktop = attachment upload only; mobile = camera-style viewfinder with close/gallery/shutter;
// recognition result includes source attribution, six-dimension DNA and an AI reading block.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const pageServlet = read('src/main/java/cn/qingxiu/web/PageServlet.java');
const agentServlet = read('src/main/java/cn/qingxiu/web/AgentServlet.java');
const layout = read('src/main/webapp/WEB-INF/views/layout.jsp');
const nav = read('src/main/webapp/WEB-INF/views/fragments/navigation.jsp');
const site = read('src/main/webapp/assets/js/site.js');
const jsp = read('src/main/webapp/WEB-INF/views/pages/recognize.jsp');
const css = read('src/main/webapp/assets/css/recognize.css');
const js = read('src/main/webapp/assets/js/recognize.js');

test('recognize page is a standalone route with its own view, CSS and navigation entry', () => {
  assert.match(pageServlet, /"\/recognize","recognize"/, 'route must map to its own page');
  assert.match(pageServlet, /"recognize","纹样识图"/, 'page title must be registered');
  assert.match(pageServlet, /"assistant","recognize"/, 'recognize page must be no-store like other interactive pages');
  assert.match(nav, /href="\$\{base\}recognize"[^>]*data-nav="recognize"[^>]*>识图</, 'header navigation must expose the page');
  assert.match(layout, /page eq 'recognize'[\s\S]*recognize\.css/, 'recognize CSS must be loaded only on this page');
  assert.match(layout, /page ne 'assistant' and page ne 'studio' and page ne 'recognize'/, 'global AI capsule is hidden on the standalone page');
  assert.match(site, /page==='recognize'[\s\S]*recognize\.js/, 'site bootstrap must mount the page module');
  assert.match(site, /recognize:'recognize'/, 'legacy hash route leads to the standalone page');
  assert.match(agentServlet, /case "recognize" -> "纹样识图"/, 'agent conversation context title');
});

test('desktop is an attachment flow and mobile keeps the three camera actions', () => {
  assert.match(jsp, /class="recognize-desktop"/);
  assert.match(jsp, /id="recognize-dropzone"/);
  assert.match(jsp, /id="recognize-gallery-input"[^>]*accept="image\/jpeg,image\/png,image\/webp"/);
  assert.match(jsp, /class="recognize-mobile"/);
  assert.match(jsp, /id="recognize-close-camera"[^>]*aria-label="关闭识图"/);
  assert.match(jsp, /id="recognize-album"[^>]*aria-label="从相册选择照片"/);
  assert.match(jsp, /id="recognize-shutter"[^>]*aria-label="拍照并识别"/);
  assert.match(jsp, /id="recognize-switch-camera"[^>]*aria-label="切换前后摄像头"/);
  assert.match(jsp, /id="recognize-start-camera"[^>]*>开启相机</);
  assert.match(jsp, /id="recognize-native-camera"[^>]*>使用系统相机</);
  assert.match(jsp, /id="recognize-camera-input"[^>]*accept="image\/\*"[^>]*capture="environment"/);
  assert.match(jsp, /id="recognize-video"[^>]*playsinline/);
  assert.match(css, /body\[data-page="recognize"\] \.site-header/, 'mobile camera view hides the site chrome');
  assert.match(css, /@media\(max-width:760px\)/, 'mobile camera layout breakpoint');
  assert.match(css, /\.recognize-viewfinder/, 'viewfinder frame');
  assert.match(css, /\.recognize-crosshair/, 'crosshair overlay');
  assert.match(css, /\.recognize-shutter-core/, 'shutter key');
  assert.match(css, /\.recognize-camera\{position:relative;height:var\(--app-height,100vh\)/, 'mobile camera shell fills the measured visible viewport');
  assert.match(css, /\.recognize-viewfinder\{position:absolute;left:50%;top:var\(--vf-center,50%\);width:var\(--vf-w,var\(--vf-size/, 'viewfinder width/height and center are computed at runtime, not fixed');
  assert.match(css, /\.recognize-capture-bar\{position:absolute;[^}]*bottom:calc\(14px \+ env\(safe-area-inset-bottom\)\)/, 'three keys anchor to the measured bottom edge');
  assert.match(js, /function layoutCamera\(\)[\s\S]*visualViewport[\s\S]*--vf-w[\s\S]*--vf-h[\s\S]*--vf-center/, 'visible viewport height, viewfinder aspect/box and center are measured dynamically');
  assert.match(js, /addEventListener\('resize', \(\) => scheduleLayout\(\)/, 'layout is recalculated on viewport resize');
  assert.match(js, /visualViewport\?\.addEventListener\('resize', \(\) => scheduleLayout\(\)/, 'layout follows browser toolbar changes');
  assert.ok(!/gradient/i.test(css), 'recognize page must stay flat: no gradients');
  const shadows = css.match(/box-shadow:[^;}]*/g) || [];
  assert.ok(shadows.every(value => value === 'box-shadow:none!important'), 'recognize page must not add shadows');
});

test('browser flow keeps originals local, calls the real recognizer and handles fallbacks', () => {
  assert.match(js, /compressChatImage/, 'uses the shared 384px thumbnail compressor');
  assert.match(js, /api\('recognize'[\s\S]*thumb:/, 'posts only the thumbnail and visual hash');
  assert.doesNotMatch(js, /readAsDataURL\(file\)/, 'must not upload the original file');
  assert.match(js, /facingMode: 'environment'/, 'rear camera is the default');
  assert.match(js, /facingMode: \{ideal: state\.facingMode\}/, 'live preview requests the selected/rear camera');
  assert.match(js, /getUserMedia\(constraints\)/, 'live preview uses the real Media Capture API');
  assert.match(js, /facingMode: \{ideal: state\.facingMode\}\}/, 'camera requests the native field of view without a forced square/zoom');
  assert.match(js, /facingMode: \{exact: state\.facingMode\}\}/, 'first camera attempt strictly selects the requested rear/front lens');
  assert.match(js, /preferWideRear\(stream\)/, 'rear ultra-wide lens is preferred when the browser exposes a labelled ultra-wide device');
  assert.match(js, /getCapabilities\(\)/, 'camera zoom/FOV capabilities are inspected after permission');
  assert.match(js, /applyConstraints\(\{advanced: \[\{zoom: min\}\]\}\)/, 'camera defaults to the widest available zoom instead of an unknown zoomed state');
  assert.match(js, /id="recognize-zoom"|recognize-zoom/, 'a compact FOV/zoom control is exposed when the camera can go wider');
  assert.doesNotMatch(js, /width: \{ideal: 1600\}/, 'must not request square 1600×1600 which made Android cameras zoom');
  assert.match(js, /state\.cameraAspect = video\.videoWidth/, 'viewfinder aspect follows the actual camera stream');
  assert.match(js, /Capture the full frame exactly as previewed/, 'capture matches the previewed frame (no hidden crop)');
  assert.match(css, /\.recognize-desktop-grid\{display:grid;grid-template-columns:minmax\(300px,\.85fr\) minmax\(0,1\.15fr\)/, 'desktop attachment uses the full content width instead of leaving a large blank right column');
  assert.match(js, /nativeCameraButton\?\.addEventListener\('click', \(\) => \{ if \(!state\.busy\) cameraInput\.click\(\); \}\)/, 'system camera opens only from the explicit fallback button');
  assert.doesNotMatch(js.slice(js.indexOf('function cameraCapture()'), js.indexOf('function closePage()')), /cameraInput\.click\(\)/, 'shutter must never jump straight into the native camera app');
  assert.match(js, /shutter\?\.addEventListener\('click', async \(\) => \{[\s\S]*state\.pendingCapture = true;[\s\S]*await startCamera\(\);/, 'first shutter tap requests the in-page camera, then captures');
  assert.match(js, /getUserMedia\(constraints\)/, 'camera constraints fall back progressively before giving up');
  assert.match(js, /galleryInput\.click\(\)/, 'album / attachment picker');
  assert.match(js, /history\.back\(\)/, 'close button returns to the previous page');
  assert.match(js, /resetExperience\(\)/, 'retake / reset returns to camera or attachment state');
  assert.match(js, /data-recognize-change/, 'desktop change-image action');
  assert.match(js, /recognize-camera-open/, 'mobile camera locks background scroll while open');
  const security = read('src/main/java/cn/qingxiu/web/SecurityFilter.java');
  assert.match(security, /recognizePage = uri\.equals\(context \+ "\/recognize"\)/, 'camera permission is scoped to the recognize page');
  assert.match(security, /recognizePage \? "camera=\(self\)" : "camera=\(\)"/, 'Permissions-Policy allows same-origin camera only on recognize; every other page stays camera=()');
});

test('result content includes appreciation, provenance, DNA and an AI reading block', () => {
  const card = read('src/main/java/cn/qingxiu/service/RecognitionCardRenderer.java');
  const api = read('src/main/java/cn/qingxiu/web/ApiServlet.java');
  assert.match(card, /纹样小记/, 'appreciation section is rendered by the Java/JSP layer');
  assert.match(card, /来源与授权/, 'source and license section is rendered by the Java/JSP layer');
  assert.match(card, /getAttribution\(\)/, 'uses curated attribution from media manifest');
  assert.match(card, /getOriginFigure\(\)|getOriginPage\(\)/, 'uses reference figure/page provenance');
  assert.match(card, /getSourceIds\(\)/, 'shows curated source ids');
  assert.match(card, /六维 DNA|getDnaCategory\(\)/, 'shows DNA dimensions');
  assert.match(card, /青绣 AI · 视觉复核/, 'AI vision review section is server-rendered');
  assert.match(api, /RecognitionCardRenderer\.render\(/, 'the recognize API attaches the server-rendered result card');
  assert.match(js, /response\.cardHtml/, 'client consumes the server-rendered result card instead of building HTML templates');
  assert.doesNotMatch(js, /function resultHtml\(|function sourceInfo\(|function loadMeta\(/, 'result markup is no longer assembled in browser JS');
  assert.match(js, /buildReviewImage/, 'builds a user-image + candidate comparison image for the vision model');
  assert.match(js, /左半为用户上传照片[\s\S]*右半为算法匹配到的候选纹样图库图/, 'prompt asks the model to visually compare both panels');
  assert.match(js, /复核结论：支持[\s\S]*存疑[\s\S]*不支持[\s\S]*无法判断/, 'prompt requests a structured review verdict');
  assert.match(js, /payload\.image = review\.image/, 'AI review receives the comparison image');
  assert.match(js, /patternId: current\.match\.id/, 'AI review receives pattern context');
  assert.match(js, /aiVerdict/, 'renders the AI review verdict');
  assert.match(js, /AI_TRIAL_USED|AGENT_NOT_CONFIGURED/, 'AI failure modes are mapped to readable copy');
  assert.match(card, /来源图版/, 'shows the original research plate alongside the matched motif');
  assert.match(card, /模型融合分/, 'does not present model probability as calibrated accuracy');
  assert.doesNotMatch(card + js, /assets\.kayro|imagebed|qxzz\.kayro/i, 'result must not reference external image hosts');
});
