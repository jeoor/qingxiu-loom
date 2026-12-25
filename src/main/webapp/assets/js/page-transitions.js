let cleanupTimer = 0;

function clearTemporaryNames() {
  document.querySelectorAll('[data-vt-temp]').forEach(el => {
    el.style.viewTransitionName = '';
    el.removeAttribute('data-vt-temp');
  });
  if (cleanupTimer) {
    window.clearTimeout(cleanupTimer);
    cleanupTimer = 0;
  }
}

// catalog card -> pattern detail: the clicked image gets the shared name.
export function mountCatalogTransitions() {
  if (!('startViewTransition' in document)) return;

  document.addEventListener('click', event => {
    const link = event.target.closest('a[href*="/patterns/"]');
    if (!link || event.defaultPrevented || event.button !== 0 ||
        event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;

    const card = link.closest('[data-pattern-id]');
    if (!card) return;
    const image = card.querySelector('.pattern-picture img');
    if (!image) return;

    clearTemporaryNames();
    image.style.viewTransitionName = 'pattern-' + card.dataset.patternId;
    image.setAttribute('data-vt-temp', '1');
    cleanupTimer = window.setTimeout(clearTemporaryNames, 8000);
  });

  window.addEventListener('pageshow', clearTemporaryNames);
  window.addEventListener('pagehide', () => {
    if (cleanupTimer) window.clearTimeout(cleanupTimer);
  });
}

// pattern detail: the server already emitted the matching name; drop it once the
// cross-document transition has finished so a later navigation cannot collide.
export function mountPatternTransitions() {
  const image = document.querySelector('.archive-visual img[data-vt-detail]');
  if (!image) return;

  const clear = () => { image.style.viewTransitionName = ''; };

  window.addEventListener('pagereveal', event => {
    if (event.viewTransition) event.viewTransition.finished.finally(clear);
    else window.setTimeout(clear, 800);
  });
  window.addEventListener('pageshow', () => window.setTimeout(clear, 1200));
}
