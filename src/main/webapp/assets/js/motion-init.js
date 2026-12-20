(function(){
  document.documentElement.classList.add('motion-ready');
  window.__qingxiuMotionFallback=window.setTimeout(function(){
    document.documentElement.classList.add('motion-fallback');
  },1800);
})();
