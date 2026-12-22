#!/usr/bin/env node
/**
 * Self-contained screenshot tool for the 青绣知作 site.
 * Uses the local Chrome DevTools Protocol; no Playwright, Puppeteer or REA dependency.
 *
 * Single:
 *   node scripts/screenshot.mjs --url http://localhost:8080/ --out .runtime/screenshots/home.png
 * Page preset:
 *   node scripts/screenshot.mjs --preset pages
 * Options:
 *   --url URL --out FILE [--width 1440 --height 900] [--mobile]
 *   [--wait 1500] [--selector CSS] [--full] [--hide CSS] [--click CSS]
 *   [--port 9222] [--chrome PATH] [--keep] [--json]
 */
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';

const args = process.argv.slice(2);
const arg = (name, fallback) => {
  const i = args.indexOf(name);
  return i >= 0 ? (args[i + 1] ?? fallback) : fallback;
};
const allArg = name => args.flatMap((value, i) => value === name && args[i + 1] ? [args[i + 1]] : []);
const flag = name => args.includes(name);
if (flag('--help') || flag('-h')) {
  console.log(`青绣知作截图工具\n\n` + `单页：node scripts/screenshot.mjs --url http://localhost:8080/ --out shot.png\n` + `批量：node scripts/screenshot.mjs --preset pages\n\n` + `参数：--url --out --width --height --mobile --wait --selector --full --hide --click --port --chrome --json\n` + `批量 JSON：${'{name,url,out,width,height,mobile,full,wait,selector,hide,clicks}'}`);
  process.exit(0);
}

const root = process.cwd();
const port = Number(arg('--port', 9222));
const endpoint = `http://127.0.0.1:${port}`;
const chromePath = arg('--chrome', process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe');
const profile = path.resolve(root, '.runtime', `screenshot-profile-${port}`);
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function getJson(url) {
  const response = await fetch(url, {signal: AbortSignal.timeout(2500)});
  return response.json();
}
async function hasCdp() {
  try { return Array.isArray(await getJson(`${endpoint}/json`)); } catch { return false; }
}
async function ensureChrome() {
  if (await hasCdp()) return false;
  if (!fs.existsSync(chromePath)) throw new Error(`找不到 Chrome：${chromePath}（用 --chrome 或 CHROME_PATH 指定）`);
  fs.mkdirSync(profile, {recursive: true});
  const child = spawn(chromePath, [
    '--headless=new', '--disable-gpu', '--no-sandbox', '--hide-scrollbars',
    '--remote-debugging-port=' + port, '--remote-allow-origins=*',
    '--user-data-dir=' + profile, 'about:blank'
  ], {detached: true, stdio: 'ignore'});
  child.unref();
  for (let i = 0; i < 60; i++) {
    await sleep(250);
    if (await hasCdp()) return true;
  }
  throw new Error(`Chrome CDP 未就绪：请确认 ${port} 端口未被占用，或在普通本地终端运行（本工具不能用于受限沙箱）`);
}

class Cdp {
  constructor(url) { this.url = url; this.seq = 0; this.pending = new Map(); this.events = new Map(); this.errors = []; }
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
        if (message.method === 'Runtime.exceptionThrown') {
          this.errors.push(message.params.exceptionDetails.exception?.description || message.params.exceptionDetails.text);
        } else if (message.method === 'Log.entryAdded' && /^error$/i.test(message.params.entry.level)) {
          this.errors.push(message.params.entry.text);
        }
        if (!this.events.has(message.method)) this.events.set(message.method, []);
        this.events.get(message.method).push(message.params);
      }
    };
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
      await sleep(80);
    }
    return null;
  }
  close() { try { this.ws.close(); } catch {} }
}

async function connectPage() {
  const targets = await getJson(`${endpoint}/json`);
  let target = targets.find(item => item.type === 'page');
  if (!target) throw new Error('没有可用的 Chrome 页面 target');
  const cdp = new Cdp(target.webSocketDebuggerUrl);
  await cdp.connect();
  await cdp.cmd('Page.enable');
  await cdp.cmd('Runtime.enable');
  await cdp.cmd('Log.enable');
  await cdp.cmd('Network.enable');
  await cdp.cmd('Network.setCacheDisabled', {cacheDisabled: true});
  return cdp;
}

async function waitSelector(cdp, selector, timeout = 10000) {
  if (!selector) return;
  const start = Date.now();
  while (Date.now() - start < timeout) {
    const result = await cdp.cmd('Runtime.evaluate', {
      expression: `!!document.querySelector(${JSON.stringify(selector)})`, returnByValue: true
    });
    if (result.result?.value) return;
    await sleep(120);
  }
  throw new Error(`等待元素超时：${selector}`);
}

async function applyViewport(cdp, width, height, mobile) {
  await cdp.cmd('Emulation.setDeviceMetricsOverride', {width, height, deviceScaleFactor: 1, mobile: !!mobile});
  await cdp.cmd('Emulation.setTouchEmulationEnabled', {enabled: !!mobile});
}

async function shoot(cdp, spec) {
  const width = Number(spec.width || 1440);
  const height = Number(spec.height || 900);
  const out = path.resolve(root, spec.out);
  cdp.errors = [];
  await applyViewport(cdp, width, height, spec.mobile);
  cdp.events.clear();
  try {
    await cdp.cmd('Storage.clearDataForOrigin', {origin: new URL(spec.url).origin, storageTypes: 'session_storage'});
  } catch { /* page-specific state is optional */ }
  await cdp.cmd('Page.navigate', {url: spec.url});
  await cdp.waitEvent('Page.loadEventFired', 12000);
  await cdp.cmd('Runtime.evaluate', {expression: 'document.fonts?.ready || Promise.resolve()', awaitPromise: true}).catch(() => {});
  await waitSelector(cdp, spec.selector);
  const hides = Array.isArray(spec.hide) ? spec.hide : (spec.hide ? [spec.hide] : []);
  if (hides.length) {
    await cdp.cmd('Runtime.evaluate', {expression: `(()=>{for(const sel of ${JSON.stringify(hides)})document.querySelectorAll(sel).forEach(el=>el.style.display='none')})()`});
  }
  for (const selector of spec.clicks || []) {
    await cdp.cmd('Runtime.evaluate', {expression: `document.querySelector(${JSON.stringify(selector)})?.click()`});
    await sleep(350);
  }
  const wait = Math.max(0, Number(spec.wait ?? 1500));
  if (wait) await sleep(wait);
  if (spec.full) {
    await cdp.cmd('Runtime.evaluate', {
      expression: `(async()=>{const h=document.documentElement.scrollHeight;for(let y=0;y<h;y+=600){scrollTo(0,y);await new Promise(r=>setTimeout(r,60));}scrollTo(0,0);await new Promise(r=>setTimeout(r,120));})()`,
      awaitPromise: true
    });
  }
  let shot;
  if (spec.full) {
    const metrics = await cdp.cmd('Page.getLayoutMetrics');
    const size = metrics.cssContentSize;
    shot = await cdp.cmd('Page.captureScreenshot', {
      format: 'png', fromSurface: true, captureBeyondViewport: true,
      clip: {x: 0, y: 0, width: Math.max(1, Math.ceil(size.width)), height: Math.max(1, Math.ceil(size.height)), scale: 1}
    });
  } else {
    shot = await cdp.cmd('Page.captureScreenshot', {format: 'png', fromSurface: true});
  }
  fs.mkdirSync(path.dirname(out), {recursive: true});
  fs.writeFileSync(out, Buffer.from(shot.data, 'base64'));
  return {name: spec.name || path.basename(out), out, width, height, full: !!spec.full, mobile: !!spec.mobile, errors: [...cdp.errors]};
}

async function main() {
  const preset = arg('--preset');
  let specs;
  if (preset) {
    const presetPath = ['pages', 'report'].includes(preset) ? path.resolve(root, 'scripts', 'screenshot-presets.json') : path.resolve(root, preset);
    specs = JSON.parse(fs.readFileSync(presetPath, 'utf8'));
    if (!Array.isArray(specs)) specs = specs.specs;
    if (!Array.isArray(specs)) throw new Error('批量预设必须是数组');
  } else {
    if (!arg('--url') || !arg('--out')) throw new Error('需要 --url 和 --out，或使用 --preset report');
    specs = [{
      name: arg('--name', path.basename(arg('--out'))),
      url: arg('--url'),
      out: arg('--out'),
      width: arg('--width', 1440),
      height: arg('--height', 900),
      mobile: flag('--mobile'),
      full: flag('--full'),
      wait: arg('--wait', 1500),
      selector: arg('--selector'),
      hide: allArg('--hide'),
      clicks: allArg('--click')
    }];
  }
  await ensureChrome();
  const cdp = await connectPage();
  const results = [];
  let failed = false;
  try {
    for (const spec of specs) {
      try {
        const result = await shoot(cdp, spec);
        results.push(result);
        console.error(`[ok] ${result.name} -> ${path.relative(root, result.out)} (${result.width}x${result.height}${result.full ? ', full' : ''})${result.errors.length ? ', console errors: ' + result.errors.length : ''}`);
      } catch (error) {
        failed = true;
        results.push({name: spec.name, out: spec.out, error: error.message});
        console.error(`[fail] ${spec.name || spec.out}: ${error.message}`);
      }
    }
  } finally {
    cdp.close();
  }
  console.log(flag('--json') ? JSON.stringify(results, null, 2) : JSON.stringify({captured: results.filter(r => !r.error).length, failed: results.filter(r => r.error).length, results}, null, 2));
  process.exitCode = failed ? 1 : 0;
}

main().catch(error => { console.error(error.message); process.exitCode = 1; });
