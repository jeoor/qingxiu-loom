// Regression guard for the studio papercraft preview/print feature.
// Pure static checks: no browser/Three.js/MySQL needed in CI.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const js = read('src/main/webapp/assets/js/hat-pattern.js');
const css = read('src/main/webapp/assets/css/hat-pattern.css');
const jsp = read('src/main/webapp/WEB-INF/views/pages/studio.jsp');
const layout = read('src/main/webapp/WEB-INF/views/layout.jsp');
const site = read('src/main/webapp/assets/js/site.js');
const number = name => {
  const match = js.match(new RegExp(`(?:const |, )${name} = ([0-9.]+)`));
  assert.ok(match, `missing constant ${name}`);
  return Number(match[1]);
};

test('papercraft geometry is closed and fits A4 landscape', () => {
  assert.equal(number('PAGE_W'), 285);
  assert.equal(number('PAGE_H'), 198);
  assert.equal(number('BODY_TOP'), 11);
  assert.equal(number('BODY_H'), 130);
  assert.equal(number('BODY_LEN'), 600);
  assert.equal(number('BAND'), 30);
  assert.equal(number('HEAD_CM') + number('EASE_CM'), 60);
  // 275 + 275 + rotated 50 mm tail = 600 mm finished circumference.
  assert.deepEqual(js.match(/const BODY_PAGE_WIDTHS = \[([^\]]+)\]/)?.[1].split(',').map(Number), [275, 275]);
  assert.ok(js.includes('viewBox="550 0 50 130"'), 'tail must cover the last 50 mm of the body');
  assert.ok(js.includes('translate(150 142) rotate(90)'), 'tail must be rotated onto page 2');
  const finished = (number('HEAD_CM') + number('EASE_CM')) * 10;
  const topRadius = finished / (2 * Math.PI);
  assert.ok(Math.abs(finished - 600) < 1e-9);
  assert.ok(topRadius < number('PAGE_H') / 2, 'top circle must fit inside 198 mm page height');
  // 3 sheets: two body pages plus one full top circle.
  assert.ok(/function patternPages\(art, prefix\)\{\s*return \[bodyPiece\(0, art, prefix\), bodyPiece\(1, art, prefix\) \+ bodyTail\(art, prefix\), topCircle\(art, prefix\)\];/.test(js));
  // Glue tabs stay inside the body height.
  const closure = js.match(/const edge = \[\[20, 56\], \[64, 100\], \[108, 126\]\]/);
  assert.ok(closure, 'closure glue tabs must remain inside the 0–130 mm tail edge');
  assert.ok(js.includes('const topTabs') || js.includes('bodyTopTabs'), 'traces of papercraft glue tabs must remain');
});

test('printed A4 sheets contain no text and never reference duplicated SVG ids', () => {
  assert.ok(!/<text\b/.test(js), 'pattern sheets must not print any text');
  assert.ok(js.includes("patternPages(art, 'hat-preview')") && js.includes("patternPages(art, 'hat-print')"), 'preview and print must use separate SVG id prefixes');
  assert.ok(js.includes('url(#${prefix}-glue)') && js.includes('clip-path="url(#${prefix}-top)"'), 'preview/print clip and pattern ids must be namespaced');
  assert.ok(css.includes('@page{size:A4 landscape;margin:6mm}'), 'print must be A4 landscape');
  assert.ok(css.includes('width:285mm;height:198mm'), 'print sheets must be 285 × 198 mm (A4 minus 6 mm margins)');
  assert.ok(css.includes('body > *:not(#hat-pattern-print-root){display:none!important}'), 'print must hide the site and keep only the print root');
});

test('studio entry, dialog, lazy 3D and print wiring stay connected', () => {
  for (const fragment of ['id="studio-pattern-open"', 'id="hat-pattern-dialog"', 'id="hat-pattern-print"', 'data-studio-pattern', 'data-hat-tab="sheets"', 'data-hat-view="inside"']) {
    assert.ok(jsp.includes(fragment), `studio.jsp missing ${fragment}`);
  }
  assert.ok(layout.includes('assets/css/hat-pattern.css'), 'layout must load papercraft CSS');
  assert.ok(/page eq 'studio'/.test(layout), 'layout should scope papercraft assets to studio');
  assert.ok(site.includes("import('./hat-pattern.js?v=") && site.includes('mountHatPattern()'), 'studio page must mount the papercraft dialog');
  assert.ok(js.includes("import('../vendor/three/three.module.js')"), 'Three.js must load lazily for the papercraft preview');
  assert.ok(!/from '\.\.\/vendor\/three/.test(js), 'Three.js must not be a static import');
  assert.ok(js.includes('window.__studioAi?.getDesign?.()'), 'papercraft must use the current studio design');
  assert.ok(js.includes("import {composeCanvas} from './raster-assets.js"), 'papercraft texture must be composed from the current design');
});
