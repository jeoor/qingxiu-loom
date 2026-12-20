import {newId} from './ids.js';
import {api,readLocal,writeLocal,session} from './api.js?v=20261220a';

function draftKey(){
  let id=sessionStorage.getItem('qingxiu:tab-draft-id');
  if(!id){id=newId();sessionStorage.setItem('qingxiu:tab-draft-id',id);}
  return 'draft:'+id;
}
function conflict(){const error=new Error('作品已在其他标签页或设备更新。当前草稿保留，请另存副本或重新打开最新版本。');error.code='REVISION_CONFLICT';return error;}
function exclusiveWrite(action){
  if(!navigator.locks)throw new Error('暂时无法保存，请稍后重试。');
  return navigator.locks.request('qingxiu:works-write',{mode:'exclusive'},action);
}
export async function prepareDraftContext(){
  if(!navigator.locks)return;
  const previous=draftKey(),snapshot=readLocal(previous,readLocal('draft',freshDesign()));
  for(let attempt=0;attempt<2;attempt++){
    const key=draftKey();
    const acquired=await new Promise((resolve,reject)=>{
      navigator.locks.request('qingxiu:'+key,{ifAvailable:true},async lock=>{
        if(!lock){resolve(false);return;}
        let release;const lifetime=new Promise(done=>release=done);
        window.addEventListener('pagehide',release,{once:true});resolve(true);await lifetime;
      }).catch(reject);
    });
    if(acquired)return;
    sessionStorage.setItem('qingxiu:tab-draft-id',newId());writeLocal(draftKey(),snapshot);
  }
  throw new Error('无法创建独立标签页草稿，请导出设计后重新打开工坊');
}
export function freshDesign(){const preferences=readLocal('preferences',{});return {schemaVersion:3,title:'我的青绣创作',canvas:{width:600,height:600,background:/^#[0-9a-f]{6}$/i.test(preferences.cloth)?preferences.cloth:'#182E43'},objects:[]};}
export function getDraft(){return readLocal(draftKey(),readLocal('draft',freshDesign()));}
export function saveDraft(design){writeLocal(draftKey(),design);writeLocal('draft',design);}
export function listLocalWorks(){const works=readLocal('works',[]);return Array.isArray(works)?works:[];}

function localSaveWork(design,{copy=false}={}){
  const key=draftKey();
  return exclusiveWrite(()=>{
    const works=listLocalWorks(),next=structuredClone(design);
    if(copy){delete next.workId;delete next.revision;next.title=String(next.title||'我的青绣创作').slice(0,55)+' · 副本';}
    let work=works.find(item=>item.id===next.workId);
    if(next.workId&&!work)throw conflict();
    const currentRevision=work?(work.revision??work.versions.length):0;
    if(work&&next.revision!==currentRevision)throw conflict();
    if(!work){work={id:newId(),versions:[]};works.unshift(work);}
    next.workId=work.id;next.revision=currentRevision+1;
    work.revision=next.revision;work.title=String(next.title||'我的青绣创作').slice(0,60);work.updatedAt=new Date().toISOString();work.design=next;
    work.versions.push({id:newId(),date:work.updatedAt,design:structuredClone(next)});
    writeLocal('works',works);
    let draftSaved=true;
    try{writeLocal(key,next);writeLocal('draft',next);}catch{draftSaved=false;}
    return {design:next,count:work.versions.length,draftSaved,storage:'LOCAL'};
  });
}

function localOpenWork(id){
  const work=listLocalWorks().find(item=>item.id===id);if(!work)throw new Error('作品不存在或已被移除');
  saveDraft({...work.design,workId:work.id,revision:work.revision??work.versions.length});
}

function localRestoreVersion(workId,versionId,expectedRevision){
  return exclusiveWrite(()=>{
    const works=listLocalWorks(),work=works.find(item=>item.id===workId),version=work?.versions.find(item=>item.id===versionId);
    if(!version)throw new Error('找不到该历史版本');
    const revision=work.revision??work.versions.length;
    if(revision!==expectedRevision)throw conflict();
    work.design=structuredClone(version.design);work.design.workId=work.id;work.design.revision=revision+1;
    work.revision=revision+1;work.title=work.design.title||work.title;work.updatedAt=new Date().toISOString();
    work.versions.push({id:newId(),date:work.updatedAt,restoredFrom:version.id,design:structuredClone(work.design)});
    writeLocal('works',works);return work.versions.length;
  });
}

function remoteError(error){
  if(error?.code==='REVISION_CONFLICT'){
    const current=error.currentRevision?` 当前 revision=${error.currentRevision}`:'';
    const next=new Error(`作品已在其他地方更新。${current} 当前草稿保留，请另存副本或重新打开最新版本。`);
    next.code='REVISION_CONFLICT';return next;
  }
  return error;
}

export async function listWorks(){
  if(!session.authenticated)return [];
  try{
    const data=await api('works');
    return Array.isArray(data.items)?data.items:[];
  }catch(error){throw remoteError(error);}
}

export async function saveWork(design,{copy=false}={}){
  if(!session.authenticated){
    const error=new Error('登录后才能保存作品');
    error.code='AUTH_REQUIRED';
    throw error;
  }
  const payload=structuredClone(design);
  if(copy){delete payload.workId;delete payload.revision;payload.title=String(payload.title||'我的青绣创作').slice(0,55)+' · 副本';}
  const remoteId=/^\d{1,18}$/.test(String(payload.workId||''))?String(payload.workId):'';
  if(remoteId&&!Number.isInteger(Number(payload.revision)))throw conflict();
  if(!remoteId){delete payload.workId;delete payload.revision;}
  const body={title:payload.title,design:payload};
  if(remoteId)body.expectedRevision=payload.revision;
  try{
    let data;
    try{
      data=remoteId
        ?await api(`works/${encodeURIComponent(remoteId)}`,{method:'PUT',body:JSON.stringify(body)})
        :await api('works',{method:'POST',body:JSON.stringify(body)});
    }catch(error){
      // A local draft may still point at a deleted server work, or a work from another session.
      if(!remoteId||error.status!==404)throw error;
      delete payload.workId;delete payload.revision;
      data=await api('works',{method:'POST',body:JSON.stringify({title:payload.title,design:payload})});
    }
    const next={...data.design,workId:String(data.id),revision:data.revision,title:data.title};
    let draftSaved=true;
    try{saveDraft(next);}catch{draftSaved=false;}
    return {design:next,count:data.versionCount,draftSaved,storage:'REMOTE'};
  }catch(error){throw remoteError(error);}
}

export async function openWork(id){
  if(!/^\d{1,18}$/.test(String(id||''))){
    localOpenWork(id);return;
  }
  if(!session.authenticated){
    const error=new Error('登录后才能打开作品');
    error.code='AUTH_REQUIRED';
    throw error;
  }
  try{
    const data=await api(`works/${encodeURIComponent(id)}`);
    saveDraft({...data.design,workId:String(data.id),revision:data.revision});
  }catch(error){throw remoteError(error);}
}

export async function restoreVersion(workId,versionId,expectedRevision){
  if(!/^\d{1,18}$/.test(String(workId||'')))return localRestoreVersion(workId,versionId,expectedRevision);
  if(!session.authenticated){
    const error=new Error('登录后才能恢复版本');
    error.code='AUTH_REQUIRED';
    throw error;
  }
  try{
    const data=await api(`works/${encodeURIComponent(workId)}/restore`,{method:'POST',body:JSON.stringify({versionId,expectedRevision})});
    saveDraft({...data.design,workId:String(data.id),revision:data.revision});
    return data.versionCount;
  }catch(error){throw remoteError(error);}
}

export async function deleteWork(id){
  const workId=String(id||'');
  if(/^\d{1,18}$/.test(workId)){
    if(!session.authenticated){
      const error=new Error('登录后才能删除作品');error.code='AUTH_REQUIRED';throw error;
    }
    await api(`works/${encodeURIComponent(workId)}`,{method:'DELETE'});
    return 'REMOTE';
  }
  return exclusiveWrite(()=>{
    const works=listLocalWorks();
    if(!works.some(item=>item.id===workId))throw new Error('作品不存在或已被删除');
    writeLocal('works',works.filter(item=>item.id!==workId));
    return 'LOCAL';
  });
}

export async function importLocalWorks(){
  if(!session.authenticated)throw new Error('请先登录再导入作品');
  const works=listLocalWorks();
  if(!works.length)return {imported:0,failed:0};
  const remaining=[];let imported=0;
  for(const work of works){
    try{
      const design=structuredClone(work.design);
      delete design.workId;delete design.revision;
      await api('works',{method:'POST',body:JSON.stringify({title:work.title||design.title,design})});
      imported++;
    }catch{remaining.push(work);}
  }
  writeLocal('works',remaining);
  return {imported,failed:remaining.length};
}



