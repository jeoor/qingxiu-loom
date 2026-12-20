import assert from 'node:assert/strict';
import {test} from 'node:test';

globalThis.document = {body: {dataset: {base: '/'}}};
class Storage {
  data = new Map();
  getItem(key) { return this.data.get(key) ?? null; }
  setItem(key, value) { this.data.set(key, String(value)); }
  removeItem(key) { this.data.delete(key); }
  clear() { this.data.clear(); }
}
globalThis.localStorage = new Storage();
globalThis.sessionStorage = new Storage();
let chain = Promise.resolve();
Object.defineProperty(globalThis, 'navigator', {
  value: {locks: {request(_name, _options, action) {
    const result = chain.then(action);
    chain = result.catch(() => {});
    return result;
  }}},
  configurable: true
});

const {freshDesign, saveWork, listWorks, restoreVersion, getDraft, saveDraft} =
  await import('../src/main/webapp/assets/js/work-store.js');

test('guest workspace stays local unless signed in', async () => {
  localStorage.clear();
  sessionStorage.clear();
  assert.deepEqual(await listWorks(), []);
  await assert.rejects(() => saveWork(freshDesign()), error => error.code === 'AUTH_REQUIRED');
  await assert.rejects(() => restoreVersion('42', '7', 2), error => error.code === 'AUTH_REQUIRED');
});

test('draft updates in one tab do not replace an existing draft in another', () => {
  localStorage.clear();
  const tabA = new Storage();
  const tabB = new Storage();
  globalThis.sessionStorage = tabA;
  saveDraft({...freshDesign(), title: '草稿A'});
  globalThis.sessionStorage = tabB;
  saveDraft({...freshDesign(), title: '草稿B'});
  assert.equal(getDraft().title, '草稿B');
  globalThis.sessionStorage = tabA;
  assert.equal(getDraft().title, '草稿A');
});

test('fresh design honours the saved cloth preference and starts empty', () => {
  localStorage.clear();
  localStorage.setItem('qingxiu:preferences', JSON.stringify({cloth: '#F7F5EF'}));
  const design = freshDesign();
  assert.equal(design.schemaVersion, 3);
  assert.equal(design.canvas.width, 600);
  assert.equal(design.canvas.background, '#F7F5EF');
  assert.deepEqual(design.objects, []);
});
