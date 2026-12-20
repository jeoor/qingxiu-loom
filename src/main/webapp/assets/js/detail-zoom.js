import PhotoSwipeLightbox from '../vendor/photoswipe/photoswipe-lightbox.esm.js';

const coreModule = () => import('../vendor/photoswipe/photoswipe.esm.js');

export function initDetailZoom() {
  const anchors = [...document.querySelectorAll('.pswp-gallery a')];
  if (!anchors.length) return;

  for (const anchor of anchors) {
    const image = anchor.querySelector('img');
    if (!image) continue;
    const setSize = () => {
      if (Number(anchor.dataset.pswpWidth) > 0) return;
      if (!image.naturalWidth) return;
      anchor.dataset.pswpWidth = String(image.naturalWidth);
      anchor.dataset.pswpHeight = String(image.naturalHeight);
    };
    if (image.complete) setSize();
    else image.addEventListener('load', setSize, { once: true });
  }

  const lightbox = new PhotoSwipeLightbox({
    gallery: '.pswp-gallery',
    children: 'a',
    pswpModule: coreModule,
    bgOpacity: 0.94,
    showHideAnimationType: 'fade',
    paddingFn: () => ({ top: 62, bottom: 40, left: 16, right: 16 })
  });
  lightbox.on('open', () => window.__qingxiuScroll?.stop());
  lightbox.on('close', () => window.__qingxiuScroll?.start());
  lightbox.init();
}
