<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<div class="ai-widget" id="ai-widget" data-minimized="false" data-open="false">
  <div class="ai-guide" id="ai-widget-guide" hidden>
    <span id="ai-widget-guide-text"></span>
    <button type="button" id="ai-widget-guide-close" aria-label="关闭提示" title="关闭提示">×</button>
  </div>
  <section class="ai-widget-panel" id="ai-widget-panel" data-flip-id="qingxiu-ai-surface" aria-label="青绣知作 AI 助手">
    <header class="ai-widget-head">
      <div><span class="ai-widget-kicker">青绣 AI</span><strong id="ai-widget-context">资料 · 来源 · 构图</strong></div>
      <div class="ai-widget-head-actions">
        <button type="button" id="ai-widget-collapse-thread" aria-controls="ai-widget-thread" aria-expanded="false" aria-label="收起会话记录" title="收起会话记录" hidden><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg></button>
        <button type="button" id="ai-widget-history" aria-label="最近对话" title="最近对话"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 12a8 8 0 1 0 2.3-5.6M4 5v4h4M12 7v5l3 2" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"/></svg></button>
        <button type="button" id="ai-widget-minimize" aria-label="最小化 AI 助手" title="最小化"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 12h12" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg></button>
      </div>
    </header>
    <div class="ai-widget-thread" id="ai-widget-thread" aria-live="polite" hidden>
      <div class="ai-widget-welcome">
        <span class="ai-widget-seal" aria-hidden="true">问</span>
        <strong>从一枚纹样开始。</strong>
        <p>问来源、问构图，或让我带你去看图鉴、作品和工坊。</p>
        <div class="ai-widget-prompts">
          <button type="button" data-ai-widget-prompt="五瓣梅有什么资料依据？这枚素材能说明什么？">辨一枚纹样</button>
          <button type="button" data-ai-widget-prompt="根据当前页面，带我去找相关纹样或作品。">带我去看</button>
          <button type="button" data-ai-widget-prompt="帮我把当前作品整理成一段作品说明，分清事实与当代改动。">整理作品说明</button>
        </div>
      </div>
    </div>
    <div class="ai-widget-attachment" id="ai-widget-attachment" hidden>
      <img id="ai-widget-attachment-image" alt="待识别的图样图片">
      <div><strong id="ai-widget-attachment-name"></strong><span id="ai-widget-attachment-note">已在浏览器压缩，待图样识别</span></div>
      <button type="button" id="ai-widget-attachment-remove" aria-label="移除图片" title="移除图片">×</button>
    </div>
    <form class="ai-widget-form" id="ai-widget-form">
      <div class="ai-widget-fields">
        <button class="ai-widget-icon-button" type="button" id="ai-widget-image-pick" aria-label="上传图样图片" title="上传图样图片">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m20.5 13.5-7.8 7.8a5 5 0 0 1-7.1-7.1l8.5-8.5a3.5 3.5 0 0 1 5 5l-8.5 8.5a2 2 0 0 1-2.8-2.8l7.8-7.8" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"/></svg>
        </button>
        <input type="file" id="ai-widget-file" accept="image/jpeg,image/png,image/webp" hidden>
        <label class="sr-only" for="ai-widget-input">向青绣 AI 提问</label>
        <textarea id="ai-widget-input" rows="1" maxlength="600" placeholder="想知道或想做…?"></textarea>
        <button class="ai-widget-send" type="submit" id="ai-widget-send" aria-label="发送" title="发送">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M21 3 10.5 13.5M21 3l-6.3 18-4.2-7.5L3 9.3 21 3Z" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"/></svg>
        </button>
      </div>
      <div class="ai-widget-meta"><span id="ai-widget-status" role="status" aria-live="polite"></span></div>
    </form>
  </section>
  <button class="ai-widget-capsule" id="ai-widget-orb" data-flip-id="qingxiu-ai-surface" type="button" aria-label="打开青绣 AI 助手" title="打开青绣 AI 助手" aria-expanded="false">
    <span class="ai-capsule-mark" aria-hidden="true"><img src="${base}assets/images/brand/qingxiu-mark.png" alt="" width="24" height="24"></span>
    <span class="ai-capsule-copy"><strong id="ai-widget-capsule-label">青绣 AI</strong><small id="ai-widget-capsule-hint">问纹样 · 找来源</small></span>
    <span class="ai-capsule-live" aria-label="在线人数"><i aria-hidden="true"></i><span id="ai-presence-count">—</span></span>
    <span class="ai-capsule-arrow" aria-hidden="true">↗</span>
  </button>
</div>
