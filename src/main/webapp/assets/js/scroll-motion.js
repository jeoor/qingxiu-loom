let started = false;

export function initScrollMotion() {
  if (started) return;
  started = true;
  if (document.body.dataset.page === 'studio') return;

  const gsap = window.gsap;
  const ScrollTrigger = window.ScrollTrigger;
  if (!gsap || !ScrollTrigger) return;
  gsap.registerPlugin(ScrollTrigger);

  const thread = document.querySelector('.journey-thread path');
  if (thread) {
    const length = Math.ceil(thread.getTotalLength());
    gsap.set(thread, { strokeDasharray: length, strokeDashoffset: length });
    gsap.to(thread, {
      strokeDashoffset: 0,
      ease: 'none',
      scrollTrigger: {
        trigger: '.journey-strip',
        start: 'top 88%',
        end: 'bottom 58%',
        scrub: 0.7
      }
    });
  }

  if (document.querySelector('.hero-art') && !window.matchMedia('(max-width:700px)').matches) {
    gsap.to('.hero-art', {
      yPercent: 4,
      ease: 'none',
      scrollTrigger: {
        trigger: '.hero',
        start: 'top top',
        end: 'bottom top',
        scrub: true
      }
    });
  }

  window.setTimeout(() => ScrollTrigger.refresh(), 800);
}
