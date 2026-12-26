const CLOSE_SELECTOR = '[data-dialog-close], .dialog-close';
const openPanels = new Set();

/**
 * Shared viewport behavior for dialogs, sheets and drawers.
 * Subclasses only decide how the host element is shown/hidden.
 */
export class OverlayPanel {
  constructor(element, options = {}) {
    if (!element) throw new Error('OverlayPanel requires an element');
    this.element = element;
    this.options = {
      closeOnButton: true,
      closeOnBackdrop: false,
      closeOnEscape: true,
      onRequestClose: null,
      initialFocus: '',
      restoreFocus: true,
      lockScroll: true,
      bodyClass: 'dialog-open',
      ...options,
    };
    this._opened = false;
    this._trigger = null;
    this._reason = '';
    this._frame = 0;
    this._focusOutTimer = 0;
    this._bound = false;
    this._onViewport = () => this._scheduleViewport();
    this._onKeydown = event => {
      if (event.key !== 'Escape' || !this._opened || !this.options.closeOnEscape) return;
      event.preventDefault();
      this.close('escape');
    };
    this._onClick = event => {
      if (this.options.closeOnButton && event.target.closest(CLOSE_SELECTOR)) {
        this._requestClose('button');
        return;
      }
      if (this.options.closeOnBackdrop && event.target === this.element) this.close('backdrop');
    };
    // pointerdown closes before the soft keyboard collapses and shifts the
    // visual viewport under the finger; a delayed click can otherwise miss.
    this._onPointerDown = event => {
      if (this.options.closeOnButton && event.target.closest(CLOSE_SELECTOR)) {
        event.preventDefault();
        this._requestClose('button');
      }
    };
    this._onCancel = event => {
      if (!this.options.closeOnEscape) return;
      event.preventDefault();
      this.close('escape');
    };
    this._onNativeClose = () => this._finalizeClose();
    this._onFocusOut = event => {
      if (this.element.contains(event.relatedTarget)) return;
      clearTimeout(this._focusOutTimer);
      this._focusOutTimer = window.setTimeout(() => {
        if (!this._opened) return;
        window.scrollTo(0, 0);
        this._syncViewport();
        requestAnimationFrame(() => this._syncViewport());
      }, 300);
    };
  }

  get isOpen() {
    return this._opened;
  }

  _bind() {
    if (this._bound) return;
    this._bound = true;
    this.element.addEventListener('click', this._onClick);
    this.element.addEventListener('pointerdown', this._onPointerDown);
    this.element.addEventListener('cancel', this._onCancel);
    this.element.addEventListener('close', this._onNativeClose);
    this.element.addEventListener('focusout', this._onFocusOut);
  }

  _listen() {
    window.addEventListener('resize', this._onViewport, {passive: true});
    window.addEventListener('orientationchange', this._onViewport, {passive: true});
    window.addEventListener('keydown', this._onKeydown);
    window.visualViewport?.addEventListener('resize', this._onViewport, {passive: true});
    window.visualViewport?.addEventListener('scroll', this._onViewport, {passive: true});
  }

  _unlisten() {
    window.removeEventListener('resize', this._onViewport);
    window.removeEventListener('orientationchange', this._onViewport);
    window.removeEventListener('keydown', this._onKeydown);
    window.visualViewport?.removeEventListener('resize', this._onViewport);
    window.visualViewport?.removeEventListener('scroll', this._onViewport);
  }

  _scheduleViewport() {
    if (this._frame) return;
    this._frame = requestAnimationFrame(() => {
      this._frame = 0;
      this._syncViewport();
    });
  }

  _syncViewport() {
    const visual = window.visualViewport;
    const height = visual?.height || window.innerHeight;
    const width = visual?.width || window.innerWidth;
    const top = visual?.offsetTop || 0;
    const keyboard = Math.max(0, window.innerHeight - height - top);
    const style = this.element.style;
    style.setProperty('--overlay-vvh', `${height}px`);
    style.setProperty('--overlay-vvw', `${width}px`);
    style.setProperty('--overlay-top', `${top}px`);
    style.setProperty('--overlay-keyboard', `${keyboard}px`);
    this.element.classList.toggle('is-keyboard-open', keyboard > 80);
    this.element.classList.toggle('is-viewport-compact', height < 520);
  }

  _focusInitial() {
    if (!this._opened) return;
    const preferred = this.options.initialFocus
      ? this.element.querySelector(this.options.initialFocus) : null;
    const fallback = this.element.querySelector('[autofocus], [data-overlay-focus], .dialog-close');
    (preferred || fallback)?.focus({preventScroll: true});
  }

  _requestClose(reason) {
    if (typeof this.options.onRequestClose === 'function') {
      this.options.onRequestClose(reason);
      return;
    }
    this.close(reason);
  }

  _lock() {
    if (!this.options.lockScroll) return;
    if (!openPanels.size) document.body.classList.add(this.options.bodyClass);
    openPanels.add(this);
  }

  _unlock() {
    if (!this.options.lockScroll) return;
    openPanels.delete(this);
    if (!openPanels.size && !document.querySelector('dialog[open]')) {
      document.body.classList.remove(this.options.bodyClass);
    }
  }

  _finalizeClose() {
    if (!this._opened) return;
    this._opened = false;
    this._unlisten();
    this._unlock();
    clearTimeout(this._focusOutTimer);
    this._focusOutTimer = 0;
    if (this._frame) {
      cancelAnimationFrame(this._frame);
      this._frame = 0;
    }
    this.element.classList.remove('is-open', 'is-keyboard-open', 'is-viewport-compact');
    const reason = this._reason;
    this._reason = '';
    this.options.onClose?.(reason);
    if (this.options.restoreFocus && this._trigger?.focus) {
      this._trigger.focus({preventScroll: true});
    }
    this._trigger = null;
  }

  open(trigger = document.activeElement) {
    if (this._opened) return this;
    this._bind();
    this._trigger = trigger;
    this._reason = '';
    this._opened = true;
    this._lock();
    this.element.classList.add('overlay-panel', 'is-open');
    this.show();
    this._listen();
    this._syncViewport();
    requestAnimationFrame(() => {
      this._syncViewport();
      this._focusInitial();
    });
    this.options.onOpen?.();
    return this;
  }

  close(reason = 'api') {
    if (!this._opened) return;
    this._reason = reason;
    this.options.onBeforeClose?.(reason);
    this.hide();
    if (!this.element.open) this._finalizeClose();
  }

  show() { }

  hide() { }

  destroy() {
    this.close('destroy');
    this._unlisten();
    this.element.removeEventListener('click', this._onClick);
    this.element.removeEventListener('pointerdown', this._onPointerDown);
    this.element.removeEventListener('cancel', this._onCancel);
    this.element.removeEventListener('close', this._onNativeClose);
    this.element.removeEventListener('focusout', this._onFocusOut);
    this._bound = false;
  }
}

export class DialogOverlay extends OverlayPanel {
  constructor(element, options = {}) {
    super(element, {closeOnBackdrop: true, ...options});
  }

  show() {
    if (!this.element.open) this.element.showModal();
  }

  hide() {
    if (this.element.open) this.element.close();
  }
}

export class SheetOverlay extends OverlayPanel {
  constructor(element, options = {}) {
    super(element, {closeOnBackdrop: false, ...options});
  }

  show() {
    if (!this.element.open) this.element.show();
  }

  hide() {
    if (this.element.open) this.element.close();
  }
}
