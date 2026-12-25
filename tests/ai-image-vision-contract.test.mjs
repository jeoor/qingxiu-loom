// Guards for image display + multimodal vision comparison:
// browser sends the compressed thumbnail with the run; Java forwards/stores it encrypted;
// Node passes it to deepseek-flash (which declares image input) and instructs the model to
// compare its own visual observation with the algorithm result.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const agent = read('src/main/java/cn/qingxiu/web/AgentServlet.java');
const conversation = read('src/main/java/cn/qingxiu/service/AiConversationService.java');
const conversationRepo = read('src/main/java/cn/qingxiu/repository/AiConversationRepository.java');
const server = read('ai-service/src/server.mjs');
const assistant = read('src/main/webapp/assets/js/assistant.js');
const widget = read('src/main/webapp/assets/js/ai-widget.js');
const privacy = read('src/main/webapp/WEB-INF/views/pages/privacy.jsp');
const aiCss = read('src/main/webapp/assets/css/ai-widget.css');

test('Java accepts, forwards and encrypts the compressed image with the run', () => {
  assert.ok(agent.includes('readNBytes(300_001)') && agent.includes('bytes.length > 300_000'), 'run body limit must allow a thumbnail');
  assert.ok(agent.includes('BAD_IMAGE') && agent.includes('data:image/(jpeg|png|webp);base64'), 'must validate the image data URL');
  assert.ok(agent.includes('run.image = image') && agent.includes('payload.addProperty("image", run.image)'), 'must forward image to Node');
  assert.ok(agent.includes('AiConversationService.append(run.conversationId, "USER", question, image)'), 'must persist user message image after queue admission');
  assert.ok(agent.includes('message.image()') && agent.includes('row.addProperty("image"'), 'history messages must return image');
  assert.ok(conversation.includes('record Message(long id, String role, String content, String image, String createdAt)'), 'Message must carry image');
  assert.ok(conversationRepo.includes('SELECT id,role,content,image,created_at FROM ai_message'), 'queries must load image');
  assert.ok(conversation.includes('append(conversationId, role, rawContent, null)') && conversationRepo.includes('INSERT INTO ai_message(conversation_id,role,content,image)'), 'append must support nullable image');
  assert.ok(conversation.includes('AiConversationRepository.insertMessage(con, conversationId, normalizedRole, ciphertext, image)'), 'append must delegate encrypted image storage to repository');
  assert.ok(conversation.includes('image = encrypt(rawImage)'), 'stored image must be encrypted');
  assert.ok(fs.existsSync(path.join(root, 'database/021_ai_message_image.sql')), 'migration 021 must add the image column');
});

test('Node sends the image to deepseek-flash and asks it to compare with the algorithm result', () => {
  assert.ok(server.includes('function parseImageDataUrl(') && server.includes('BAD_IMAGE'), 'must validate image payload');
  assert.ok(server.includes('image,') && server.includes('image: body.image') === false, 'run must store parsed image');
  assert.ok(server.includes('session.prompt(prompt, run.image ? { images: [{ type: "image", data: run.image.data, mimeType: run.image.mimeType }] } : undefined)'), 'must pass ImageContent to Pi session');
  assert.ok(server.includes('本轮用户上传了图片（随消息提供图像输入）') && server.includes('与问题中的“浏览器图样识别”结果对照'), 'prompt must instruct visual comparison');
  assert.ok(server.includes('若视觉与算法一致') && server.includes('若明显不一致'), 'prompt must cover agreement and disagreement');
  assert.ok(server.includes('当本轮消息附带图像输入时，你可以观察该图片'), 'system prompt must permit observing the attached image with boundaries');
  assert.ok(server.includes('raw.length > 300_000'), 'Node body limit must allow thumbnail + context');
});

test('Chat UI shows the uploaded image and history can show it again', () => {
  for (const [name, source] of [['assistant', assistant], ['widget', widget]]) {
    assert.ok(source.includes('thumb: compressed.thumb'), `${name} must keep the 384px thumbnail`);
    assert.ok(source.includes('body.image = image'), `${name} must send image with the run`);
    assert.ok(source.includes("assistant-chat-image") || source.includes("ai-widget-image"), `${name} must render an image element`);
    assert.ok(source.includes('item.image') || source.includes('message.image'), `${name} history mapping must preserve image`);
  }
  assert.ok(aiCss.includes('.assistant-chat-image') && aiCss.includes('.ai-widget-image'), 'image bubble styles must exist');
  assert.ok(privacy.includes('图像输入') && privacy.includes('加密保存'), 'privacy page must disclose model input and encrypted history');
});
