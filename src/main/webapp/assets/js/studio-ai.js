import {api,escapeHtml as e,session,toast} from './api.js?v=20261220a';
import {handleAgentPlan} from './site-commands.js?v=20261220b';
import {OverlayPanel} from './overlay-panel.js?v=20261226c';

const errorText = code => ({
  AGENT_NOT_CONFIGURED: 'AI 暂未配置，请稍后再试。',
  AGENT_BUSY: 'AI 正在处理另一条问题，请稍后再试。',
  AGENT_TIMEOUT: '这次等待超时了，请重新提问。',
  AGENT_NO_ANSWER: '这次没有产生可用建议，请换个问法。',
  AGENT_MODEL_FAILED: 'AI 暂时没有回应，请稍后再试。',
  AGENT_DB_UNAVAILABLE: '资料库暂时不可用，请稍后再试。',
  AGENT_FAILED: 'AI 协作暂时不可用，请稍后再试。',
  RUN_NOT_FOUND: '这次会话已失效，请重新提问。'
}[code] || 'AI 协作暂时不可用，请稍后再试。');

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

function renderClarify(container, value) {
  if (!container) return null;
  container.querySelectorAll('.ai-clarify').forEach(node => node.remove());
  const box = buildClarifyBox(value);
  if (box) container.append(box);
  return box;
}

function currentContext() {
  const title = document.querySelector('#work-title')?.value.trim() || '未命名作品';
  const canvas = document.querySelector('#canvas-size')?.value || '600';
  const layers = document.querySelector('#layer-count')?.textContent?.trim() || '0';
  const selected = document.querySelector('#selected-motif')?.textContent?.trim() || '未选中图案';
  return `作品《${title}》，画布 ${canvas}×${canvas}，当前 ${layers} 个图案，选中：${selected}。`;
}

export function mountStudioAi() {
  const dialog = document.getElementById('studio-ai-dialog');
  const orb = document.getElementById('studio-ai-orb');
  if (!orb || !dialog) return;
  class StudioAiPanel extends OverlayPanel {
    show() {
      this.element.hidden = false;
      this.element.classList.add('is-open');
    }
    hide() {
      this.element.classList.remove('is-open');
      this.element.hidden = true;
    }
  }
  const panel = new StudioAiPanel(dialog, {
    initialFocus: matchMedia('(pointer:fine)').matches ? '#studio-ai-question' : '',
    lockScroll: false,
  });
  const syncOrb = () => {
    const expanded = panel.isOpen;
    orb.setAttribute('aria-expanded', String(expanded));
    orb.setAttribute('aria-label', expanded ? '收起 AI 协作' : '打开 AI 协作');
    orb.title = expanded ? '收起 AI 协作' : '打开 AI 协作';
  };
  panel.options.onOpen = syncOrb;
  panel.options.onClose = () => {
    syncOrb();
    if (runId) {
      api(`agent/runs/${encodeURIComponent(runId)}/cancel`, {method: 'POST'}).catch(() => {});
      finish();
    }
  };
  orb.addEventListener('click', event => {
    event.preventDefault();
    if (panel.isOpen) panel.close('orb');
    else {
      prepareOpen();
      panel.open(orb);
    }
  });
  document.addEventListener('pointerdown', event => {
    if (!panel.isOpen) return;
    if (dialog.contains(event.target) || orb.contains(event.target)) return;
    panel.close('outside');
  }, true);
  window.qingxiuStudioAi = {
    isOpen: () => panel.isOpen,
    open: () => {
      if (panel.isOpen) return;
      prepareOpen();
      panel.open(orb);
    },
    close: () => panel.close('toggle'),
  };
  const form = document.getElementById('studio-ai-form');
  const question = document.getElementById('studio-ai-question');
  const ask = document.getElementById('studio-ai-ask');
  const cancel = document.getElementById('studio-ai-cancel');
  const status = document.getElementById('studio-ai-status');
  const setStatus = text => {
    status.textContent = text || '';
    status.classList.toggle('is-loading', /^正在/.test(text || ''));
  };
  const result = document.getElementById('studio-ai-result');
  const context = document.getElementById('studio-ai-context');
  let runId = null;
  let timer = null;
  let timeout = null;

  const ready = !!session.agentEnabled;
  function prepareOpen() {
    context.textContent = currentContext();
    setStatus(ready ? '' : 'AI 暂未配置。');
    ask.disabled = !ready;
    question.disabled = !ready;
    renderReview();
  }

  function finish() {
    stopProcessStream();
    clearTimeout(timer);
    clearTimeout(timeout);
    timer = null;
    timeout = null;
    runId = null;
    ask.disabled = !ready;
    ask.removeAttribute('aria-busy');
    cancel.hidden = true;
    cancel.disabled = false;
  }

  function showError(code) {
    result.innerHTML = `<div class="agent-error">${e(errorText(code))}</div>`;
    setStatus('');
    finish();
  }

  let pendingProposal = null;

  function setOffer(proposal) {
    pendingProposal = proposal;
    const offer = document.getElementById('studio-ai-offer');
    const text = document.getElementById('studio-ai-offer-text');
    if (!offer) return;
    offer.hidden = !proposal;
    if (proposal && text) {
      const actions = Array.isArray(proposal.actions) ? proposal.actions : [];
      const motifs = actions.filter(action => action.type === 'ADD_MOTIF').length;
      text.textContent = `${motifs} 枚图案 · ${actions.length} 个操作 · 确认后写入画布`;
    }
  }

  function applyCurrentProposal() {
    if (!pendingProposal) return;
    const response = window.__studioAi?.applyProposal(pendingProposal);
    if (!response?.ok) {
    setStatus(response?.message || '提案无法应用到当前画布。');
      return;
    }
    setOffer(null);
    if (panel.isOpen) panel.close('proposal');
    toast('AI 提案已应用到画布，可继续微调或撤销');
  }

  document.getElementById('studio-ai-offer-apply')?.addEventListener('click', applyCurrentProposal);
  document.getElementById('studio-ai-offer-dismiss')?.addEventListener('click', () => setOffer(null));

  function renderReview() {
    const review = window.__studioAi?.review?.();
    if (!review || !result) return;
    result.querySelector('.studio-ai-review')?.remove();
    const box = document.createElement('div');
    box.className = 'studio-ai-review';
    box.innerHTML = `<div class="studio-ai-review-head"><strong>版面复核</strong><span>${Number(review.score) || 0}/100</span></div><p>${e(review.summary)}</p>${review.issues?.length ? '<button class="text-link" type="button" data-ai-review-fix>让 AI 按复核修正 ↗</button>' : '<small>没有发现明显越界或重叠。</small>'}`;
    result.append(box);
    box.querySelector('[data-ai-review-fix]')?.addEventListener('click', () => {
      if (!review.issues?.length) return;
      question.value = `当前版面复核：${review.summary} 请用已核验素材和 propose_design_edit 给出针对这些问题的修正提案，不要直接声称已改动画布。`;
      question.focus();
    });
  }

  function processEls() {
    return {
      panel: document.getElementById('studio-ai-process'),
      step: document.getElementById('studio-ai-process-step'),
      list: document.getElementById('studio-ai-process-list'),
      toggle: document.getElementById('studio-ai-process-toggle')
    };
  }

  function renderProcess(trace, state) {
    const { panel, step, list } = processEls();
    if (!panel || !step || !list) return;
    const rows = Array.isArray(trace) ? trace : [];
    if (state || rows.length) panel.hidden = false;
    step.textContent = state || (rows.length ? '工具调用记录' : '等待开始');
    list.innerHTML = rows.map((row, index) => `<li class="${row.status === 'FAILED' ? 'failed' : row.status === 'RUNNING' ? 'running' : ''}"><span>${String(index + 1).padStart(2, '0')}</span><strong>${e(row.tool || 'tool')}</strong><small>${e(row.status || '')}${Number(row.durationMs) ? ' · ' + Number(row.durationMs) + 'ms' : ''}</small></li>`).join('');
  }

  function closeProcess() {
    const { panel } = processEls();
    if (panel) panel.hidden = true;
  }

  function render(data) {
    if (!data || typeof data.answer !== 'string') {
      showError('AGENT_NO_ANSWER');
      return;
    }
    const plan = data.plan && typeof data.plan === 'object' ? data.plan : null;
    const proposal = !plan && data.proposal && Array.isArray(data.proposal.actions) ? data.proposal : null;
    const chips = (data.claims || []).flatMap(claim => [
      ...(claim.sourceIds || []).map(id => `<a href="${document.body.dataset.base}assistant" data-dialog-open="sources-dialog">${e(id)}</a>`),
      ...(claim.assetIds || []).map(id => `<a href="${document.body.dataset.base}patterns/${encodeURIComponent(id)}">${e(id)}</a>`)
    ]).join('');
    const actionLabel = action => {
      if (action.type === 'ADD_MOTIF') {
        const pos = `x ${Number(action.x) || 0} / y ${Number(action.y) || 0} / 宽 ${Number(action.width) || 0}${action.rotation ? ` / 旋转 ${Number(action.rotation)}°` : ''}`;
        return `加入图案 ${e(action.assetId)} · ${pos}`;
      }
      if (action.type === 'UPDATE_MOTIF') return `调整图案 ${e(action.objectId)}${action.assetId ? ` → ${e(action.assetId)}` : ''}`;
      if (action.type === 'REMOVE_MOTIF') return `移除图案 ${e(action.objectId)}`;
      if (action.type === 'DUPLICATE_MOTIF') return `复制图案 ${e(action.objectId)}`;
      if (action.type === 'REORDER_MOTIF') return `${action.position === 'front' ? '置顶' : '置底'} ${e(action.objectId)}`;
      if (action.type === 'SET_CANVAS') return `画布 ${Number(action.width)}×${Number(action.height)} / 底色 ${e(action.background || action.color)}`;
      if (action.type === 'SET_BACKGROUND') return `更换底色 ${e(action.color)}`;
      return e(action.type);
    };
    const preflight = proposal ? window.__studioAi?.reviewProposal?.(proposal) : null;
    const proposalHtml = proposal ? `<div class="studio-ai-proposal"><strong>${e(proposal.summary || 'AI 构图提案')}</strong><ul>${proposal.actions.map(action => `<li>${actionLabel(action)}</li>`).join('')}</ul><button class="btn secondary" type="button" data-apply-proposal ${preflight && !preflight.ok ? 'disabled' : ''}>${preflight && !preflight.ok ? '提案未通过审查' : '应用提案并完成'}</button></div>` : '';
    const preflightHtml = preflight ? `<div class="studio-ai-preflight ${preflight.ok ? 'ok' : 'fail'}"><strong>逐条版面审查 · ${preflight.ok ? '通过' : '已停止'}</strong>${(preflight.steps || []).map(step => `<div class="preflight-step ${step.ok ? 'ok' : 'fail'}"><span>${step.ok ? '✓' : '×'}</span>第 ${step.index} 步：${e(step.message)}</div>`).join('')}${(preflight.issues || []).length ? `<p>${e(preflight.issues.join('；'))}</p>` : ''}${preflight && !preflight.ok ? '<button class="text-link" type="button" data-ai-preflight-fix>让 AI 按审查修正 ↗</button>' : ''}</div>` : '';
    const answerHtml = proposal ? `<details class="studio-ai-answer"><summary>查看说明</summary><p>${e(data.answer)}</p></details>` : `<p class="agent-answer">${e(data.answer)}</p>`;
    const planActions = plan && Array.isArray(plan.actions) ? plan.actions : [];
    const planNeedsConfirm = !!plan && (plan.requiresConfirmation === true || planActions.some(action => action?.type === 'studio.apply_proposal' || action?.type === 'studio.save_design'));
    const planNote = plan ? `<p class="studio-ai-plan-note field-help">${planNeedsConfirm ? 'AI 将按确认框执行站点指令' : 'AI 将自动执行站点指令'}${planActions.length ? `（${planActions.length} 个动作）` : ''}；本面板不再重复提供应用按钮。</p>` : '';
    const helpHtml = plan ? '' : `<p class="field-help">${proposal ? (preflight && !preflight.ok ? '审查未通过，提案不会写入画布。' : '应用后直接生成画布内容，可撤销一次。') : '建议不会自动改动画布，确认后再手动调整。'}</p>`;
    result.innerHTML = `${answerHtml}${chips ? `<p class="claim-sources">${chips}</p>` : ''}${planNote}${proposalHtml}${preflightHtml}${helpHtml}`;
    renderClarify(result, data.suggestions);
    setOffer(preflight && !preflight.ok ? null : proposal);
    const applyButton = result.querySelector('[data-apply-proposal]');
    if (applyButton && proposal && (!preflight || preflight.ok)) applyButton.onclick = applyCurrentProposal;
    const fixButton = result.querySelector('[data-ai-preflight-fix]');
    if (fixButton && preflight) fixButton.onclick = () => {
      question.value = `版面审查未通过：${preflight.issues.join('；')}。请基于当前画布重新提案，最多 6 个操作；图案必须完整位于画布内并避开已有图案，不要重复失败方案。`;
      question.focus();
    };
    setStatus('');
    renderReview();
    finish();
    if (plan) handleAgentPlan(plan);
  }

  async function poll() {
    if (!runId) return;
    try {
      const data = await api(`agent/runs/${encodeURIComponent(runId)}`);
      if (Array.isArray(data.toolTrace) && data.toolTrace.length) liveTrace = data.toolTrace;
      if (liveTrace.length) renderProcess(liveTrace, data.status === 'SUCCEEDED' ? '已完成' : '正在运行');
      if (data.status === 'SUCCEEDED') { render(data.result); return; }
      if (data.status === 'FAILED' || data.status === 'CANCELLED') { showError(data.error); return; }
      timer = setTimeout(poll, 1000);
    } catch (error) {
      showError(error.code || 'AGENT_FAILED');
    }
  }

  window.addEventListener('studio:changed', () => { if (panel.isOpen) renderReview(); });

  document.querySelectorAll('.studio-ai-chips [data-ai-prompt]').forEach(button => {
    button.onclick = () => {
      question.value = button.dataset.aiPrompt;
      question.focus();
    };
  });

  let processStream = null;
  let liveTrace = [];
  function stopProcessStream() {
    if (processStream) { processStream.close(); processStream = null; }
  }
  function openProcessStream(id) {
    stopProcessStream();
    if (!window.EventSource) return;
    try {
      processStream = new EventSource(`${document.body.dataset.base}api/agent/runs/${encodeURIComponent(id)}/stream`);
      processStream.onmessage = event => {
        try {
          const data = JSON.parse(event.data);
          if (data.type === 'tool') {
            const row = { tool: data.tool, args: data.args, status: data.status, durationMs: data.durationMs };
            let index = -1;
            for (let i = liveTrace.length - 1; i >= 0; i--) if (liveTrace[i].tool === data.tool && liveTrace[i].status === 'RUNNING') { index = i; break; }
            if (data.status === 'RUNNING') liveTrace.push(row);
            else if (index >= 0) liveTrace[index] = row;
            else liveTrace.push(row);
            renderProcess(liveTrace, '正在运行');
          }
          if (data.type === 'done') {
            if (Array.isArray(data.toolTrace)) liveTrace = data.toolTrace;
            renderProcess(liveTrace, data.status === 'SUCCEEDED' ? '已完成' : '已结束');
            stopProcessStream();
          }
        } catch { }
      };
      processStream.onerror = () => { stopProcessStream(); };
    } catch { processStream = null; }
  }
  processEls().toggle?.addEventListener('click', event => {
    const panel = processEls().panel;
    if (!panel) return;
    const collapsed = panel.classList.toggle('collapsed');
    event.currentTarget.textContent = collapsed ? '展开' : '收起';
  });

  async function askQuestion() {
    if (!ready || runId || ask.disabled) return;
    const text = question.value.trim();
    if (!text) { question.focus(); return; }
    ask.disabled = true;ask.setAttribute('aria-busy','true');
    cancel.hidden = false;
    result.innerHTML = '';
    liveTrace = [];
    renderProcess([], '正在检索素材…');
    setStatus('正在结合当前画布整理建议…');
    try {
      const created = await api('agent/runs', {
        method: 'POST',
        body: JSON.stringify({
          page: 'studio',
          pageLabel: '数字共创工坊',
          question: `${currentContext()} 如果我的问题需要创作或改动画布，请先检索素材，再调用 propose_design_edit 生成可应用提案；不要直接声称已改动画布。我的问题：${text}`.slice(0, 600),
          design: (() => { const design = window.__studioAi?.getDesign?.(); if (!design) return null; return { canvas: design.canvas, objects: (design.objects || []).slice(0, 20).map(object => ({ id: object.id, asset: object.asset, left: object.left, top: object.top, width: object.width, angle: object.angle, flipX: !!object.flipX, flipY: !!object.flipY, index: (design.objects || []).indexOf(object) })) }; })()
        })
      });
      runId = created.runId;
      openProcessStream(runId);
      timeout = setTimeout(() => {
        if (!runId) return;
        api(`agent/runs/${encodeURIComponent(runId)}/cancel`, { method: 'POST' }).catch(() => {});
        showError('AGENT_TIMEOUT');
      }, 80000);
      poll();
    } catch (error) {
      showError(error.code || 'AGENT_FAILED');
    }
  }

  form.onsubmit = async event => {
    event.preventDefault();
    await askQuestion();
  };

  result.addEventListener('click', event => {
    const button = event.target.closest('.ai-clarify-button');
    if (!button || button.disabled || !ready || runId || ask.disabled) return;
    const prompt = (button.dataset.prompt || '').trim();
    if (!prompt) return;
    button.closest('.ai-clarify')?.querySelectorAll('.ai-clarify-button').forEach(node => { node.disabled = true; });
    question.value = prompt;
    askQuestion();
  });

  cancel.onclick = async () => {
    if (!runId) return;
    const id = runId;
    cancel.disabled = true;
    try { await api(`agent/runs/${encodeURIComponent(id)}/cancel`, { method: 'POST' }); } catch {}
    result.innerHTML = '<p class="research-welcome">已取消这次建议。</p>';
    setStatus('');
    finish();
  };

}
