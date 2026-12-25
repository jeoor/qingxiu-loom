// The project check script must catch structural CSS errors, not only JavaScript syntax.
import test from 'node:test';
import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const python = process.env.PYTHON || (process.platform === 'win32' ? 'python' : 'python3');
const runCss = files => spawnSync(python, ['-S', path.join(root, 'scripts/css_syntax.py'), ...files], {encoding: 'utf8'});

test('CSS checker rejects the original stray-paren mistake and unterminated blocks', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'qingxiu-css-'));
  try {
    const broken = path.join(dir, 'broken.css');
    fs.writeFileSync(broken, '.a{color:red;)}\n', 'utf8');
    const result = runCss([broken]);
    assert.notEqual(result.status, 0, 'broken CSS must fail');
    assert.match(result.stdout, /mismatched '\)'/, 'error must name the mismatched parenthesis');

    const unclosed = path.join(dir, 'unclosed.css');
    fs.writeFileSync(unclosed, '.a{color:red;\n', 'utf8');
    const second = runCss([unclosed]);
    assert.notEqual(second.status, 0, 'unclosed block must fail');
    assert.match(second.stdout, /unclosed '\{'/);

    const valid = path.join(dir, 'valid.css');
    fs.writeFileSync(valid, '@media(max-width:700px){.a{content:"}";background:url(data:image/png;base64,AAA=)}}\n', 'utf8');
    assert.equal(runCss([valid]).status, 0, 'quoted/comment tokens must not confuse the checker');
  } finally {
    fs.rmSync(dir, {recursive: true, force: true});
  }
});

test('all repository CSS passes the checker', () => {
  const cssDir = path.join(root, 'src/main/webapp/assets/css');
  const files = fs.readdirSync(cssDir).filter(name => name.endsWith('.css')).map(name => path.join(cssDir, name));
  const result = runCss(files);
  assert.equal(result.status, 0, result.stdout || result.stderr);
});
