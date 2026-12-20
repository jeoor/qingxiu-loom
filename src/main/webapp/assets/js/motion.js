const SELECTORS=[
  '.hero-copy','.hero-art','.home-art','.journey-strip>a',
  '.page-heading','.section-heading','.catalog-toolbar','.catalog-summary',
  '.pattern-card','.plate-card','.work-card','.empty-state',
  '.dna-layout','.dna-bottom','.pattern-dna-panel',
  // Do not reveal-hide the studio editor: it is an app surface with its own
  // canvas loading state, and hiding it after first paint causes a blank flash.
  '.insight-filters','.kpi-row>div','.chart-panel','.insight-method',
  '.assistant-tabs','.assistant-layout','.assistant-create-grid','.agent-panel',
  '.account-summary','.account-settings>section',
  '.about-section','.source-table-wrap'
];

let started=false;

export function initMotion(){
  if(started)return;
  started=true;
  if(window.__qingxiuMotionFallback)clearTimeout(window.__qingxiuMotionFallback);
  const root=document.documentElement;
  if(!('IntersectionObserver' in window)){
    root.classList.add('motion-fallback');
    return;
  }

  const nodes=[...document.querySelectorAll(SELECTORS.join(','))].filter(node=>
    !node.closest('dialog')&&!node.hidden&&!node.closest('[hidden]')
  );
  if(!nodes.length)return;

  // Never hide content that is already in (or near) the first viewport. Adding
  // motion-reveal after first paint would make visible pages flash blank before
  // their fade-in; only below-fold sections are staged for scroll reveal.
  const viewportHeight=window.innerHeight||document.documentElement.clientHeight||0;
  const revealNodes=nodes.filter(node=>{
    const rect=node.getBoundingClientRect();
    if(!rect.width&&!rect.height)return false;
    return rect.top>=viewportHeight*.94||rect.bottom<=0;
  });
  if(!revealNodes.length)return;

  revealNodes.forEach((node,index)=>{
    node.classList.add('motion-reveal');
    const hero=node.matches('.hero-copy,.hero-art,.home-art');
    const card=node.matches('.pattern-card,.plate-card,.work-card');
    node.style.setProperty('--motion-delay',`${(index%6)*45}ms`);
    node.style.setProperty('--motion-y',hero?'22px':card?'14px':'10px');
    node.style.setProperty('--motion-scale',hero?'1.012':'1');
    node.style.setProperty('--motion-duration',hero?'680ms':card?'440ms':'520ms');
  });

  const observer=new IntersectionObserver(entries=>{
    for(const entry of entries){
      if(!entry.isIntersecting)continue;
      entry.target.classList.add('is-visible');
      observer.unobserve(entry.target);
    }
  },{threshold:.07,rootMargin:'0px 0px -6% 0px'});

  revealNodes.forEach(node=>observer.observe(node));
}
