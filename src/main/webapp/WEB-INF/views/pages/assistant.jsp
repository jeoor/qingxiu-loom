<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<div class="wrap page assistant-page">
  <div class="assistant-intro">
    <div><span class="eyebrow">AI 工作台</span><h1>直接对话，让线索留成档案。</h1><p>在这里直接向青绣 AI 提问或上传纹样图片；会话按时间归档，标题由 AI 根据对话内容自动生成。</p></div>
    <span id="agent-status" class="agent-status" role="status" aria-live="polite"></span>
  </div>

  <div class="assistant-archive">
    <aside class="assistant-history-panel" id="assistant-history-panel" aria-label="历史对话记录">
      <div class="assistant-history-head"><h2>会话档案树</h2><button class="assistant-new-chat" type="button" id="assistant-new-chat">新对话</button><button class="assistant-history-close" id="assistant-history-close" type="button" aria-label="关闭会话档案">×</button></div>
      <p class="assistant-history-note">标题由 AI 根据对话内容自动生成</p>
      <div class="assistant-history-list" id="assistant-history-list">
        <div class="ui-loading ui-loading--compact" aria-busy="true"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在读取历史对话…</span></div>
      </div>
    </aside>
    <button class="assistant-history-backdrop" id="assistant-history-backdrop" type="button" aria-label="关闭会话档案" aria-hidden="true"></button>

    <section class="assistant-chat-panel" aria-label="与青绣 AI 对话">
      <header class="assistant-chat-head">
        <div><span class="eyebrow">当前会话</span><h2 id="assistant-chat-title">新对话</h2><p id="assistant-chat-meta">直接提问，答案会参考已核验的资料与纹样。</p></div>
        <button class="assistant-history-toggle" id="assistant-history-toggle" type="button" aria-controls="assistant-history-panel" aria-expanded="false"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M4 12h16M4 17h11" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/></svg>会话档案</button>
      </header>
      <div class="assistant-chat-messages" id="assistant-chat-messages" aria-live="polite">
        <div class="assistant-chat-welcome">
          <span class="assistant-chat-mark" aria-hidden="true">问</span>
          <h3>从哪里开始？</h3>
          <p>可以问纹样的来源、寓意与构图，上传图片比对馆藏，也可以让青绣 AI 带你去相关馆藏或工坊。</p>
          <div class="assistant-chat-prompts">
            <button type="button" data-assistant-prompt="五瓣梅有什么资料依据？">辨一枚纹样</button>
            <button type="button" data-assistant-prompt="带我去看相关纹样">带我去看</button>
            <button type="button" data-assistant-prompt="帮我整理一段纹样赏析">整理赏析</button>
          </div>
        </div>
      </div>
      <form class="assistant-chat-form" id="assistant-chat-form">
        <div class="assistant-chat-attachment" id="assistant-chat-attachment" hidden>
          <img id="assistant-chat-attachment-image" alt="待识别的图样图片">
          <div><strong id="assistant-chat-attachment-name"></strong><span id="assistant-chat-attachment-note">已在浏览器压缩 · 待图样识别</span></div>
          <button type="button" id="assistant-chat-attachment-remove" aria-label="移除图片" title="移除图片">×</button>
        </div>
        <label class="sr-only" for="assistant-chat-input">向青绣 AI 提问</label>
        <textarea id="assistant-chat-input" rows="2" maxlength="600" placeholder="想知道或想做…？"></textarea>
        <div class="assistant-chat-bar">
          <div class="assistant-chat-tools">
            <button class="assistant-chat-image-button" type="button" id="assistant-chat-image-pick" aria-label="上传图样图片" title="上传图样图片">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m20.5 13.5-7.8 7.8a5 5 0 0 1-7.1-7.1l8.5-8.5a3.5 3.5 0 0 1 5 5l-8.5 8.5a2 2 0 0 1-2.8-2.8l7.8-7.8" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"/></svg>
            </button>
            <input type="file" id="assistant-chat-file" accept="image/jpeg,image/png,image/webp" hidden>
          </div>
          <button class="btn primary" type="submit" id="assistant-chat-send">发送</button>
        </div>
      </form>
    </section>
  </div>
</div>
