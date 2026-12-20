import {api,base,toast} from './api.js?v=20261220a';
import {setLoading,setError,clearState,setBusy} from './ui-state.js?v=20261220b';

// Signed-in header bell: list/dialog, unread badge and periodic refresh.
// Notifications are in-app only; the unread count is polled only while the tab is visible.
const POLL_INTERVAL_MS=40000;
const MIN_REFRESH_GAP_MS=3000;
let mounted=false;

function escape(value){return String(value??'').replace(/[&<>"']/g,ch=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[ch]));}

function actionFor(item){
  const type=String(item.type||'').toUpperCase();
  if(type==='LIKE')return{type,action:'赞了你的作品',icon:'heart',markClass:''};
  if(type==='REPLY')return{type,action:'回复了你的评论',icon:'comment',markClass:''};
  if(type==='NEW_WORK')return{type,action:'在共创展厅发布了新作品',icon:'spark',markClass:' is-new-work'};
  return{type,action:'评论了你的作品',icon:'comment',markClass:''};
}

export function mountNotifications(){
  if(mounted)return;
  mounted=true;
  const dialog=document.getElementById('notification-dialog'),list=document.getElementById('notification-list');
  let items=[],unread=0,pollTimer=null,lastRefresh=0,inFlight=null;
  const counts=()=>[...document.querySelectorAll('[data-notice-count]')];
  const icon=name=>`<svg class="icon" aria-hidden="true"><use href="#icon-${name}"></use></svg>`;
  function roleBadge(role){return role==='ADMIN'?'<span class="role-badge admin">管理员</span>':'';}

  function paintCount(value){
    unread=Math.max(0,Number(value)||0);
    const label=unread>99?'99+':String(unread);
    counts().forEach(node=>{node.textContent=unread>0?label:'';node.hidden=!unread;});
    document.querySelectorAll('[data-notification-open]').forEach(button=>button.classList.toggle('has-unread',unread>0));
  }

  function render(){
    if(!list)return;
    clearState(list);
    list.innerHTML=items.length?items.map(item=>{
      const meta=actionFor(item);
      const workId=encodeURIComponent(item.workId||'');
      const commentId=encodeURIComponent(item.commentId||'');
      const target=commentId?`#comment-${commentId}`:workId?`#work-${workId}`:'';
      const href=`${base}community${workId?`?work=${workId}`:''}${target}`;
      return `<a class="notification-item ${item.read?'read':''}" href="${escape(href)}"><span class="notification-mark${meta.markClass}">${icon(meta.icon)}</span><span><strong>${escape(item.actorName)}</strong>${roleBadge(item.actorRole)} ${meta.action}<em>《${escape(item.workTitle)}》</em><small>${escape((item.createdAt||'').slice(0,10))}</small></span></a>`;
    }).join(''):'<p class="field-help">还没有通知。</p>';
  }

  function stopPolling(){
    if(pollTimer){clearInterval(pollTimer);pollTimer=null;}
    document.removeEventListener('visibilitychange',onVisibilityChange);
  }
  function onVisibilityChange(){if(!document.hidden)refresh();}
  function startPolling(){
    if(pollTimer)return;
    pollTimer=setInterval(()=>{if(!document.hidden)refresh();},POLL_INTERVAL_MS);
    document.addEventListener('visibilitychange',onVisibilityChange);
  }

  function refresh(force=false){
    if(inFlight)return inFlight;
    const now=Date.now();
    if(!force&&now-lastRefresh<MIN_REFRESH_GAP_MS)return Promise.resolve(false);
    lastRefresh=now;
    inFlight=(async()=>{
      try{
        const data=await api('notifications');
        items=Array.isArray(data.items)?data.items:[];
        paintCount(data.unread);
        if(dialog?.open)render();
        return true;
      }catch(error){
        // Polling is an enhancement: never surface console errors or toasts for a failed poll.
        if(error?.status===401)stopPolling();
        return false;
      }finally{
        inFlight=null;
      }
    })();
    return inFlight;
  }

  async function loadForDialog(){
    if(!items.length&&list)setLoading(list,{compact:true,title:'正在读取通知…'});
    const ok=await refresh(true);
    if(!ok&&!items.length){
      if(list)setError(list,{title:'通知暂时无法读取',detail:'请稍后重试；已有未读状态会保留。',retry:()=>{loadForDialog();}});
      return;
    }
    render();
    if(items.some(item=>!item.read)){
      try{
        await api('notifications/read',{method:'POST'});
        items=items.map(item=>({...item,read:true}));
        paintCount(0);render();
      }catch(error){
        if(error?.status===401)stopPolling();
        // Keep the unread badge; the next open or poll retries.
      }
    }
  }
  async function open(){
    if(dialog?.open)return;
    if(dialog){dialog.showModal();document.body.classList.add('dialog-open');}
    await loadForDialog();
  }

  document.querySelectorAll('[data-notification-open]').forEach(button=>button.addEventListener('click',open));
  document.querySelector('[data-notification-read]')?.addEventListener('click',async event=>{
    const button=event.currentTarget;
    if(button.disabled)return;
    setBusy(button,true,'正在标记…');
    try{await api('notifications/read',{method:'POST'});items=items.map(item=>({...item,read:true}));paintCount(0);render();toast('通知已全部标为已读');}
    catch(error){toast(error.message||'操作失败');}
    finally{setBusy(button,false);}
  });

  startPolling();
  void refresh(true);
}
