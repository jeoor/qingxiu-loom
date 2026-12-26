import {api,base,connect,session,toast} from './api.js?v=20261220a';
import {compressChatImage} from './chat-image.js?v=20261220b';
import {handleAgentPlan} from './site-commands.js?v=20261220b';
import {animateChildren} from './list-motion.js?v=20261225a';

const canFlip = Boolean(window.gsap && window.Flip);
if (canFlip) window.gsap.registerPlugin(window.Flip);

const KEY = 'qingxiu:ai-widget-v2';
const MAX_MESSAGES = 40;
const MOBILE = '(max-width: 767px)';

const isMobile = () => window.matchMedia(MOBILE).matches;

function clarifySuggestions(value) {
  if (!Array.isArray(value)) return [];
  const seen = new Set();
  const list = [];
  for (const raw of value) {
    let label = '';
    let prompt = '';
    if (typeof raw === 'string') {
      label = raw.trim();
      prompt = label;
    } else if (raw && typeof raw === 'object') {
      label = typeof raw.label === 'string' ? raw.label.trim() : '';
      prompt = typeof raw.prompt === 'string' ? raw.prompt.trim() : '';
      if (!label && prompt) label = prompt;
      if (!prompt && label) prompt = label;
    }
    if (!label || !prompt) continue;
    const key = `${label}\u0000${prompt}`;
    if (seen.has(key)) continue;
    seen.add(key);
    list.push({label, prompt});
    if (list.length >= 3) break;
  }
  return list;
}

function clarifyPreview(prompt, label) {
  if (!prompt || prompt === label) return '';
  const rest = prompt.startsWith(label) ? prompt.slice(label.length) : prompt;
  return rest.replace(/^[\s:：\-—]+/, '').replace(/\s+/g, ' ').trim();
}

function buildClarifyBox(suggestions, used = false) {
  const list = clarifySuggestions(suggestions);
  if (!list.length) return null;
  const box = document.createElement('div');
  box.className = 'ai-clarify';
  if (used) box.classList.add('is-used');
  box.setAttribute('role', 'group');
  box.setAttribute('aria-label', '需要你确认的回复建议');
  const title = document.createElement('p');
  title.className = 'ai-clarify-title';
  title.textContent = '需要你确认';
  const hint = document.createElement('p');
  hint.className = 'ai-clarify-hint';
  hint.textContent = '点选下面一句即可回复';
  const actions = document.createElement('div');
  actions.className = 'ai-clarify-actions';
  list.forEach((option, index) => {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = `ai-clarify-button${index === 0 ? ' is-primary' : ''}`;
    button.dataset.prompt = option.prompt;
    const preview = clarifyPreview(option.prompt, option.label);
    if (preview) {
      button.classList.add('has-detail');
      const label = document.createElement('span');
      label.className = 'ai-clarify-option-label';
      label.textContent = option.label;
      const text = document.createElement('span');
      text.className = 'ai-clarify-option-text';
      text.textContent = preview;
      button.append(label, text);
    } else {
      button.textContent = option.label;
    }
    button.disabled = used;
    actions.append(button);
  });
  box.append(title, hint, actions);
  return box;
}

function loadState() {
  try {
    const raw = sessionStorage.getItem(KEY);
    if (!raw) return {minimized: true, open: false, conversationId: null, messages: [], guideClosed: false, guideSeen: false};
    const value = JSON.parse(raw);
    return {
      minimized: true,
      open: false,
      conversationId: value.conversationId ? String(value.conversationId) : null,
      messages: Array.isArray(value.messages) ? value.messages.slice(-MAX_MESSAGES) : [],
      guideClosed: Boolean(value.guideClosed),
      guideSeen: Boolean(value.guideSeen)
    };
  } catch {
    return {minimized: true, open: false, conversationId: null, messages: [], guideClosed: false, guideSeen: false};
  }
}

function saveState(state) {
  try {
    sessionStorage.setItem(KEY, JSON.stringify({...state, messages: state.messages.slice(-MAX_MESSAGES)}));
  } catch { /* private browsing can disable sessionStorage */ }
}

function pageInfo() {
  const page = document.body.dataset.page || '';
  const path = location.pathname;
  const patternId = path.match(/^\/patterns\/([A-Za-z0-9_-]{1,80})/)?.[1] || null;
  const labels = {
    home: '数字展厅', catalog: '纹样图鉴', pattern: '纹样档案', plate: '图版档案',
    community: '共创展厅', assistant: 'AI 工作台', studio: '数字共创工坊',
    works: '我的作品', insights: '数据洞察', account: '个人中心', about: '关于与来源', privacy: '隐私说明'
  };
  const label = labels[page] || document.title.replace(/ · 青绣知作$/, '') || '青绣知作';
  const capsule = ({
    home: ['问纹样 · 找来源', '青绣 AI'],
    catalog: ['识图 · 比对馆藏', '青绣 AI'],
    pattern: ['问这枚纹样', '青绣 AI'],
    plate: ['问这张图版', '青绣 AI'],
    community: ['问作品 · 聊赏析', '青绣 AI'],
    works: ['问作品 · 理版本', '青绣 AI'],
    insights: ['问 AI 读数据', '青绣 AI'],
    account: ['问 AI 答疑问', '青绣 AI'],
    about: ['问来源 · 明边界', '青绣 AI'],
    privacy: ['问隐私与数据', '青绣 AI']
  })[page] || ['问纹样 · 找来源', '青绣 AI'];
  return {page, path, patternId, label: patternId ? `${label} · ${patternId}` : label, capsuleHint: capsule[0], capsuleLabel: capsule[1]};
}

function guideText(page, path) {
  if (page === 'home' || path === '/') return '想了解这幅蝴蝶刺绣的针法与来历吗？';
  if (path.startsWith('/catalog') || path.startsWith('/patterns') || path.startsWith('/plates')) return '上传手边的纹样照片，帮你比对馆藏原件';
  if (path.startsWith('/community')) return '想为某件作品写一段有文化温度的赏析吗？';
  if (path.startsWith('/studio')) return '选好纹样了？我可以帮你生成构图与配色提案';
  return '想知道这页的纹样、来源或下一步吗？';
}

function currentDesign() {
  try {
    const design = document.body.dataset.page === 'studio' ? window.__studioAi?.getDesign?.() : null;
    if (!design) return null;
    const slim = {
      canvas: design.canvas,
      objects: (design.objects || []).slice(0, 20).map(object => ({
        id: object.id, asset: object.asset, left: object.left, top: object.top,
        width: object.width, angle: object.angle, flipX: !!object.flipX, flipY: !!object.flipY
      }))
    };
    return JSON.stringify(slim).length <= 10000 ? slim : null;
  } catch { return null; }
}

export function mountAiWidget() {
  const root = document.getElementById('ai-widget');
  if (!root || root.dataset.mounted === 'true') return;
  root.dataset.mounted = 'true';
  const panel = document.getElementById('ai-widget-panel');
  const thread = document.getElementById('ai-widget-thread');
  const form = document.getElementById('ai-widget-form');
  const input = document.getElementById('ai-widget-input');
  const send = document.getElementById('ai-widget-send');
  const status = document.getElementById('ai-widget-status');
  const contextLabel = document.getElementById('ai-widget-context');
  const minimize = document.getElementById('ai-widget-minimize');
  const threadCollapse = document.getElementById('ai-widget-collapse-thread');
  const orb = document.getElementById('ai-widget-orb');
  const capsuleLabel = document.getElementById('ai-widget-capsule-label');
  const capsuleHint = document.getElementById('ai-widget-capsule-hint');
  const historyButton = document.getElementById('ai-widget-history');
  const fileInput = document.getElementById('ai-widget-file');
  const attachmentBox = document.getElementById('ai-widget-attachment');
  const attachmentImage = document.getElementById('ai-widget-attachment-image');
  const attachmentName = document.getElementById('ai-widget-attachment-name');
  const attachmentNote = document.getElementById('ai-widget-attachment-note');
  const attachmentRemove = document.getElementById('ai-widget-attachment-remove');
  const guide = document.getElementById('ai-widget-guide');
  const guideTextNode = document.getElementById('ai-widget-guide-text');
  const guideClose = document.getElementById('ai-widget-guide-close');
  const welcome = thread.innerHTML;
  const state = loadState();
  const articleState = new WeakMap();
  const page = pageInfo();
  let attachment = null;
  let attachmentUrl = null;
  let runId = null, stream = null, pollTimer = null, activeText = '';
  let busy = false, ready = false, leaving = false;
  let guideTimer = null, restoreTimer = null, scrollRaf = false, typing = false;
  let suppressFocusGuide = false;
  let collapsing = false;
  let lastScrollY = window.scrollY, downward = 0;

  animateChildren(thread);

  const morphSurface = (surfaceState, target) => {
    if (!surfaceState || !canFlip) return;
    root.classList.add('is-morphing');
    window.Flip.from(surfaceState, {
      targets: target,
      duration: target === panel ? .5 : .4,
      ease: 'power3.inOut',
      scale: true,
      fade: true,
      absolute: true,
      onComplete: () => root.classList.remove('is-morphing'),
      onInterrupt: () => root.classList.remove('is-morphing')
    });
  };

  const capsuleTarget = () => {
    if (!canFlip) return null;
    const minimized = root.dataset.minimized;
    const panelHidden = panel.hidden;
    root.dataset.minimized = 'true';
    panel.hidden = true;
    const rect = orb.getBoundingClientRect();
    const state = window.Flip.getState(orb);
    root.dataset.minimized = minimized;
    panel.hidden = panelHidden;
    return {
      state,
      rect: {left: rect.left, top: rect.top, width: rect.width, height: rect.height}
    };
  };

  const finishCollapse = () => {
    state.minimized = true;
    state.open = false;
    save();
    if (window.gsap) {
      window.gsap.set(panel, {clearProps: 'all'});
      window.gsap.set(orb, {clearProps: 'all'});
    }
    applyLayout();
    hideGuide();
    suppressFocusGuide = true;
    orb.focus();
    window.setTimeout(() => { suppressFocusGuide = false; }, 0);
    collapsing = false;
    root.classList.remove('is-morphing');
  };

  contextLabel.textContent = page.label;
  if (capsuleLabel) capsuleLabel.textContent = page.capsuleLabel;
  if (capsuleHint) capsuleHint.textContent = page.capsuleHint;
  if (orb) orb.setAttribute('aria-label', `打开青绣 AI 助手：${page.capsuleHint}`);
  const save = () => saveState(state);
  const scrollThread = () => { thread.scrollTop = thread.scrollHeight; };
  const hideGuide = () => { guide.hidden = true; clearTimeout(guideTimer); };
  const showGuide = (auto = false, resetTimer = true) => {
    const autoAllowed = auto && page.page === 'home' && !state.guideSeen && window.scrollY < 24;
    const visible = !isMobile() && state.minimized && !state.open && !state.guideClosed && (!auto || autoAllowed);
    guide.hidden = !visible;
    if (!visible) { clearTimeout(guideTimer); return; }
    if (auto) { state.guideSeen = true; save(); }
    guideTextNode.textContent = guideText(page.page, page.path);
    guide.classList.remove('is-faded');
    if (resetTimer) {
      clearTimeout(guideTimer);
      guideTimer = window.setTimeout(() => guide.classList.add('is-faded'), 5000);
    }
  };
  const applyLayout = () => {
    root.dataset.minimized = String(state.minimized);
    root.dataset.open = String(state.open);
    panel.hidden = state.minimized;
    thread.hidden = !state.open;
    orb.setAttribute('aria-expanded', String(!state.minimized));
    if (state.open || !state.minimized) root.classList.remove('is-scroll-hidden');
    if (state.open) requestAnimationFrame(scrollThread);
    if (threadCollapse) {
      threadCollapse.hidden = !state.open;
      threadCollapse.setAttribute('aria-expanded', String(state.open));
    }
    // Auto-show only once on the quiet home hero; data pages and footers stay clear.
    showGuide(true);
  };
  const renderWelcome = () => {
    thread.innerHTML = welcome;
    thread.querySelectorAll('[data-ai-widget-prompt]').forEach(button => {
      button.onclick = () => {
        input.value = button.dataset.aiWidgetPrompt;
        state.open = true; applyLayout(); input.focus(); resizeInput();
      };
    });
  };
  const appendMessage = (role, content, options = {}) => {
    const article = document.createElement('article');
    article.className = `ai-widget-message ${role === 'USER' ? 'user' : 'assistant'}`;
    if (options.image) {
      const figure = document.createElement('div');
      figure.className = 'ai-widget-image';
      const img = document.createElement('img');
      img.src = options.image;
      img.alt = '用户上传的图片';
      figure.append(img);
      article.append(figure);
    }
    const bubble = document.createElement('div');
    bubble.className = role === 'USER' ? 'ai-widget-user-bubble' : 'ai-widget-answer';
    bubble.textContent = content || '';
    article.append(bubble);
    if (Array.isArray(options.patterns) && options.patterns.length) {
      const links = document.createElement('div');
      links.className = 'ai-widget-links';
      options.patterns.slice(0, 4).forEach(item => {
        if (!item?.id && !item?.assetId) return;
        const link = document.createElement('a');
        link.href = `${base}patterns/${encodeURIComponent(item.assetId || item.id)}`;
        link.textContent = `${item.name || '相关纹样'} ↗`;
        links.append(link);
      });
      article.append(links);
    }
    if (role !== 'USER') {
      const clarify = buildClarifyBox(options.suggestions, options.clarifyUsed === true);
      if (clarify) article.append(clarify);
    }
    thread.append(article);
    scrollThread();
    return article;
  };
  const renderThread = () => {
    if (!state.messages.length) { renderWelcome(); return; }
    thread.innerHTML = '';
    state.messages.forEach(message => {
      const article = appendMessage(message.role, message.content, message);
      articleState.set(article, message);
    });
  };
const setStatus = (text) => {
  const value = text || '';
  status.textContent = value;
  status.classList.toggle('is-loading', /^正在/.test(value));
  if (status.parentElement) status.parentElement.style.display = value ? '' : 'none';
};
  const saveMessages = () => { state.messages = state.messages.slice(-MAX_MESSAGES); save(); };
  const setBusy = (value) => {
    busy = value;
    send.disabled = value || !ready;
    send.setAttribute('aria-busy', String(value || !ready));
    input.disabled = value || !ready;
    fileInput.disabled = value || !ready;
  };
  const resizeInput = () => {
    input.style.height = 'auto';
    input.style.height = Math.min(112, Math.max(30, input.scrollHeight)) + 'px';
  };
  const setAttachment = (next) => {
    if (attachmentUrl) URL.revokeObjectURL(attachmentUrl);
    attachment = next;
    attachmentUrl = next?.previewUrl || null;
    attachmentBox.hidden = !next;
    if (next) {
      attachmentImage.src = next.previewUrl;
      attachmentName.textContent = next.name;
      attachmentNote.textContent = '已在浏览器压缩 · 待图样识别';
    }
  };
  const allowPath = (raw) => {
    try {
      const url = new URL(raw, location.origin);
      if (url.origin !== location.origin) return '';
      const path = url.pathname + url.search;
      return /^\/(catalog|patterns|studio|community|assistant|works|account|insights)(\/|$)/.test(path) ? path : '';
    } catch { return ''; }
  };

  async function processImage(file) {
    try {
      setStatus('正在压缩图片…');
      const compressed = await compressChatImage(file);
      const previewUrl = URL.createObjectURL(compressed.blob);
      setAttachment({name: file.name || '粘贴的图片.png', previewUrl, blob: compressed.blob, thumb: compressed.thumb, recognition: null});
      if (isMobile()) { state.open = true; applyLayout(); }
      setStatus('正在和图鉴比对图样…');
      try {
        const matches = await api('recognize', {method: 'POST', body: JSON.stringify({hash: compressed.hash, thumb: compressed.thumb})});
        const match = Array.isArray(matches.matches) ? matches.matches[0] : null;
        if (!attachment) return;
        if (match) {
          attachment.recognition = {id: match.id, name: match.name, relation: match.relation || 'SIMILAR'};
          attachmentNote.textContent = `最接近：${match.name}（${match.id}）${match.relation === 'EXACT' ? ' · 强几何对应' : ' · 形态相近'}`;
        } else {
          attachmentNote.textContent = '图鉴里没有足够接近的记录';
        }
      } catch {
        if (attachment) attachmentNote.textContent = '图样识别暂不可用，仍可随问题一并提交文件名';
      }
      setStatus('');
    } catch (error) {
      setStatus(error.message || '图片处理失败');
      toast(error.message || '图片处理失败');
    }
  }

  function questionFor(text, source = attachment) {
    const parts = [`当前页面：${page.label}`];
    if (page.patternId) parts.push(`当前纹样：${page.patternId}`);
    if (source) {
      const recognized = source.recognition ? `${source.recognition.name}（${source.recognition.id}，${source.recognition.relation || 'SIMILAR'}）` : '未匹配到登记纹样';
      parts.push(`用户上传图片：${source.name}；浏览器已压缩到最长边 800px；图样识别结果：${recognized}`);
    }
    return `[${parts.join('；')}] ${text}`.slice(0, 600);
  }

  function handleAction(action) {
    if (!action || leaving) return;
    const path = allowPath(action.path || (action.target === 'patterns' && action.patternId ? `/patterns/${action.patternId}` : ''));
    if (!path) return;
    leaving = true;
    saveMessages();
    state.open = true;
    applyLayout();
    setStatus('正在为您前往…');
    const target = document.createElement('p');
    target.className = 'ai-widget-route-note';
    target.textContent = `正在为您前往${action.target === 'studio' ? '共创工坊' : action.target === 'community' ? '共创展厅' : action.target === 'assistant' ? 'AI 工作台' : '纹样图鉴'}…`;
    thread.append(target);
    scrollThread();
    window.setTimeout(() => { location.href = path; }, 850);
  }

  function finish(data, errorText) {
    clearTimeout(pollTimer); pollTimer = null;
    if (stream) { stream.close(); stream = null; }
    runId = null; activeText = '';
    setBusy(false);
    setStatus('');
    if (errorText) {
      const lastState = state.messages[state.messages.length - 1];
      if (lastState?.role === 'ASSISTANT') lastState.content = errorText;
      const error = document.createElement('p');
      error.className = 'ai-widget-error';
      error.textContent = errorText;
      thread.append(error);
      scrollThread();
    }
    saveMessages();
    const plan = data?.result?.plan;
    if (plan) handleAgentPlan(plan);
    else if (data?.result?.action) handleAction(data.result.action);
  }

  function renderResult(data) {
    const result = data?.result || {};
    const answer = typeof result.answer === 'string' && result.answer.trim() ? result.answer.trim() : '没有得到可展示的回答。';
    let last = [...thread.querySelectorAll('.ai-widget-message.assistant')].pop();
    const bubble = last?.querySelector('.ai-widget-answer');
    if (bubble) bubble.textContent = answer;
    else last = appendMessage('ASSISTANT', answer);
    const patterns = Array.isArray(result.patterns) ? result.patterns : [];
    if (patterns.length && last) {
      last.querySelectorAll('.ai-widget-links').forEach(node => node.remove());
      const links = document.createElement('div');
      links.className = 'ai-widget-links';
      patterns.slice(0, 4).forEach(item => {
        const row = typeof item === 'string' ? {id: item, name: item} : item;
        if (!row?.id && !row?.assetId) return;
        const link = document.createElement('a');
        link.href = `${base}patterns/${encodeURIComponent(row.assetId || row.id)}`;
        link.textContent = `${row.name || '相关纹样'} ↗`;
        links.append(link);
      });
      if (links.children.length) last.append(links);
    }
    const suggestions = clarifySuggestions(result.suggestions);
    if (last) {
      last.querySelectorAll('.ai-clarify').forEach(node => node.remove());
      const clarify = buildClarifyBox(suggestions, false);
      if (clarify) last.append(clarify);
    }
    const lastState = state.messages[state.messages.length - 1];
    if (lastState?.role === 'ASSISTANT') {
      lastState.content = answer;
      if (suggestions.length) {
        lastState.suggestions = suggestions;
        lastState.clarifyUsed = false;
      } else {
        delete lastState.suggestions;
        delete lastState.clarifyUsed;
      }
    }
    if (lastState) lastState.patterns = patterns;
    if (last && lastState) articleState.set(last, lastState);
    scrollThread();
  }

  const errorText = (code) => ({
    AGENT_NOT_CONFIGURED: 'AI 暂未配置，当前页面仍可正常看展。',
    AGENT_BUSY: 'AI 正在处理另一条问题，请稍后再试。',
    AGENT_TIMEOUT: 'AI 超时了，本次没有完成，请重试。',
    AGENT_NO_ANSWER: 'AI 没有给出可用回答，请换一种问法。',
    AGENT_MODEL_FAILED: '模型调用失败，请稍后重试。',
    AI_TRIAL_USED: '本设备的 AI 试用已用完，登录后可以继续。',
    RUN_NOT_FOUND: '这次对话已失效，请重新提问。',
    AGENT_FAILED: 'AI 暂时无法回答，请稍后再试。'
  }[code] || '请求失败，请稍后再试。');

  async function poll() {
    clearTimeout(pollTimer);
    if (!runId) return;
    try {
      const data = await api(`agent/runs/${encodeURIComponent(runId)}`);
      if (data.status === 'SUCCEEDED') { renderResult(data); finish(data); return; }
      if (data.status === 'FAILED' || data.status === 'CANCELLED') { finish(null, errorText(data.error)); return; }
      pollTimer = setTimeout(poll, 1000);
    } catch (error) { finish(null, errorText(error.code)); }
  }

  function startStream(id) {
    if (!window.EventSource) { poll(); return; }
    try {
      stream = new EventSource(`${base}api/agent/runs/${encodeURIComponent(id)}/stream`);
      stream.onmessage = event => {
        try {
          const payload = JSON.parse(event.data);
          if (payload.type === 'delta') {
            const last = [...thread.querySelectorAll('.ai-widget-message.assistant')].pop()?.querySelector('.ai-widget-answer');
            activeText += payload.text || '';
            if (last) last.textContent = activeText;
            scrollThread();
          } else if (payload.type === 'done') {
            if (payload.status === 'SUCCEEDED' && payload.result) { renderResult(payload); finish(payload); }
            else if (payload.status === 'CANCELLED') finish(null, '已取消这次对话。');
            else finish(null, errorText(payload.error));
          }
        } catch { /* malformed event: polling fallback will recover */ }
      };
      stream.onerror = () => {
        if (!stream || stream.readyState !== EventSource.CLOSED) return;
        stream = null;
        poll();
      };
    } catch { poll(); }
  }

  async function sendMessage(presetText) {
    if (busy || !ready) return;
    const preset = typeof presetText === 'string' ? presetText.trim() : '';
    const text = preset || input.value.trim();
    const sourceAttachment = preset ? null : attachment;
    if (!text && !sourceAttachment) return;
    state.open = true;
    applyLayout();
    renderWelcomeIfEmpty();
    const visible = text || '请看看这张图，它能对应到哪一枚纹样？';
    const image = sourceAttachment?.thumb || null;
    state.messages.push({role: 'USER', content: visible, image});
    appendMessage('USER', visible, {image});
    const assistantState = {role: 'ASSISTANT', content: '正在查资料…'};
    const assistant = appendMessage('ASSISTANT', '正在查资料…');
    articleState.set(assistant, assistantState);
    state.messages.push(assistantState);
    assistant.querySelector('.ai-widget-answer').classList.add('streaming');
    saveMessages();
    input.value = '';
    resizeInput();
    if (preset && attachment) setAttachment(null);
    setBusy(true);
    setStatus('正在查资料…');
    activeText = '';
    let runConversationId = state.conversationId;
    try {
      if (!session.authenticated) runConversationId = null;
      const body = {question: questionFor(text || visible, sourceAttachment), conversationId: runConversationId || undefined, page: page.page, pageLabel: page.label};
      if (image) body.image = image;
      if (page.patternId) body.patternId = page.patternId;
      const design = currentDesign();
      if (design) body.design = design;
      const created = await api('agent/runs', {method: 'POST', body: JSON.stringify(body)});
      if (sourceAttachment) setAttachment(null);
      runId = created.runId;
      if (created.conversationId) { state.conversationId = String(created.conversationId); save(); }
      startStream(runId);
    } catch (error) {
      assistant.querySelector('.ai-widget-answer').textContent = errorText(error.code);
      assistant.querySelector('.ai-widget-answer').classList.remove('streaming');
      state.messages[state.messages.length - 1].content = errorText(error.code);
      setBusy(false);
      setStatus(error.code === 'AGENT_NOT_CONFIGURED' ? 'AI 暂未配置' : '');
      saveMessages();
    }
  }

  function renderWelcomeIfEmpty() {
    if (!thread.querySelector('.ai-widget-message')) thread.innerHTML = '';
  }

  async function loadConversation(id) {
    if (!session.authenticated) return;
    try {
      const data = await api(`agent/conversations/${encodeURIComponent(id)}`);
      state.conversationId = String(data.conversation.id);
    state.messages = (data.messages || []).slice(-MAX_MESSAGES).map(message => ({role: message.role, content: message.content, image: message.image || null}));
      save(); renderThread(); state.open = true; applyLayout();
    } catch (error) { toast(error.message || '对话载入失败'); }
  }

  async function history() {
    state.open = true; applyLayout();
    if (!session.authenticated) {
      if (!state.messages.length) renderThread();
      setStatus('登录后在 AI 工作台查看历史对话');
      return;
    }
    if (state.conversationId) return loadConversation(state.conversationId);
    try {
      const data = await api('agent/conversations');
      const latest = (data.items || [])[0];
      if (latest) await loadConversation(latest.id); else setStatus('还没有历史对话，先问一句吧');
    } catch (error) { setStatus(error.message || '历史对话暂不可用'); }
  }

  const openFull = () => {
    if (collapsing) return;
    const surfaceState = canFlip && state.minimized ? window.Flip.getState(orb) : null;
    state.minimized = false;
    state.open = true;
    save();
    renderThread();
    applyLayout();
    if (surfaceState) morphSurface(surfaceState, panel);
    window.setTimeout(() => { input.focus(); resizeInput(); }, 180);
  };
  const closeFull = () => {
    if (state.minimized || collapsing) return;
    hideGuide();
    const target = canFlip ? capsuleTarget() : null;
    if (!target) { finishCollapse(); return; }
    collapsing = true;
    root.classList.add('is-morphing');
    orb.style.position = 'fixed';
    orb.style.left = target.rect.left + 'px';
    orb.style.top = target.rect.top + 'px';
    orb.style.width = target.rect.width + 'px';
    orb.style.height = target.rect.height + 'px';
    orb.style.display = 'flex';
    orb.style.opacity = '0';
    window.Flip.fit(panel, target.state, {
      duration: .42,
      ease: 'power3.inOut',
      scale: true,
      onComplete: finishCollapse
    });
    window.gsap.to(panel, {
      opacity: 0, duration: .16, delay: .22, ease: 'power1.out'
    });
    window.gsap.to(orb, {
      opacity: 1, duration: .18, delay: .22, ease: 'power2.out'
    });
  };
  const closeThread = () => {
    if (!state.open) return;
    if (isMobile()) { closeFull(); return; }
    state.open = false;
    save(); applyLayout();
    if (!isMobile()) input.focus();
  };

  minimize.onclick = closeFull;
  orb.onclick = openFull;
  historyButton.onclick = history;
  threadCollapse.onclick = closeThread;
  guide.onclick = event => { if (event.target !== guideClose) openFull(); };
  guideClose.onclick = event => { event.stopPropagation(); state.guideClosed = true; save(); hideGuide(); };
  orb.addEventListener('mouseenter', () => { if (state.minimized && !state.guideClosed) showGuide(false); });
  orb.addEventListener('focus', () => { if (!suppressFocusGuide && state.minimized && !state.guideClosed) showGuide(false); });
  orb.addEventListener('mouseleave', () => {
    if (state.minimized && !state.guideClosed && !guide.hidden) {
      clearTimeout(guideTimer);
      guideTimer = window.setTimeout(() => guide.classList.add('is-faded'), 1800);
    }
  });
  fileInput.onchange = event => { const file = event.target.files?.[0]; fileInput.value = ''; if (file) processImage(file); };
  attachmentRemove.onclick = () => { setAttachment(null); setStatus(''); };
  form.onsubmit = event => { event.preventDefault(); sendMessage(); };
  input.oninput = resizeInput;
  input.onkeydown = event => { if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) { event.preventDefault(); sendMessage(); } };
  root.addEventListener('focusin', () => { typing = true; root.classList.add('is-typing'); root.classList.remove('is-scroll-hidden'); });
  root.addEventListener('focusout', () => { window.setTimeout(() => { typing = root.contains(document.activeElement); if (!typing) root.classList.remove('is-typing'); }, 0); });
  thread.addEventListener('click', event => {
    const button = event.target.closest('[data-ai-widget-prompt]');
    if (button) { input.value = button.dataset.aiWidgetPrompt; input.focus(); resizeInput(); return; }
    const clarify = event.target.closest('.ai-clarify-button');
    if (!clarify || clarify.disabled || busy || !ready) return;
    const prompt = (clarify.dataset.prompt || '').trim();
    if (!prompt) return;
    const article = clarify.closest('.ai-widget-message');
    const stateMessage = article ? articleState.get(article) : null;
    if (stateMessage) { stateMessage.clarifyUsed = true; saveMessages(); }
    clarify.closest('.ai-clarify')?.querySelectorAll('.ai-clarify-button').forEach(node => { node.disabled = true; });
    sendMessage(prompt);
  });
  const handleImageDrop = event => { const file = [...(event.dataTransfer?.files || [])].find(item => /^image\//.test(item.type)); if (file) processImage(file); };
  panel.addEventListener('dragover', event => { if ([...(event.dataTransfer?.types || [])].includes('Files')) { event.preventDefault(); root.classList.add('is-dragover'); } });
  panel.addEventListener('dragleave', () => root.classList.remove('is-dragover'));
  panel.addEventListener('drop', event => { event.preventDefault(); root.classList.remove('is-dragover'); handleImageDrop(event); });
  document.addEventListener('paste', event => {
    const file = [...(event.clipboardData?.files || [])].find(item => /^image\//.test(item.type));
    if (file) { event.preventDefault(); processImage(file); }
  });

  // rAF-throttled mobile scroll sensor: hide while reading, restore after 1.2s or upward scroll.
  const canHide = () => isMobile() && !state.open && !state.minimized && !typing && !root.classList.contains('is-typing');
  const handleScroll = () => {
    const y = window.scrollY;
    const delta = y - lastScrollY;
    lastScrollY = y;
    if (!guide.hidden && (y > 40 || delta > 0)) hideGuide();
    if (!isMobile()) { root.classList.remove('is-scroll-hidden'); return; }
    if (!canHide()) { root.classList.remove('is-scroll-hidden'); clearTimeout(restoreTimer); return; }
    if (delta > 0) {
      downward += delta;
      if (downward > 30 && y > 30) root.classList.add('is-scroll-hidden');
    } else if (delta < 0) {
      downward = 0;
      root.classList.remove('is-scroll-hidden');
    }
    clearTimeout(restoreTimer);
    restoreTimer = window.setTimeout(() => { if (canHide()) root.classList.remove('is-scroll-hidden'); downward = 0; }, 1200);
  };
  window.addEventListener('scroll', () => {
    if (scrollRaf) return;
    scrollRaf = true;
    window.requestAnimationFrame(() => { scrollRaf = false; handleScroll(); });
  }, {passive: true});
  window.matchMedia(MOBILE).addEventListener?.('change', () => {
    root.classList.remove('is-scroll-hidden');
    showGuide(true);
  });

  const continueConversation = detail => {
    if (!detail) return;
    const surfaceState = canFlip && state.minimized ? window.Flip.getState(orb) : null;
    if (detail.conversationId) state.conversationId = String(detail.conversationId);
    if (Array.isArray(detail.messages)) {
    state.messages = detail.messages.slice(-MAX_MESSAGES).map(message => ({role: message.role, content: message.content, image: message.image || null}));
    }
    state.minimized = false; state.open = true;
    save(); renderThread(); applyLayout(); input.focus();
    if (surfaceState) morphSurface(surfaceState, panel);
  };
  window.addEventListener('qingxiu:ai-continue', event => continueConversation(event.detail));
  window.qingxiuAiWidget = {
    open: openFull,
    continueConversation
  };
  window.addEventListener('pageshow', () => { leaving = false; root.classList.remove('is-scroll-hidden'); });

  renderThread();
  applyLayout();
  resizeInput();
  setStatus('');
  connect().then(() => {
    ready = !!session.agentEnabled;
    setStatus(ready ? '' : 'AI 暂未配置');
    setBusy(false);
  }).catch(() => {
    ready = false; setStatus('AI 状态暂不可用'); setBusy(false);
  });
}
