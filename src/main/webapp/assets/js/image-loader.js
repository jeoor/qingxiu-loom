const FRAME_SELECTOR='.pattern-picture,.plate-picture,.home-art,.hero-art,.archive-visual,.work-preview,.quick-view-figure,.community-detail-preview,.arrange-preview,#upload-preview,.material>span,.plate-related a,.account-avatar,.reference-view';
const seen=new WeakMap();

function frameFor(img){
  return img.closest(FRAME_SELECTOR)||img.parentElement;
}

function prepare(img){
  if(!(img instanceof HTMLImageElement))return;
  const src=img.currentSrc||img.src||'';
  if(!src||src.startsWith('data:')||/\.svg(?:$|\?)/i.test(src))return;
  if(img.hidden)return;
  if(seen.get(img)===src)return;
  const frame=frameFor(img);
  if(!frame)return;
  seen.set(img,src);
  // The same <img> may be reused by quick view / upload previews with a new src.
  [...frame.children].filter(node=>node.classList.contains('media-overlay')).forEach(node=>node.remove());
  frame.classList.remove('media-loaded','media-error');
  img.classList.remove('media-image-in','media-pending');
  delete img.dataset.mediaReady;
  frame.classList.add('media-frame');
  const overlay=document.createElement('span');
  overlay.className='media-overlay';
  overlay.setAttribute('aria-hidden','true');
  const radius=getComputedStyle(img).borderRadius;
  if(radius&&radius!=='0px')overlay.style.borderRadius=radius;
  frame.appendChild(overlay);

  const reveal=()=>{
    if(img.dataset.mediaReady)return;
    img.dataset.mediaReady='true';
    img.classList.remove('media-pending');
    frame.classList.add('media-loaded');
    overlay.classList.add('media-overlay-out');
    requestAnimationFrame(()=>img.classList.add('media-image-in'));
    window.setTimeout(()=>overlay.remove(),650);
  };
  const fail=()=>{
    if(img.dataset.mediaReady)return;
    img.dataset.mediaReady='true';
    frame.classList.add('media-loaded','media-error');
    overlay.remove();
  };

  if(img.complete&&img.naturalWidth>0){
    img.classList.add('media-image-in');
    frame.classList.add('media-loaded');
    overlay.remove();
    return;
  }
  img.classList.add('media-pending');
  const loaded=()=>{if(typeof img.decode==='function')img.decode().then(reveal).catch(reveal);else reveal();};
  img.addEventListener('load',loaded,{once:true});
  img.addEventListener('error',fail,{once:true});
}

function scan(root=document){
  if(root instanceof HTMLImageElement)prepare(root);
  root.querySelectorAll?.('img').forEach(prepare);
}

export function initImageLoading(){
  scan();
  const observer=new MutationObserver(records=>{
    for(const record of records){
      if(record.type==='attributes'){
        if(record.target instanceof HTMLImageElement)prepare(record.target);
        continue;
      }
      for(const node of record.addedNodes){
        if(node.nodeType===1)scan(node);
      }
    }
  });
  observer.observe(document.body,{childList:true,subtree:true});
  observer.observe(document.body,{attributes:true,attributeFilter:['src','hidden'],subtree:true});
}
