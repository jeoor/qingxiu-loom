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
  assert.ok(js.includes("patternPages(art, 'hat-print')") && !js.includes("patternPages(art, 'hat-preview')"), 'only the print root is built; no separate preview sheets');
  assert.ok(js.includes('url(#${prefix}-glue)') && js.includes('clip-path="url(#${prefix}-top)"'), 'print clip and pattern ids must be namespaced');
  assert.ok(css.includes('@page{size:A4 landscape;margin:6mm}'), 'print must be A4 landscape');
  assert.ok(css.includes('width:285mm;height:198mm'), 'print sheets must be 285 × 198 mm (A4 minus 6 mm margins)');
  assert.ok(css.includes('body > *:not(#hat-pattern-print-root){display:none!important}'), 'print must hide the site and keep only the print root');
});

test('studio 3D toggle renders the hat and print runs directly', () => {
  assert.ok(jsp.includes('id="studio-print-open"') && jsp.includes('data-studio-print'), 'studio top/mobile print buttons must exist');
  assert.ok(!jsp.includes('hat-pattern-dialog'), 'the standalone papercraft preview dialog is removed');
  assert.ok(layout.includes('assets/css/hat-pattern.css'), 'layout must load papercraft CSS');
  assert.ok(/page eq 'studio'/.test(layout), 'layout should scope papercraft assets to studio');
  assert.ok(!site.includes('mountHatPattern'), 'studio page no longer mounts a papercraft preview dialog');
  assert.ok(js.includes('export function createStudioHatPreview(') && js.includes('export async function printHatPattern('), 'hat module must export the studio 3D preview and direct print');
  assert.ok(js.includes("import('../vendor/three/three.module.js')"), 'Three.js must load lazily for the papercraft preview');
  assert.ok(!/from '\.\.\/vendor\/three/.test(js), 'Three.js must not be a static import');
  assert.ok(js.includes("import {composeCanvas} from './raster-assets.js"), 'papercraft texture must be composed from the current design');
});

test('canvas loading uses the flat embroidered-hoop stitch animation instead of a generic spinner', () => {
  const polish = read('src/main/webapp/assets/css/polish.css');
  const uiState = read('src/main/webapp/assets/js/ui-state.js');
  const studioJs = read('src/main/webapp/assets/js/studio.js');
  assert.ok(jsp.includes('class="stitch-loader"') && jsp.includes('stitch-loader-ring') && jsp.includes('pathLength="100"') && jsp.includes('stitch-loader-clamp'), 'SSR canvas loader uses the stitch hoop SVG');
  assert.ok(!jsp.includes('ui-spinner ui-spinner--lg ui-spinner--dark'), 'SSR canvas no longer uses the rotating ring spinner');
  assert.ok(uiState.includes('export function createStitchLoader()') && uiState.includes('stitch-loader-knot'), 'dynamic canvas loader shares the stitch hoop');
  assert.ok(studioJs.includes('createStitchLoader') && !studioJs.includes("spinner.className='ui-spinner"), 'dynamic canvas loading uses the stitch hoop, not the spinner');
  assert.ok(polish.includes('.stitch-loader-ring{') && polish.includes('animation:stitch-run'), 'running-stitch ring animates');
  assert.ok(polish.includes('stroke-dasharray:4.2 4.8') && polish.includes('@keyframes stitch-run'), 'stitch dashes travel around the hoop');
  assert.ok(!polish.includes('radial-gradient(circle at 50% 44%,rgba(201,168,111,.14)'), 'canvas loading surface is flat ink, no radial highlight');
  assert.ok(!/\.stitch-loader[^}]*box-shadow/.test(polish) && !/\.stitch-loader[^}]*filter/.test(polish), 'stitch loader stays flat without glow');
});
