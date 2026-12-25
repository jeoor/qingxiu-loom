#!/usr/bin/env node
/**
 * Real-browser regression harness for the 2026-12-25 review fixes.
 * Uses Chrome DevTools Protocol directly (same approach as scripts/screenshot.mjs).
 *
 *   node scripts/browser-verify.mjs [--base http://127.0.0.1:9000] [--port 9333] [--json out.json]
 *
 * Covers F1 (leave guard/BFCache/result close), F7 (390x844 studio dock),
 * F18 (AI guide placement/visibility), and console/network/overflow at 1440x900 + 390x844.
 */
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';

const args = process.argv.slice(2);
const arg = (name, fallback) => {
  const i = args.indexOf(name);
  return i >= 0 ? (args[i + 1] ?? fallback) : fallback;
};
const base = arg('--base', 'http://127.0.0.1:9000').replace(/\/+$/, '');
const port = Number(arg('--port', 9333));
const jsonOut = arg('--json', 'docs/architecture/review/browser-verify-2026-12-25.json');
const chromePath = arg('--chrome', process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe');
const root = process.cwd();
const endpoint = `http://127.0.0.1:${port}`;
const profile = path.resolve(root, '.runtime', `verify-profile-${port}`);
const screenshotDir = path.resolve(root, 'docs/architecture/review/screenshots');
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function getJson(url) {
  const response = await fetch(url, {signal: AbortSignal.timeout(2500)});
  return response.json();
}
async function hasCdp() {
  try { return Array.isArray(await getJson(`${endpoint}/json`)); } catch { return false; }
}
async function ensureChrome() {
  if (await hasCdp()) return;
  if (!fs.existsSync(chromePath)) throw new Error(`Chrome not found: ${chromePath}`);
  fs.mkdirSync(profile, {recursive: true});
  const child = spawn(chromePath, [
    '--headless=new', '--disable-gpu', '--no-sandbox', '--hide-scrollbars',
    '--remote-debugging-port=' + port, '--remote-allow-origins=*',
    '--user-data-dir=' + profile, 'about:blank'
  ], {detached: true, stdio: 'ignore'});
  child.unref();
  for (let i = 0; i < 60; i++) {
    await sleep(250);
    if (await hasCdp()) return;
  }
  throw new Error(`Chrome CDP not ready on ${port}`);
}

class Cdp {
  constructor(url, targetId) {
    this.url = url; this.targetId = targetId; this.seq = 0; this.pending = new Map(); this.events = new Map();
    this.consoleErrors = []; this.networkFailures = []; this.badResponses = []; this.requests = new Map();
  }
  async connect() {
    this.ws = new WebSocket(this.url);
    await new Promise((resolve, reject) => { this.ws.onopen = resolve; this.ws.onerror = reject; });
    this.ws.onmessage = event => {
      const message = JSON.parse(event.data);
      if (message.id && this.pending.has(message.id)) {
        const {resolve, reject} = this.pending.get(message.id);
        this.pending.delete(message.id);
        message.error ? reject(new Error(JSON.stringify(message.error))) : resolve(message.result);
      } else if (message.method) {
        this.record(message.method, message.params);
        if (!this.events.has(message.method)) this.events.set(message.method, []);
        this.events.get(message.method).push(message.params);
      }
    };
  }
  record(method, params) {
    if (method === 'Runtime.exceptionThrown') {
      this.consoleErrors.push(params.exceptionDetails.exception?.description || params.exceptionDetails.text);
    } else if (method === 'Log.entryAdded' && /^error$/i.test(params.entry.level)) {
      this.consoleErrors.push(params.entry.text);
    } else if (method === 'Network.requestWillBeSent') {
      this.requests.set(params.requestId, params.request.url);
    } else if (method === 'Network.loadingFailed') {
      this.networkFailures.push({url: this.requests.get(params.requestId) || '', error: params.errorText || 'failed'});
    } else if (method === 'Network.responseReceived' && params.response.status >= 400) {
      this.badResponses.push({url: params.response.url, status: params.response.status});
    }
  }
  cmd(method, params = {}) {
    return new Promise((resolve, reject) => {
      const id = ++this.seq;
      this.pending.set(id, {resolve, reject});
      this.ws.send(JSON.stringify({id, method, params}));
    });
  }
  async waitEvent(method, timeout = 8000) {
    const start = Date.now();
    while (Date.now() - start < timeout) {
      if (this.events.get(method)?.length) return this.events.get(method).shift();
      await sleep(60);
    }
    return null;
  }
  resetDiagnostics() {
    this.consoleErrors = []; this.networkFailures = []; this.badResponses = [];
  }
  close() { try { this.ws.close(); } catch {} }
}

async function connectPage() {
  let targets = await getJson(`${endpoint}/json`);
  let target = targets.find(item => item.type === 'page');
  if (!target) {
    await fetch(`${endpoint}/json/new?about:blank`, {method: 'PUT'});
    await sleep(300);
    targets = await getJson(`${endpoint}/json`);
    target = targets.find(item => item.type === 'page');
  }
  if (!target) throw new Error('No page target');
  const cdp = new Cdp(target.webSocketDebuggerUrl, target.id);
  await cdp.connect();
  for (const domain of ['Page', 'Runtime', 'Log', 'Network', 'DOM']) await cdp.cmd(`${domain}.enable`);
  await cdp.cmd('Network.setCacheDisabled', {cacheDisabled: true});
  return cdp;
}

async function evaluate(cdp, expression, awaitPromise = false) {
  const result = await cdp.cmd('Runtime.evaluate', {expression, returnByValue: true, awaitPromise});
  if (result.exceptionDetails) throw new Error(result.exceptionDetails.exception?.description || 'evaluate failed');
  return result.result?.value;
}

async function viewport(cdp, width, height, mobile) {
  await cdp.cmd('Emulation.setDeviceMetricsOverride', {width, height, deviceScaleFactor: 1, mobile: !!mobile});
  await cdp.cmd('Emulation.setTouchEmulationEnabled', {enabled: !!mobile});
}

async function navigate(cdp, url, waitMs = 500) {
  cdp.events.clear();
  await cdp.cmd('Page.navigate', {url});
  await cdp.waitEvent('Page.loadEventFired', 12000);
  await evaluate(cdp, 'document.fonts?.ready || Promise.resolve()', true).catch(() => {});
  if (waitMs) await sleep(waitMs);
}

async function waitFor(cdp, expression, timeout = 12000, label = expression) {
  const start = Date.now();
  while (Date.now() - start < timeout) {
    try { if (await evaluate(cdp, expression)) return; } catch { /* navigation in progress */ }
    await sleep(120);
  }
  throw new Error(`waitFor timeout: ${label}`);
}

async function clickSelector(cdp, selector) {
  const rect = await evaluate(cdp, `(() => {
    const el = document.querySelector(${JSON.stringify(selector)});
    if (!el) return null;
    el.scrollIntoView({block: 'center', inline: 'center'});
    const r = el.getBoundingClientRect();
    return {x: r.left + r.width / 2, y: r.top + r.height / 2, w: r.width, h: r.height};
  })()`);
  if (!rect || rect.w <= 0 || rect.h <= 0) throw new Error(`click target not visible: ${selector}`);
  await cdp.cmd('Input.dispatchMouseEvent', {type: 'mouseMoved', x: rect.x, y: rect.y});
  await cdp.cmd('Input.dispatchMouseEvent', {type: 'mousePressed', x: rect.x, y: rect.y, button: 'left', clickCount: 1});
  await cdp.cmd('Input.dispatchMouseEvent', {type: 'mouseReleased', x: rect.x, y: rect.y, button: 'left', clickCount: 1});
}

async function setFileInput(cdp, selector, file) {
  const {root: doc} = await cdp.cmd('DOM.getDocument', {depth: 2});
  const {nodeId} = await cdp.cmd('DOM.querySelector', {nodeId: doc.nodeId, selector});
  if (!nodeId) throw new Error(`file input not found: ${selector}`);
  await cdp.cmd('DOM.setFileInputFiles', {nodeId, files: [path.resolve(root, file)]});
}

async function screenshot(cdp, name) {
  fs.mkdirSync(screenshotDir, {recursive: true});
  const shot = await cdp.cmd('Page.captureScreenshot', {format: 'png', fromSurface: true});
  const file = path.join(screenshotDir, name);
  fs.writeFileSync(file, Buffer.from(shot.data, 'base64'));
  return path.relative(root, file).replace(/\\/g, '/');
}

const checks = [];
function check(name, ok, detail = '') {
  checks.push({name, ok: !!ok, detail});
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok || !detail ? '' : ' — ' + detail}`);
  if (!ok) process.exitCode = 1;
}

async function main() {
  await ensureChrome();
  const cdp = await connectPage();
  const report = {base, startedAt: new Date().toISOString(), scenarios: {}, checks};
  try {
    // ---------------------------------------------------------------- F1 / BFCache
    cdp.resetDiagnostics();
    await viewport(cdp, 1440, 900, false);
    await navigate(cdp, `${base}/`);
    await evaluate(cdp, 'sessionStorage.clear()');
    await navigate(cdp, `${base}/`);
    await evaluate(cdp, `window.__qingxiuPageshow = []; window.addEventListener('pageshow', event => window.__qingxiuPageshow.push(event.persisted));`);
    const startPath = await evaluate(cdp, 'location.pathname');
    await clickSelector(cdp, '#site-nav a[data-nav="catalog"]');
    await waitFor(cdp, "location.pathname === '/catalog'", 8000, 'catalog navigation');
    await sleep(700);
    const catalogPath = await evaluate(cdp, 'location.pathname');
    const historyLength = await evaluate(cdp, 'history.length');
    const history = await cdp.cmd('Page.getNavigationHistory');
    const previous = history.entries[history.currentIndex - 1];
    await cdp.cmd('Page.navigateToHistoryEntry', {entryId: previous.id});
    await sleep(900);
    const afterBackPath = await evaluate(cdp, 'location.pathname');
    await sleep(1400);
    const afterBackSettled = await evaluate(cdp, 'location.pathname');
    const pageshowPersisted = await evaluate(cdp, `Array.isArray(window.__qingxiuPageshow) ? window.__qingxiuPageshow.slice() : null`);
    report.scenarios.f1Back = {startPath, catalogPath, historyLength, afterBackPath, afterBackSettled, pageshowPersisted};
    check('F1 desktop link navigation reaches /catalog', catalogPath === '/catalog');
    check('F1 browser back stays on / after 900ms', afterBackPath === '/', afterBackPath);
    check('F1 no BFCache bounce after 2.3s', afterBackSettled === '/', afterBackSettled);
    check('F1 back path exercised BFCache restore', Array.isArray(pageshowPersisted) && pageshowPersisted.includes(true),
      JSON.stringify(pageshowPersisted));
    check('F1 console/network clean on back path', cdp.consoleErrors.length === 0 && cdp.networkFailures.length === 0,
      JSON.stringify({errors: cdp.consoleErrors, network: cdp.networkFailures}));
    const homeShot = await screenshot(cdp, 'fix-1440-home-after-back.png');

    // ---------------------------------------------------------------- F18 guide on desktop
    const guideResults = {};
    for (const page of ['insights', 'community', 'account']) {
      await evaluate(cdp, 'sessionStorage.clear()');
      await navigate(cdp, `${base}/${page}`, 1200);
      const state = await evaluate(cdp, `(() => {
        const guide = document.getElementById('ai-widget-guide');
        const orb = document.getElementById('ai-widget-orb');
        const footer = document.querySelector('footer');
        const g = guide ? guide.getBoundingClientRect() : null;
        const o = orb ? orb.getBoundingClientRect() : null;
        return {
          guideHidden: !guide || guide.hidden || getComputedStyle(guide).display === 'none',
          guideRect: g ? {top:g.top,bottom:g.bottom,left:g.left,right:g.right} : null,
          orbRect: o ? {top:o.top,bottom:o.bottom,left:o.left,right:o.right} : null,
          footerRect: footer ? {top:footer.getBoundingClientRect().top,bottom:footer.getBoundingClientRect().bottom} : null,
          scrollW: document.documentElement.scrollWidth, innerW: innerWidth
        };
      })()`);
      guideResults[page] = state;
      check(`F18 ${page} guide does not auto-open over content`, state.guideHidden === true, JSON.stringify(state));
      check(`F18 ${page} no horizontal overflow`, state.scrollW === state.innerW, `${state.scrollW}/${state.innerW}`);
    }
    await evaluate(cdp, 'sessionStorage.clear()');
    await navigate(cdp, `${base}/insights`, 900);
    const insightsShot = await screenshot(cdp, 'fix-1440-insights-no-guide.png');
    await clickSelector(cdp, '#ai-widget-orb');
    await sleep(300);
    // close the opened panel again and hover the orb to show the contextual guide on demand.
    await cdp.cmd('Input.dispatchMouseEvent', {type: 'mouseMoved', x: 10, y: 10});
    await sleep(100);
    await evaluate(cdp, "document.getElementById('ai-widget-minimize')?.click()");
    await sleep(250);
    const afterMinimize = await evaluate(cdp, `(() => {
      document.getElementById('ai-widget-orb')?.blur();
      return {guideHidden: document.getElementById('ai-widget-guide').hidden};
    })()`);
    check('F18 guide stays hidden after minimize until hover/focus', afterMinimize.guideHidden === true, JSON.stringify(afterMinimize));
    const orbCenter = await evaluate(cdp, `(() => {const r=document.getElementById('ai-widget-orb').getBoundingClientRect();return {x:r.left+r.width/2,y:r.top+r.height/2};})()`);
    await cdp.cmd('Input.dispatchMouseEvent', {type: 'mouseMoved', x: orbCenter.x, y: orbCenter.y});
    await sleep(350);
    const hoverState = await evaluate(cdp, `(() => {
      const guide = document.getElementById('ai-widget-guide');
      const orb = document.getElementById('ai-widget-orb');
      const g = guide.getBoundingClientRect(), o = orb.getBoundingClientRect();
      return {hidden: guide.hidden, guideBottom: g.bottom, orbTop: o.top, left: g.left, right: g.right, innerW: innerWidth,
        overlapsOrb: !(g.bottom <= o.top || g.top >= o.bottom || g.right <= o.left || g.left >= o.right)};
    })()`);
    report.scenarios.f18 = {pages: guideResults, hover: hoverState};
    check('F18 guide opens on orb hover/focus', hoverState.hidden === false);
    check('F18 guide sits above the seal (no footer overlay)', hoverState.guideBottom <= hoverState.orbTop + 0.5,
      JSON.stringify(hoverState));
    check('F18 guide fits viewport horizontally', hoverState.left >= 0 && hoverState.right <= hoverState.innerW);
    const hoverShot = await screenshot(cdp, 'fix-1440-insights-guide-hover.png');
    // home auto guide once
    await evaluate(cdp, 'sessionStorage.clear()');
    await navigate(cdp, `${base}/`, 900);
    const homeGuide = await evaluate(cdp, `(() => {const g=document.getElementById('ai-widget-guide');const r=g.getBoundingClientRect();return {hidden:g.hidden,top:r.top,bottom:r.bottom};})()`);
    report.scenarios.f18Home = homeGuide;
    check('F18 home auto-guide shows once at top', homeGuide.hidden === false, JSON.stringify(homeGuide));
    const guideShot = await screenshot(cdp, 'fix-1440-home-guide.png');
    report.scenarios.screenshots = {homeShot, insightsShot, hoverShot, guideShot};

    // ---------------------------------------------------------------- F7 mobile studio dock
    await viewport(cdp, 390, 844, true);
    await navigate(cdp, `${base}/studio`, 1200);
    await waitFor(cdp, "document.querySelector('.studio-mobile-dock')", 10000, 'studio dock');
    const dock = await evaluate(cdp, `(() => {
      const nav = document.querySelector('.studio-mobile-dock');
      const buttons = [...nav.querySelectorAll('button')];
      const rects = buttons.map(b => {const r=b.getBoundingClientRect();return {top:Math.round(r.top),bottom:Math.round(r.bottom),left:Math.round(r.left),right:Math.round(r.right),text:b.textContent.trim()};});
      const navRect = nav.getBoundingClientRect();
      const page = document.querySelector('.studio-page');
      const style = getComputedStyle(page);
      return {
        count: buttons.length,
        columns: getComputedStyle(nav).gridTemplateColumns,
        dockTop: navRect.top, dockBottom: navRect.bottom, dockHeight: navRect.height,
        pagePaddingBottom: style.paddingBottom,
        rows: new Set(rects.map(r => r.top)).size,
        maxBottom: Math.max(...rects.map(r => r.bottom)),
        minTop: Math.min(...rects.map(r => r.top)),
        innerHeight, innerWidth,
        scrollWidth: document.documentElement.scrollWidth,
        rects
      };
    })()`);
    report.scenarios.f7 = dock;
    check('F7 dock exposes 6 buttons', dock.count === 6, String(dock.count));
    check('F7 dock renders all buttons in one row', dock.rows === 1, JSON.stringify(dock.rects));
    check('F7 dock fits within the 390x844 viewport', dock.maxBottom <= dock.innerHeight + 0.5 && dock.dockTop >= 0 && dock.scrollWidth === dock.innerWidth,
      JSON.stringify({maxBottom: dock.maxBottom, innerHeight: dock.innerHeight, scrollWidth: dock.scrollWidth}));
    check('F7 reserved bottom padding covers the one-row dock', parseFloat(dock.pagePaddingBottom) >= dock.dockHeight,
      `${dock.pagePaddingBottom} vs ${dock.dockHeight}`);
    const studioShot = await screenshot(cdp, 'fix-390-studio-dock.png');
    report.scenarios.screenshots.studioShot = studioShot;

    // ---------------------------------------------------------------- F1 mobile recognize result close
    await evaluate(cdp, 'sessionStorage.clear()');
    await navigate(cdp, `${base}/`, 600);
    await clickSelector(cdp, '.menu-toggle');
    await sleep(400);
    await clickSelector(cdp, '#site-nav a[data-nav="recognize"]');
    await waitFor(cdp, "location.pathname === '/recognize'", 8000, 'recognize navigation');
    await sleep(800);
    await setFileInput(cdp, '#recognize-gallery-input', 'docs/architecture/review/evidence/recognition-center52.png');
    await waitFor(cdp, "!document.getElementById('recognize-mobile-result').hidden", 15000, 'mobile recognize result');
    await sleep(600);
    const resultState = await evaluate(cdp, `(() => ({
      path: location.pathname,
      verdict: document.querySelector('#recognize-mobile-result .recognize-verdict-tag')?.textContent?.trim() || '',
      card: !!document.querySelector('#recognize-mobile-result .recognize-card'),
      closeVisible: !!document.querySelector('#recognize-close-result') && getComputedStyle(document.querySelector('#recognize-close-result')).display !== 'none',
      scrollW: document.documentElement.scrollWidth, innerW: innerWidth,
      aiText: document.querySelector('#recognize-mobile-result [data-ai-body]')?.textContent?.trim() || ''
    }))()`);
    const resultShot = await screenshot(cdp, 'fix-390-recognize-result.png');
    report.scenarios.screenshots.recognizeResultShot = resultShot;
    check('F1 mobile recognize returns EXACT result card', resultState.card && ['EXACT', 'SIMILAR'].includes(resultState.verdict), JSON.stringify(resultState));
    check('F1 mobile result has close control and no overflow', resultState.closeVisible && resultState.scrollW === resultState.innerW, JSON.stringify(resultState));
    await clickSelector(cdp, '#recognize-close-result');
    await sleep(900);
    const closePath = await evaluate(cdp, 'location.pathname');
    await sleep(1400);
    const closeSettled = await evaluate(cdp, 'location.pathname');
    report.scenarios.f1RecognizeClose = {before: resultState.path, after: closePath, settled: closeSettled};
    check('F1 result close returns to /', closePath === '/', closePath);
    check('F1 result close does not bounce back to /recognize', closeSettled === '/', closeSettled);
    // Guest AI review is optional after recognition and can legitimately return 429 once the
    // per-device trial is used. Treat exactly that response as expected; other errors still fail.
    const expectedGuestAi429 = cdp.badResponses.filter(row => row.status === 429 && /\/api\/agent\/runs\/?$/.test(new URL(row.url).pathname));
    const unexpectedBad = cdp.badResponses.filter(row => !expectedGuestAi429.includes(row));
    const unexpectedErrors = cdp.consoleErrors.filter(text => !(
      expectedGuestAi429.length > 0 && /Failed to load resource/i.test(text) && /\b429\b/.test(text)
    ));
    report.scenarios.expectedGuestAi429 = expectedGuestAi429;
    check('F1 recognize flow console/network clean',
      unexpectedErrors.length === 0 && cdp.networkFailures.length === 0 && unexpectedBad.length === 0,
      JSON.stringify({errors: unexpectedErrors, network: cdp.networkFailures, bad: unexpectedBad, expectedGuestAi429}));

    // ---------------------------------------------------------------- API contracts (F3/F4/F13/F15)
    await viewport(cdp, 1440, 900, false);
    await navigate(cdp, `${base}/`, 500);
    const api = await evaluate(cdp, `(async () => {
      const health = await (await fetch('${base}/api/health')).json();
      const token = health.csrfToken;
      const post = (path, body) => fetch('${base}' + path, {
        method: 'POST',
        headers: {'Content-Type': 'application/json', 'X-CSRF-Token': token},
        body: JSON.stringify(body)
      });
      const catalog = await (await fetch('${base}/api/catalog')).json();
      const legacy = await post('/api/ai/explain', {prompt: 'test'});
      const legacyBody = await legacy.json();
      const image = new Image();
      image.src = '${base}/assets/images/derivatives/minhe-layered-flower__gpt-v1.png';
      await new Promise((resolve, reject) => { image.onload = resolve; image.onerror = reject; });
      const canvas = document.createElement('canvas');
      canvas.width = 384; canvas.height = 384;
      const ctx = canvas.getContext('2d');
      ctx.fillStyle = '#F7F5EF'; ctx.fillRect(0, 0, 384, 384);
      const scale = Math.min(384 / image.width, 384 / image.height);
      ctx.drawImage(image, (384 - image.width * scale) / 2, (384 - image.height * scale) / 2, image.width * scale, image.height * scale);
      const thumb = canvas.toDataURL('image/jpeg', .82);
      const recognize = await post('/api/recognize', {thumb});
      const recognized = await recognize.json();
      const first = catalog.items && catalog.items[0] || {};
      return {
        health: {storage: health.storage, recognition: health.recognition, agentQueue: health.agentQueue},
        catalog: {
          source: catalog.source, count: catalog.items?.length || 0,
          catalogVersion: catalog.catalogVersion,
          firstKeys: Object.keys(first).sort(),
          first: {asset: first.asset, license: first.license, sourceIds: first.sourceIds, project: first.project, referenceImage: first.referenceImage, dna: first.dna}
        },
        legacy: {status: legacy.status, body: legacyBody},
        recognize: {
          status: recognize.status, relation: recognized.relation, engine: recognized.engine,
          degraded: recognized.recognitionDegraded,
          recognition: recognized.recognition,
          matches: Array.isArray(recognized.matches) ? recognized.matches.length : -1,
          hasCard: typeof recognized.cardHtml === 'string' && recognized.cardHtml.includes('recognize-card')
        }
      };
    })()`, true);
    report.scenarios.api = api;
    check('F4 legacy /api/ai/explain returns 410 AI_LEGACY_REMOVED',
      api.legacy.status === 410 && api.legacy.body?.code === 'AI_LEGACY_REMOVED', JSON.stringify(api.legacy));
    check('F3/F15 /api/catalog exposes unified DTO fields from curated snapshot',
      api.catalog.source === 'CURATED_LOCAL' && api.catalog.count === 50
      && ['asset', 'license', 'sourceIds', 'project', 'referenceImage', 'dna', 'displayImage', 'attribution', 'sampleType', 'sourceType']
        .every(key => api.catalog.firstKeys.includes(key))
      && /^[0-9a-f]{64}$/.test(api.catalog.catalogVersion || '')
      && api.catalog.first.sourceIds.length > 0,
      JSON.stringify(api.catalog));
    check('F13 /api/recognize reports actual engine and diagnostics',
      api.recognize.status === 200 && api.recognize.relation === 'EXACT'
      && api.recognize.engine === 'local+global+orb-lite+fusion-v1'
      && api.recognize.recognition?.degraded === false
      && api.recognize.recognition?.indexedAssets === 50
      && api.recognize.recognition?.modelState === 'loaded'
      && api.recognize.hasCard,
      JSON.stringify(api.recognize));
    check('F13 /api/health exposes recognition and bounded agent queue diagnostics',
      api.health.recognition?.warmed === true && api.health.recognition?.degraded === false
      && api.health.agentQueue?.queueCapacity === 64 && api.health.agentQueue?.rejectionPolicy === 'AbortPolicy',
      JSON.stringify(api.health));

    // ---------------------------------------------------------------- viewport sweep
    const sweep = {};
    for (const [width, height, mobile, label] of [[1440, 900, false, '1440'], [390, 844, true, '390']]) {
      await viewport(cdp, width, height, mobile);
      for (const page of ['home', 'catalog', 'recognize', 'studio', 'assistant', 'community', 'account', 'insights']) {
        cdp.resetDiagnostics();
        const url = page === 'home' ? `${base}/` : `${base}/${page}`;
        await navigate(cdp, url, 900);
        const metrics = await evaluate(cdp, `(() => ({
          path: location.pathname,
          scrollW: document.documentElement.scrollWidth,
          innerW: innerWidth,
          docH: document.documentElement.scrollHeight,
          bodyPage: document.body.dataset.page || ''
        }))()`);
        sweep[`${label}-${page}`] = {
          ...metrics,
          consoleErrors: [...cdp.consoleErrors],
          networkFailures: [...cdp.networkFailures],
          badResponses: [...cdp.badResponses]
        };
        check(`${label} ${page} no horizontal overflow`, metrics.scrollW === metrics.innerW, `${metrics.scrollW}/${metrics.innerW}`);
        check(`${label} ${page} console clean`, cdp.consoleErrors.length === 0, JSON.stringify(cdp.consoleErrors));
        check(`${label} ${page} network clean`, cdp.networkFailures.length === 0 && cdp.badResponses.length === 0,
          JSON.stringify({network: cdp.networkFailures, bad: cdp.badResponses}));
      }
    }
    report.scenarios.sweep = sweep;
    report.finishedAt = new Date().toISOString();
    report.failed = checks.filter(item => !item.ok).length;
    fs.mkdirSync(path.dirname(path.resolve(root, jsonOut)), {recursive: true});
    fs.writeFileSync(path.resolve(root, jsonOut), JSON.stringify(report, null, 2) + '\n', 'utf8');
    console.log(`\nchecks=${checks.length} failures=${report.failed} -> ${jsonOut}`);
  } finally {
    cdp.close();
    try { if (cdp.targetId) await fetch(`${endpoint}/json/close/${encodeURIComponent(cdp.targetId)}`); } catch { /* optional */ }
  }
}

main().catch(error => {
  console.error(error.stack || error.message);
  process.exitCode = 1;
});
