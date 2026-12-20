// Guard that the studio AI action surface covers all studio operations except
// account/admin (clear, arrange, export JSON, papercraft preview/print, ...).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const server = read('ai-service/src/server.mjs');
const java = read('src/main/java/cn/qingxiu/service/SiteCommandService.java');
const studio = read('src/main/webapp/assets/js/studio.js');
const commands = read('src/main/webapp/assets/js/site-commands.js');

test('server, AI prompt and browser handlers cover all studio actions', () => {
  for (const action of ['studio.export_json', 'studio.print_papercraft', 'studio.arrange']) {
    assert.ok(java.includes(`ActionDef("${action}", "studio"`), `Java action whitelist missing ${action}`);
    assert.ok(studio.includes(`'${action}':`), `studio page handler missing ${action}`);
    assert.ok(commands.includes(`'${action}'`), `site-commands labels/hints missing ${action}`);
    assert.ok(server.includes(action), `AI prompt missing ${action}`);
  }
  assert.ok(java.includes('"CLEAR_CANVAS"'), 'Java proposal whitelist must allow CLEAR_CANVAS');
  assert.ok(!java.includes('studio.preview_papercraft') && !studio.includes("'studio.preview_papercraft'"), 'papercraft preview dialog action must be removed');
  assert.ok(studio.includes('createStudioHatPreview(') && studio.includes("import('./hat-pattern.js?v="), '3D view must lazy-load the bucket-hat preview');
  assert.ok(studio.includes('printHatPattern(structuredClone(design))'), 'print action must print the current design directly without a preview dialog');
  assert.ok(studio.includes('proposeArrangement(') && studio.includes('loadMotifImage('), 'arrange handler must use the shared arrangement helper and motif ratio');
  assert.ok(studio.includes("'studio.export_json': async () => { onExportJson(); }"), 'export_json must download the current design JSON');
  assert.ok(commands.includes("if (type === 'studio.arrange')") || commands.includes("'studio.arrange'"), 'arrange must have confirmation copy');
  assert.ok(commands.includes('studio.arrange') && commands.includes("'studio.arrange'"), 'arrange must be in the confirmation set and labels');
  assert.ok(/studio\.arrange.*需确认|需确认.*studio\.arrange/.test(server), 'AI prompt should mark studio.arrange as requiring confirmation');
  assert.ok(server.includes('用户说“打印/打印图纸/纸模打印”时用 studio.print_papercraft'), 'AI prompt must route print requests to print_papercraft');
});

test('arrangement helper produces ring/grid within bounds and keeps other layers', async () => {
  const {proposeArrangement} = await import(pathToFileURL(path.join(root, 'src/main/webapp/assets/js/arrangement.js')).href);
  const base = {
    canvas: {width: 600, height: 600, background: '#182E43'},
    objects: [
      {id: 'selected', asset: 'a', left: 300, top: 300, width: 200, angle: 0, flipX: false, flipY: false},
      {id: 'other', asset: 'b', left: 100, top: 100, width: 80, angle: 0, flipX: false, flipY: false}
    ]
  };
  const ring = proposeArrangement(base, 'selected', {kind: 'ring', count: 6, gap: 24, ratio: 1});
  assert.equal(ring.total, 6);
  assert.equal(ring.design.objects.length, 7);
  assert.ok(ring.design.objects.some(item => item.id === 'other'), 'other layer must stay');
  assert.ok(ring.design.objects.some(item => item.id === 'selected'), 'selected id must be kept');
  for (const item of ring.design.objects) {
    assert.ok(item.left >= 0 && item.left <= 600 && item.top >= 0 && item.top <= 600, 'arranged motifs must stay in canvas');
  }
  const grid = proposeArrangement(base, 'selected', {kind: 'grid', rows: 2, columns: 3, gap: 24, ratio: 1.4});
  assert.equal(grid.total, 6);
  assert.equal(grid.design.objects.length, 7);
  assert.equal(grid.added, 5);
});
