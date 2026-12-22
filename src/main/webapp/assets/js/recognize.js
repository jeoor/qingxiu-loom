import {api, base, escapeHtml as e} from './api.js?v=20261220a';
import {compressChatImage} from './chat-image.js?v=20261220b';

const MOBILE_QUERY = '(max-width: 760px)';

/**
 * 纹样识图：桌面端为纯附件上传；手机端为相机取景/相册/快门 + 结果页。
 * 原图不出浏览器：compressChatImage 只生成 384px JPEG 缩略图用于 /api/recognize，
 * AI 细读也只在用户成功识别后发送同一张缩略图。
 */
export async function mountRecognize() {
  const root = document.querySelector('[data-recognize-page]');
  if (!root) return;
  let layoutFrame = 0;
  // Mobile browser toolbars and orientation change the visible viewport; geometry is
  // measured at runtime (no fixed dvh/vh assumptions) and re-applied on every change.
  window.addEventListener('resize', () => scheduleLayout(), {passive: true});
  window.addEventListener('orientationchange', () => scheduleLayout(), {passive: true});
  window.visualViewport?.addEventListener('resize', () => scheduleLayout(), {passive: true});
  window.visualViewport?.addEventListener('scroll', () => scheduleLayout(), {passive: true});
  const $ = selector => root.querySelector(selector);
  const byId = id => document.getElementById(id);

  const dropzone = $('#recognize-dropzone');
  const dropEmpty = $('#recognize-drop-empty');
  const dropPreview = $('#recognize-drop-preview');
  const desktopPreview = $('#recognize-desktop-preview');
  const desktopStatus = $('#recognize-desktop-status');
  const desktopResult = $('#recognize-result');
  const galleryInput = byId('recognize-gallery-input');
  const cameraInput = byId('recognize-camera-input');
  const mobileCamera = $('#recognize-camera');
  const cameraTop = $('#recognize-camera .recognize-camera-top');
  const captureBar = $('#recognize-camera .recognize-capture-bar');
  const mobileResult = $('#recognize-mobile-result');
  const mobileResultBody = $('#recognize-mobile-result-body');
  const viewfinder = $('#recognize-viewfinder');
  const video = $('#recognize-video');
  const mobilePreview = $('#recognize-mobile-preview');
  const placeholder = $('#recognize-placeholder');
  const placeholderText = $('#recognize-placeholder-text');
  const startCameraButton = $('#recognize-start-camera');
  const nativeCameraButton = $('#recognize-native-camera');
  const cameraHint = $('#recognize-camera-hint');
  const scanning = $('#recognize-scanning');
  const shutter = $('#recognize-shutter');
  const album = $('#recognize-album');
  const switchCameraButton = $('#recognize-switch-camera');
  const closeButtons = [$('#recognize-close-camera'), $('#recognize-close-result')].filter(Boolean);

  const state = {
    busy: false,
    stream: null,
    cameraReady: false,
    cameraPromise: null,
    cameraAttempt: 0,
    facingMode: 'environment',
    cameraAspect: 1,
    pendingCapture: false,
    agentEnabled: null,
    manifest: new Map(),
    patterns: new Map(),
    metaPromise: null,
    current: null,
    aiToken: 0,
    previewUrl: null,
    objectUrl: null
  };

  const isMobile = () => window.matchMedia(MOBILE_QUERY).matches;
  const activeContainer = () => (isMobile() ? mobileResultBody : desktopResult);
  const relationText = relation => ({
    EXACT: {tag: 'EXACT', label: '强几何对应', css: 'is-exact'},
    SIMILAR: {tag: 'SIMILAR', label: '形态相近', css: 'is-similar'}
  }[relation] || {tag: 'MATCH', label: '相近图样', css: 'is-similar'});
  const aiErrorText = code => ({
    AGENT_NOT_CONFIGURED: 'AI 暂未配置，暂时不能细读；以上来源与纹样小记仍可参考。',
    AGENT_BUSY: 'AI 正在处理另一条问题，请稍后再试。',
    AGENT_TIMEOUT: 'AI 细读超时了，稍后再试一次。',
    AGENT_NO_ANSWER: 'AI 没有给出可用细读，请稍后再试。',
    AGENT_MODEL_FAILED: '模型调用失败，请稍后重试。',
    AI_TRIAL_USED: '本设备的 AI 试用已用完，登录后可以继续。',
    RUN_NOT_FOUND: '这次细读已失效，请重新识别。',
    AGENT_FAILED: 'AI 暂时无法回答，请稍后再试。'
  }[code] || 'AI 暂时无法连接，请稍后重试。');
  const aiErrorCode = error => error?.code || (error?.message && /^[A-Z][A-Z0-9_]+$/.test(error.message) ? error.message : '');
  const aiVerdict = {
    '支持': ['AI 复核：支持算法结果', 'is-support'],
    '存疑': ['AI 复核：存疑，建议对照来源图版', 'is-question'],
    '不支持': ['AI 复核：不支持算法结果', 'is-reject'],
    '无法判断': ['AI 复核：无法判断', 'is-unknown']
  };

  function setBodyCamera(open) {
    document.body.classList.toggle('recognize-camera-open', Boolean(open && isMobile()));
  }

  /**
   * Dynamic mobile camera layout. Measures the actual visible viewport and the real
   * top/bottom chrome, then solves the viewfinder square size + vertical center so it
   * always fits between the header and the three keys on any screen, toolbar state or rotation.
   */
  function layoutCamera() {
    const vv = window.visualViewport;
    const width = Math.round(vv?.width || window.innerWidth || 0);
    const height = Math.round(vv?.height || window.innerHeight || 0);
    if (width <= 0 || height <= 0) return;
    const rootStyle = document.documentElement.style;
    rootStyle.setProperty('--app-height', `${height}px`);
    rootStyle.setProperty('--app-width', `${width}px`);
    if (!isMobile() || mobileCamera.hidden || mobileResult.hidden === false) return;
    const shellRect = mobileCamera.getBoundingClientRect();
    const topRect = cameraTop?.getBoundingClientRect();
    const barRect = captureBar?.getBoundingClientRect();
    if (!topRect || !barRect || !shellRect.height) return;
    const safeTop = Math.max(0, topRect.bottom - shellRect.top + 12);
    const safeBottom = Math.min(height, barRect.top - shellRect.top - 12);
    const available = Math.max(120, safeBottom - safeTop);
    const aspect = state.cameraAspect > 0 ? state.cameraAspect : 1;
    const maxWidth = Math.min(Math.floor(width * .86), 430);
    const maxHeight = Math.max(1, Math.floor(available * .92));
    let viewWidth, viewHeight;
    if (aspect >= maxWidth / maxHeight) {
      viewWidth = maxWidth;
      viewHeight = Math.max(1, Math.round(viewWidth / aspect));
    } else {
      viewHeight = maxHeight;
      viewWidth = Math.max(1, Math.round(viewHeight * aspect));
    }
    // Slightly above the optical center (4% of available height) so the viewfinder reads
    // as composed upward while the three keys stay anchored at the bottom.
    const center = Math.round(safeTop + available * .46);
    rootStyle.setProperty('--vf-w', `${viewWidth}px`);
    rootStyle.setProperty('--vf-h', `${viewHeight}px`);
    rootStyle.setProperty('--vf-size', `${Math.min(viewWidth, viewHeight)}px`);
    rootStyle.setProperty('--vf-center', `${center}px`);
    const barBottomOffset = Math.max(0, shellRect.bottom - barRect.bottom);
    rootStyle.setProperty('--capture-offset', `${Math.round(barRect.height + barBottomOffset + 10)}px`);
  }

  function scheduleLayout() {
    if (layoutFrame) return;
    layoutFrame = requestAnimationFrame(() => {
      layoutFrame = 0;
      layoutCamera();
    });
  }

  function setCameraHint(text) {
    cameraHint.textContent = text || '';
    cameraHint.hidden = !text;
    cameraHint.classList.remove('is-error');
  }

  function setCameraFallback(message = '相机未开启') {
    placeholder.hidden = false;
    placeholderText.hidden = false;
    placeholderText.textContent = message;
    startCameraButton.hidden = false;
    nativeCameraButton.hidden = false;
    viewfinder.classList.remove('is-live');
    setCameraHint('');
    scheduleLayout();
  }

  function releaseStream() {
    if (state.stream) {
      state.stream.getTracks().forEach(track => { try { track.stop(); } catch { /* ignore */ } });
      state.stream = null;
    }
    try { video.pause(); } catch { /* ignore */ }
    video.srcObject = null;
    video.hidden = true;
    state.cameraReady = false;
    state.cameraAspect = 1;
  }

  function stopCamera() {
    state.cameraAttempt++;
    state.cameraPromise = null;
    state.pendingCapture = false;
    releaseStream();
  }

  async function startCamera() {
    if (!isMobile() || state.current || state.busy || mobileResult.hidden === false) return false;
    if (state.cameraPromise) return state.cameraPromise;
    const attempt = ++state.cameraAttempt;
    releaseStream();
    viewfinder.classList.remove('is-live', 'has-preview');
    mobilePreview.hidden = true;
    placeholder.hidden = false;
    placeholderText.hidden = false;
    placeholderText.textContent = '正在开启相机…';
    startCameraButton.hidden = true;
    nativeCameraButton.hidden = true;
    setCameraHint('');
    if (!navigator.mediaDevices?.getUserMedia || window.isSecureContext === false) {
      if (window.isSecureContext === false) setCameraHint('需要 HTTPS 才能开启相机');
      state.pendingCapture = false;
      setCameraFallback();
      startCameraButton.hidden = true;
      return false;
    }
    state.cameraPromise = (async () => {
      try {
        let stream = null;
        let lastError = null;
        const attempts = [
          // Ask for the native field of view only; a square 1600×1600 request made some
          // Android cameras crop/digitally zoom the preview and looked far too close.
          {audio: false, video: {facingMode: {ideal: state.facingMode}}},
          {audio: false, video: {facingMode: state.facingMode}},
          {audio: false, video: true}
        ];
        for (const constraints of attempts) {
          try { stream = await navigator.mediaDevices.getUserMedia(constraints); break; }
          catch (error) { lastError = error; }
        }
        if (!stream) throw lastError || new Error('camera unavailable');
        if (attempt !== state.cameraAttempt || !isMobile() || state.current || state.busy) {
          stream.getTracks().forEach(track => { try { track.stop(); } catch { /* ignore */ } });
          return false;
        }
        state.stream = stream;
        video.srcObject = stream;
        video.hidden = false;
        placeholder.hidden = true;
        placeholderText.hidden = true;
        startCameraButton.hidden = true;
        nativeCameraButton.hidden = true;
        viewfinder.classList.add('is-live');
        try { await video.play(); } catch { /* muted inline playback normally resolves */ }
        if (attempt !== state.cameraAttempt) { releaseStream(); return false; }
        if (!video.videoWidth || !video.videoHeight) {
          await new Promise(resolve => {
            let settled = false;
            const done = () => { if (settled) return; settled = true; video.removeEventListener('loadedmetadata', done); resolve(); };
            video.addEventListener('loadedmetadata', done, {once: true});
            window.setTimeout(done, 700);
          });
        }
        if (attempt !== state.cameraAttempt) { releaseStream(); return false; }
        state.cameraAspect = video.videoWidth && video.videoHeight ? video.videoWidth / video.videoHeight : 1;
        scheduleLayout();
        state.cameraReady = true;
        setCameraHint('');
        if (state.pendingCapture) {
          state.pendingCapture = false;
          const fire = (tries = 0) => {
            if (attempt !== state.cameraAttempt || !state.cameraReady || state.busy) return;
            if (video.videoWidth > 0) { cameraCapture(); return; }
            if (tries < 8) window.setTimeout(() => fire(tries + 1), 120);
          };
          window.setTimeout(() => fire(), 260);
        }
        return true;
      } catch {
        if (attempt !== state.cameraAttempt) return false;
        state.pendingCapture = false;
        releaseStream();
        setCameraFallback();
        scheduleLayout();
        return false;
      } finally {
        if (attempt === state.cameraAttempt) state.cameraPromise = null;
      }
    })();
    return state.cameraPromise;
  }

  async function loadMeta() {
    if (state.metaPromise) return state.metaPromise;
    state.metaPromise = (async () => {
      try {
        const [manifestResponse, patternsResponse] = await Promise.all([
          fetch(`${base}assets/data/media-manifest.json`, {cache: 'no-cache'}),
          fetch(`${base}assets/data/patterns.json`, {cache: 'no-cache'})
        ]);
        const manifest = manifestResponse.ok ? await manifestResponse.json() : {assets: []};
        const patterns = patternsResponse.ok ? await patternsResponse.json() : [];
        state.manifest = new Map((manifest.assets || []).map(item => [item.id, item]));
        state.patterns = new Map((Array.isArray(patterns) ? patterns : []).map(item => [item.id, item]));
      } catch {
        state.manifest = new Map();
        state.patterns = new Map();
      }
      return {manifest: state.manifest, patterns: state.patterns};
    })();
    return state.metaPromise;
  }

  function sourceInfo(match) {
    const media = state.manifest.get(match.id) || {};
    const pattern = state.patterns.get(match.id) || {};
    const origin = media.originEvidence || {};
    const display = media.displayVariant?.image || match.image || media.gallery || media.cutout || '';
    const plate = media.reference || '';
    const figure = origin.figure ? `Fig.${origin.figure}` : '';
    const page = origin.page ? `p.${origin.page}` : '';
    const where = [figure, page].filter(Boolean).join(' · ');
    let kind = '';
    if (media.sampleType === 'AI_EXTRACTION_REDRAW') kind = 'AI 提取重绘 · 非原件';
    else if (media.sampleType === 'MASKED_CUTOUT') kind = '实物取样 · 蒙版提取';
    else if (media.sampleType === 'RECTANGULAR_SAMPLE') kind = '实物取样';
    return {
      display, plate, where, kind,
      attribution: media.attribution || '',
      license: media.license || '',
      sourceIds: (match.sourceIds || media.sourceIds || []).join('、'),
      project: match.project || pattern.project || '',
      description: match.description || pattern.description || ''
    };
  }

  function dnaItems(match) {
    const clean = value => Array.isArray(value) ? value.filter(Boolean).join('、') : String(value || '').trim();
    return [
      ['类别', clean(match.dnaCategory)],
      ['元素', clean(match.elements)],
      ['配色', clean(match.colors)],
      ['构图', clean(match.composition)],
      ['寓意', clean(match.meaning)],
      ['地域', clean(match.dnaRegion)]
    ].filter(([, value]) => value);
  }

  function resultHtml(match, results, info) {
    const rel = relationText(match.relation);
    const confidence = Number.isFinite(Number(match.confidence)) ? Math.round(Number(match.confidence)) : null;
    const dna = dnaItems(match);
    const others = results.slice(1).filter(item => item.id !== match.id && item.relation !== 'UNKNOWN');
    const patternUrl = `${base}patterns/${encodeURIComponent(match.id)}`;
    const studioUrl = `${base}studio?motif=${encodeURIComponent(match.id)}`;
    const description = info.description || '这枚纹样的文字记录还比较少，建议打开完整档案查看来源图版、审核说明与更多资料。';
    return `
      <article class="recognize-card">
        <div class="recognize-card-media">
          <figure class="recognize-media recognize-media-match">
            ${info.display ? `<img src="${e(base + info.display)}" alt="${e(match.name)}" loading="eager" decoding="async">` : ''}
            <figcaption>识别到的纹样</figcaption>
          </figure>
          ${info.plate ? `<figure class="recognize-media recognize-media-plate">
            <img src="${e(base + info.plate)}" alt="来源图版" loading="eager" decoding="async">
            <figcaption>来源图版 · 实物照片</figcaption>
          </figure>` : ''}
        </div>
        <div class="recognize-card-body">
          <div class="recognize-verdict ${rel.css}">
            <span class="recognize-verdict-tag">${rel.tag}</span>
            <div><strong>${rel.label}</strong><small>模型融合分 ${confidence === null ? '—' : confidence} · 非准确率</small></div>
          </div>
          ${match.relation === 'SIMILAR' ? '<p class="recognize-caution">形态相近，仅作参考；请对照来源图版。</p>' : ''}
          <h2>${e(match.name)}</h2>
          <p class="recognize-card-meta">${e([match.category, info.project].filter(Boolean).join(' · ') || '青绣纹样档案')}</p>

          <section class="recognize-section">
            <h3>纹样小记</h3>
            <p>${e(description)}</p>
            ${dna.length ? `<dl class="recognize-dna">${dna.map(([label, value]) => `<div><dt>${e(label)}</dt><dd>${e(value)}</dd></div>`).join('')}</dl>` : '<p class="recognize-dna-pending">六维 DNA 暂无登记，先以来源图版与档案为准。</p>'}
          </section>

          <section class="recognize-source">
            <p class="recognize-source-label">来源与授权</p>
            ${info.attribution ? `<p>${e(info.attribution)}</p>` : '<p>来源图版与摄影署名见完整档案。</p>'}
            ${info.where ? `<p>来源图版位置：${e(info.where)}${info.sourceIds ? ` · 来源 ${e(info.sourceIds)}` : ''}</p>` : ''}
            ${info.license ? `<p>许可：${e(info.license)}</p>` : ''}
            ${info.kind ? `<p class="recognize-source-kind">${e(info.kind)}</p>` : ''}
          </section>

          <section class="recognize-ai" data-ai-block>
            <header class="recognize-ai-head">
              <span class="recognize-ai-mark" aria-hidden="true">✦</span>
              <div><strong>青绣 AI · 视觉复核</strong><small>对照图片与候选 · 可能出错</small></div>
            </header>
            <div class="recognize-ai-body" data-ai-body>
              <div class="recognize-ai-loading"><span class="recognize-spinner" aria-hidden="true"></span><span>AI 正在看图比对…</span></div>
            </div>
          </section>

          <div class="recognize-actions">
            <a class="btn primary" href="${patternUrl}">查看完整档案 <span>↗</span></a>
            <a class="btn secondary" href="${studioUrl}">带入共创工坊</a>
          </div>
          ${others.length ? `<div class="recognize-others"><span>也看看：</span>${others.map(item => {
            const otherRel = relationText(item.relation);
            return `<a href="${base}patterns/${encodeURIComponent(item.id)}"><span>${otherRel.tag}</span>${e(item.name)}</a>`;
          }).join('')}</div>` : ''}
        </div>
      </article>`;
  }

  function emptyHtml(title, message, preview, options = {}) {
    const retryAttr = isMobile() ? 'data-recognize-reset' : 'data-recognize-change';
    const retryLabel = isMobile() ? '再拍一张' : '再选一张';
    return `
      <article class="recognize-empty-card">
        ${preview ? `<figure><img src="${e(preview)}" alt="刚刚上传的纹样照片"></figure>` : ''}
        <div>
          <h2>${e(title)}</h2>
          <p>${e(message)}</p>
          <div class="recognize-actions">
            <button type="button" class="btn primary" ${retryAttr}>${retryLabel}</button>
            <a class="btn secondary" href="${base}catalog">去图鉴找找</a>
          </div>
        </div>
      </article>`;
  }

  function showDesktopPreview(src) {
    if (src) desktopPreview.src = src;
    dropEmpty.hidden = true;
    dropPreview.hidden = false;
    desktopStatus.classList.remove('is-error');
    desktopStatus.textContent = '正在识别…';
  }

  function setBusy(busy) {
    state.busy = busy;
    shutter.disabled = busy;
    album.disabled = busy;
    switchCameraButton.disabled = busy;
    galleryInput.disabled = busy;
    dropzone.setAttribute('aria-busy', String(busy));
    scanning.hidden = !(busy && isMobile());
    if (busy && isMobile()) {
      setCameraHint('正在识别…');
      viewfinder.classList.add('has-preview');
    } else if (!busy) {
      setCameraHint('');
    }
  }

  function showMobileResult(html) {
    stopCamera();
    mobileResultBody.innerHTML = html;
    mobileResult.hidden = false;
    mobileCamera.hidden = true;
    scanning.hidden = true;
    setBodyCamera(false);
    viewfinder.classList.remove('has-preview');
    setCameraHint('');
    window.scrollTo(0, 0);
    scheduleLayout();
  }

  function showDesktopResult(html, statusText = '识别完成') {
    desktopResult.innerHTML = html;
    desktopResult.hidden = false;
    desktopStatus.classList.remove('is-error');
    desktopStatus.textContent = statusText;
    setBodyCamera(false);
  }

  function resetExperience() {
    state.aiToken++;
    state.current = null;
    state.busy = false;
    scanning.hidden = true;
    shutter.disabled = false;
    album.disabled = false;
    switchCameraButton.disabled = false;
    galleryInput.disabled = false;
    state.pendingCapture = false;
    mobileResult.hidden = true;
    mobileResultBody.innerHTML = '';
    mobilePreview.hidden = true;
    mobilePreview.removeAttribute('src');
    if (state.objectUrl) { try { URL.revokeObjectURL(state.objectUrl); } catch { /* ignore */ } state.objectUrl = null; }
    if (isMobile()) {
      desktopResult.hidden = true;
      desktopResult.innerHTML = '';
      mobileCamera.hidden = false;
      viewfinder.classList.remove('is-live', 'has-preview');
      placeholder.hidden = false;
      placeholderText.hidden = false;
      placeholderText.textContent = '正在开启相机…';
      startCameraButton.hidden = true;
      nativeCameraButton.hidden = true;
      setCameraHint('');
      setBodyCamera(true);
      window.scrollTo(0, 0);
      startCamera();
      scheduleLayout();
    } else {
      desktopResult.hidden = true;
      desktopResult.innerHTML = '';
      dropPreview.hidden = true;
      dropEmpty.hidden = false;
      desktopPreview.removeAttribute('src');
      desktopStatus.classList.remove('is-error');
      desktopStatus.textContent = '正在识别…';
      dropzone.classList.remove('is-dragover');
      setBodyCamera(false);
    }
  }

  async function beginAi(current) {
    if (!current?.match) return;
    const container = activeContainer();
    const block = container?.querySelector('[data-ai-block]');
    const body = block?.querySelector('[data-ai-body]');
    if (!body) return;
    const token = ++state.aiToken;
    if (state.agentEnabled === false) {
    body.innerHTML = '<p>AI 视觉复核暂未开启。</p>';
      return;
    }
    body.innerHTML = '<div class="recognize-ai-loading"><span class="recognize-spinner" aria-hidden="true"></span><span>AI 正在看图比对…</span></div>';
    const review = await buildReviewImage(current);
    if (token !== state.aiToken) return;
    const confidence = Number.isFinite(Number(current.match.confidence)) ? Math.round(Number(current.match.confidence)) : null;
    const question = `请用你自己的视觉能力复核这次纹样识别，不要只复述算法结果。算法输出：「${current.match.name}」（${current.match.id}，${current.match.relation}，模型融合分 ${confidence === null ? '—' : confidence}）。${review.paired ? '附图是拼图：左半为用户上传照片的 384px 缩略图，右半为算法匹配到的候选纹样图库图；请独立对照两半，判断是否真为同一图样，给出形态、结构、配色、排布等视觉依据。注意 SIMILAR 只表示形态相近，若只是相似而非同一图样，请判为存疑或不支持。' : '当前只附用户上传照片，没有候选图可直接对照；请用视觉观察照片，并结合候选名称与资料说明能否复核，无法对照时请明确说明。'}第一行只写“复核结论：支持”或“复核结论：存疑”或“复核结论：不支持”或“复核结论：无法判断”（四选一）；第二行起：先写视觉复核理由，再结合站内图鉴资料写 80–160 字鉴赏（形态、配色、来源、六维 DNA 与资料边界）。不要编造寓意、年代、民族或地域，不要声称看过实物原件，不要用模型分代替视觉判断。`;
    const payload = {question, patternId: current.match.id, page: 'recognize', pageLabel: '纹样识图'};
    if (review.image) payload.image = review.image;
    const fail = (message, code = '') => {
      if (token !== state.aiToken) return;
      const login = code === 'AI_TRIAL_USED' ? ` <a class="recognize-ai-retry" href="${base}account" data-auth-open="true">登录后继续</a>` : '';
      body.innerHTML = `<p>${e(message)}</p><button type="button" class="recognize-ai-retry" data-ai-retry>重新复核</button>${login}`;
    };
    try {
      const created = await api('agent/runs', {method: 'POST', body: JSON.stringify(payload)});
      if (token !== state.aiToken) return;
      const runId = created.runId;
      let attempts = 0;
      const poll = async () => {
        if (token !== state.aiToken) return;
        if (++attempts > 110) { fail('AI 细读超时了，稍后再试一次。'); return; }
        try {
          const run = await api(`agent/runs/${encodeURIComponent(runId)}`);
          if (token !== state.aiToken) return;
          if (run.status === 'SUCCEEDED') {
            const answer = String(run.result?.answer || '').trim();
            if (!answer) { fail('AI 没有返回复核内容，请再试一次。'); return; }
            paintAiAnswer(body, answer);
            return;
          }
          if (['FAILED', 'CANCELLED', 'TIMEOUT'].includes(run.status)) {
            fail(aiErrorText(run.error), run.error || '');
            return;
          }
          setTimeout(poll, 900);
        } catch (error) {
          if (token !== state.aiToken) return;
          fail(aiErrorText(aiErrorCode(error)), aiErrorCode(error));
        }
      };
      setTimeout(poll, 650);
    } catch (error) {
      if (token !== state.aiToken) return;
      fail(aiErrorText(aiErrorCode(error)), aiErrorCode(error));
    }
  }

  function paintAiAnswer(body, answer) {
    body.textContent = '';
    const cleaned = answer.replace(/\*\*/g, '');
    const match = cleaned.match(/(?:复核结论|结论)\s*[：:]\s*(无法判断|不支持|支持|存疑)/);
    if (!match) {
      const paragraph = document.createElement('p');
      paragraph.textContent = cleaned;
      body.append(paragraph);
      return;
    }
    const [label, css] = aiVerdict[match[1]];
    const badge = document.createElement('div');
    badge.className = `recognize-ai-verdict ${css}`;
    badge.textContent = label;
    body.append(badge);
    const rest = cleaned.replace(match[0], '').replace(/^[\s*#：:，,。.;；\-—]+/, '').trim();
    if (rest) {
      const paragraph = document.createElement('p');
      paragraph.textContent = rest;
      body.append(paragraph);
    }
  }

  function loadImage(src) {
    return new Promise((resolve, reject) => {
      const image = new Image();
      image.onload = () => resolve(image);
      image.onerror = () => reject(new Error('image load failed'));
      image.src = src;
    });
  }

  async function buildReviewImage(current) {
    if (current.reviewPromise) return current.reviewPromise;
    current.reviewPromise = (async () => {
      if (!current.thumb) return {image: '', paired: false};
      try {
        const user = await loadImage(current.thumb);
        if (!current.info?.display) return {image: current.thumb, paired: false};
        let candidate;
        try { candidate = await loadImage(base + current.info.display); }
        catch { return {image: current.thumb, paired: false}; }
        const panel = 320, gap = 20, margin = 10, labelHeight = 28;
        const canvas = document.createElement('canvas');
        canvas.width = margin * 2 + panel * 2 + gap;
        canvas.height = margin + panel + labelHeight;
        const context = canvas.getContext('2d');
        context.fillStyle = '#f4ecdd';
        context.fillRect(0, 0, canvas.width, canvas.height);
        const cover = (image, x, y, size) => {
          const scale = Math.max(size / image.width, size / image.height);
          const sourceWidth = size / scale;
          const sourceHeight = size / scale;
          context.drawImage(image, (image.width - sourceWidth) / 2, (image.height - sourceHeight) / 2, sourceWidth, sourceHeight, x, y, size, size);
        };
        cover(user, margin, margin, panel);
        cover(candidate, margin + panel + gap, margin, panel);
        context.fillStyle = '#3d3a32';
        context.font = '16px sans-serif';
        context.textAlign = 'center';
        context.fillText('用户上传', margin + panel / 2, margin + panel + 21);
        context.fillText('候选纹样', margin + panel + gap + panel / 2, margin + panel + 21);
        let dataUrl = canvas.toDataURL('image/jpeg', .82);
        if (dataUrl.length > 150000) dataUrl = canvas.toDataURL('image/jpeg', .64);
        if (dataUrl.length > 150000) return {image: current.thumb, paired: false};
        return {image: dataUrl, paired: true};
      } catch {
        return {image: current.thumb, paired: false};
      }
    })();
    return current.reviewPromise;
  }

  async function renderRecognition(matches, thumb) {
    await loadMeta();
    const match = matches[0];
    const info = sourceInfo(match);
    state.current = {match, matches, thumb, info};
    const html = resultHtml(match, matches, info);
    if (isMobile()) showMobileResult(html);
    else showDesktopResult(html, '识别完成');
    beginAi(state.current);
  }

  function renderNoMatch(preview, message = '可以调整裁切或光线后再试。') {
    const html = emptyHtml('没有匹配到已登记纹样', message, preview);
    if (isMobile()) showMobileResult(html);
    else showDesktopResult(html, '未匹配到图样');
  }

  function renderError(error, preview) {
    const message = error?.message || '识别服务暂时无法响应，请稍后重试。';
    const html = emptyHtml('这次没有读出来', message, preview);
    if (isMobile()) {
      showMobileResult(html);
      cameraHint.classList.add('is-error');
    } else {
      showDesktopResult(html, '识别失败');
      desktopStatus.classList.add('is-error');
    }
  }

  async function handleFile(file, preview) {
    if (state.busy || !file) return;
    if (!/^image\/(jpeg|png|webp)$/i.test(file.type)) {
      renderError(new Error('只支持 JPG、PNG 或 WebP 图片'), preview);
      return;
    }
    if (file.size > 12 * 1024 * 1024) {
      renderError(new Error('图片不能超过 12 MB'), preview);
      return;
    }
    setBusy(true);
    if (state.objectUrl) { try { URL.revokeObjectURL(state.objectUrl); } catch { /* ignore */ } state.objectUrl = null; }
    let objectUrl = null;
    if (!preview) {
      objectUrl = URL.createObjectURL(file);
      state.objectUrl = objectUrl;
      preview = objectUrl;
    }
    if (isMobile()) {
      stopCamera();
      mobilePreview.src = preview;
      mobilePreview.hidden = false;
      placeholder.hidden = true;
      viewfinder.classList.remove('is-live');
      viewfinder.classList.add('has-preview');
    } else {
      showDesktopPreview(preview);
    }
    try {
      const compressed = await compressChatImage(file);
      const thumbnail = compressed.thumb;
      const response = await api('recognize', {method: 'POST', body: JSON.stringify({hash: compressed.hash, thumb: thumbnail})});
      const matches = Array.isArray(response?.matches) ? response.matches : [];
      if (!matches.length) {
        renderNoMatch(preview);
        return;
      }
      await renderRecognition(matches, thumbnail);
    } catch (error) {
      renderError(error, preview);
    } finally {
      setBusy(false);
    }
  }

  function cameraCapture() {
    if (state.busy) return;
    if (!state.cameraReady || !video.videoWidth || !video.videoHeight) return;
    // Capture the full frame exactly as previewed: no hidden square crop / extra zoom.
    const scale = Math.min(1, 1600 / Math.max(video.videoWidth, video.videoHeight));
    const outputWidth = Math.max(1, Math.round(video.videoWidth * scale));
    const outputHeight = Math.max(1, Math.round(video.videoHeight * scale));
    if (Math.min(outputWidth, outputHeight) < 64) return;
    const canvas = document.createElement('canvas');
    canvas.width = outputWidth;
    canvas.height = outputHeight;
    const context = canvas.getContext('2d');
    context.drawImage(video, 0, 0, outputWidth, outputHeight);
    const preview = canvas.toDataURL('image/jpeg', .86);
    canvas.toBlob(blob => {
      if (!blob) { renderError(new Error('拍照失败，请重试。'), preview); return; }
      const file = new File([blob], `qingxiu-recognize-${Date.now()}.jpg`, {type: 'image/jpeg'});
      handleFile(file, preview);
    }, 'image/jpeg', .9);
  }

  function closePage() {
    stopCamera();
    if (history.length > 1) history.back();
    else window.location.assign(base || '/');
  }

  // 桌面：点击附件区 / 键盘 / 拖拽 / 换一张。
  dropzone?.addEventListener('click', event => {
    if (event.target.closest('[data-recognize-change],[data-recognize-reset]')) return;
    if (!state.busy) galleryInput.click();
  });
  dropzone?.addEventListener('keydown', event => {
    if (event.key !== 'Enter' && event.key !== ' ') return;
    event.preventDefault();
    if (!state.busy) galleryInput.click();
  });
  ['dragenter', 'dragover'].forEach(type => dropzone?.addEventListener(type, event => {
    event.preventDefault();
    if (!state.busy) dropzone.classList.add('is-dragover');
  }));
  ['dragleave', 'drop'].forEach(type => dropzone?.addEventListener(type, event => {
    event.preventDefault();
    dropzone.classList.remove('is-dragover');
  }));
  dropzone?.addEventListener('drop', event => {
    if (state.busy) return;
    const file = event.dataTransfer?.files?.[0];
    if (file) handleFile(file);
  });

  // 文件选择：桌面附件和手机相册共用；拍照输入使用 capture=environment。
  galleryInput?.addEventListener('change', () => {
    const file = galleryInput.files?.[0];
    galleryInput.value = '';
    if (file) handleFile(file);
  });
  cameraInput?.addEventListener('change', () => {
    const file = cameraInput.files?.[0];
    cameraInput.value = '';
    if (file) handleFile(file);
  });

  // 手机：相册、快门（网页内相机优先）、切换镜头、关闭、再拍一张。
  album?.addEventListener('click', () => { if (!state.busy) galleryInput.click(); });
  startCameraButton?.addEventListener('click', () => { if (!state.busy) startCamera(); });
  nativeCameraButton?.addEventListener('click', () => { if (!state.busy) cameraInput.click(); });
  switchCameraButton?.addEventListener('click', async () => {
    if (state.busy) return;
    const previous = state.facingMode;
    state.facingMode = previous === 'environment' ? 'user' : 'environment';
    stopCamera();
    const started = await startCamera();
    if (!started && state.facingMode !== previous) {
      state.facingMode = previous;
      stopCamera();
      await startCamera();
    }
  });
  shutter?.addEventListener('click', async () => {
    if (state.busy) return;
    if (state.cameraReady && video.videoWidth) { cameraCapture(); return; }
    // First tap starts the in-page camera after the permission prompt, then captures.
    // Only the explicit "使用系统相机" button opens the native camera app.
    state.pendingCapture = true;
    await startCamera();
  });
  closeButtons.forEach(button => button.addEventListener('click', closePage));
  $('#recognize-retake')?.addEventListener('click', () => {
    if (state.busy) return;
    resetExperience();
  });

  // 结果卡内：换图 / 重置 / AI 重试。
  root.addEventListener('click', event => {
    const change = event.target.closest('[data-recognize-change]');
    if (change) {
      event.preventDefault();
      if (!state.busy) galleryInput.click();
      return;
    }
    const reset = event.target.closest('[data-recognize-reset]');
    if (reset) {
      event.preventDefault();
      resetExperience();
      return;
    }
    const retry = event.target.closest('[data-ai-retry]');
    if (retry) {
      event.preventDefault();
      beginAi(state.current);
    }
  });

  window.addEventListener('pagehide', stopCamera);
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) stopCamera();
    else if (isMobile() && mobileResult.hidden && !state.busy && !state.current) startCamera();
  });
  const mediaQuery = window.matchMedia(MOBILE_QUERY);
  const onViewportChange = () => {
    if (isMobile()) {
      if (!state.current && !state.busy && mobileResult.hidden) {
        setBodyCamera(true);
        startCamera();
        scheduleLayout();
      }
    } else {
      stopCamera();
      setBodyCamera(false);
    }
  };
  if (mediaQuery.addEventListener) mediaQuery.addEventListener('change', onViewportChange);
  else mediaQuery.addListener?.(onViewportChange);

  api('health').then(health => { state.agentEnabled = Boolean(health?.agentEnabled); }).catch(() => { state.agentEnabled = null; });
  document.fonts?.ready?.then(() => scheduleLayout()).catch(() => {});

  if (isMobile()) {
    setBodyCamera(true);
    layoutCamera();
    startCamera();
    scheduleLayout();
  }
}
