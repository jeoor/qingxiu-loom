<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<div class="recognize-page" data-recognize-page>

  <section class="recognize-desktop" aria-labelledby="recognize-title">
    <div class="wrap">
      <div class="recognize-desktop-grid">
        <header class="recognize-heading">
          <span class="eyebrow">纹样识图 · RECOGNITION</span>
          <h1 id="recognize-title">把一枚纹样，<br><em>放回它的来处。</em></h1>
        </header>
        <section class="recognize-dropzone" id="recognize-dropzone" tabindex="0" role="button" aria-label="选择或拖入纹样照片">
          <div class="recognize-drop-empty" id="recognize-drop-empty">
            <span class="recognize-drop-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round"><path d="M3 8.5V6a2 2 0 0 1 2-2h2.5M16.5 4H19a2 2 0 0 1 2 2v2.5M21 15.5V18a2 2 0 0 1-2 2h-2.5M7.5 20H5a2 2 0 0 1-2-2v-2.5"/><circle cx="12" cy="12" r="3.2"/><path d="M12 5.5v2M12 16.5v2M5.5 12h2M16.5 12h2"/></svg>
            </span>
            <strong>把纹样照片放在这里</strong>
            <span class="recognize-drop-action">选择图片</span>
            <small>JPG / PNG / WebP · ≤ 12 MB · 原图不上传</small>
          </div>
          <div class="recognize-drop-preview" id="recognize-drop-preview" hidden>
            <img id="recognize-desktop-preview" alt="待识别的纹样照片">
            <div class="recognize-drop-preview-bar">
              <span id="recognize-desktop-status" role="status">正在识别…</span>
              <button type="button" class="text-link" data-recognize-reset>换一张</button>
            </div>
          </div>
        </section>

      </div>

      <section class="recognize-result" id="recognize-result" hidden aria-live="polite"></section>
    </div>
  </section>

  <section class="recognize-mobile" id="recognize-mobile" aria-label="手机纹样识图相机">
    <div class="recognize-camera is-camera-loading" id="recognize-camera">
      <header class="recognize-camera-top">
        <span class="recognize-camera-brand">青绣知作 <em>识图</em></span>
        <div class="recognize-camera-tools">
          <button type="button" class="recognize-zoom" id="recognize-zoom" hidden aria-label="切换视野" title="切换视野">1×</button>
          <button type="button" class="recognize-close" id="recognize-close-camera" aria-label="关闭识图" title="关闭">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg>
          </button>
        </div>
      </header>

      <div class="recognize-camera-loading" role="status" aria-live="polite">
        <span class="recognize-loader" aria-hidden="true"></span>
        <span>正在开启相机…</span>
      </div>

      <div class="recognize-viewfinder" id="recognize-viewfinder">
        <video id="recognize-video" playsinline muted autoplay hidden></video>
        <img id="recognize-mobile-preview" alt="待识别的纹样照片" hidden>
        <div class="recognize-placeholder" id="recognize-placeholder">
          <span id="recognize-placeholder-text" role="status">正在开启相机…</span>
          <button type="button" class="recognize-start" id="recognize-start-camera" hidden>开启相机</button>
          <button type="button" class="recognize-native" id="recognize-native-camera" hidden>使用系统相机</button>
        </div>
        <div class="recognize-crosshair" aria-hidden="true">
          <i class="recognize-crosshair-h"></i>
          <i class="recognize-crosshair-v"></i>
          <i class="recognize-crosshair-ring"></i>
        </div>
        <div class="recognize-scanning" id="recognize-scanning" hidden aria-hidden="true"></div>
      </div>

      <p class="recognize-camera-hint" id="recognize-camera-hint" hidden></p>

      <div class="recognize-capture-bar">
        <button type="button" class="recognize-album" id="recognize-album" aria-label="从相册选择照片" title="从相册选择">
          <span class="recognize-round-key" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="4.5" width="18" height="15" rx="2.5"/><circle cx="8.4" cy="9.8" r="1.5"/><path d="M4 17l4.8-4.4a1.4 1.4 0 0 1 1.9 0L15 17"/><path d="M13.5 14.4l1.9-1.8a1.4 1.4 0 0 1 1.9 0L20 15.5"/></svg>
          </span>
          <span class="recognize-key-label">相册</span>
        </button>

        <button type="button" class="recognize-shutter" id="recognize-shutter" aria-label="拍照并识别" title="拍照并识别">
          <span class="recognize-shutter-ring" aria-hidden="true"></span>
          <span class="recognize-shutter-core" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M4 8.5h3l1.4-2h7.2L17 8.5h3a1 1 0 0 1 1 1v8.5a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18V9.5a1 1 0 0 1 1-1z"/><circle cx="12" cy="13.6" r="3.2"/></svg>
          </span>
        </button>

        <button type="button" class="recognize-switch" id="recognize-switch-camera" aria-label="切换前后摄像头" title="切换摄像头">
          <span class="recognize-round-key" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round"><path d="M4.5 9.2a8 8 0 0 1 13.2-3.3L20 8.2"/><path d="M20 4.2v4h-4"/><path d="M19.5 14.8a8 8 0 0 1-13.2 3.3L4 15.8"/><path d="M4 19.8v-4h4"/></svg>
          </span>
          <span class="recognize-key-label">切换</span>
        </button>
      </div>
    </div>

    <section class="recognize-mobile-result" id="recognize-mobile-result" hidden aria-live="polite">
      <header class="recognize-result-top">
        <button type="button" class="recognize-retake" id="recognize-retake" aria-label="再拍一张">← 再拍一张</button>
        <span class="recognize-result-title">识别结果</span>
        <button type="button" class="recognize-close" id="recognize-close-result" aria-label="关闭识图" title="关闭">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg>
        </button>
      </header>
      <div class="recognize-mobile-result-body" id="recognize-mobile-result-body"></div>
    </section>
  </section>

  <input type="file" id="recognize-gallery-input" accept="image/jpeg,image/png,image/webp" hidden>
  <input type="file" id="recognize-camera-input" accept="image/*" capture="environment" hidden>
</div>
