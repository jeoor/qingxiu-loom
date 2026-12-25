import fs from 'node:fs';
const args = process.argv.slice(2);
const arg = (name, fallback) => { const i = args.indexOf(name); return i >= 0 ? (args[i + 1] ?? fallback) : fallback; };
const base = arg('--base', 'https://qxzz.kayro.cn').replace(/\/+$/, '');
const users = Math.max(1, Number(arg('--users', '1')));
const durationMs = Math.max(1000, Number(arg('--duration', '15')) * 1000);
const thinkMs = Math.max(0, Number(arg('--think', '2000')));
const includeExternal = args.includes('--include-external');
const waterfallPath = arg('--waterfall', '.runtime/prod-waterfall.json');
const waterfall = JSON.parse(fs.readFileSync(waterfallPath, 'utf8'));
const pages = ['/', '/catalog'];
const sameOrigin = (url) => new URL(url).origin === new URL(base).origin;
const resources = {};
for (const page of pages) {
  const entries = waterfall[page]?.entries || [];
  resources[page] = [...new Map(entries.map(e => [e.name, e])).values()]
    .filter(e => includeExternal || sameOrigin(e.name));
}
const stats = { users, durationMs, includeExternal, pages: {}, pageLoads: 0, sameRequests: 0, extRequests: 0, errors: 0, statuses: {}, failures: {}, loadTimes: [], thinkMs };
const endAt = Date.now() + durationMs;
const sleep = ms => new Promise(r => setTimeout(r, ms));
function inc(map, key) { map[key] = (map[key] || 0) + 1; }
async function fetchWith(user, url, conditionals) {
  const headers = {};
  if (user.cookies) headers.Cookie = user.cookies;
  if (conditionals?.etag) headers['If-None-Match'] = conditionals.etag;
  if (conditionals?.lastModified) headers['If-Modified-Since'] = conditionals.lastModified;
  const r = await fetch(url, {headers, cache: 'no-store', signal: AbortSignal.timeout(15000)});
  const body = await r.arrayBuffer();
  const setCookie = r.headers.getSetCookie?.() || [];
  for (const c of setCookie) {
    const pair = c.split(';')[0];
    if (pair && !pair.endsWith('=')) user.cookies = user.cookies ? `${user.cookies}; ${pair}` : pair;
  }
  const isSame = sameOrigin(url);
  if (isSame) stats.sameRequests++; else stats.extRequests++;
  inc(stats.statuses, String(r.status));
  if (!r.ok && r.status !== 304) { stats.errors++; inc(stats.failures, `http ${r.status} ${new URL(url).pathname}`); }
  if (r.status !== 304) user.cache.set(url, {etag: r.headers.get('etag'), lastModified: r.headers.get('last-modified')});
  return r.status;
}
async function loadPage(user, page) {
  const start = performance.now();
  const pageUrl = new URL(base + page).href;
  try {
    const cond = user.cache.get(pageUrl);
    const status = await fetchWith(user, pageUrl, cond);
    if (!status || status >= 400) return;
    const list = resources[page];
    let index = 0;
    const workers = Array.from({length: Math.min(6, list.length)}, async () => {
      while (index < list.length) {
        const item = list[index++];
        try { await fetchWith(user, item.name, user.cache.get(item.name)); }
        catch (e) { stats.errors++; inc(stats.failures, e.name || e.message || 'fetch'); }
      }
    });
    await Promise.all(workers);
  } catch (e) { stats.errors++; inc(stats.failures, e.name || e.message || 'page'); }
  stats.pageLoads++;
  stats.loadTimes.push(performance.now() - start);
}
async function virtualUser(id) {
  const user = {cookies: '', cache: new Map(), page: 0};
  while (Date.now() < endAt) {
    const page = pages[user.page++ % pages.length];
    await loadPage(user, page);
    if (Date.now() + thinkMs < endAt) await sleep(thinkMs);
  }
}
await Promise.all(Array.from({length: users}, (_, i) => virtualUser(i)));
stats.loadTimes.sort((a, b) => a - b);
const pct = p => stats.loadTimes[Math.min(stats.loadTimes.length - 1, Math.max(0, Math.ceil(stats.loadTimes.length * p) - 1))] || 0;
stats.pageLoadMs = {p50: Number(pct(.50).toFixed(0)), p95: Number(pct(.95).toFixed(0)), max: Number((stats.loadTimes.at(-1) || 0).toFixed(0))};
stats.rps = Number(((stats.sameRequests + stats.extRequests) / (durationMs / 1000)).toFixed(1));
stats.sameRps = Number((stats.sameRequests / (durationMs / 1000)).toFixed(1));
delete stats.loadTimes;
console.log(JSON.stringify(stats));
const out = arg('--json', '');
if (out) fs.writeFileSync(out, JSON.stringify(stats, null, 2) + '\n', 'utf8');
if (stats.errors) process.exitCode = 1;
