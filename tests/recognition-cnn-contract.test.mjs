// Guards the optional local tiny-CNN training path and its pure-Java runtime.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const trainer = read('training/recognition/train_tiny_cnn.py');
const java = read('src/main/java/cn/qingxiu/service/RecognitionCnn.java');
const service = read('src/main/java/cn/qingxiu/service/PatternRecognitionService.java');
const api = read('src/main/java/cn/qingxiu/web/ApiServlet.java');

test('optional tiny CNN uses all three catalog views and angle-safe augmentation', () => {
  assert.ok(trainer.includes('displayVariant') && trainer.includes('row.get("gallery")'));
  assert.ok(trainer.includes('def random_angle') && trainer.includes('rng.uniform(-180, 180)'));
  assert.ok(trainer.includes('Image.Transform.AFFINE') && trainer.includes('FLIP_LEFT_RIGHT'));
  assert.ok(trainer.includes('Image.Transform.PERSPECTIVE') && trainer.includes('make_background'));
  assert.ok(trainer.includes('paste_with_shadow') && trainer.includes('motion_blur'));
  assert.ok(trainer.includes('jpeg_roundtrip') && trainer.includes('visible_luma'));
  assert.ok(trainer.includes('UNKNOWN_ID') && trainer.includes('make_unknown_image'));
  assert.ok(trainer.includes('make_random_texture') && trainer.includes('make_mosaic_negative'));
  assert.ok(trainer.includes('unknownTest') && trainer.includes('unknownVal'));
  assert.ok(trainer.includes('"enabled": True') && trainer.includes('"version": "tiny-cnn-v2"'));
  assert.ok(trainer.includes('class TinyCnn') && trainer.includes('fold_conv_bn'));
});

test('pure-Java CNN inference is optional and falls back to the existing recognizer', () => {
  assert.ok(java.includes('class RecognitionCnn') && java.includes('global average'));
  assert.ok(java.includes('assets/data/recognition-cnn.json') && java.includes('minProb'));
  assert.ok(java.includes('loaded = false') && java.includes('state = "missing"'));
  assert.ok(service.includes('cnnRecognize(') && service.includes('tiny-cnn-v2'));
  assert.ok(api.includes('cnnRecognize(') && api.includes('cnnPath') && api.includes('cnnRejected'));
  assert.ok(service.includes('CnnDecision') && java.includes('boolean rejected'));
  assert.ok(fs.existsSync(path.join(root, 'training/recognition/README.md')));
});
