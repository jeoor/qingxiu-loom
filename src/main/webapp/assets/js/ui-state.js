// Unified loading / error / busy primitives.
// All async surfaces share these DOM classes and ARIA conventions; page modules
// only decide where a state appears, not how loading looks or is announced.

const busyState = new WeakMap();

export function createSpinner({size = 'md', dark = false} = {}) {
  const spinner = document.createElement('span');
  spinner.className = 'ui-spinner' + (size === 'sm' ? ' ui-spinner--sm' : size === 'lg' ? ' ui-spinner--lg' : '') + (dark ? ' ui-spinner--dark' : '');
  spinner.setAttribute('aria-hidden', 'true');
  return spinner;
}

/** Flat embroidered-hoop loader for the studio canvas: running-stitch ring + French knot, no glow. */
export function createStitchLoader() {
  const template = document.createElement('template');
  template.innerHTML = '<svg class="stitch-loader" viewBox="0 0 84 84" aria-hidden="true" focusable="false"><path class="stitch-loader-clamp" d="M37 8h10M39 4v6M45 4v6"/><circle class="stitch-loader-hoop" cx="42" cy="42" r="33"/><circle class="stitch-loader-ring" cx="42" cy="42" r="25" pathLength="100"/><circle class="stitch-loader-knot" cx="42" cy="42" r="2.6"/></svg>';
  return template.content.firstElementChild;
}

export function createLoading({title = '正在加载…', detail = '', inline = false, compact = false, dark = false, role = 'status'} = {}) {
  const box = document.createElement('div');
  box.className = 'ui-loading' + (inline ? ' ui-loading--inline' : '') + (compact ? ' ui-loading--compact' : '') + (dark ? ' ui-loading--dark' : '');
  box.setAttribute('role', role);
  box.setAttribute('aria-live', 'polite');
  box.append(createSpinner({size: inline || compact ? 'sm' : 'md', dark}));
  if (title) {
    const text = document.createElement('span');
    text.className = 'ui-loading__title';
    text.textContent = title;
    box.append(text);
  }
  if (detail) {
    const hint = document.createElement('small');
    hint.className = 'ui-loading__detail';
    hint.textContent = detail;
    box.append(hint);
  }
  return box;
}

export function setLoading(host, options = {}) {
  if (!host) return null;
  host.setAttribute('aria-busy', 'true');
  host.dataset.uiState = 'loading';
  host.replaceChildren(createLoading(options));
  return host;
}

export function setError(host, {title = '暂时无法加载', detail = '请稍后重试。', retry = null, retryLabel = '重试'} = {}) {
  if (!host) return null;
  host.setAttribute('aria-busy', 'false');
  host.dataset.uiState = 'error';
  const box = createLoading({title, detail: readableDetail(detail), role: 'alert'});
  box.classList.add('ui-loading--error');
  if (typeof retry === 'function') {
    const actions = document.createElement('div');
    actions.className = 'ui-state-actions';
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'ui-state-retry';
    button.textContent = retryLabel;
    button.addEventListener('click', () => { retry(); }, {once: true});
    actions.append(button);
    box.append(actions);
  }
  host.replaceChildren(box);
  return host;
}

export function clearState(host) {
  if (!host) return;
  host.removeAttribute('aria-busy');
  delete host.dataset.uiState;
}

// Mark an async control busy. Text controls get a shared inline spinner; icon-only
// controls keep their icon and receive aria-busy + disabled. The original child
// nodes (and disabled state) are restored so busy toggles never destroy content.
export function setBusy(button, busy, label = '', {spinner = true} = {}) {
  if (!(button instanceof HTMLElement)) return;
  if (busy) {
    if (busyState.has(button)) return;
    busyState.set(button, {
      nodes: [...button.childNodes],
      disabled: button.disabled,
      label: label || '',
      spinner
    });
    if (label) button.textContent = label;
    if (spinner) button.classList.add('ui-busy');
    button.setAttribute('aria-busy', 'true');
    button.disabled = true;
    return;
  }
  const previous = busyState.get(button);
  if (!previous) return;
  busyState.delete(button);
  if (previous.label) button.replaceChildren(...previous.nodes);
  button.classList.remove('ui-busy');
  button.removeAttribute('aria-busy');
  button.disabled = previous.disabled;
}

export async function withBusy(button, task, {label = ''} = {}) {
  setBusy(button, true, label);
  try {
    return await task();
  } finally {
    setBusy(button, false);
  }
}

// Browser fetch failures arrive as English implementation strings. Keep all
// failure copy in the same product language instead of showing "Failed to fetch".
export function readableDetail(value) {
  const text = String(value ?? '').trim();
  if (!text) return '';
  if (/^(failed to fetch|networkerror|load failed|network request failed|fetch failed)$/i.test(text)) {
    return '网络连接中断，请检查网络后重试。';
  }
  return text;
}
