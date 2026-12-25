// Guards for the site-wide motion system: page enter/leave, flat image/skeleton loading,
// restrained hover/active feedback, and performance-safe properties only.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const motion = read('src/main/webapp/assets/css/motion.css');
const uiState = read('src/main/webapp/assets/css/ui-state.css');
const dialogs = read('src/main/webapp/assets/css/dialogs.css');
const site = read('src/main/webapp/assets/js/site.js');

test('pages enter and leave with short transform/opacity moves, never blanking the page', () => {
  assert.match(motion, /@keyframes page-enter\{[\s\S]*opacity:0;transform:translate3d\(0,10px,0\) scale\(\.997\)/);
  assert.match(motion, /body:not\(\[data-page="studio"\]\):not\(\[data-page="works"\]\):not\(\[data-page="recognize"\]\) main\{[\s\S]*animation:page-enter/);
  assert.match(motion, /html\.page-leaving main\{[\s\S]*opacity:\.86;[\s\S]*transform:translate3d\(0,-6px,0\) scale\(\.996\)/);
  assert.match(motion, /transition:opacity 150ms var\(--motion-ease-out\),transform 150ms var\(--motion-ease-out\)/);
  assert.match(site, /leaveTimer = window\.setTimeout\(\(\) => \{ leaveTimer = 0; location\.assign\(url\.href\); \}, 150\)/,
    'leave transition must stay short and keep a cancellable timer handle');
  assert.match(site, /event\.persisted[\s\S]*page-reenter/, 'bfcache returns replay the enter move');
  assert.match(site, /link\.dataset\.noTransition/, 'links can opt out');
  assert.match(site, /url\.pathname\.startsWith\('\/assets\/'\)/, 'asset links are not intercepted');
  assert.ok(!/page-leaving body[^}]*opacity:0/.test(motion), 'body must not blank on leave');
});

test('hero, cards, controls and mobile menu use restrained keyframes and compositor-friendly transitions', () => {
  assert.match(motion, /@keyframes rise-in\{/);
  assert.match(motion, /body\[data-page="home"\] \.hero-copy > \*\{[\s\S]*animation:rise-in/);
  assert.match(motion, /\.pattern-card:hover[\s\S]*translateY\(-3px\)/);
  assert.match(motion, /\.home-art:hover>img\{transform:scale\(1\.03\)\}/);
  assert.match(motion, /\.btn:hover:not\(:disabled\),\.tool-btn:hover:not\(:disabled\)\{transform:translateY\(-1px\)\}/);
  assert.match(motion, /\.btn:active:not\(:disabled\)[\s\S]*transform:scale\(\.975\)/);
  assert.match(motion, /@keyframes motion-menu-in\{from\{opacity:0;transform:translateY\(-8px\) scale\(\.985\)\}/);
  assert.match(dialogs, /@keyframes dialog-in\{from\{opacity:0;transform:translateY\(10px\) scale\(\.99\)\}/);
  assert.match(dialogs, /@keyframes dialog-out\{to\{opacity:0;transform:translateY\(8px\) scale\(\.99\)\}/);
  assert.match(motion, /\.recognize-card,\.recognize-empty-card\{animation:rise-in/);
  assert.equal((motion.match(/will-change:/g) || []).length, 1, 'will-change is reserved for the leaving state only');
});

test('image/skeleton loading and route thread stay flat and avoid paint-heavy effects', () => {
  assert.ok(!/blur\(/.test(motion), 'image reveal must not animate blur filters');
  assert.match(motion, /\.media-overlay\{[\s\S]*background:#ece6da/);
  assert.ok(!/background-position/.test(motion), 'no shimmer sweep in image loading');
  assert.ok(!/linear-gradient|radial-gradient|repeating-linear-gradient/.test(motion), 'motion.css stays flat');
  assert.match(uiState, /--ui-loading-shimmer: #ece6da/);
  assert.match(uiState, /@keyframes ui-shimmer \{ 0%,100% \{ opacity: \.58; \} 50% \{ opacity: 1; \} \}/);
  assert.match(uiState, /\.ui-route-progress::before \{[\s\S]*background: var\(--gold\)/);
  const routeRule = uiState.slice(uiState.indexOf('.ui-route-progress::before'), uiState.indexOf('html.page-leaving .ui-route-progress'));
  assert.ok(!/gradient/.test(routeRule), 'route progress is a flat gold line');
});
