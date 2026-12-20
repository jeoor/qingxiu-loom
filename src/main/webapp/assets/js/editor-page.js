import {api,base,escapeHtml as e,toast,download,session} from './api.js?v=20261220a';
import {loadMediaManifest,isStudioAsset,composeCanvas,composeExportCanvas,withSourceReferences,attributionText} from './raster-assets.js?v=20261220a';
import {getDraft,saveDraft,freshDesign,listWorks,listLocalWorks,importLocalWorks,saveWork,openWork,restoreVersion,prepareDraftContext,deleteWork} from './work-store.js?v=20261220a';
import {registerPageActions} from './site-commands.js?v=20261220a';
import {setError,clearState,setBusy} from './ui-state.js?v=20261220b';

function canvasLoadingText(text){
  const line=document.querySelector('#studio-canvas.is-loading [data-canvas-loading-text]');
  if(line)line.textContent=text;
}

function canvasLoadingFailed(text){
  const host=document.querySelector('#studio-canvas.is-loading');
  if(!host)return;
  host.classList.add('is-error');
  host.removeAttribute('aria-busy');
  host.querySelector('.canvas-preparing')?.classList.add('ui-loading--error');
  const line=host.querySelector('[data-canvas-loading-text]');
  if(line)line.textContent=text;
  const hint=host.querySelector('.canvas-preparing small');
  if(hint)hint.textContent='请刷新页面重试；已保存草稿不会丢失';
}

export async function mountEditorPage(page){
  try{
    const isStudio=page==='studio';
    // Start independent work early so the loading stage can move to the canvas sooner.
    const workbench=isStudio?api('workbench'):null;
    const studioModule=isStudio?import('./studio.js?v=20261220d'):null;
    if(isStudio)canvasLoadingText('正在加载工坊素材…');
    await loadMediaManifest();
    if(isStudio)canvasLoadingText('正在读取草稿…');
    await prepareDraftContext();
    if(page==='works'){await renderWorks();return;}
    canvasLoadingText('正在生成画布…');
    const [{renderStudio},data]=await Promise.all([studioModule,workbench]);
    const query=new URL(location.href).searchParams;
    let design=query.has('new')?freshDesign():getDraft();
    const cleanup=renderStudio({root:document.querySelector('main'),patterns:data.items.filter(item=>isStudioAsset(item.asset)),getDesign:()=>design,
      onChange(next){design=next;try{saveDraft(next);}catch{toast('草稿保存失败，请稍后重试');}},
      async onSave(options){
        try{saveDraft(design);}catch{toast('本地草稿暂存失败，请先导出设计文件');return false;}
        try{const result=await saveWork(withSourceReferences(design),options);design=result.design;const where=result.storage==='REMOTE'?'已同步到账户':'已保存';toast(`${where} · V${result.count}`+(result.draftSaved?'':'；草稿备份失败'));return true;}
        catch(error){try{saveDraft(design);}catch{}toast(error.message||'保存失败，草稿已留在本地');return false;}
      },
      async onExport(){try{const canvas=await composeExportCanvas(design,1200),blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/png'));if(!blob)throw new Error('图像生成失败');download(blob,'青绣知作-共创作品.png');const credits=attributionText(design);if(credits)download(new Blob([credits],{type:'text/plain;charset=utf-8'}),'青绣知作-共创作品-署名与许可.txt');toast(credits?'PNG 与署名文本已导出，请一起分发':'PNG 已导出');return true;}catch(error){toast(error.message);return false;}},
      onExportJson(){download(new Blob([JSON.stringify(withSourceReferences(design),null,2)],{type:'application/json'}),'青绣知作-设计参数.json');toast('设计文件已导出');}
    });
    const asset=query.get('motif');
    if(asset){const button=[...document.querySelectorAll('[data-add-asset]')].find(item=>item.dataset.addAsset===asset);if(button)button.click();else toast('所选素材尚未通过核验或已不再可用');}
    if(query.has('new')||query.has('motif'))history.replaceState(null,'',base+'studio');
    window.addEventListener('pagehide',cleanup,{once:true});
  }catch(error){
    if(page==='studio')canvasLoadingFailed('画布加载失败');
    throw error;
  }
}

let worksSnapshot=[];

function readableWorksError(error,fallback){
  const message=typeof error?.message==='string'?error.message.trim():'';
  if(!message||/^(failed to fetch|networkerror|load failed)$/i.test(message))return new Error(fallback);
  return error instanceof Error?error:new Error(message);
}

async function findWorkForAction(workId){
  const id=String(workId??'').trim();
  if(!id)throw new Error('缺少作品编号');
  let work=worksSnapshot.find(item=>String(item.id)===id);
  if(!work){
    try{worksSnapshot=await listWorks();}catch{/* keep the previous snapshot */}
    work=worksSnapshot.find(item=>String(item.id)===id);
  }
  if(!work)throw new Error('没有找到这件作品，请刷新页面后重试');
  return work;
}

function registerWorksActions(){
  registerPageActions('works',{
    'works.publish':async action=>{
      const work=await findWorkForAction(action?.workId);
      if(!/^\d{1,18}$/.test(String(work.id)))throw new Error('这件作品还没有同步到账户，请先在工坊保存版本后再发布');
      const description=action?.description!==undefined&&action.description!==null?String(action.description):String(work.description||'');
      try{
        await api(`works/${encodeURIComponent(work.id)}/publish`,{method:'POST',body:JSON.stringify({published:true,description})});
      }catch(error){throw readableWorksError(error,'发布作品失败，请稍后重试');}
      await renderWorks();
      toast('已发表到共创展厅');
    },
    'works.unpublish':async action=>{
      const work=await findWorkForAction(action?.workId);
      if(!/^\d{1,18}$/.test(String(work.id)))throw new Error('这件作品还没有同步到账户，无法撤回发表');
      try{
        // WorkServlet.publish always writes description; send the current one so unpublishing keeps it.
        const description=typeof work.description==='string'?work.description:'';
        await api(`works/${encodeURIComponent(work.id)}/publish`,{method:'POST',body:JSON.stringify({published:false,description})});
      }catch(error){throw readableWorksError(error,'撤回发表失败，请稍后重试');}
      await renderWorks();
      toast('已从共创展厅撤回');
    },
    'works.delete':async action=>{
      const work=await findWorkForAction(action?.workId);
      try{await deleteWork(work.id);}
      catch(error){throw readableWorksError(error,'删除作品失败，请稍后重试');}
      await renderWorks();
      toast('作品已删除');
    },
    'works.restore_version':async action=>{
      const work=await findWorkForAction(action?.workId);
      const versionId=String(action?.versionId??'').trim();
      if(!versionId)throw new Error('缺少要恢复的版本编号');
      const expectedRevision=Number(work.revision??work.versions?.length??0);
      let count;
      try{count=await restoreVersion(work.id,versionId,expectedRevision);}
      catch(error){throw readableWorksError(error,'恢复版本失败，请稍后重试');}
      await renderWorks();
      toast(`已恢复为 V${count}，原历史保留`);
    }
  });
}

async function renderWorks(){
  const root=document.querySelector('#works-list'),notice=document.querySelector('#works-notice');
  if(!root)return;
  registerWorksActions();
  let works=[];
  try{works=await listWorks();worksSnapshot=works;}
  catch(error){worksSnapshot=[];setError(root,{title:'作品暂时无法载入',detail:error.message||'请检查网络和登录状态后重试。',retry:()=>renderWorks()});return;}
  if(session.authenticated){
    const local=listLocalWorks();
    notice.innerHTML=local.length?`<button class="text-link" id="import-local-works" type="button">导入已有作品（${local.length}）</button>`:'';
  }else{
    notice.textContent='';
  }
  const importButton=document.querySelector('#import-local-works');
  if(importButton)importButton.onclick=async()=>{
    setBusy(importButton,true,'正在导入…');
    try{const result=await importLocalWorks();await renderWorks();toast(`已导入 ${result.imported} 件已有作品${result.failed?`，${result.failed} 件失败`:''}`);}
    catch(error){setBusy(importButton,false);toast(error.message||'导入失败，请重试');}
  };
  if(!works.length){
    clearState(root);
    root.innerHTML=`<div class="empty-state large"><h2>${session.authenticated?'还没有云端作品。':'你的创作，从这里积累。'}</h2><p>打开工坊，选择图案，保存第一份版本。</p><a class="btn secondary" href="${base}studio">打开共创工坊</a></div>`;
    return;
  }
  clearState(root);
  root.innerHTML=`<div class="pattern-grid works-grid">${works.map(work=>`<article class="work-card" data-work-id="${e(work.id)}" data-work-title="${e(work.title||'我的青绣创作')}"><div class="work-preview"><img data-preview="${e(work.id)}" alt="作品平面预览" hidden><div data-preview-note="${e(work.id)}" class="work-blocked-preview ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在准备预览…</span></div></div><div class="work-body"><small>${e(new Date(work.updatedAt).toLocaleString('zh-CN'))} · ${Number(work.versionCount||work.versions?.length||0)} 个版本 · ${Number(work.likeCount)||0} 赞 · ${Number(work.commentCount)||0} 评论</small><h2>${e(work.title)}</h2><div class="work-actions"><button class="btn secondary" data-open-work="${e(work.id)}">继续编辑</button><button class="text-link" data-history="${e(work.id)}" aria-expanded="false">版本历史</button><button class="text-link" data-export-work="${e(work.id)}">导出设计文件</button><button class="text-link" data-publish="${e(work.id)}">${work.visibility==='PUBLIC'?'撤回发表':'发表到共创展厅'}</button><button class="text-link danger" data-delete-work="${e(work.id)}">删除作品</button></div>${Array.isArray(work.likedBy)&&work.likedBy.length?`<p class="work-liked-by">${work.likedBy.map(name=>e(name)).join('、')} 赞了此作品</p>`:''}<div class="version-list" id="history-${e(work.id)}" hidden>${(work.versions||[]).map((version,index)=>`<div><span>V${e(version.versionNo??index+1)} · ${e(new Date(version.date).toLocaleString('zh-CN'))}</span><button data-restore-work="${e(work.id)}" data-version="${e(version.id)}">恢复此版</button></div>`).join('')}</div></div></article>`).join('')}</div>`;
  for(const work of works){
    const image=[...root.querySelectorAll('[data-preview]')].find(item=>item.dataset.preview===work.id),note=[...root.querySelectorAll('[data-preview-note]')].find(item=>item.dataset.previewNote===work.id);
    if(!work.design||!Array.isArray(work.design.objects)||work.design.objects.some(item=>!isStudioAsset(item.asset))){note.textContent='旧图案未核验，保留参数并暂停图像展示';continue;}
    composeCanvas(work.design,600).then(canvas=>{if(image.isConnected){image.src=canvas.toDataURL('image/webp',.9);image.hidden=false;note.hidden=true;}}).catch(()=>{note.textContent='预览暂不可用，可继续编辑或导出参数';});
  }
  const publishForm=document.getElementById('publish-form'),publishDialog=document.getElementById('publish-dialog');
  if(publishForm&&publishDialog){
    publishForm.onsubmit=async event=>{
      event.preventDefault();
      const state=document.getElementById('publish-state'),submit=publishForm.querySelector('button[type=submit]');
      const work=works.find(item=>item.id===publishDialog.dataset.workId);
      if(!work){state.textContent='作品已失效，请刷新后重试。';return;}
      if(!/^\d+$/.test(String(work.id))){state.textContent='这件作品还没有同步到账户，请先在工坊保存版本，再发表到共创展厅。';return;}
      if(!/^\d{1,18}$/.test(String(work.id||''))){toast('请先保存到账户，再发表到共创展厅');return;}
      const published=publishDialog.dataset.published!=='true';
      setBusy(submit,true,published?'正在发表…':'正在撤回…');state.textContent='';
      try{
        await api(`works/${encodeURIComponent(work.id)}/publish`,{method:'POST',body:JSON.stringify({published,description:document.getElementById('publish-description').value})});
        setBusy(submit,false);
        publishDialog.close();toast(published?'已发表到共创展厅':'已从共创展厅撤回');await renderWorks();
      }catch(error){state.textContent=error.message||'操作失败，请重试。';setBusy(submit,false);}
    };
  }
  root.onclick=async event=>{
    const button=event.target.closest('button');if(!button)return;
    try{
      if(button.dataset.publish){
        const work=works.find(item=>item.id===button.dataset.publish),dialog=document.getElementById('publish-dialog');
        if(!work||!dialog)return;
        const published=work.visibility==='PUBLIC';
        dialog.dataset.workId=work.id;dialog.dataset.published=String(published);
        dialog.querySelector('.detail-header span').textContent=published?'撤回发表':'发表作品';
        dialog.querySelector('.detail-header h2').textContent=published?'从共创展厅撤回':'把作品放进共创展厅';
        document.getElementById('publish-description').value=work.description||'';
        const submit=dialog.querySelector('#publish-form button[type=submit]');
        submit.textContent=published?'确认撤回':'发表到共创展厅';
        dialog.showModal();document.body.classList.add('dialog-open');
      }
      if(button.dataset.openWork){setBusy(button,true,'正在打开…');await openWork(button.dataset.openWork);location.href=base+'studio';}
      if(button.dataset.history){const region=document.getElementById('history-'+button.dataset.history);region.hidden=!region.hidden;button.setAttribute('aria-expanded',String(!region.hidden));}
      if(button.dataset.restoreWork){setBusy(button,true,'恢复中…');const work=works.find(item=>item.id===button.dataset.restoreWork);const count=await restoreVersion(button.dataset.restoreWork,button.dataset.version,Number(work.revision??work.versions?.length??0));await renderWorks();toast(`已恢复为 V${count}，原历史保留`);}
      if(button.dataset.exportWork){const work=works.find(item=>item.id===button.dataset.exportWork);download(new Blob([JSON.stringify(work.design,null,2)],{type:'application/json'}),'青绣知作-设计参数.json');}
      if(button.dataset.deleteWork){
        const work=works.find(item=>item.id===button.dataset.deleteWork);if(!work)return;
        if(!confirm(`确定删除作品「${work.title}」吗？删除后，它的全部版本、点赞、评论和通知都会移除，且无法恢复。`))return;
        setBusy(button,true,'删除中…');
        await deleteWork(work.id);
        await renderWorks();
        toast('作品已删除');
      }
    }catch(error){setBusy(button,false);toast(error.message||'保存失败，请稍后重试');}
  };
}






