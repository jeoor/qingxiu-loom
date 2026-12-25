import autoAnimate from '../vendor/auto-animate/auto-animate.min.js?v=0.10.0';

const DURATION = 320;
const EASING = 'cubic-bezier(.22,.61,.36,1)';

// AutoAnimate observes childList changes; keep its keyframes on the compositor.
function transformOnlyPlugin(el, action, oldCoords, newCoords) {
  if (action === 'add') {
    return new KeyframeEffect(el, [
      { transform: 'scale(.94)', opacity: 0 },
      { transform: 'scale(1)', opacity: 1 }
    ], { duration: DURATION, easing: EASING });
  }
  if (action === 'remove') {
    return new KeyframeEffect(el, [
      { transform: 'scale(1)', opacity: 1 },
      { transform: 'scale(.94)', opacity: 0 }
    ], { duration: Math.round(DURATION * .8), easing: EASING });
  }
  if (!oldCoords || !newCoords) {
    return new KeyframeEffect(el, [], { duration: 0 });
  }
  const dx = oldCoords.left - newCoords.left;
  const dy = oldCoords.top - newCoords.top;
  return new KeyframeEffect(el, [
    { transform: 'translate(' + dx + 'px,' + dy + 'px)' },
    { transform: 'translate(0,0)' }
  ], { duration: DURATION, easing: EASING });
}

export function animateChildren(el) {
  if (!el || el.dataset.autoAnimate === 'true') return null;
  el.dataset.autoAnimate = 'true';
  return autoAnimate(el, transformOnlyPlugin);
}
