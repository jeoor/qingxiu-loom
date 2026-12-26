import {api} from './api.js?v=20261220a';
import {setBusy} from './ui-state.js?v=20261220b';
import {DialogOverlay} from './overlay-panel.js?v=20261226c';

const messages={
  USERNAME_TAKEN:'这个用户名已被使用，请换一个。',
  INVALID_CREDENTIALS:'用户名或密码不正确。',
  RATE_LIMITED:'尝试次数过多，请 10 分钟后再试。',
  INVALID_USERNAME:'用户名需为 3–64 位字母、数字或邮箱字符。',
  INVALID_PASSWORD:'密码需为 8–72 字节。',
  INVALID_DISPLAY_NAME:'昵称需为 1–30 个字符。',
  AUTH_UNAVAILABLE:'账户数据库暂不可用，请稍后重试。',
  PASSWORD_MISMATCH:'两次输入的密码不一致。',
  INVALID_INPUT:'请求内容无效，请刷新后重试。'
};

function closeMobileMenu(){
  document.body.classList.remove('nav-open');
  document.getElementById('site-header')?.classList.remove('menu-open');
  document.querySelector('.menu-toggle')?.setAttribute('aria-expanded','false');
}

/**
 * Opens the account dialog from header/mobile-menu triggers. On /account the
 * existing account script owns the form; elsewhere an identical server-rendered
 * dialog is included globally so there is no extra click or page round-trip.
 */
export function mountAuthDialog(){
  const page=document.body.dataset.page||'';
  const dialog=document.getElementById('account-dialog');
  if(!dialog)return;
  const panel=new DialogOverlay(dialog,{initialFocus:'#account-username'});
  let authMode='login';

  document.addEventListener('click',event=>{
    const trigger=event.target.closest('[data-auth-open="true"]');
    if(!trigger)return;
    event.preventDefault();
    closeMobileMenu();
    if(page!=='account'){
      const form=document.getElementById('account-form');
      const username=document.getElementById('account-username'),password=document.getElementById('account-password');
      const display=document.getElementById('account-display'),submit=document.getElementById('account-submit');
      const confirmField=document.getElementById('account-confirm-field'),confirm=document.getElementById('account-confirm-password');
      if(submit&&submit.dataset.action!==authMode){
        authMode='login';
        const title=document.getElementById('account-dialog-title'),field=document.getElementById('account-display-field'),mode=document.getElementById('account-mode-switch');
        if(title)title.textContent='登录账户';
        if(field)field.hidden=true;
        if(confirmField)confirmField.hidden=true;
        if(confirm){confirm.value='';confirm.required=false;}
        if(submit){submit.textContent='登录';submit.dataset.action='login';}
        if(mode)mode.textContent='没有账号？点击注册';
        if(password)password.autocomplete='current-password';
        const result=document.getElementById('account-result');if(result){result.textContent='';result.classList.remove('is-error');}
      }
      panel.open(trigger);
      requestAnimationFrame(()=>username?.focus());
      return;
    }
    panel.open(trigger);
    requestAnimationFrame(()=>dialog.querySelector('#account-username')?.focus());
  });

  if(page==='account')return;
  const form=document.getElementById('account-form');
  if(!form||form.dataset.globalAuthBound==='true')return;
  form.dataset.globalAuthBound='true';
  const title=document.getElementById('account-dialog-title');
  const displayField=document.getElementById('account-display-field');
  const username=document.getElementById('account-username');
  const password=document.getElementById('account-password');
  const confirmField=document.getElementById('account-confirm-field');
  const confirm=document.getElementById('account-confirm-password');
  const display=document.getElementById('account-display');
  const result=document.getElementById('account-result');
  const submit=document.getElementById('account-submit');
  const modeSwitch=document.getElementById('account-mode-switch');
  const toggle=document.getElementById('toggle-password');
  const setMode=mode=>{
    authMode=mode==='register'?'register':'login';
    const registering=authMode==='register';
    title.textContent=registering?'创建账户':'登录账户';
    displayField.hidden=!registering;
    if(confirmField)confirmField.hidden=!registering;
    if(confirm){confirm.required=registering;confirm.value='';}
    submit.textContent=registering?'注册':'登录';
    submit.dataset.action=authMode;
    modeSwitch.textContent=registering?'已有账号？返回登录':'没有账号？点击注册';
    password.autocomplete=registering?'new-password':'current-password';
    result.textContent='';result.classList.remove('is-error');
  };
  modeSwitch.onclick=()=>setMode(authMode==='login'?'register':'login');
  toggle.onclick=()=>{
    const show=password.type==='password';
    password.type=show?'text':'password';
    toggle.textContent=show?'隐藏':'显示';
    toggle.setAttribute('aria-label',show?'隐藏密码':'显示密码');
    toggle.setAttribute('aria-pressed',String(show));
  };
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
      password.value='';password.type='password';
      if(confirm)confirm.value='';
      toggle.textContent='显示';toggle.setAttribute('aria-pressed','false');
      dialog.close();
      sessionStorage.setItem('qingxiu:account-flash',action==='register'?'注册成功，欢迎加入青绣知作！':'已登录');
      location.reload();
    }catch(error){
      setBusy(submit,false);
      [username,password,confirm,display,toggle,modeSwitch].forEach(control=>{if(control)control.disabled=false;});
      result.textContent=messages[error.code]||error.message||'账户操作失败，请重试。';result.classList.add('is-error');
    }
  };
  dialog.addEventListener('close',()=>{
    setBusy(submit,false);
    [username,password,confirm,display,toggle,modeSwitch].forEach(control=>{if(control)control.disabled=false;});
    password.value='';password.type='password';
    if(confirm){confirm.value='';confirm.required=false;}
    toggle.textContent='显示';toggle.setAttribute('aria-pressed','false');
    setMode('login');
  });
}

mountAuthDialog();
