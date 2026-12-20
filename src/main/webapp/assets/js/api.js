export const base = document.body.dataset.base;
export let session = {};

function request(path, options = {}) {
  return fetch(`${base}api/${path}`,{...options,headers:{'Content-Type':'application/json','X-CSRF-Token':session.csrfToken||'',...options.headers}});
}
async function refreshSession() {
  const res = await request('session');
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error('会话刷新失败');
  session = body;
  return session;
}
function isCsrfFailure(status, body) {
  return status === 403 && (body?.code === 'CSRF_INVALID' || /页面状态已失效/.test(body?.error || ''));
}
function failure(res, body, fallback) {
  const error = new Error(body.error || fallback);
  error.status = res.status;
  error.code = body.code;
  error.retryAfter = Number(res.headers.get('Retry-After') || 0);
  error.requestId = res.headers.get('X-Request-Id');
  return error;
}
export async function api(path, options = {}) {
  let res = await request(path, options);
  let body = await res.json().catch(() => ({ error: '服务暂时无法响应，请稍后重试' }));
  if (isCsrfFailure(res.status, body)) {
    try { await refreshSession(); } catch { throw failure(res, body, '登录状态已失效，请重新登录'); }
    res = await request(path, options);
    body = await res.json().catch(() => ({ error: '服务暂时无法响应，请稍后重试' }));
  }
  if (!res.ok) throw failure(res, body, '请求失败，请重试');
  return body;
}
export async function connect(){session=await api('session');return session;}
export async function apiUpload(path,form){
  let res=await fetch(`${base}api/${path}`,{method:'POST',headers:{'X-CSRF-Token':session.csrfToken||''},body:form});
  let body=await res.json().catch(()=>({error:'服务暂时无法响应，请稍后重试'}));
  if(isCsrfFailure(res.status,body)){
    try{await refreshSession();}catch{throw failure(res,body,'登录状态已失效，请重新登录');}
    res=await fetch(`${base}api/${path}`,{method:'POST',headers:{'X-CSRF-Token':session.csrfToken||''},body:form});
    body=await res.json().catch(()=>({error:'服务暂时无法响应，请稍后重试'}));
  }
  if(!res.ok)throw failure(res,body,'上传失败，请重试');
  return body;
}
export function readLocal(key,fallback){try{return JSON.parse(localStorage.getItem(`qingxiu:${key}`))??fallback;}catch{return fallback;}}
export function writeLocal(key,value){localStorage.setItem(`qingxiu:${key}`,JSON.stringify(value));}
export function escapeHtml(value){return String(value??'').replace(/[&<>"']/g,char=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[char]));}
export function toast(message){
  const dialog=document.querySelector('dialog[open]');
  if(dialog){
    let el=dialog.querySelector('.dialog-toast');
    if(!el){el=document.createElement('div');el.className='dialog-toast';el.setAttribute('role','status');dialog.append(el);}
    el.textContent=message;el.classList.add('show');clearTimeout(el._timer);
    el._timer=setTimeout(()=>el.classList.remove('show'),3000);return;
  }
  const el=document.querySelector('#toast');el.textContent=message;el.classList.add('show');clearTimeout(toast.timer);toast.timer=setTimeout(()=>el.classList.remove('show'),3000);
}
export function download(blob,name){const url=URL.createObjectURL(blob);const link=document.createElement('a');link.href=url;link.download=name;link.click();setTimeout(()=>URL.revokeObjectURL(url),1000);}

