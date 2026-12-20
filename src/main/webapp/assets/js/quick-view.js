import {base} from './api.js?v=20261220a';
import {registerPageActions} from './site-commands.js?v=20261220a';

function quickViewPath(assetId){
  try{return new URL(`${base||'/'}patterns/${encodeURIComponent(assetId)}`,location.href).pathname;}
  catch{return `/patterns/${encodeURIComponent(assetId)}`;}
}

export function mountQuickView(){
  const dialog=document.getElementById('quick-view-dialog');
  if(!dialog)return;
  const image=document.getElementById('quick-view-image');
  const name=document.getElementById('quick-view-name');
  const description=document.getElementById('quick-view-description');
  const sample=document.getElementById('quick-view-sample');
  const region=document.getElementById('quick-view-region');
  const license=document.getElementById('quick-view-license');
  const kicker=document.getElementById('quick-view-kicker');
  const caption=document.getElementById('quick-view-caption');
  const link=document.getElementById('quick-view-link');
  document.querySelectorAll('[data-quick-view]').forEach(button=>{
    button.onclick=()=>{
      const data=button.dataset;
      image.src=data.quickImage;
      image.alt=data.quickName;
      name.textContent=data.quickName;
      description.textContent=data.quickDescription;
      sample.textContent=data.quickSample;
      region.textContent=data.quickRegion;
      license.textContent=data.quickLicense;
      kicker.textContent=data.quickCategory+' · '+data.quickProject;
      caption.textContent=data.quickSample;
      link.href=data.quickHref;
      dialog.showModal();
      document.body.classList.add('dialog-open');
    };
  });
  registerPageActions('catalog',{
    'catalog.open_quick_view':async action=>{
      const assetId=String(action?.assetId??'').trim();
      if(!assetId)throw new Error('缺少要查看的纹样编号');
      const target=quickViewPath(assetId);
      const button=[...document.querySelectorAll('[data-quick-view]')].find(candidate=>{
        const href=candidate.dataset.quickHref||'';
        if(!href)return false;
        try{return new URL(href,location.href).pathname===target;}
        catch{return href.endsWith(`/patterns/${encodeURIComponent(assetId)}`);}
      });
      if(!button)throw new Error('当前图鉴页找不到这枚纹样，请刷新页面后重试');
      button.click();
      if(!dialog.open)throw new Error('展签弹层未能打开，请刷新页面后重试');
    }
  });
}
