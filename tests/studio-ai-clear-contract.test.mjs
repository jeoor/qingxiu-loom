// Regression guard: the studio AI proposal can explicitly clear the canvas
// instead of pretending SET_BACKGROUND/ADD_MOTIF replaces existing objects.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const server = read('ai-service/src/server.mjs');
const studio = read('src/main/webapp/assets/js/studio.js');

test('AI propose_design_edit schema and prompt expose CLEAR_CANVAS', () => {
  assert.ok(server.includes('Type.Literal("CLEAR_CANVAS")'), 'schema must allow CLEAR_CANVAS');
  assert.ok(server.includes('if (action.type === "CLEAR_CANVAS") {'), 'Node validator must normalize CLEAR_CANVAS');
  assert.ok(server.includes('actions.push({ type: "CLEAR_CANVAS" })'), 'normalized proposal must carry CLEAR_CANVAS');
  assert.ok(/用户要求“清空画布\/重新开始”时先加 CLEAR_CANVAS/.test(server), 'tool description must tell the model to clear explicitly');
  assert.ok(server.includes('不要用 SET_BACKGROUND 或 ADD_MOTIF 冒充清空'), 'prompt must forbid pretending a background/add is a clear');
  assert.ok(server.includes('if (type === "CLEAR_CANVAS") return "CLEAR_CANVAS"'), 'trace summary must include CLEAR_CANVAS');
});

test('studio review clears objects before later ADD_MOTIF overlap checks', () => {
  const start = studio.indexOf("if (action.type === 'CLEAR_CANVAS')");
  const add = studio.indexOf("if (action.type !== 'ADD_MOTIF')", start);
  assert.ok(start > 0 && add > start, 'CLEAR_CANVAS must be handled before ADD_MOTIF');
  const block = studio.slice(start, add);
  assert.ok(block.includes('next.objects = []'), 'CLEAR_CANVAS must empty next.objects');
  assert.ok(block.includes('changed = true'), 'clearing existing objects must count as a change');
  assert.ok(block.includes('清空画布图案'), 'review step should explain the clear action');
  assert.ok(studio.includes('第 ${index + 1} 步与其他图案重叠过多'), 'overlap guard should remain for non-cleared layouts');
});
