import {DialogOverlay} from './overlay-panel.js?v=20261226c';
let dialog,panel,dispose=()=>{},version=0;
function ensureDialog(){
  if(dialog)return dialog;
  dialog=document.createElement('dialog');dialog.className='detail-dialog';dialog.setAttribute('aria-labelledby','detail-title');
  dialog.innerHTML='<div class="detail-shell"><header class="detail-header"><div><span id="detail-context"></span><h2 id="detail-title"></h2></div><button class="dialog-close" aria-label="关闭详情窗口">×</button></header><div class="detail-body"></div><footer class="detail-footer"></footer></div>';
  document.body.append(dialog);
  panel=new DialogOverlay(dialog,{closeOnBackdrop:false,closeOnEscape:false,initialFocus:'.dialog-close',onRequestClose:()=>closeDetails()});
  dialog.querySelector('.dialog-close').onclick=()=>closeDetails();
  dialog.addEventListener('cancel',event=>{event.preventDefault();closeDetails();});
  dialog.addEventListener('click',event=>{if(event.target!==dialog)return;const rect=dialog.getBoundingClientRect();if(event.clientX<rect.left||event.clientX>rect.right||event.clientY<rect.top||event.clientY>rect.bottom)closeDetails();});
  dialog.addEventListener('close',()=>{dispose();dispose=()=>{};if(!document.querySelector('dialog[open]'))document.body.classList.remove('dialog-open');});
  return dialog;
}
export function closeDetails(immediate=false){
  if(!dialog?.open)return;const ticket=++version;
  if(immediate){dialog.close();return;}
  dialog.classList.add('is-closing');setTimeout(()=>{if(ticket===version&&dialog.open)dialog.close();},150);
}
export function openDetails({title,context='补充信息',body,footer='',mount}){
  const element=ensureDialog();++version;dispose();dispose=()=>{};element.classList.remove('is-closing');
  element.querySelector('#detail-title').textContent=title;element.querySelector('#detail-context').textContent=context;
  element.querySelector('.detail-body').innerHTML=body;element.querySelector('.detail-footer').innerHTML=footer;
  panel.open();document.body.classList.add('dialog-open');
  element.querySelector('.dialog-close').focus();const cleanup=mount?.(element);if(typeof cleanup==='function')dispose=cleanup;
  return element;
}
