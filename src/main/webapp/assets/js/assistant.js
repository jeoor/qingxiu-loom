import {api,base,connect,session,toast} from './api.js?v=20261220a';
import {compressChatImage} from './chat-image.js?v=20261220b';
import {handleAgentPlan,registerPageActions} from './site-commands.js?v=20261220b';
import {setLoading,setError,clearState} from './ui-state.js?v=20261220b';
import {animateChildren} from './list-motion.js?v=20261225a';

const DEFAULT_TITLES = new Set(['资料对话','数字展厅','图鉴识图','工坊提案','展厅赏析','AI 档案','AI 工作台']);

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

function buildClarifyBox(value) {
  const list = clarifySuggestions(value);
  if (!list.length) return null;
  const box = document.createElement('div');
  box.className = 'ai-clarify';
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
    actions.append(button);
  });
  box.append(title, hint, actions);
  return box;
}

function dateGroup(value) {
  const date = new Date(value || Date.now());
  if (Number.isNaN(date.getTime())) return '更早';
  const now = new Date();
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const day = new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();
  const diff = Math.round((today - day) / 86400000);
  if (diff === 0) return '今天';
  if (diff === 1) return '昨天';
  return `${String(date.getMonth() + 1).padStart(2, '0')} 月 ${String(date.getDate()).padStart(2, '0')} 日`;
}

function timeText(value) {
  const date = new Date(value || Date.now());
  if (Number.isNaN(date.getTime())) return '';
  return `${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')} ${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
}

export async function mountAssistant() {
  const status = document.getElementById('agent-status');
  const list = document.getElementById('assistant-history-list');
  const newChat = document.getElementById('assistant-new-chat');
  const titleNode = document.getElementById('assistant-chat-title');
  const metaNode = document.getElementById('assistant-chat-meta');
  const messages = document.getElementById('assistant-chat-messages');
  const form = document.getElementById('assistant-chat-form');
  const input = document.getElementById('assistant-chat-input');
  const send = document.getElementById('assistant-chat-send');
  const imagePick = document.getElementById('assistant-chat-image-pick');
  const fileInput = document.getElementById('assistant-chat-file');
  const attachmentBox = document.getElementById('assistant-chat-attachment');
  const attachmentImage = document.getElementById('assistant-chat-attachment-image');
  const attachmentName = document.getElementById('assistant-chat-attachment-name');
  const attachmentNote = document.getElementById('assistant-chat-attachment-note');
  const attachmentRemove = document.getElementById('assistant-chat-attachment-remove');
  const archive = document.querySelector('.assistant-archive');
  const historyPanel = document.getElementById('assistant-history-panel');
  const historyToggle = document.getElementById('assistant-history-toggle');
  const historyClose = document.getElementById('assistant-history-close');
  const historyBackdrop = document.getElementById('assistant-history-backdrop');
  const mobileHistory = window.matchMedia('(max-width: 767px)');
  if (!list || !messages || !form || !input || !send) return;
  animateChildren(list);
  animateChildren(messages);

  const setHistoryOpen = open => {
    if (!archive) return;
    const mobile = mobileHistory.matches;
    const shown = mobile && open;
    archive.classList.toggle('is-history-open', shown);
    document.body.classList.toggle('assistant-history-open', shown);
    historyToggle?.setAttribute('aria-expanded', String(shown));
    historyPanel?.setAttribute('aria-hidden', String(mobile && !open));
    historyBackdrop?.setAttribute('aria-hidden', String(!shown));
    if (historyBackdrop) historyBackdrop.tabIndex = shown ? 0 : -1;
    if (shown) window.requestAnimationFrame(() => historyClose?.focus({preventScroll: true}));
  };

  const closeHistory = (restoreFocus = true) => {
    const mobile = mobileHistory.matches;
    setHistoryOpen(false);
    if (mobile && restoreFocus) historyToggle?.focus({preventScroll: true});
  };

  setHistoryOpen(false);

  const welcomeMarkup = messages.innerHTML;
  let historyItems = [];
  let current = {conversationId: null, title: '新对话'};
  let busy = true, ready = false;
  let runId = null, stream = null, pollTimer = null, titleTimer = null;
  let activeText = '', activeBubble = null, activeArticle = null;
  let leaving = false;
  let attachment = null, attachmentUrl = null, attachmentToken = 0, imageBusy = false;

  registerPageActions('assistant', {
    'assistant.new_chat': async () => {
      if (busy) throw new Error('当前对话仍在进行，请稍后再开始新对话');
      if (!ready) throw new Error('AI 工作台尚未就绪，暂时无法开始新对话');
      if (!newChat || newChat.disabled) throw new Error('新对话按钮暂不可用');
      newChat.click();
    }
  });

  const scrollMessages = () => { messages.scrollTop = messages.scrollHeight; };
  const resizeInput = () => {
    input.style.height = 'auto';
    input.style.height = Math.min(180, Math.max(76, input.scrollHeight)) + 'px';
  };
  const setStatus = text => {
    if (!status) return;
    status.textContent = text || '';
    status.classList.toggle('is-loading', /^正在/.test(text || ''));
  };
  const setTitle = title => {
    current.title = title || '资料对话';
    if (titleNode) titleNode.textContent = current.title;
  };
  const paintComposer = () => {
    const unavailable = busy || !ready;
    send.disabled = unavailable || imageBusy;
    send.setAttribute('aria-busy', String(unavailable || imageBusy));
    input.disabled = unavailable;
    if (imagePick) imagePick.disabled = unavailable || imageBusy;
    if (fileInput) fileInput.disabled = unavailable || imageBusy;
  };
  const setBusy = value => {
    busy = value;
    if (newChat) newChat.disabled = value;
    list.querySelectorAll('button').forEach(button => { button.disabled = value; });
    paintComposer();
  };
  const setAttachment = next => {
    if (attachmentUrl) URL.revokeObjectURL(attachmentUrl);
    attachment = next || null;
    attachmentUrl = next?.previewUrl || null;
    if (!attachmentBox) return;
    attachmentBox.hidden = !attachment;
    if (!attachment) {
      attachmentImage?.removeAttribute('src');
      if (attachmentName) attachmentName.textContent = '';
      if (attachmentNote) { attachmentNote.textContent = ''; attachmentNote.classList.remove('is-loading'); }
      return;
    }
    if (attachmentImage) attachmentImage.src = attachment.previewUrl;
    if (attachmentName) attachmentName.textContent = attachment.name;
    if (attachmentNote) {
      attachmentNote.textContent = attachment.note || '';
      attachmentNote.classList.toggle('is-loading', /^正在/.test(attachment.note || ''));
    }
  };
  const clearAttachment = () => {
    attachmentToken++;
    imageBusy = false;
    setAttachment(null);
    paintComposer();
  };
  async function processImage(file) {
    if (imageBusy) return;
    const token = ++attachmentToken;
    imageBusy = true;
    paintComposer();
    try {
      const compressed = await compressChatImage(file);
      if (token !== attachmentToken) return;
      const previewUrl = URL.createObjectURL(compressed.blob);
      setAttachment({
        name: file.name || '粘贴的图片.png',
        previewUrl,
        blob: compressed.blob,
        thumb: compressed.thumb,
        recognition: null,
        state: 'pending',
        note: '正在和图鉴比对图样…'
      });
      try {
        const matches = await api('recognize', {method: 'POST', body: JSON.stringify({hash: compressed.hash, thumb: compressed.thumb})});
        if (token !== attachmentToken || !attachment) return;
        const match = Array.isArray(matches.matches) ? matches.matches[0] : null;
        if (match) {
          attachment.state = 'matched';
          attachment.recognition = {id: match.id, name: match.name, relation: match.relation || 'SIMILAR'};
          attachment.note = `最接近：${match.name}（${match.id}）${match.relation === 'EXACT' ? ' · 强几何对应' : ' · 形态相近'}`;
        } else {
          attachment.state = 'none';
          attachment.note = '图鉴里没有足够接近的记录';
        }
        if (attachmentNote) { attachmentNote.textContent = attachment.note; attachmentNote.classList.remove('is-loading'); }
      } catch {
        if (token !== attachmentToken || !attachment) return;
        attachment.state = 'unavailable';
        attachment.note = '图样识别暂不可用，仍可随问题一并提交文件名';
        if (attachmentNote) { attachmentNote.textContent = attachment.note; attachmentNote.classList.remove('is-loading'); }
      }
    } catch (error) {
      if (token === attachmentToken) toast(error.message || '图片处理失败');
    } finally {
      if (token === attachmentToken) {
        imageBusy = false;
        paintComposer();
      }
    }
  }
  const setWelcomeMeta = () => {
    if (metaNode) metaNode.textContent = session.authenticated
      ? '直接提问，答案会参考已核验的资料与纹样。'
      : '未登录 · 本次对话不会保存，登录后可归档并自动生成标题。';
  };
  const showWelcome = () => {
    clearAttachment();
    messages.innerHTML = welcomeMarkup;
    setTitle('新对话');
    setWelcomeMeta();
    current.conversationId = null;
  };
  const clearWelcome = () => { messages.querySelector('.assistant-chat-welcome')?.remove(); };
  const appendMessage = (role, content, image = null) => {
    const article = document.createElement('article');
    article.className = `assistant-chat-message ${String(role).toLowerCase() === 'user' ? 'user' : 'assistant'}`;
    if (image) {
      const figure = document.createElement('div');
      figure.className = 'assistant-chat-image';
      const img = document.createElement('img');
      img.src = image;
      img.alt = '用户上传的图片';
      figure.append(img);
      article.append(figure);
    }
    const bubble = document.createElement('div');
    bubble.className = 'assistant-chat-text';
    bubble.textContent = content || '';
    article.append(bubble);
    messages.append(article);
    scrollMessages();
    return article;
  };
  const markActive = () => {
    list.querySelectorAll('[data-history-id]').forEach(button => {
      button.classList.toggle('active', button.dataset.historyId === String(current.conversationId || ''));
    });
  };
  const renderHistory = items => {
    historyItems = Array.isArray(items) ? items : [];
    clearState(list);
    list.innerHTML = '';
    if (!historyItems.length) {
      list.innerHTML = '<p class="assistant-history-empty">还没有保存的对话。</p>';
      return;
    }
    let groupName = '';
    let group = null;
    historyItems.forEach(item => {
      const key = dateGroup(item.updatedAt || item.createdAt);
      if (key !== groupName) {
        groupName = key;
        group = document.createElement('section');
        group.className = 'assistant-history-group';
        const heading = document.createElement('h3');
        heading.textContent = key;
        group.append(heading);
        list.append(group);
        animateChildren(group);
      }
      const button = document.createElement('button');
      button.type = 'button';
      button.dataset.historyId = String(item.id);
      button.classList.toggle('active', String(item.id) === String(current.conversationId || ''));
      button.disabled = busy;
      const name = document.createElement('strong');
      name.textContent = item.title || '资料对话';
      name.title = item.title || '资料对话';
      const date = document.createElement('small');
      date.textContent = timeText(item.updatedAt || item.createdAt);
      button.append(name, date);
      button.onclick = () => {
        if (busy) return;
        closeHistory(false);
        loadConversation(item.id);
      };
      group.append(button);
    });
  };
  const refreshHistory = async () => {
    if (!session.authenticated) return [];
    if (!historyItems.length) setLoading(list,{compact:true,title:'正在读取历史对话…'});
    try {
      const data = await api('agent/conversations');
      const items = Array.isArray(data.items) ? data.items : [];
      renderHistory(items);
      return items;
    } catch (error) {
      if (!historyItems.length) setError(list,{title:'历史对话暂不可用',detail:'不影响直接提问；请稍后重试。',retry:()=>{refreshHistory();}});
      return historyItems;
    }
  };
  const syncCurrentTitle = items => {
    if (!current.conversationId) return;
    const found = items.find(item => String(item.id) === String(current.conversationId));
    if (found && found.title) setTitle(found.title);
  };
  const loadConversation = async id => {
    setBusy(true);
    setLoading(messages,{compact:true,title:'正在载入会话…'});
    try {
      const data = await api(`agent/conversations/${encodeURIComponent(id)}`);
      const rows = Array.isArray(data?.messages) ? data.messages : [];
      clearState(messages);
      clearAttachment();
      current.conversationId = String(data?.conversation?.id || id);
      setTitle(data?.conversation?.title || '资料对话');
      if (metaNode) metaNode.textContent = `${rows.length} 条消息 · ${timeText(data?.conversation?.updatedAt)}`;
      messages.innerHTML = '';
      if (!rows.length) {
        messages.innerHTML = '<p class="assistant-history-empty">这段对话还没有消息。</p>';
      } else {
        rows.forEach(item => appendMessage(item.role === 'USER' ? 'user' : 'assistant', item.content, item.image || null));
      }
      markActive();
      if (session.authenticated && DEFAULT_TITLES.has(data?.conversation?.title || '资料对话') && rows.some(item => item.role === 'ASSISTANT')) {
        syncConversationMeta(current.conversationId);
      }
    } catch (error) {
      setError(messages,{title:'会话载入失败',detail:error.message||'请稍后重试。',retry:()=>loadConversation(id)});
      toast(error.message || '对话载入失败');
    } finally {
      setBusy(false);
    }
  };
  const allowPath = raw => {
    try {
      const url = new URL(raw, location.origin);
      if (url.origin !== location.origin) return '';
      const path = url.pathname + url.search;
      return /^\/(catalog|patterns|studio|community|assistant|works|account|insights)(\/|$)/.test(path) ? path : '';
    } catch { return ''; }
  };
  const handleAction = action => {
    if (!action || leaving) return;
    const path = allowPath(action.path || (action.target === 'patterns' && action.patternId ? `/patterns/${action.patternId}` : ''));
    if (!path) return;
    leaving = true;
    if (metaNode) metaNode.textContent = `正在为您前往${action.target === 'studio' ? '共创工坊' : action.target === 'community' ? '共创展厅' : action.target === 'assistant' ? 'AI 工作台' : '纹样图鉴'}…`;
    window.setTimeout(() => { location.href = path; }, 850);
  };
  const errorText = code => ({
    AGENT_NOT_CONFIGURED: 'AI 暂未配置，当前页面仍可正常看展。',
    AGENT_BUSY: 'AI 正在处理另一条问题，请稍后再试。',
    AGENT_TIMEOUT: 'AI 超时了，本次没有完成，请重试。',
    AGENT_NO_ANSWER: 'AI 没有给出可用回答，请换一种问法。',
    AGENT_MODEL_FAILED: '模型调用失败，请稍后重试。',
    AI_TRIAL_USED: '本设备的 AI 试用已用完，登录后可以继续。',
    RUN_NOT_FOUND: '这次对话已失效，请重新提问。',
    AGENT_CANCELLED: '已取消这次对话。',
    AGENT_FAILED: 'AI 暂时无法回答，请稍后再试。'
  }[code] || '请求失败，请稍后再试。');
  const syncConversationMeta = id => {
    clearTimeout(titleTimer);
    let attempts = 0;
    const tick = async () => {
      if (!id || String(current.conversationId || '') !== String(id) || !session.authenticated) return;
      let items;
      try {
        const data = await api('agent/conversations');
        items = Array.isArray(data.items) ? data.items : [];
        renderHistory(items);
      } catch { return; }
      if (String(current.conversationId || '') === String(id)) syncCurrentTitle(items);
      const hasDefault = items.some(item => DEFAULT_TITLES.has(item.title || '资料对话'));
      if (hasDefault && attempts++ < 20) {
        titleTimer = window.setTimeout(tick, 1000);
      }
    };
    titleTimer = window.setTimeout(tick, 350);
  };
  const finish = error => {
    if (!runId) return;
    clearTimeout(pollTimer); pollTimer = null;
    if (stream) { stream.close(); stream = null; }
    runId = null; activeText = '';
    if (activeBubble) {
      activeArticle?.classList.remove('is-pending');
      activeBubble.classList.remove('is-streaming');
      if (error) {
        activeBubble.textContent = errorText(error);
        activeArticle?.classList.add('is-error');
        toast(errorText(error));
      }
    }
    activeBubble = null; activeArticle = null;
    setBusy(false);
    if (current.conversationId && session.authenticated) syncConversationMeta(current.conversationId);
    if (metaNode && !error && current.conversationId) metaNode.textContent = '本次对话已归档，标题由 AI 自动更新。';
    if (window.matchMedia('(min-width: 768px)').matches) input.focus();
  };
  const renderResult = data => {
    const result = data?.result || {};
    const answer = typeof result.answer === 'string' && result.answer.trim() ? result.answer.trim() : '没有得到可展示的回答。';
    let target = activeArticle;
    activeArticle?.classList.remove('is-pending');
    if (activeBubble) activeBubble.textContent = answer;
    else { target = appendMessage('assistant', answer); activeArticle = target; }
    const patterns = Array.isArray(result.patterns) ? result.patterns : [];
    if (patterns.length && target) {
      target.querySelectorAll('.assistant-chat-links').forEach(node => node.remove());
      const links = document.createElement('div');
      links.className = 'assistant-chat-links';
      patterns.slice(0, 4).forEach(item => {
        const row = typeof item === 'string' ? {id: item, name: item} : item;
        if (!row?.id && !row?.assetId) return;
        const link = document.createElement('a');
        link.href = `${base}patterns/${encodeURIComponent(row.assetId || row.id)}`;
        link.textContent = `${row.name || '相关纹样'} ↗`;
        links.append(link);
      });
      if (links.children.length) target.append(links);
    }
    if (target) {
      target.querySelectorAll('.ai-clarify').forEach(node => node.remove());
      const clarify = buildClarifyBox(result.suggestions);
      if (clarify) target.append(clarify);
    }
    scrollMessages();
    if (result.action && !result.plan) handleAction(result.action);
  };
  const handlePlanResult = data => {
    const plan = data?.result?.plan;
    if (plan) handleAgentPlan(plan);
  };
  async function poll() {
    clearTimeout(pollTimer);
    if (!runId) return;
    try {
      const data = await api(`agent/runs/${encodeURIComponent(runId)}`);
      if (data.status === 'SUCCEEDED') { renderResult(data); finish(); handlePlanResult(data); return; }
      if (data.status === 'FAILED' || data.status === 'CANCELLED') { finish(data.error); return; }
      pollTimer = setTimeout(poll, 1000);
    } catch (error) { finish(error.code); }
  }
  function startStream(id) {
    if (!window.EventSource) { poll(); return; }
    try {
      stream = new EventSource(`${base}api/agent/runs/${encodeURIComponent(id)}/stream`);
      stream.onmessage = event => {
        try {
          const payload = JSON.parse(event.data);
          if (payload.type === 'delta') {
            activeText += payload.text || '';
            activeArticle?.classList.remove('is-pending');
            if (activeBubble) activeBubble.textContent = activeText;
            scrollMessages();
          } else if (payload.type === 'done') {
            if (payload.status === 'SUCCEEDED' && payload.result) { renderResult(payload); finish(); handlePlanResult(payload); }
            else if (payload.status === 'CANCELLED') finish('AGENT_CANCELLED');
            else finish(payload.error);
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
  const questionFor = (text, source = attachment) => {
    if (!source) return text;
    const recognized = source.state === 'matched' && source.recognition
      ? `${source.recognition.name}（${source.recognition.id}，${source.recognition.relation || 'SIMILAR'}）`
      : source.state === 'unavailable' ? '图样识别暂不可用'
        : source.state === 'none' ? '未匹配到登记纹样'
          : '图样识别未完成';
    const name = String(source.name || '图片').replace(/[\r\n]+/g, ' ').slice(0, 120);
    return `[上传图片：${name}；浏览器图样识别：${recognized}] ${text}`.slice(0, 600);
  };
  const sendMessage = async presetText => {
    if (busy || !ready || imageBusy) return;
    const preset = typeof presetText === 'string' ? presetText.trim() : '';
    const text = preset || input.value.trim();
    const visible = text || (preset ? '' : (attachment ? '请看看这张图，它能对应到哪一枚纹样？' : ''));
    if (!visible) { input.focus(); return; }
    const sourceAttachment = preset ? null : attachment;
    const image = sourceAttachment?.thumb || null;
    const question = preset ? questionFor(text, null) : questionFor(visible);
    if (!session.authenticated) current.conversationId = null;
    clearWelcome();
    appendMessage('user', visible, image);
    const article = appendMessage('assistant', '正在查资料…');
    activeArticle = article;
    article.classList.add('is-pending');
    activeBubble = article.querySelector('.assistant-chat-text');
    activeBubble?.classList.add('is-streaming');
    input.value = '';
    resizeInput();
    setBusy(true);
    clearAttachment();
    activeText = '';
    if (metaNode && !current.conversationId) metaNode.textContent = '正在生成回答…';
    try {
      const body = {question, page: 'assistant', pageLabel: 'AI 工作台'};
      if (image) body.image = image;
      if (current.conversationId) body.conversationId = current.conversationId;
      const created = await api('agent/runs', {method: 'POST', body: JSON.stringify(body)});
      runId = created.runId;
      if (created.conversationId) {
        current.conversationId = String(created.conversationId);
        refreshHistory().then(() => {
          if (String(current.conversationId || '') === String(created.conversationId)) {
            syncCurrentTitle(historyItems);
            markActive();
          }
        });
      }
      startStream(runId);
    } catch (error) {
      const textError = errorText(error.code || error.message);
      if (activeBubble) {
        activeBubble.textContent = textError;
        activeBubble.classList.remove('is-streaming');
        activeArticle?.classList.add('is-error');
      }
      activeBubble = null; activeArticle = null;
      runId = null;
      setBusy(false);
      toast(textError);
      if (metaNode && current.conversationId) metaNode.textContent = '本次回答没有完成，可以继续提问。';
    }
  };

  messages.addEventListener('click', event => {
    const button = event.target.closest('[data-assistant-prompt]');
    if (button) {
      input.value = button.dataset.assistantPrompt || '';
      input.focus();
      resizeInput();
      return;
    }
    const clarify = event.target.closest('.ai-clarify-button');
    if (!clarify || clarify.disabled || busy || !ready || imageBusy) return;
    const prompt = (clarify.dataset.prompt || '').trim();
    if (!prompt) return;
    clarify.closest('.ai-clarify')?.querySelectorAll('.ai-clarify-button').forEach(node => { node.disabled = true; });
    sendMessage(prompt);
  });
  form.addEventListener('submit', event => { event.preventDefault(); sendMessage(); });
  input.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      sendMessage();
    }
  });
  input.addEventListener('input', resizeInput);
  imagePick?.addEventListener('click', () => fileInput?.click());
  fileInput?.addEventListener('change', event => {
    const file = event.target.files?.[0];
    fileInput.value = '';
    if (file) processImage(file);
  });
  attachmentRemove?.addEventListener('click', () => clearAttachment());
  form.addEventListener('dragover', event => {
    if ([...(event.dataTransfer?.types || [])].includes('Files')) {
      event.preventDefault();
      form.classList.add('is-dragover');
    }
  });
  form.addEventListener('dragleave', () => form.classList.remove('is-dragover'));
  form.addEventListener('drop', event => {
    event.preventDefault();
    form.classList.remove('is-dragover');
    const file = [...(event.dataTransfer?.files || [])].find(item => /^image\//.test(item.type));
    if (file) processImage(file);
  });
  document.addEventListener('paste', event => {
    if (document.querySelector('dialog[open]') || busy || imageBusy) return;
    const file = [...(event.clipboardData?.files || [])].find(item => /^image\//.test(item.type));
    if (file) {
      event.preventDefault();
      processImage(file);
    }
  });
  newChat?.addEventListener('click', () => {
    if (busy || !ready) return;
    closeHistory(false);
    showWelcome();
    input.value = '';
    resizeInput();
    input.focus();
  });
  historyToggle?.addEventListener('click', () => {
    if (!archive) return;
    if (archive.classList.contains('is-history-open')) closeHistory(true);
    else setHistoryOpen(true);
  });
  historyClose?.addEventListener('click', () => closeHistory(true));
  historyBackdrop?.addEventListener('click', () => closeHistory(true));
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && archive?.classList.contains('is-history-open')) closeHistory(true);
  });
  mobileHistory.addEventListener?.('change', () => setHistoryOpen(false));

  setBusy(true);
  resizeInput();
  const connected = await connect().catch(() => null);
  if (!connected) {
    if (status) { status.className = 'agent-status off'; status.textContent = 'AI 状态暂不可用'; }
    setError(list,{title:'AI 状态暂不可用',detail:'登录后查看历史会话；历史暂不可用不影响普通看展。',retry:()=>location.reload()});
    setBusy(false);
    return;
  }
  ready = !!session.agentEnabled;
  if (status) {
    status.className = ready ? 'agent-status ready' : 'agent-status off';
    status.textContent = ready ? '' : 'AI 尚未配置';
  }
  if (!session.authenticated) {
    list.innerHTML = '<p class="assistant-history-empty">登录后查看历史会话。</p>';
    showWelcome();
  } else {
    const items = await refreshHistory();
    if (items.length) await loadConversation(items[0].id);
    else showWelcome();
  }
  setBusy(false);
  if (session.authenticated && current.conversationId && historyItems.some(item => DEFAULT_TITLES.has(item.title || '资料对话'))) {
    syncConversationMeta(current.conversationId);
  }
}
