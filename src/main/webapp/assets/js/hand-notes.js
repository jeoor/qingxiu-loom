const COLOR = '#a94b43';

export function initHandNotes() {
  if (!window.RoughNotation) return;
  const marks = [...document.querySelectorAll('[data-rough]')];
  if (!marks.length) return;
  const draw = element => {
    if (element.dataset.roughShown) return;
    element.dataset.roughShown = 'true';
    const type = element.dataset.rough === 'circle' ? 'circle' : 'underline';
    const annotation = window.RoughNotation.annotate(element, {
      type,
      color: COLOR,
      strokeWidth: type === 'circle' ? 1.8 : 2.2,
      padding: type === 'circle' ? 8 : 3,
      multiline: false,
      animationDuration: 700
    });
    annotation.show();
  };
  if (!('IntersectionObserver' in window)) { marks.forEach(draw); return; }
  const observer = new IntersectionObserver(entries => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      draw(entry.target);
      observer.unobserve(entry.target);
    }
  }, { threshold: .6 });
  marks.forEach(mark => observer.observe(mark));
}
