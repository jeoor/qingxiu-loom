import {api,toast} from './api.js?v=20261220a';
import {setBusy} from './ui-state.js?v=20261220b';

export function mountAdmin(){
  document.addEventListener('click',async event=>{
    const comment=event.target.closest('[data-admin-comment]');
    if(comment){
      if(!confirm('删除这条评论？'))return;
      setBusy(comment,true);
      try{await api(`admin/comments/${encodeURIComponent(comment.dataset.adminComment)}/delete`,{method:'POST'});comment.closest('tr')?.remove();toast('评论已删除');}
      catch(error){toast(error.message||'删除失败');setBusy(comment,false);}
      return;
    }
    const work=event.target.closest('[data-admin-work]');
    if(work){
      if(!confirm('将这件作品从公共展厅下架？'))return;
      setBusy(work,true);
      try{await api(`admin/works/${encodeURIComponent(work.dataset.adminWork)}/unpublish`,{method:'POST'});work.closest('tr')?.remove();toast('作品已下架');}
      catch(error){toast(error.message||'下架失败');setBusy(work,false);}
      return;
    }
    const user=event.target.closest('[data-admin-user]');
    if(user){
      const next=user.dataset.status;
      if(!confirm(next==='DISABLED'?'停用这个账户？':'恢复这个账户？'))return;
      setBusy(user,true);
      try{await api(`admin/users/${encodeURIComponent(user.dataset.adminUser)}/status`,{method:'POST',body:JSON.stringify({status:next})});location.reload();}
      catch(error){toast(error.message||'操作失败');setBusy(user,false);}
    }
  });
}
