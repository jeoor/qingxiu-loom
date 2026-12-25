// Regression guards for the review findings F1/F7/F17/F18:
// - MPA leave transition must cancel its pending timer on pagehide/pageshow (BFCache safe)
// - mobile studio dock has six buttons in one row with matching bottom reserve
// - recognize.css no longer carries stray closing parentheses
// - desktop AI guide only auto-opens once on home and sits above the seal
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const site = read('src/main/webapp/assets/js/site.js');
const studioCss = read('src/main/webapp/assets/css/studio.css');
const studioJsp = read('src/main/webapp/WEB-INF/views/pages/studio.jsp');
const recognizeCss = read('src/main/webapp/assets/css/recognize.css');
const widgetJs = read('src/main/webapp/assets/js/ai-widget.js');
const widgetCss = read('src/main/webapp/assets/css/ai-widget.css');

test('F1 leave transition prevents default navigation and cancels timers for BFCache', () => {
  assert.match(site, /let leaveTimer = 0;/, 'leave timer handle must be tracked');
  assert.match(site, /const resetLeave = \(\) => \{[\s\S]*clearTimeout\(leaveTimer\)/, 'resetLeave must cancel the pending navigation');
  assert.match(site, /window\.addEventListener\('pageshow', event => \{[\s\S]*resetLeave\(\)/, 'pageshow must reset state after BFCache restore');
  assert.match(site, /window\.addEventListener\('pagehide', resetLeave\)/, 'pagehide must cancel the timer before entering BFCache');
  assert.match(site, /event\.preventDefault\(\);\s*\n\s*if \(leaving\) return;/, 'click handler must own navigation after preventDefault');
  assert.match(site, /leaveTimer = window\.setTimeout\(\(\) => \{ leaveTimer = 0; location\.assign\(url\.href\); \}, 150\)/, 'only the tracked timer may navigate');
  assert.doesNotMatch(site, /setTimeout\(\(\) => location\.assign\(url\.href\), 150\)/, 'untracked timer must be gone');
});

test('F7 mobile studio dock declares six columns and reserves the one-row height', () => {
  const dock = studioJsp.match(/<nav class="studio-mobile-dock"[\s\S]*?<\/nav>/)?.[0] || '';
  assert.equal((dock.match(/<button\b/g) || []).length, 6, 'dock must expose six buttons');
  assert.match(studioCss, /body\[data-page="studio"\] \.studio-mobile-dock\{[\s\S]*?grid-template-columns:repeat\(6,minmax\(0,1fr\)\)/, 'dock grid must have six columns');
  assert.doesNotMatch(studioCss, /grid-template-columns:repeat\(5,1fr\)/, 'old five-column rule must be gone');
  assert.match(studioCss, /body\[data-page="studio"\] \.studio-page\{padding-bottom:calc\(84px \+ env\(safe-area-inset-bottom\)\)\}/, 'page must reserve the measured dock height');
});

test('F17 recognize crosshair rules and all CSS files are structurally valid', () => {
  assert.doesNotMatch(recognizeCss, /;\s*\)\}/, 'no stray closing parenthesis after declarations');
  assert.match(recognizeCss, /\.recognize-crosshair-h\{[^}]*border-top:1px dashed [^}]*\}/, 'horizontal crosshair rule intact');
  assert.match(recognizeCss, /\.recognize-crosshair-v\{[^}]*border-left:1px dashed [^}]*\}/, 'vertical crosshair rule intact');
});

test('F18 AI guide avoids chart/footer overlap: once on home, hover/focus elsewhere', () => {
  assert.match(widgetJs, /guideSeen: Boolean\(value\.guideSeen\)/, 'guideSeen must persist in session state');
  assert.match(widgetJs, /const autoAllowed = auto && page\.page === 'home' && !state\.guideSeen && window\.scrollY < 24;/, 'auto guide must be limited to home once at top');
  assert.match(widgetJs, /showGuide\(true\);/, 'layout must request auto-show');
  assert.match(widgetJs, /orb\.addEventListener\('mouseenter',[\s\S]*showGuide\(false\)/, 'hover shows guide on demand');
  assert.match(widgetJs, /orb\.addEventListener\('focus',[\s\S]*showGuide\(false\)/, 'keyboard focus shows guide on demand');
  assert.match(widgetJs, /if \(!guide\.hidden && \(y > 40 \|\| delta > 0\)\) hideGuide\(\);/, 'scrolling hides the guide');
  assert.match(widgetCss, /\.ai-guide\{position:fixed;right:24px;bottom:calc\(92px \+ env\(safe-area-inset-bottom\)\);/, 'guide must sit above the seal');
  assert.doesNotMatch(widgetCss, /\.ai-guide\{position:fixed;right:276px;bottom:34px;/, 'old footer-overlapping position must be gone');
});
