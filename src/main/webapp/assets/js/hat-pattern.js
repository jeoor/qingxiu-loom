import {composeCanvas} from './raster-assets.js?v=20261220b';

/*
 * Studio papercraft preview + A4 printing.
 * The current creation is composed once, then used for both the 3D bucket-hat
 * mockup and the three 1:1 A4 sheets. The sheets contain only the pattern,
 * cut lines and trapezoid glue tabs; no text is printed on them.
 *
 * Geometry (finished paper model):
 *   body 600 x 130 mm, band 30 mm, top circle radius 600 / 2π = 95.49 mm.
 *   page 1: body 0–275 mm; page 2: body 275–550 mm + rotated 50 mm tail;
 *   page 3: full top circle.
 */

const PAGE_W = 285, PAGE_H = 198;
const BODY_TOP = 11, BODY_H = 130, BODY_BOTTOM = 141, BODY_LEN = 600;
const BAND = 30, HEAD_CM = 58, EASE_CM = 2;
const TAB = 10, TAB_INSET = 5.5;
const BODY_PAGE_STARTS = [0, 275];
const BODY_PAGE_WIDTHS = [275, 275];

let THREE = null, OrbitControls = null;
async function loadThree(){
  if (THREE) return;
  const [threeModule, controlsModule] = await Promise.all([
    import('../vendor/three/three.module.js'),
    import('../vendor/three/OrbitControls.js')
  ]);
  THREE = threeModule;
  OrbitControls = controlsModule.OrbitControls;
}
function bodyRadiusCm(){ return (HEAD_CM + EASE_CM) / (2 * Math.PI); }

/* ---------- A4 pattern (no text) ---------- */
function glueDef(prefix){
  return `<defs><pattern id="${prefix}-glue" width="4" height="4" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
    <rect width="4" height="4" fill="#f6f0e4"/>
    <line x1="0" y1="0" x2="0" y2="4" stroke="#cdbfa6" stroke-width=".35"/>
  </pattern></defs>`;
}
function sheetSvg(inner, print){
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${PAGE_W} ${PAGE_H}" ${print ? `width="${PAGE_W}mm" height="${PAGE_H}mm"` : 'class="hat-pattern-svg" preserveAspectRatio="xMidYMid meet"'}>
  <rect x="0" y="0" width="${PAGE_W}" height="${PAGE_H}" fill="#fff"/>
  ${inner}
  </svg>`;
}
function bodyEdgeTabs(x, prefix){
  return [[26, 64], [70, 108], [114, 138]].map(([y1, y2]) =>
    `<path d="M ${x} ${y1} L ${x + TAB} ${y1 + TAB_INSET} L ${x + TAB} ${y2 - TAB_INSET} L ${x} ${y2} Z" fill="url(#${prefix}-glue)" stroke="#172b3a" stroke-width=".3"/>`
  ).join('');
}
function bodyTopTabs(patternW, prefix){
  const ranges = patternW > 100 ? [[18, 78], [98, 158], [178, 238]] : [[4, 24], [28, 48]];
  return ranges.map(([x1, x2]) =>
    `<path d="M ${x1} ${BODY_TOP} L ${x2} ${BODY_TOP} L ${x2 - TAB_INSET} ${BODY_TOP - TAB} L ${x1 + TAB_INSET} ${BODY_TOP - TAB} Z" fill="url(#${prefix}-glue)" stroke="#172b3a" stroke-width=".3"/>`
  ).join('');
}
function bodyPiece(pageIndex, art, prefix){
  const patternW = BODY_PAGE_WIDTHS[pageIndex];
  const x0 = -BODY_PAGE_STARTS[pageIndex];
  const bandTop = BODY_TOP + (13 - 3) * 10;
  const clipId = `${prefix}-body-${pageIndex}`;
  return `<defs><clipPath id="${clipId}"><rect x="0" y="${BODY_TOP}" width="${patternW}" height="${BODY_H}"/></clipPath></defs>
    ${glueDef(prefix)}
    <g clip-path="url(#${clipId})">
      <rect x="${x0}" y="${BODY_TOP}" width="${BODY_LEN}" height="${BODY_H}" fill="#f5efe2"/>
      <image href="${art.bodyPreview}" x="${x0}" y="${BODY_TOP}" width="${BODY_LEN}" height="${BODY_H}" preserveAspectRatio="none"/>
      <rect x="${x0}" y="${bandTop}" width="${BODY_LEN}" height="${BAND}" fill="#172b3a"/>
      <line x1="${x0}" y1="${bandTop}" x2="${x0 + BODY_LEN}" y2="${bandTop}" stroke="#c9a86f" stroke-width=".36"/>
    </g>
    <path d="M 0 ${BODY_TOP} L ${patternW} ${BODY_TOP} M 0 ${BODY_BOTTOM} L ${patternW} ${BODY_BOTTOM} M 0 ${BODY_TOP} L 0 ${BODY_BOTTOM} M ${patternW} ${BODY_TOP} L ${patternW} ${BODY_BOTTOM}" fill="none" stroke="#172b3a" stroke-width=".32"/>
    ${bodyTopTabs(patternW, prefix)}
    ${bodyEdgeTabs(patternW, prefix)}`;
}
// The last 50 mm of the body is rotated on page 2 so page 3 contains only the top.
function bodyTail(art, prefix){
  const clipId = `${prefix}-tail`;
  const tabs = [[4, 24], [28, 48]].map(([x1, x2]) =>
    `<path d="M ${x1} 0 L ${x2} 0 L ${x2 - TAB_INSET} -${TAB} L ${x1 + TAB_INSET} -${TAB} Z" fill="url(#${prefix}-glue)" stroke="#172b3a" stroke-width=".3"/>`
  ).join('');
  const edge = [[20, 56], [64, 100], [108, 126]].map(([y1, y2]) =>
    `<path d="M 50 ${y1} L 55 ${y1 + 3.5} L 55 ${y2 - 3.5} L 50 ${y2} Z" fill="url(#${prefix}-glue)" stroke="#172b3a" stroke-width=".3"/>`
  ).join('');
  return `${glueDef(prefix)}<defs><clipPath id="${clipId}"><rect x="0" y="0" width="50" height="${BODY_H}"/></clipPath></defs>
    <g transform="translate(150 142) rotate(90)">
      <g clip-path="url(#${clipId})">
        <rect x="0" y="0" width="50" height="${BODY_H}" fill="#f5efe2"/>
        <svg x="0" y="0" width="50" height="${BODY_H}" viewBox="550 0 50 130" preserveAspectRatio="none">
          <image href="${art.bodyPreview}" x="0" y="0" width="${BODY_LEN}" height="${BODY_H}" preserveAspectRatio="none"/>
          <rect x="550" y="100" width="50" height="30" fill="#172b3a"/>
          <line x1="550" y1="100" x2="600" y2="100" stroke="#c9a86f" stroke-width=".36"/>
        </svg>
      </g>
      <path d="M 0 0 L 50 0 M 0 130 L 50 130 M 0 0 L 0 130 M 50 0 L 50 130" fill="none" stroke="#172b3a" stroke-width=".32"/>
      ${tabs}${edge}
    </g>`;
}
function topCircle(art, prefix){
  const R = bodyRadiusCm() * 10;
  const cx = PAGE_W / 2, cy = PAGE_H / 2;
  return `<defs><clipPath id="${prefix}-top"><circle cx="${cx}" cy="${cy}" r="${R}"/></clipPath></defs>
    <circle cx="${cx}" cy="${cy}" r="${R}" fill="#f5efe2"/>
    <image href="${art.topPreview}" x="${cx - R}" y="${cy - R}" width="${R * 2}" height="${R * 2}" preserveAspectRatio="none" clip-path="url(#${prefix}-top)"/>
    <circle cx="${cx}" cy="${cy}" r="${R}" fill="none" stroke="#172b3a" stroke-width=".32"/>`;
}
function patternPages(art, prefix){
  return [bodyPiece(0, art, prefix), bodyPiece(1, art, prefix) + bodyTail(art, prefix), topCircle(art, prefix)];
}

/* ---------- 3D papercraft mockup ---------- */
const threeState = {renderer: null, scene: null, camera: null, controls: null, hat: null, bodyTexture: null, topTexture: null, stage: null, rendererBound: false, raf: 0, resizeObserver: null};
function requestRender(){
  if (threeState.raf) return;
  threeState.raf = requestAnimationFrame(() => {
    threeState.raf = 0;
    if (threeState.renderer && threeState.scene && threeState.camera) threeState.renderer.render(threeState.scene, threeState.camera);
  });
}
function resizeThree(){
  const stage = threeState.stage;
  if (!stage || !threeState.renderer || !stage.clientWidth) return;
  threeState.renderer.setSize(stage.clientWidth, stage.clientHeight, false);
  threeState.camera.aspect = stage.clientWidth / stage.clientHeight;
  threeState.camera.updateProjectionMatrix();
  requestRender();
}
function setThreeView(view){
  const {camera, controls} = threeState;
  if (!camera || !controls) return;
  if (view === 'side') { camera.position.set(38, 7, 0); controls.target.set(0, 0, 0); }
  else if (view === 'top') { camera.position.set(0, 42, 2.5); controls.target.set(0, 0, 0); }
  else if (view === 'inside') { camera.position.set(0, -23, 21); controls.target.set(0, -1.6, 0); }
  else { camera.position.set(0, 8, 38); controls.target.set(0, 0, 0); }
  controls.update(); requestRender();
}
async function ensureThree(stage, art){
  if (!threeState.renderer) {
    await loadThree();
    const renderer = new THREE.WebGLRenderer({antialias: true, alpha: true, powerPreference: 'low-power'});
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.75));
    renderer.outputColorSpace = THREE.SRGBColorSpace;
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = 1.15;
    renderer.shadowMap.enabled = true;
    renderer.shadowMap.type = THREE.PCFShadowMap;
    stage.replaceChildren(renderer.domElement);
    renderer.domElement.setAttribute('aria-label', '可旋转的桶形纸帽成品示意');
    const scene = new THREE.Scene();
    const camera = new THREE.PerspectiveCamera(34, 1, .1, 200);
    camera.position.set(0, 8, 38);
    const controls = new OrbitControls(camera, renderer.domElement);
    controls.enablePan = false;
    controls.enableDamping = false;
    controls.minDistance = 20;
    controls.maxDistance = 62;
    controls.minPolarAngle = .18;
    controls.maxPolarAngle = Math.PI - .18;
    controls.target.set(0, 0, 0);
    controls.update();
    scene.add(new THREE.HemisphereLight(0xfff7e6, 0x5a6d68, 2.2));
    const key = new THREE.DirectionalLight(0xffedcf, 2.7);
    key.position.set(-10, 18, 24); key.castShadow = true;
    key.shadow.mapSize.set(1024, 1024);
    key.shadow.camera.left = -20; key.shadow.camera.right = 20; key.shadow.camera.top = 20; key.shadow.camera.bottom = -20;
    scene.add(key);
    const fill = new THREE.DirectionalLight(0xd5e6ec, 1.1); fill.position.set(16, 4, 12); scene.add(fill);
    const innerLight = new THREE.PointLight(0xffe8cc, 24, 28, 2); innerLight.position.set(0, -2, 7); scene.add(innerLight);
    const topLight = new THREE.PointLight(0xfff0d8, 32, 26, 2); topLight.position.set(0, 1.2, 4.5); scene.add(topLight);

    const bodyTexture = new THREE.CanvasTexture(art.bodyCanvas);
    bodyTexture.colorSpace = THREE.SRGBColorSpace; bodyTexture.anisotropy = 8;
    const topTexture = new THREE.CanvasTexture(art.topCanvas);
    topTexture.colorSpace = THREE.SRGBColorSpace; topTexture.anisotropy = 8;
    const r = bodyRadiusCm();
    const bodyMat = new THREE.MeshStandardMaterial({map: bodyTexture, roughness: .92, metalness: 0});
    const topMat = new THREE.MeshStandardMaterial({map: topTexture, roughness: .92, metalness: 0});
    const bandMat = new THREE.MeshStandardMaterial({color: '#172b3a', roughness: .82, metalness: 0});
    const gold = new THREE.MeshStandardMaterial({color: '#c9a86f', roughness: .35, metalness: .55});
    const hat = new THREE.Group(); scene.add(hat);
    const body = new THREE.Mesh(new THREE.CylinderGeometry(r, r, 13, 96, 1, true), bodyMat);
    body.castShadow = true; body.receiveShadow = true; hat.add(body);
    const top = new THREE.Mesh(new THREE.CircleGeometry(r, 96), topMat);
    top.rotation.x = -Math.PI / 2; top.position.y = 6.5; top.castShadow = true; top.receiveShadow = true; hat.add(top);
    const band = new THREE.Mesh(new THREE.CylinderGeometry(r + .06, r + .06, 3, 96, 1, true), bandMat);
    band.position.y = -5; band.castShadow = true; hat.add(band);
    for (const y of [6.48, -3.48]) {
      const piping = new THREE.Mesh(new THREE.TorusGeometry(r + .055, .045, 8, 96), gold);
      piping.rotation.x = Math.PI / 2; piping.position.y = y; hat.add(piping);
    }
    const seam = new THREE.Mesh(new THREE.BoxGeometry(.045, 12.8, .025), new THREE.MeshStandardMaterial({color: '#b1834f', roughness: .6}));
    seam.position.set(0, 0, -(r + .012)); hat.add(seam);

    // Interior: lining, top underside, sweatband, inner seam and woven label.
    const liningCanvas = document.createElement('canvas'); liningCanvas.width = 1024; liningCanvas.height = 512;
    const lc = liningCanvas.getContext('2d');
    lc.fillStyle = '#eee5d3'; lc.fillRect(0, 0, 1024, 512);
    for (let x = 0; x < 1024; x += 5) { lc.fillStyle = x % 10 ? 'rgba(120,96,60,.035)' : 'rgba(255,255,255,.28)'; lc.fillRect(x, 0, 1.5, 512); }
    lc.strokeStyle = 'rgba(177,131,79,.38)'; lc.lineWidth = 2;
    lc.beginPath(); lc.moveTo(0, 34); lc.lineTo(1024, 34); lc.stroke();
    lc.beginPath(); lc.moveTo(0, 478); lc.lineTo(1024, 478); lc.stroke();
    const liningTexture = new THREE.CanvasTexture(liningCanvas); liningTexture.colorSpace = THREE.SRGBColorSpace;
    const topLiningCanvas = document.createElement('canvas'); topLiningCanvas.width = 512; topLiningCanvas.height = 512;
    const tc = topLiningCanvas.getContext('2d');
    tc.fillStyle = '#eee5d3'; tc.fillRect(0, 0, 512, 512);
    for (let x = 0; x < 512; x += 5) { tc.fillStyle = x % 10 ? 'rgba(120,96,60,.035)' : 'rgba(255,255,255,.28)'; tc.fillRect(x, 0, 1.5, 512); }
    tc.strokeStyle = 'rgba(177,131,79,.42)'; tc.lineWidth = 4; tc.beginPath(); tc.arc(256, 256, 232, 0, Math.PI * 2); tc.stroke();
    const topLiningTexture = new THREE.CanvasTexture(topLiningCanvas); topLiningTexture.colorSpace = THREE.SRGBColorSpace;
    const liningMat = new THREE.MeshStandardMaterial({map: liningTexture, roughness: .96, metalness: 0, side: THREE.BackSide});
    const topLiningMat = new THREE.MeshBasicMaterial({map: topLiningTexture});
    const innerWall = new THREE.Mesh(new THREE.CylinderGeometry(r - .085, r - .085, 12.82, 96, 1, true), liningMat);
    innerWall.receiveShadow = true; hat.add(innerWall);
    const underside = new THREE.Mesh(new THREE.CircleGeometry(r - .085, 96), topLiningMat);
    underside.rotation.x = Math.PI / 2; underside.position.y = 6.36; hat.add(underside);
    const sweatMat = new THREE.MeshStandardMaterial({color: '#243b46', roughness: .88, metalness: 0, side: THREE.BackSide});
    const sweat = new THREE.Mesh(new THREE.CylinderGeometry(r - .13, r - .13, 2.7, 96, 1, true), sweatMat);
    sweat.position.y = -4.9; hat.add(sweat);
    const innerPiping = new THREE.Mesh(new THREE.TorusGeometry(r - .13, .028, 8, 96), gold);
    innerPiping.rotation.x = Math.PI / 2; innerPiping.position.y = -3.55; hat.add(innerPiping);
    const innerTopPiping = new THREE.Mesh(new THREE.TorusGeometry(r - .09, .03, 8, 96), gold);
    innerTopPiping.rotation.x = Math.PI / 2; innerTopPiping.position.y = 6.36; hat.add(innerTopPiping);
    const innerSeam = new THREE.Mesh(new THREE.BoxGeometry(.035, 12.5, .018), new THREE.MeshStandardMaterial({color: '#9b7a4d', roughness: .65}));
    innerSeam.position.set(0, 0, -(r - .1)); hat.add(innerSeam);
    const tagCanvas = document.createElement('canvas'); tagCanvas.width = 512; tagCanvas.height = 256;
    const gc = tagCanvas.getContext('2d');
    gc.fillStyle = '#f4ead7'; gc.fillRect(0, 0, 512, 256);
    gc.strokeStyle = '#b1834f'; gc.lineWidth = 8; gc.strokeRect(12, 12, 488, 232);
    gc.fillStyle = '#172b3a'; gc.textAlign = 'center';
    gc.font = '600 54px "Microsoft YaHei",sans-serif'; gc.fillText('青绣知作', 256, 96);
    gc.font = '34px "Microsoft YaHei",sans-serif'; gc.fillText('纸模示意', 256, 154);
    gc.fillStyle = '#b1834f'; gc.font = '26px "Microsoft YaHei",sans-serif'; gc.fillText('当代桶形 · 非传统帽型', 256, 202);
    const tagTexture = new THREE.CanvasTexture(tagCanvas); tagTexture.colorSpace = THREE.SRGBColorSpace;
    const tag = new THREE.Mesh(new THREE.PlaneGeometry(4.6, 2.3), new THREE.MeshStandardMaterial({map: tagTexture, roughness: .9}));
    tag.position.set(0, -1, -(r - .105)); hat.add(tag);

    const shadow = new THREE.Mesh(new THREE.PlaneGeometry(60, 60), new THREE.ShadowMaterial({color: 0x26352d, opacity: .16}));
    shadow.rotation.x = -Math.PI / 2; shadow.position.y = -6.54; shadow.receiveShadow = true; scene.add(shadow);
    controls.addEventListener('change', requestRender);
    window.addEventListener('resize', resizeThree);

    Object.assign(threeState, {renderer, scene, camera, controls, hat, bodyTexture, topTexture, stage});
    if (typeof ResizeObserver !== 'undefined') {
      threeState.resizeObserver = new ResizeObserver(resizeThree);
      threeState.resizeObserver.observe(stage);
    }
  } else {
    threeState.bodyTexture.image = art.bodyCanvas;
    threeState.bodyTexture.needsUpdate = true;
    threeState.topTexture.image = art.topCanvas;
    threeState.topTexture.needsUpdate = true;
  }
  resizeThree();
}

/* ---------- art from current design ---------- */
async function buildArt(design){
  const source = await composeCanvas(design, 1024);
  const surface = design.canvas || {};
  const background = /^#[0-9a-f]{6}$/i.test(surface.background || '') ? surface.background : '#182E43';
  const bodyCanvas = document.createElement('canvas');
  bodyCanvas.width = 2048; bodyCanvas.height = 444;
  const bctx = bodyCanvas.getContext('2d');
  bctx.fillStyle = background; bctx.fillRect(0, 0, 2048, 444);
  for (let x = 0; x < 2048; x += 444) bctx.drawImage(source, x, 0, 444, 444);
  const topCanvas = document.createElement('canvas');
  topCanvas.width = topCanvas.height = 1024;
  topCanvas.getContext('2d').drawImage(source, 0, 0, 1024, 1024);
  return {bodyCanvas, topCanvas, bodyPreview: bodyCanvas.toDataURL('image/png'), topPreview: topCanvas.toDataURL('image/png')};
}

/* ---------- dialog controller ---------- */
export function mountHatPattern(){
  const dialog = document.getElementById('hat-pattern-dialog');
  const openButtons = [...document.querySelectorAll('#studio-pattern-open,[data-studio-pattern]')];
  if (!dialog || !openButtons.length) return;

  const stage = dialog.querySelector('#hat-pattern-stage');
  const sheetsHost = dialog.querySelector('#hat-pattern-sheets');
  const status = dialog.querySelector('#hat-pattern-status');
  const printButton = dialog.querySelector('#hat-pattern-print');
  const tabs = [...dialog.querySelectorAll('[data-hat-tab]')];
  const panels = [...dialog.querySelectorAll('[data-hat-panel]')];
  const viewButtons = [...dialog.querySelectorAll('[data-hat-view]')];
  const printRoot = document.createElement('div');
  printRoot.id = 'hat-pattern-print-root';
  printRoot.setAttribute('aria-hidden', 'true');
  document.body.append(printRoot);

  let busy = false;
  let trigger = null;
  let currentTab = '3d';
  let threeReady = false;
  let threeFailed = false;
  let lastArt = null;

  function setStatus(text, error = false) {
    status.textContent = text || '';
    status.classList.toggle('is-error', error);
  }
  function showTab(name) {
    currentTab = name === 'sheets' ? 'sheets' : '3d';
    tabs.forEach(tab => {
      const on = tab.dataset.hatTab === currentTab;
      tab.classList.toggle('selected', on);
      tab.setAttribute('aria-selected', String(on));
    });
    panels.forEach(panel => { panel.hidden = panel.dataset.hatPanel !== currentTab; });
    if (currentTab === '3d') resizeThree();
  }
  async function generate() {
    const design = window.__studioAi?.getDesign?.();
    if (!design) throw new Error('工坊尚未就绪，请稍后再试');
    const art = await buildArt(design);
    lastArt = art;
    const pages = patternPages(art, 'hat-preview');
    const printPages = patternPages(art, 'hat-print');
    sheetsHost.innerHTML = pages.map(inner => `<div class="hat-preview-sheet">${sheetSvg(inner, false)}</div>`).join('');
    printRoot.innerHTML = printPages.map(inner => `<div class="hat-print-sheet">${sheetSvg(inner, true)}</div>`).join('');
    if (!threeFailed) {
      try {
        await ensureThree(stage, art);
        threeReady = true;
        stage.dataset.ready = '1';
      } catch (error) {
        threeFailed = true;
        threeReady = false;
        stage.innerHTML = '<div class="hat-pattern-stage-fallback">这台设备暂不支持 3D 预览；A4 纸样仍可查看和打印。</div>';
      }
    }
    return pages.length;
  }
  async function open(button) {
    if (busy) return;
    trigger = button;
    if (!dialog.open) {
      dialog.showModal();
      document.body.classList.add('dialog-open');
    }
    dialog.querySelector('.dialog-close')?.focus();
    showTab('3d');
    busy = true;
    printButton.disabled = true;
    dialog.setAttribute('aria-busy', 'true');
    setStatus('正在按当前创作生成纸模…');
    try {
      const count = await generate();
      printButton.disabled = false;
      setStatus(`已按当前创作生成 ${count} 页 A4 横向 1:1 纸样；打印时请选择 100% 实际大小。`);
    } catch (error) {
      printButton.disabled = true;
      setStatus(error instanceof Error ? `纸模生成失败：${error.message}` : '纸模生成失败，请稍后重试', true);
    } finally {
      busy = false;
      dialog.removeAttribute('aria-busy');
    }
  }

  openButtons.forEach(button => button.addEventListener('click', () => open(button)));
  tabs.forEach(tab => tab.addEventListener('click', () => showTab(tab.dataset.hatTab)));
  viewButtons.forEach(button => button.addEventListener('click', () => {
    viewButtons.forEach(item => item.classList.toggle('selected', item === button));
    setThreeView(button.dataset.hatView);
  }));
  printButton.addEventListener('click', () => {
    if (busy || printButton.disabled) return;
    if (!printRoot.childElementCount) {
      setStatus('纸样尚未生成完成，请稍候再试', true);
      return;
    }
    window.print();
  });
  dialog.addEventListener('close', () => {
    if (dialog.open) return;
    trigger?.focus?.();
    trigger = null;
  });
  window.addEventListener('pagehide', () => {
    try {
      threeState.controls?.dispose?.();
      threeState.renderer?.dispose?.();
      threeState.resizeObserver?.disconnect?.();
      window.removeEventListener('resize', resizeThree);
      printRoot.remove();
    } catch { /* nothing to release */ }
  }, {once: true});
}
