import {api,base,connect,readLocal,writeLocal,toast} from './api.js?v=20261220a';
import {initSiteCommands} from './site-commands.js?v=20261220b';
import {initMotion} from './motion.js?v=20261220e';
import {initImageLoading} from './image-loader.js?v=20261220b';
import {initScrollMotion} from './scroll-motion.js?v=20261220a';
import {initHandNotes} from './hand-notes.js?v=20261220a';
import {DialogOverlay} from './overlay-panel.js?v=20261226b';
initHandNotes();
const presenceTick = async () => {
  try {
    const data = await api('presence');
    const count = Math.max(1, Number(data?.active) || 1);
    document.querySelectorAll('#presence-count,#ai-presence-count').forEach(node => { node.textContent = String(count); });
  } catch { /* presence is an enhancement; never block the page */ }
};
const startPresence = () => {
  if (!document.querySelector('.presence-badge') && !document.querySelector('.ai-widget')) return;
  presenceTick();
  window.setInterval(() => { if (!document.hidden) presenceTick(); }, 45000);
  document.addEventListener('visibilitychange', () => { if (!document.hidden) presenceTick(); });
};
connect().then(startPresence).catch(startPresence);
initMotion();
initImageLoading();
initScrollMotion();
try{const flash=sessionStorage.getItem('qingxiu:account-flash');if(flash){sessionStorage.removeItem('qingxiu:account-flash');toast(flash);}}catch{/* sessionStorage unavailable */}

const legacy={home:'',catalog:'catalog',studio:'studio',works:'works',insights:'insights',recognize:'recognize',assistant:'assistant',account:'account',dna:'catalog'};
if(location.hash.startsWith('#/')){
  const page=location.hash.slice(2).split('/')[0]||'home';
  location.replace(base+(legacy[page]??''));
}else{
  const header=document.getElementById('site-header');
  const toggle=document.querySelector('.menu-toggle');
  const mobileHeader=matchMedia('(max-width:767px)');
  const setMenu=open=>{
    if(!header)return;
    header.classList.toggle('menu-open',open);
    document.body.classList.toggle('nav-open',open);
    if(toggle){toggle.setAttribute('aria-expanded',String(open));toggle.setAttribute('aria-label',open?'关闭菜单':'打开菜单');}
    if(open){header.classList.remove('is-hidden');document.querySelector('#site-nav a')?.focus({preventScroll:true});}
  };
  toggle?.addEventListener('click',()=>setMenu(!header?.classList.contains('menu-open')));
  document.querySelectorAll('#site-nav a').forEach(link=>link.addEventListener('click',()=>setMenu(false)));
  document.addEventListener('keydown',event=>{if(event.key==='Escape'&&header?.classList.contains('menu-open'))setMenu(false);});
  document.addEventListener('click',event=>{if(header?.classList.contains('menu-open')&&!event.target.closest('#site-header'))setMenu(false);});
  mobileHeader.addEventListener('change',()=>{if(!mobileHeader.matches)setMenu(false);});
  let lastScroll=window.scrollY,scrollFrame=false;
  const updateHeader=()=>{
    scrollFrame=false;
    if(!header||!mobileHeader.matches||header.classList.contains('menu-open')||document.body.classList.contains('dialog-open')||document.body.dataset.page==='studio'){header?.classList.remove('is-hidden');return;}
    const y=Math.max(0,window.scrollY);
    if(y<72||y<lastScroll-8)header.classList.remove('is-hidden');
    else if(y>lastScroll+8)header.classList.add('is-hidden');
    lastScroll=y;
  };
  window.addEventListener('scroll',()=>{if(!scrollFrame){scrollFrame=true;requestAnimationFrame(updateHeader);}},{passive:true});
  updateHeader();
  document.querySelectorAll('nav .active').forEach(link=>link.setAttribute('aria-current','page'));
  // A controlled MPA leave transition. No ViewTransition API is required.
  let leaving = false;
  let leaveTimer = 0;
  const resetLeave = () => {
    if (leaveTimer) { window.clearTimeout(leaveTimer); leaveTimer = 0; }
    leaving = false;
    document.documentElement.classList.remove('page-leaving');
    document.getElementById('main')?.removeAttribute('aria-busy');
  };
  window.addEventListener('pageshow', event => {
    resetLeave();
    const root = document.documentElement;
    if (event.persisted) {
      root.classList.remove('page-reenter');
      void root.offsetWidth;
      root.classList.add('page-reenter');
      window.setTimeout(() => root.classList.remove('page-reenter'), 520);
    }
  });
  // pagehide fires before a page is frozen into the back-forward cache. A pending
  // leave timer left in that frozen page would fire after "back" and bounce the
  // user forward again, so always cancel it on the way out and on restore.
  window.addEventListener('pagehide', resetLeave);
  document.addEventListener('click', event => {
    const link = event.target.closest('a[href]');
    if (!link || event.defaultPrevented || event.button !== 0) return;
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    if (link.target || link.hasAttribute('download') || link.dataset.dialogOpen !== undefined || link.hasAttribute('data-auth-open') || link.hasAttribute('data-pswp-width') || link.dataset.noTransition !== undefined || /(?:^|\s)external(?:\s|$)/i.test(link.rel || '')) return;
    const raw = link.getAttribute('href');
    if (!raw || raw.startsWith('#') || /^(mailto:|tel:|javascript:)/i.test(raw)) return;
    let url;
    try { url = new URL(link.href, location.href); } catch { return; }
    if (url.origin !== location.origin || url.pathname.startsWith('/assets/') || url.pathname === location.pathname && url.search === location.search && url.hash) return;
    event.preventDefault();
    if (leaving) return;
    leaving = true;
    document.documentElement.classList.add('page-leaving');
    document.getElementById('main')?.setAttribute('aria-busy','true');
    leaveTimer = window.setTimeout(() => { leaveTimer = 0; location.assign(url.href); }, 150);
  });
  const focusReturn=new WeakMap();
  const overlayPanels=new WeakMap();
  document.addEventListener('click',event=>{
    const open=event.target.closest('[data-dialog-open]');
    if(open){const dialog=document.getElementById(open.dataset.dialogOpen);if(dialog){focusReturn.set(dialog,open);let panel=overlayPanels.get(dialog);if(!panel){panel=new DialogOverlay(dialog);overlayPanels.set(dialog,panel);}panel.open(open);}}
    if(event.target.closest('[data-dialog-close]'))event.target.closest('dialog')?.close();
    const favorite=event.target.closest('[data-favorite]');
    if(favorite){try{const ids=new Set(readLocal('favorites',[])),id=favorite.dataset.favorite;ids.has(id)?ids.delete(id):ids.add(id);writeLocal('favorites',[...ids]);paintFavorites();}catch{toast('收藏失败，请稍后重试');}}
  });
  document.querySelectorAll('dialog').forEach(dialog=>{
    dialog.addEventListener('close',()=>{if(!document.querySelector('dialog[open]'))document.body.classList.remove('dialog-open');focusReturn.get(dialog)?.focus();});
    dialog.addEventListener('click',event=>{if(event.target!==dialog)return;const rect=dialog.getBoundingClientRect();if(event.clientX<rect.left||event.clientX>rect.right||event.clientY<rect.top||event.clientY>rect.bottom)dialog.close();});
  });
  function paintFavorites(){const ids=new Set(readLocal('favorites',[]));document.querySelectorAll('[data-favorite]').forEach(button=>{const selected=ids.has(button.dataset.favorite);button.setAttribute('aria-pressed',String(selected));button.classList.toggle('active',selected);button.textContent=selected?'♥':'♡';});}
  paintFavorites();
  if(location.hash==='#sources')document.querySelector('[data-dialog-open="sources-dialog"]')?.click();
  try{
    const page=document.body.dataset.page;
    if(page==='studio'||page==='works'){await connect();const {mountEditorPage}=await import('./editor-page.js?v=20261226b');await mountEditorPage(page);if(page==='studio'){const {mountStudioAi}=await import('./studio-ai.js?v=20261226b');mountStudioAi();}}
    if(page==='insights'){const {mountInsights}=await import('./insights.js?v=20261220c');await mountInsights();}
    if(page==='pattern'){const {mountPattern}=await import('./pattern.js?v=20261220b');await mountPattern();}
    if(page==='catalog'){const {mountCatalogTransitions}=await import('./page-transitions.js?v=20261225a');mountCatalogTransitions();}
    if(page==='pattern'){const {mountPatternTransitions}=await import('./page-transitions.js?v=20261225a');mountPatternTransitions();}
    if(page==='assistant'){const {mountAssistant}=await import('./assistant.js?v=20261225d');await mountAssistant();}
    if(page==='account'){const {mountAccount}=await import('./account.js?v=20261220c');mountAccount();}
    if(page==='catalog'){const {mountQuickView}=await import('./quick-view.js?v=20261220b');mountQuickView();}
    if(page==='recognize'){const {mountRecognize}=await import('./recognize.js?v=20261222e');await mountRecognize();}
    if(page==='community'){const {mountCommunity}=await import('./community.js?v=20261226b');await mountCommunity();}
    if(page==='admin'){const {mountAdmin}=await import('./admin.js?v=20261220c');mountAdmin();}
    if(document.querySelector('[data-notification-open]')){const {mountNotifications}=await import('./notifications.js?v=20261220b');mountNotifications();}
    if(document.querySelector('.pswp-gallery')){const {initDetailZoom}=await import('./detail-zoom.js?v=20261220a');initDetailZoom();}
  }catch(error){toast(error.message||'页面增强暂不可用，已保留页面与资料内容');}
  try{await initSiteCommands();}catch{/* site-command runtime is an enhancement; never block the page */}
  if(document.getElementById('ai-widget')){
    try{const {mountAiWidget}=await import('./ai-widget.js?v=20261225c');mountAiWidget();}catch{/* widget is an enhancement */}
  }
}

