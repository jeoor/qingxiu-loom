// Adaptive AI entry: capsule on home/general pages, inline "AI 回复" inside community
// comments dialog, floating capsule yields to modal/comment context, draft only inserts
// into the textarea (never auto-publishes).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const widgetJsp = read('src/main/webapp/WEB-INF/views/fragments/ai-widget.jsp');
const widgetJs = read('src/main/webapp/assets/js/ai-widget.js');
const widgetCss = read('src/main/webapp/assets/css/ai-widget.css');
const communityJsp = read('src/main/webapp/WEB-INF/views/pages/community.jsp');
const communityJs = read('src/main/webapp/assets/js/community.js');
const communityCss = read('src/main/webapp/assets/css/embroidery.css');

test('home/general pages keep a woven capsule that opens the AI panel', () => {
  assert.ok(widgetJsp.includes('ai-widget-capsule') && widgetJsp.includes('id="ai-widget-capsule-label"') && widgetJsp.includes('id="ai-widget-capsule-hint"'), 'capsule markup with dynamic label/hint must exist');
  assert.ok(widgetJs.includes('minimized: true, open: false') && widgetJs.includes("minimized: true,\n      open: false"), 'AI widget must start collapsed as a capsule');
  assert.ok(widgetJs.includes("home: ['问纹样 · 找来源', '青绣 AI']") && widgetJs.includes("community: ['问作品 · 聊赏析', '青绣 AI']"), 'capsule copy must adapt by page context');
  assert.ok(widgetJs.includes('capsuleLabel.textContent') && widgetJs.includes('capsuleHint.textContent'), 'capsule copy must be applied');
  assert.ok(widgetCss.includes('.ai-widget-capsule{') && widgetCss.includes('.ai-widget[data-minimized="true"] .ai-widget-capsule{display:flex}'), 'capsule must have visible styles when minimized');
  assert.ok(widgetCss.includes('body.dialog-open .ai-widget{opacity:0;pointer-events:none'), 'floating capsule must yield to open dialogs');
});

test('comment dialog gets an inline AI reply trigger and a draft panel', () => {
  assert.ok(communityJsp.includes('id="community-ai-reply"') && communityJsp.includes('AI 回复') && communityJsp.includes('id="community-ai-draft"'), 'comment form must contain AI reply button + draft panel');
  assert.ok(communityCss.includes('.community-ai-reply{') && communityCss.includes('.community-ai-draft{'), 'inline AI reply and paper draft card must be styled');
  assert.ok(communityJs.includes("event.target.closest('#community-ai-reply')") && communityJs.includes('toggleAiDraft()'), 'button must toggle the draft');
  assert.ok(communityJs.includes("api('agent/runs'") && communityJs.includes('page:\'community\'') && communityJs.includes('agent/runs/${encodeURIComponent'), 'draft must use the real agent run API with community context');
  assert.ok(communityJs.includes('body.value=aiDraftText.slice(0,500)') && communityJs.includes('不会自动发表'), 'draft may only fill the textarea and must not auto-publish');
  assert.ok(communityJs.includes("dialog?.addEventListener('close'") && communityJs.includes('closeAiDraft()'), 'closing the dialog must clean up the draft');
  assert.ok(communityJs.includes('renderAiDraftError') && communityJs.includes('重新拟稿'), 'draft must expose loading/error/retry states');
  assert.ok(communityJs.includes('function cleanAiDraftText') && communityJs.includes('字数说明、括号备注'), 'draft must strip model meta notes and ask for comment body only');
});
