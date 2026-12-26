import {api,apiUpload,connect,readLocal,writeLocal,toast,session,base,escapeHtml as e} from './api.js?v=20261220a';
import {listWorks,listLocalWorks} from './work-store.js?v=20261220a';
import {loadMediaManifest,composeCanvas,isStudioAsset} from './raster-assets.js?v=20261220c';
import {registerPageActions} from './site-commands.js?v=20261220b';
import {setLoading,setError,clearState,setBusy} from './ui-state.js?v=20261220b';

const authMessages={
  USERNAME_TAKEN:'这个用户名已被使用，请换一个。',
  INVALID_CREDENTIALS:'用户名或密码不正确。',
  RATE_LIMITED:'尝试次数过多，请 10 分钟后再试。',
  INVALID_USERNAME:'用户名需为 3–64 位字母、数字或邮箱字符。',
  INVALID_PASSWORD:'密码需为 8–72 字节。',
  INVALID_DISPLAY_NAME:'昵称需为 1–30 个字符。',
  AUTH_UNAVAILABLE:'账户数据库暂不可用，请稍后重试。',
  PASSWORD_MISMATCH:'两次输入的密码不一致。',
  INVALID_INPUT:'请求内容无效，请刷新后重试。',
  AVATAR_TOO_LARGE:'头像不能超过 5 MB。',
  AVATAR_TYPE:'头像只支持 JPG 或 PNG。',
  INVALID_AVATAR:'图片无效，请换一张。'
};

const notificationLabels={NEW_WORK:'展厅新作品提醒',COMMENT:'评论提醒',REPLY:'回复提醒',LIKE:'点赞提醒'};
const notificationTypes=Object.keys(notificationLabels);
function readableAccountError(error,fallback){
  if(error&&error.code&&authMessages[error.code])return new Error(authMessages[error.code]);
  const message=typeof error?.message==='string'?error.message.trim():'';
  if(!message||/^(failed to fetch|networkerror|load failed)$/i.test(message))return new Error(fallback);
  return error instanceof Error?error:new Error(message);
}

export async function mountAccount(){
  let markReady;
  const ready=new Promise(resolve=>{markReady=resolve;});
  registerPageActions('account',{
    'account.open_settings':async()=>{await ready;await openAccountSettings();},
    'account.set_notification':async action=>{await ready;await applyNotificationAction(action);}
  });
  try{await connect();}catch{/* auth/me below reports the unavailable session as guest */}
  try{
    const flash=sessionStorage.getItem('qingxiu:account-flash');
    if(flash){sessionStorage.removeItem('qingxiu:account-flash');toast(flash);}
  }catch{/* sessionStorage unavailable */}
  await loadMediaManifest().catch(()=>{});
  let catalogItems=[];
  const preferences=readLocal('preferences',{}),name=document.getElementById('profile-nickname'),cloth=document.getElementById('preferred-cloth');
  name.value=String(preferences.nickname||'').slice(0,30);if(['#182E43','#F7F5EF','#244C49'].includes(preferences.cloth))cloth.value=preferences.cloth;
  document.getElementById('profile-name').textContent=name.value||'访客创作者';

  const dialog=document.getElementById('account-dialog'),open=document.getElementById('account-open'),form=document.getElementById('account-form');
  const settingsDialog=document.getElementById('account-settings-dialog'),settingsOpen=document.getElementById('account-settings-open');
  const username=document.getElementById('account-username'),password=document.getElementById('account-password'),display=document.getElementById('account-display');
  const confirmField=document.getElementById('account-confirm-field'),confirm=document.getElementById('account-confirm-password');
  const result=document.getElementById('account-result'),logout=document.getElementById('account-logout'),toggle=document.getElementById('toggle-password');
  const profileName=document.getElementById('profile-name'),profileStatus=document.getElementById('profile-status');
  const avatar=document.getElementById('profile-avatar'),fallback=document.getElementById('avatar-fallback'),avatarInput=document.getElementById('avatar-input'),avatarUpload=document.getElementById('avatar-upload'),avatarState=document.getElementById('avatar-state');
  const notifySection=document.getElementById('notification-preferences'),notifyForm=document.getElementById('notification-preferences-form'),notifySave=document.getElementById('notification-preferences-save'),notifyRetry=document.getElementById('notification-preferences-retry'),notifyState=document.getElementById('notification-preferences-state');
  const notifyInputs=[...document.querySelectorAll('[data-notify-preference]')];
  const identityName=document.getElementById('account-identity-name'),identityAvatar=document.getElementById('account-identity-avatar'),identityFallback=document.getElementById('account-identity-fallback'),identityState=document.getElementById('account-identity-state'),headerAvatarImg=document.getElementById('header-avatar-img'),headerAvatarFallback=document.getElementById('header-avatar-fallback');
  const paintHeaderAvatar=(initial,url='')=>{
    if(headerAvatarFallback)headerAvatarFallback.textContent=initial||'青';
    if(headerAvatarImg){
      if(url){headerAvatarImg.src=url;headerAvatarImg.hidden=false;if(headerAvatarFallback)headerAvatarFallback.hidden=true;}
      else{headerAvatarImg.src='';headerAvatarImg.hidden=true;if(headerAvatarFallback)headerAvatarFallback.hidden=false;}
    }
  };
  function paintAuthState(authenticated){
    identityState.textContent=authenticated?'已登录':'未登录';
    settingsOpen.hidden=!authenticated;open.hidden=authenticated;logout.hidden=!authenticated;avatarUpload.hidden=!authenticated;
    if(notifySection)notifySection.hidden=!authenticated;
  }
  let profile=null,previewUrl='',authMode='login';
  const accountTitle=document.getElementById('account-dialog-title'),displayField=document.getElementById('account-display-field'),submit=document.getElementById('account-submit'),modeSwitch=document.getElementById('account-mode-switch');
  function setAuthMode(mode){
    authMode=mode==='register'?'register':'login';
    const registering=authMode==='register';
    accountTitle.textContent=registering?'创建账户':'登录账户';
    displayField.hidden=!registering;
    if(confirmField)confirmField.hidden=!registering;
    if(confirm){confirm.required=registering;confirm.value='';}
    submit.textContent=registering?'注册':'登录';
    submit.dataset.action=authMode;
    modeSwitch.textContent=registering?'已有账号？返回登录':'没有账号？点击注册';
    password.autocomplete=registering?'new-password':'current-password';
    result.textContent='';result.classList.remove('is-error');
  }
  modeSwitch.onclick=()=>setAuthMode(authMode==='login'?'register':'login');

  function applyProfile(next){
    profile=next||null;
    if(profile){
      const display=profile.displayName||name.value||'青绣创作者';
      profileName.textContent=display;identityName.textContent=display;paintHeaderAvatar(display.slice(0,1));paintAuthState(true);
      if(profile.displayName)name.value=profile.displayName.slice(0,30);
      open.textContent='账户 · '+(profile.displayName||'已登录');
      settingsOpen.hidden=false;
      open.hidden=true;
      if(profile.avatarUrl){
        avatar.src=profile.avatarUrl;avatar.hidden=false;fallback.hidden=true;
        identityAvatar.src=profile.avatarUrl;identityAvatar.hidden=false;identityFallback.hidden=true;
        paintHeaderAvatar(display.slice(0,1),profile.avatarUrl);
      }else{
        avatar.src='';avatar.hidden=true;fallback.hidden=false;
        identityAvatar.src='';identityAvatar.hidden=true;identityFallback.hidden=false;
        paintHeaderAvatar(display.slice(0,1));
      }
    }else{
      profileName.textContent='访客创作者';identityName.textContent='访客创作者';paintHeaderAvatar('访');paintAuthState(false);
      avatar.src='';avatar.hidden=true;fallback.hidden=false;
      identityAvatar.src='';identityAvatar.hidden=true;identityFallback.textContent='访';identityFallback.hidden=false;
      paintHeaderAvatar('访');
    }
  }

  async function loadProfile(){
    if(!session.authenticated){applyProfile(null);return;}
    try{applyProfile(await api('profile'));}catch(error){avatarState.textContent=error.message||'账户资料暂不可用';}
  }

  function setUser(user){
    session.authenticated=Boolean(user);
    if(user){
      const display=user.displayName||user.username;
      profileName.textContent=display;identityName.textContent=display;paintHeaderAvatar(display.slice(0,1));paintAuthState(true);
      profileStatus.textContent=`已登录 · ${user.username}`;
      open.textContent='账户 · '+(user.displayName||user.username);
      form.dataset.authenticated='true';paintAuthState(true);
    }else{
      applyProfile(null);
      profileStatus.textContent='未登录';
      open.textContent='登录 / 注册';
      avatarState.textContent='';form.dataset.authenticated='false';paintAuthState(false);
    }
  }

  document.getElementById('preferences-form').onsubmit=async event=>{
    event.preventDefault();
    const button=event.submitter;
    const nickname=name.value.trim().slice(0,30);
    if(button)setBusy(button,true,'正在保存…');
    try{
      writeLocal('preferences',{nickname,cloth:cloth.value});
      if(session.authenticated){
        const updated=await api('profile/name',{method:'POST',body:JSON.stringify({displayName:nickname})});
        applyProfile(updated);
        toast('账户昵称与偏好已保存');
      }else{
        profileName.textContent=nickname||'访客创作者';
        toast('偏好已保存');
      }
      document.getElementById('preference-state').textContent='已保存';
    }catch(error){
      document.getElementById('preference-state').textContent='';
      toast(authMessages[error.code]||error.message||'保存失败，请重试');
    }finally{
      if(button)setBusy(button,false);
    }
  };

  // Notification preferences: read the four switches from the API, then save strict booleans.
  // The section starts hidden/disabled in account.jsp so guests and failures never expose
  // stale or unverified values.
  let notifyLoaded=false,notifyLoading=false,notifySaving=false;
  let notifyLoadWaiters=[];
  function setNotifyInputs(values){
    for(const input of notifyInputs){
      const type=input.dataset.notifyPreference||'';
      input.checked=Boolean(values?.[type]);
      input.setAttribute('aria-checked',String(input.checked));
      input.disabled=false;
    }
  }
  function setNotifyState(message,{error=false}={}){
    if(!notifyState)return;
    notifyState.textContent=message||'';
    notifyState.classList.toggle('is-error',Boolean(error));
    notifyState.classList.toggle('is-loading',/^正在/.test(message||''));
  }
  function readNotifyInputs(){
    const preferences={};
    for(const input of notifyInputs)preferences[input.dataset.notifyPreference||'']=Boolean(input.checked);
    return preferences;
  }
  async function loadNotificationPreferences(){
    if(!notifyForm||notifyLoading||!session.authenticated)return;
    notifyLoading=true;
    notifyLoaded=false;
    for(const input of notifyInputs)input.disabled=true;
    if(notifySave)notifySave.disabled=true;
    if(notifyRetry)notifyRetry.hidden=true;
    setNotifyState('正在读取提醒设置…');
    try{
      const data=await api('notifications/preferences');
      setNotifyInputs(data?.preferences||{});
      notifyLoaded=true;
      if(notifySave)notifySave.disabled=false;
      setNotifyState('');
    }catch(error){
      notifyLoaded=false;
      for(const input of notifyInputs)input.disabled=true;
      if(notifySave)notifySave.disabled=true;
      if(notifyRetry)notifyRetry.hidden=false;
      setNotifyState(error?.status===401?'登录状态已失效，请重新登录后刷新页面。':(error?.message||'提醒设置暂不可用，请稍后重试。'),{error:true});
    }finally{
      notifyLoading=false;
      for(const resolve of notifyLoadWaiters.splice(0))resolve();
    }
  }
  notifyInputs.forEach(input=>input.addEventListener('change',()=>{
    input.setAttribute('aria-checked',String(input.checked));
    if(notifyLoaded)setNotifyState('有尚未保存的更改。');
  }));
  notifyRetry?.addEventListener('click',()=>{loadNotificationPreferences();});
  notifyForm?.addEventListener('submit',async event=>{
    event.preventDefault();
    if(notifySaving||notifyLoading||!notifyLoaded||!session.authenticated)return;
    const preferences=readNotifyInputs();
    if(Object.keys(preferences).length!==4){setNotifyState('提醒设置不完整，请刷新后重试。',{error:true});return;}
    notifySaving=true;
    if(notifySave){notifySave.disabled=true;notifySave.setAttribute('aria-busy','true');}
    if(notifyRetry)notifyRetry.hidden=true;
    setNotifyState('正在保存提醒设置…');
    try{
      const data=await api('notifications/preferences',{method:'POST',body:JSON.stringify({preferences})});
      setNotifyInputs(data?.preferences||preferences);
      notifyLoaded=true;
      setNotifyState('提醒设置已保存。');
      toast('提醒设置已保存');
    }catch(error){
      const message=authMessages[error.code]||error.message||'提醒设置保存失败，请重试。';
      setNotifyState(message,{error:true});
      toast(message);
    }finally{
      notifySaving=false;
      if(notifySave){notifySave.disabled=!notifyLoaded;notifySave.removeAttribute('aria-busy');}
      if(notifyRetry)notifyRetry.hidden=notifyLoaded;
    }
  });

  async function openAccountSettings(){
    if(!session.authenticated)throw new Error('请先登录后打开账户设置');
    if(!settingsDialog||!settingsOpen)throw new Error('账户设置暂不可用，请刷新页面后重试');
    if(settingsDialog.open)return;
    settingsOpen.click();
    if(!settingsDialog.open)throw new Error('账户设置未能打开，请刷新页面后重试');
  }

  async function applyNotificationAction(action){
    if(!session.authenticated)throw new Error('请先登录后设置消息提醒');
    const notificationType=typeof action?.notificationType==='string'?action.notificationType.trim():'';
    if(!Object.prototype.hasOwnProperty.call(notificationLabels,notificationType))throw new Error('不支持的提醒类型');
    if(typeof action?.enabled!=='boolean')throw new Error('提醒开关参数不合法');
    const enabled=action.enabled;
    const label=notificationLabels[notificationType];
    if(notifyLoading)await new Promise(resolve=>notifyLoadWaiters.push(resolve));
    if(notifySaving)throw new Error('提醒设置正在保存，请稍候再试');
    const wasLoaded=notifyLoaded;
    notifySaving=true;
    if(notifySave)notifySave.disabled=true;
    if(wasLoaded)setNotifyState('正在保存提醒设置…');
    try{
      const data=await api('notifications/preferences',{method:'POST',body:JSON.stringify({preferences:{[notificationType]:enabled}})});
      const returned=data&&typeof data.preferences==='object'&&data.preferences?data.preferences:{};
      const current=readNotifyInputs();
      const next={};
      for(const type of notificationTypes){
        if(typeof returned[type]==='boolean')next[type]=returned[type];
        else if(type===notificationType)next[type]=enabled;
        else if(wasLoaded)next[type]=Boolean(current[type]);
        else next[type]=false;
      }
      setNotifyInputs(next);
      notifyLoaded=true;
      if(notifyRetry)notifyRetry.hidden=true;
      setNotifyState('提醒设置已保存。');
      toast(`${enabled?'已开启':'已关闭'}${label}`);
    }catch(error){
      const readable=readableAccountError(error,'提醒设置保存失败，请重试');
      if(wasLoaded)setNotifyState(readable.message,{error:true});
      throw readable;
    }finally{
      notifySaving=false;
      if(notifySave)notifySave.disabled=!notifyLoaded;
      if(notifyRetry)notifyRetry.hidden=notifyLoaded;
    }
  }

  const passwordChangeOpen=document.getElementById('password-change-open'),passwordChangePanel=document.getElementById('password-change-panel');
  const currentPassword=document.getElementById('current-password'),newPassword=document.getElementById('new-password'),confirmPassword=document.getElementById('confirm-password'),passwordState=document.getElementById('password-change-state');
  passwordChangeOpen.onclick=()=>{passwordChangePanel.hidden=!passwordChangePanel.hidden;if(!passwordChangePanel.hidden)currentPassword.focus();};
  document.getElementById('confirm-password-change').onclick=async event=>{
    const current=currentPassword.value,next=newPassword.value,again=confirmPassword.value;
    if(next.length<8){passwordState.textContent='新密码至少 8 个字符。';return;}
    if(next!==again){passwordState.textContent='两次输入的新密码不一致。';return;}
    const button=event.currentTarget;setBusy(button,true);passwordState.textContent='正在更新…';
    try{
      await api('profile/password',{method:'POST',body:JSON.stringify({currentPassword:current,newPassword:next})});
      currentPassword.value='';newPassword.value='';confirmPassword.value='';passwordState.textContent='密码已更新。';toast('密码已更新');
    }catch(error){passwordState.textContent=error.message||'密码更新失败';}
    finally{setBusy(button,false);}
  };

  const deleteDialog=document.getElementById('account-delete-dialog');
  document.getElementById('account-delete-open').onclick=()=>{deleteDialog.showModal();document.body.classList.add('dialog-open');};
  document.getElementById('account-delete-confirm').onclick=async event=>{
    const button=event.currentTarget,state=document.getElementById('account-delete-state');
    const password=document.getElementById('delete-password').value,confirmation=document.getElementById('delete-confirm').value.trim();
    if(!password||confirmation!=='注销'){state.textContent='请输入当前密码，并输入“注销”确认。';return;}
    setBusy(button,true,'正在注销…');state.textContent='正在删除账户与相关数据…';
    try{
      await api('profile/delete-account',{method:'POST',body:JSON.stringify({password,confirmation})});
      location.href=base;
    }catch(error){state.textContent=error.message||'注销失败，数据没有删除';setBusy(button,false);}
  };

  avatarUpload.onclick=()=>avatarInput.click();
  avatarInput.onchange=async event=>{
    const file=event.target.files[0];
    if(!file)return;
    avatarState.textContent='';
    if(!['image/jpeg','image/png'].includes(file.type)){toast(authMessages.AVATAR_TYPE);event.target.value='';return;}
    if(file.size>5*1024*1024){toast(authMessages.AVATAR_TOO_LARGE);event.target.value='';return;}
    if(previewUrl)URL.revokeObjectURL(previewUrl);
    previewUrl=URL.createObjectURL(file);
    avatar.src=previewUrl;avatar.hidden=false;fallback.hidden=true;
    identityAvatar.src=previewUrl;identityAvatar.hidden=false;identityFallback.hidden=true;
    if(headerAvatarImg){headerAvatarImg.src=previewUrl;headerAvatarImg.hidden=false;}
    if(headerAvatarFallback)headerAvatarFallback.hidden=true;
    avatarState.textContent='上传并压缩中…';
    try{
      const formData=new FormData();
      formData.append('avatar',file);
      applyProfile(await apiUpload('profile/avatar',formData));
      toast('头像已更新');
      avatarState.textContent='已保存 512px / 64px 两档';
    }catch(error){
      applyProfile(profile);
      avatarState.textContent='';
      toast(authMessages[error.code]||error.message||'头像上传失败');
    }finally{
      if(previewUrl){URL.revokeObjectURL(previewUrl);previewUrl='';}
      event.target.value='';
    }
  };

  async function timedApi(path,milliseconds){
    const controller=new AbortController(),timer=setTimeout(()=>controller.abort(),milliseconds);
    try{return await api(path,{signal:controller.signal});}
    finally{clearTimeout(timer);}
  }
  function scheduleAccountDashboard(works){
    const run=async()=>{
      let server=null;
      if(session.authenticated&&works.length){
        try{server=await timedApi('works/dashboard',4500);}catch{}
      }
      if(!server&&!catalogItems.length){
        try{const catalog=await timedApi('catalog',3000);catalogItems=Array.isArray(catalog.items)?catalog.items:[];}catch{}
      }
      try{renderAccountDashboard(works,server?.calendar||null,server?.stats||null);}
      catch(error){
        console.error('account dashboard render failed',error);
        const calendar=document.getElementById('account-calendar');
        if(calendar){calendar.classList.remove('is-loading');calendar.setAttribute('aria-busy','false');}
      }
      finally{
        const dashboard=document.querySelector('.account-dashboard');
        if(dashboard){dashboard.classList.remove('is-loading');dashboard.setAttribute('aria-busy','false');}
      }
    };
    if('requestIdleCallback' in window)requestIdleCallback(run,{timeout:1200});else setTimeout(run,80);
  }

  function renderCreationCalendar(works,server){
    const element=document.getElementById('calendar-weeks'),months=document.getElementById('calendar-months');
    if(!element||!months)return;
    let source=server&&Array.isArray(server.days)?server:null;
    if(!source||!Number(source.total)){
      const end=new Date();end.setHours(0,0,0,0);
      const start=new Date(end);start.setDate(end.getDate()-364);
      const gridStart=new Date(start);gridStart.setDate(start.getDate()-start.getDay());
      const gridEnd=new Date(end);gridEnd.setDate(end.getDate()+(6-end.getDay()));
      const counts=new Map();
      for(let d=new Date(gridStart);d<=gridEnd;d.setDate(d.getDate()+1))counts.set(`${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}`,0);
      let total=0;
      for(const work of works){
        const dates=(Array.isArray(work.versions)&&work.versions.length?work.versions.map(version=>version.date):[work.updatedAt]).filter(Boolean);
        for(const raw of dates){
          const date=new Date(raw);if(Number.isNaN(date.getTime()))continue;
          const key=`${date.getFullYear()}-${String(date.getMonth()+1).padStart(2,'0')}-${String(date.getDate()).padStart(2,'0')}`;
          if(counts.has(key)&&date>=start&&date<=end){counts.set(key,counts.get(key)+1);total++;}
        }
      }
      source={total,start:`${gridStart.getFullYear()}-${String(gridStart.getMonth()+1).padStart(2,'0')}-${String(gridStart.getDate()).padStart(2,'0')}`,end:`${gridEnd.getFullYear()}-${String(gridEnd.getMonth()+1).padStart(2,'0')}-${String(gridEnd.getDate()).padStart(2,'0')}`,days:[...counts].map(([date,count])=>({date,count}))};
    }
    const byDate=new Map((source.days||[]).map(day=>[day.date,Number(day.count)||0]));
    const start=new Date(source.start+'T00:00:00'),end=new Date(source.end+'T00:00:00'),weeks=[];
    let cursor=new Date(start);
    while(cursor<=end){
      const week=[];
      for(let i=0;i<7;i++){const key=`${cursor.getFullYear()}-${String(cursor.getMonth()+1).padStart(2,'0')}-${String(cursor.getDate()).padStart(2,'0')}`;week.push({date:key,count:byDate.get(key)||0,month:cursor.getMonth()});cursor.setDate(cursor.getDate()+1);}
      weeks.push(week);
    }
    const level=count=>count<=0?0:count===1?1:count<=3?2:count<=6?3:4;
    document.getElementById('calendar-total').textContent=Number(source.total)||0;
    element.innerHTML=weeks.map((week,weekIndex)=>`<div class="calendar-week">${week.map((day,dayIndex)=>`<i class="calendar-day level-${level(day.count)}" style="--i:${weekIndex*7+dayIndex}" title="${day.date} · ${day.count?day.count+' 次更新':'没有更新'}" aria-label="${day.date}，${day.count?day.count+' 次更新':'没有更新'}"></i>`).join('')}</div>`).join('');
    let lastMonth=-1;const labels=[];
    weeks.forEach((week,index)=>{const month=week[0].month;if(month!==lastMonth){labels.push(`<span style="grid-column:${index+1}">${month+1}月</span>`);lastMonth=month;}});
    months.innerHTML=labels.join('');
    const calendar=document.getElementById('account-calendar');
    if(calendar){calendar.classList.remove('is-loading');calendar.setAttribute('aria-busy','false');}
  }

  function renderAccountDashboard(works,serverCalendar,serverStats){
    renderCreationCalendar(works,serverCalendar);
    const categoryByAsset=new Map(catalogItems.map(item=>[item.asset,item.category||'未分类']));
    const totalWorks=serverStats?Number(serverStats.works)||0:works.length;
    let versions=0,placements=0,last=null;
    const used=new Set(),categories=new Map(),months=new Map();
    const now=new Date(),monthKeys=[];
    for(let i=5;i>=0;i--){
      const date=new Date(now.getFullYear(),now.getMonth()-i,1),key=`${date.getFullYear()}-${date.getMonth()}`;
      monthKeys.push({key,label:`${date.getMonth()+1}月`,count:0});
      months.set(key,0);
    }
    for(const work of works){
      const design=work.design||{};
      const objects=Array.isArray(design.objects)?design.objects:[];
      versions+=Number(work.versionCount||work.versions?.length||1);
      placements+=objects.length;
      for(const object of objects){
        const asset=object?.asset;
        if(!asset)continue;
        used.add(asset);
        const category=categoryByAsset.get(asset)||'未分类';
        categories.set(category,(categories.get(category)||0)+1);
      }
      const updated=work.updatedAt?new Date(work.updatedAt):null;
      if(updated&&!Number.isNaN(updated.getTime())){
        if(!last||updated>last)last=updated;
        const key=`${updated.getFullYear()}-${updated.getMonth()}`;
        if(months.has(key))months.set(key,months.get(key)+1);
      }
    }
    for(const month of monthKeys)month.count=months.get(month.key)||0;
    document.getElementById('stat-works').textContent=totalWorks;
    document.getElementById('stat-versions').textContent=serverStats?Number(serverStats.versions)||0:versions;
    document.getElementById('stat-assets').textContent=serverStats?Number(serverStats.assets)||0:used.size;
    document.getElementById('stat-placement').textContent=serverStats?Number(serverStats.placements)||0:placements;
    const categoryChart=document.getElementById('account-category-chart');
    const categoryEntries=serverStats?serverStats.categories.map(row=>[row.name,row.count]):[...categories.entries()].sort((a,b)=>b[1]-a[1]).slice(0,5),maxCategory=Math.max(1,...categoryEntries.map(([,value])=>value));
    categoryChart.innerHTML=categoryEntries.length?categoryEntries.map(([name,value])=>`<div class="account-bar"><span>${e(name)}</span><i style="width:${Math.max(8,value/maxCategory*100)}%"></i><b>${value}</b></div>`).join(''):'<p class="account-viz-empty">还没有纹样。</p>';
    const activity=document.getElementById('account-activity-chart');
    const activityMonths=serverStats?serverStats.months:monthKeys;
    const maxMonth=Math.max(1,...activityMonths.map(month=>month.count));
    activity.innerHTML=activityMonths.some(month=>month.count)?`<div class="account-activity-bars">${activityMonths.map(month=>`<div><b>${month.count||''}</b><i style="height:${Math.max(4,month.count/maxMonth*100)}%"></i><span>${month.label}</span></div>`).join('')}</div>`:'<p class="account-viz-empty">近半年还没有作品更新。</p>';
    const lastDate=serverStats&&serverStats.lastUpdated?new Date(serverStats.lastUpdated):last;
    document.getElementById('account-personal-note').textContent=lastDate?`最近一次创作：${lastDate.toLocaleDateString('zh-CN')}。`:'';
    const dashboard=document.querySelector('.account-dashboard');
    if(dashboard){dashboard.classList.remove('is-loading');dashboard.setAttribute('aria-busy','false');}
  }

  async function renderAccountWorks(){
    const grid=document.getElementById('account-work-grid');
    if(!grid)return;
    setLoading(grid,{compact:true,title:'正在读取作品…'});
    const local=listLocalWorks();
    let remote=[];
    try{remote=await listWorks();}catch(error){remote=[];}
    const localOnly=session.authenticated&&!remote.length&&local.length>0;
    const works=session.authenticated&&remote.length?remote:local;
    const visible=works.filter(work=>work&&work.design);
    scheduleAccountDashboard(visible);
    if(!visible.length){
      clearState(grid);
      grid.innerHTML=`<div class="account-work-empty"><div class="account-empty-hoop" aria-hidden="true"><span class="account-empty-icon"></span></div>${session.authenticated?'<p>还没有作品。</p>':''}<a class="btn secondary" href="${base}studio">开始创作</a></div>`;
      return;
    }
    clearState(grid);
    grid.innerHTML=visible.map(work=>`<a class="account-work" href="${base}works"><div class="account-work-picture"><img alt="${e(work.title||'我的作品')}" hidden data-account-preview="${e(work.id)}"><div class="field-help ui-loading ui-loading--inline" data-account-preview-note="${e(work.id)}"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">准备预览…</span></div></div><div class="account-work-body"><small>${e(new Date(work.updatedAt||Date.now()).toLocaleDateString('zh-CN'))} · V${Number(work.versionCount||work.versions?.length||1)}</small><h3>${e(work.title||'我的青绣创作')}</h3><p>${session.authenticated&&!localOnly?'已保存到账户':'本机草稿'}</p></div></a>`).join('');
    for(const work of visible){
      const image=grid.querySelector(`[data-account-preview="${CSS.escape(String(work.id))}"]`),note=grid.querySelector(`[data-account-preview-note="${CSS.escape(String(work.id))}"]`);
    if(!work.design.objects?.every(item=>isStudioAsset(item.asset))){if(note){note.classList.remove('ui-loading','ui-loading--inline');note.textContent='旧图案未核验';}continue;}
      try{const canvas=await composeCanvas(work.design,520);if(image.isConnected){image.src=canvas.toDataURL('image/webp',.86);image.hidden=false;if(note)note.hidden=true;}}
      catch{if(note){note.classList.remove('ui-loading','ui-loading--inline');note.textContent='预览暂不可用';}}
    }
  }

  try{
    const me=await api('auth/me');
    setUser(me.authenticated?me.user:null);
    if(me.authenticated)await loadProfile();
    if(me.authenticated)loadNotificationPreferences();
    settingsOpen.onclick=()=>{settingsDialog.showModal();document.body.classList.add('dialog-open');if(session.authenticated&&!notifyLoaded)loadNotificationPreferences();};
    await renderAccountWorks();
  }catch(error){
    setUser(null);
    result.textContent='账户服务暂不可用：'+(error.message||'请稍后重试');result.classList.add('is-error');
    const grid=document.getElementById('account-work-grid');
    if(grid)setError(grid,{title:'账户服务暂不可用',detail:error.message||'请稍后重试。',retry:()=>location.reload()});
    const dashboard=document.querySelector('.account-dashboard');
    if(dashboard){dashboard.classList.remove('is-loading');dashboard.setAttribute('aria-busy','false');}
  }

  toggle.onclick=()=>{const show=password.type==='password';password.type=show?'text':'password';toggle.textContent=show?'隐藏':'显示';toggle.setAttribute('aria-label',show?'隐藏密码':'显示密码');toggle.setAttribute('aria-pressed',String(show));};

  form.onsubmit=async event=>{
    event.preventDefault();
    const action=authMode;
    const account=username.value.trim(),secret=password.value;
    const confirmation=confirm?confirm.value:'';
    if(!account||!secret){result.textContent='请填写用户名和密码。';result.classList.add('is-error');return;}
    if(action==='register'&&secret!==confirmation){result.textContent='两次输入的密码不一致。';result.classList.add('is-error');confirm?.focus();return;}
    result.textContent='';result.classList.remove('is-error');
    setBusy(submit,true,action==='register'?'正在创建账户…':'正在登录…');
    [username,password,confirm,display,toggle,modeSwitch].forEach(control=>{if(control)control.disabled=true;});
    try{
      const payload={username:account,password:secret,displayName:display.value.trim()};
      if(action==='register')payload.confirmPassword=confirmation;
      await api(`auth/${action}`,{method:'POST',body:JSON.stringify(payload)});
      password.value='';password.type='password';if(confirm)confirm.value='';toggle.textContent='显示';toggle.setAttribute('aria-pressed','false');
      dialog.close();
      // Reload after authentication so the server-rendered header, CSRF token and
      // account panels all switch from guest to signed-in as one consistent state.
      sessionStorage.setItem('qingxiu:account-flash',action==='register'?'注册成功，欢迎加入青绣知作！':'已登录');
      location.reload();
    }catch(error){
      setBusy(submit,false);
      [username,password,confirm,display,toggle,modeSwitch].forEach(control=>{if(control)control.disabled=false;});
      result.textContent=authMessages[error.code]||error.message||'账户操作失败，请重试。';result.classList.add('is-error');
    }
  };

  logout.onclick=async()=>{
    if(logout.disabled)return;
    setBusy(logout,true,'正在退出…');
    try{await api('auth/logout',{method:'POST'});location.reload();}
    catch(error){result.textContent=authMessages[error.code]||error.message||'退出失败，请重试。';result.classList.add('is-error');setBusy(logout,false);}
  };

  dialog.addEventListener('close',()=>{setBusy(submit,false);[username,password,confirm,display,toggle,modeSwitch].forEach(control=>{if(control)control.disabled=false;});password.value='';password.type='password';if(confirm){confirm.value='';confirm.required=false;}toggle.textContent='显示';toggle.setAttribute('aria-pressed','false');setAuthMode('login');});
  markReady();
}
