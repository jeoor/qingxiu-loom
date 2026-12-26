import {api,base,download,escapeHtml as e,session,toast} from './api.js?v=20261220a';
import {loadMediaManifest,composeCanvas,composeExportCanvas,withSourceReferences,attributionText,isStudioAsset} from './raster-assets.js?v=20261220c';
import {registerPageActions} from './site-commands.js?v=20261220b';
import {setLoading,setError,clearState,setBusy} from './ui-state.js?v=20261220b';
import {DialogOverlay} from './overlay-panel.js?v=20261226c';

export async function mountCommunity(){
  const manifestPromise=loadMediaManifest().catch(()=>null);
  const dialog=document.getElementById('community-comments-dialog');
  const panel=dialog?new DialogOverlay(dialog,{initialFocus:'#community-comment-body'}):null;
  const list=document.getElementById('community-comments-list');
  const form=document.getElementById('community-comment-form');
  const body=document.getElementById('community-comment-body');
  const grid=document.querySelector('.community-grid');
  const detailPreview=document.getElementById('community-detail-preview');
  const detailTitle=document.getElementById('community-detail-title');
  const detailAuthor=document.getElementById('community-detail-author');
  const aiDraft=document.getElementById('community-ai-draft');
  const aiReplyButton=document.getElementById('community-ai-reply');
  let commentsFor=null,commentsOwner=null,replyTo=null;
  let aiDraftToken=0,aiDraftTimer=null,aiDraftRunId=null,aiDraftText='';
  const icon=name=>`<svg class="icon" aria-hidden="true"><use href="#icon-${name}"></use></svg>`;
  const cards=[...document.querySelectorAll('.community-card')];

  for(const card of cards){
    let design;
    try{design=JSON.parse(card.dataset.communityDesign);}catch{design=null;}
    card._design=design;
    const preview=card.querySelector('[data-community-preview]');
    if(!preview)continue;
    if(!design||!Array.isArray(design.objects)){preview.classList.remove('is-loading');setError(preview,{title:'作品参数暂不可用',detail:''});continue;}
    const width=Number(design.canvas?.width)||1200;
    const height=Number(design.canvas?.height)||1000;
    preview.style.setProperty('--community-ratio',String(Math.min(1.45,Math.max(.78,width/height))));
  }

  async function paintPreviews(){
    const manifest=await manifestPromise;
    await Promise.all(cards.map(async card=>{
      const design=card._design;
      const preview=card.querySelector('[data-community-preview]');
      if(!preview||!design||!Array.isArray(design.objects))return;
      const fail=message=>{preview.classList.remove('is-loading');setError(preview,{title:message,detail:''});};
      if(!manifest){fail('作品预览暂不可用。');return;}
  if(design.objects.some(item=>!isStudioAsset(item.asset))){fail('旧图案未核验，暂时无法显影。');return;}
      try{
        const canvas=await composeCanvas(design,620);
        if(preview.isConnected){preview.innerHTML='';clearState(preview);preview.append(canvas);}
        card._previewCanvas=canvas;
        if(commentsFor===card.dataset.workId&&dialog?.open)updateDetailPreview(canvas);
        preview.classList.remove('is-loading');
      }catch{fail('作品预览暂不可用。');}
    }));
  }

  function layoutMasonry(){
    if(!grid)return;
    if(window.matchMedia('(max-width:800px)').matches){cards.forEach(card=>card.style.gridRowEnd='');return;}
    cards.filter(card=>!card.hidden).forEach(card=>card.style.gridRowEnd='auto');
    requestAnimationFrame(()=>{
      cards.filter(card=>!card.hidden).forEach(card=>{
        const height=card.getBoundingClientRect().height+26;
        card.style.gridRowEnd=`span ${Math.max(1,Math.ceil(height/8))}`;
      });
    });
  }

  function applyFilter(filter){
    const ordered=[...cards];
    if(filter==='new')ordered.sort((a,b)=>String(b.dataset.publishedAt||'').localeCompare(String(a.dataset.publishedAt||'')));
    if(filter==='hot')ordered.sort((a,b)=>Number(b.dataset.likeCount||0)-Number(a.dataset.likeCount||0));
    if(filter==='talk')ordered.sort((a,b)=>Number(b.dataset.commentCount||0)-Number(a.dataset.commentCount||0));
    ordered.forEach(card=>{
      card.hidden=filter==='talk'&&Number(card.dataset.commentCount||0)===0;
      card.style.gridRowEnd='auto';
      grid?.append(card);
    });
    document.querySelectorAll('[data-community-filter]').forEach(button=>{
      const active=button.dataset.communityFilter===filter;
      button.classList.toggle('active',active);
      button.setAttribute('aria-pressed',String(active));
    });
    grid?.setAttribute('data-count',String(cards.filter(card=>!card.hidden).length));
    layoutMasonry();
  }

  async function openComments(workId,title,targetCommentId){
    closeAiDraft();
    commentsFor=workId;
    const card=document.querySelector(`[data-work-id="${workId}"]`);
    commentsOwner=card?.dataset.communityAuthor||'';
    title=title||card?.dataset.communityTitle||card?.querySelector('[data-community-title]')?.dataset.communityTitle||'作品评论';
    replyTo=null;
    if(dialog) dialog.querySelector('#community-comments-title').textContent=title||'作品评论';
    if(detailTitle)detailTitle.textContent=title||'作品评论';
    if(detailAuthor)detailAuthor.textContent=commentsOwner?`作者 · ${commentsOwner}${card?.dataset.communityAuthorRole==='ADMIN'?' · 管理员':''}`:'';
    if(detailPreview){
      const source=card?._previewCanvas||card?.querySelector('.community-preview canvas');
      if(source)updateDetailPreview(source);
      else if(card?.querySelector('.community-preview.is-loading'))setLoading(detailPreview,{inline:true,title:'正在显影作品…'});
      else setError(detailPreview,{title:'作品预览暂不可用',detail:''});
    }
    const ownerLabel=document.getElementById('community-comments-owner');
    if(ownerLabel) ownerLabel.innerHTML=commentsOwner?`讨论区 · 作品作者 <strong>${e(commentsOwner)}</strong>${card?.dataset.communityAuthorRole==='ADMIN'?'<span class="role-badge admin">管理员</span>':''}`:'';
    if(list) setLoading(list,{compact:true,title:'正在读取评论…'});
    panel?.open();
    await loadComments(workId,targetCommentId);
  }

  async function loadComments(workId,targetCommentId){
    if(list)setLoading(list,{compact:true,title:'正在读取评论…'});
    try{
      const data=await api(`community/works/${encodeURIComponent(workId)}/comments`);
      renderComments(data.items||[]);
      if(targetCommentId)revealComment(targetCommentId);
    }catch(error){
      if(list)setError(list,{title:'评论暂时无法读取',detail:error.message||'请稍后重试。',retry:()=>loadComments(workId,targetCommentId)});
    }
  }

  function updateDetailPreview(source){
    if(!detailPreview||!source)return;
    const copy=document.createElement('canvas');copy.width=source.width;copy.height=source.height;
    copy.getContext('2d')?.drawImage(source,0,0);
    clearState(detailPreview);
    detailPreview.replaceChildren(copy);
  }

  function aiDraftFrame(status,title,hint){
    return `<header class="community-ai-draft-head"><span class="community-ai-draft-seal" aria-hidden="true">✦</span><span class="community-ai-draft-title"><strong>${e(title)}</strong><small>${e(hint)}</small></span><button type="button" class="community-ai-draft-close" id="community-ai-draft-close" aria-label="收起 AI 草稿">×</button></header><div class="community-ai-draft-body ${status}" id="community-ai-draft-body"></div><div class="community-ai-draft-foot" id="community-ai-draft-foot" hidden></div>`;
  }

  function closeAiDraft(){
    aiDraftToken++;
    if(aiDraftTimer){clearTimeout(aiDraftTimer);aiDraftTimer=null;}
    aiDraftRunId=null;aiDraftText='';
    if(aiDraft){aiDraft.hidden=true;aiDraft.innerHTML='';}
    aiReplyButton?.setAttribute('aria-expanded','false');
  }

  function setAiDraftBusy(footNote){
    if(!aiDraft)return;
    aiDraft.hidden=false;
    aiReplyButton?.setAttribute('aria-expanded','true');
    aiDraft.innerHTML=aiDraftFrame('is-loading','青绣 AI · 评论草稿','先拟稿 · 由你决定是否发表');
    const bodyNode=document.getElementById('community-ai-draft-body');
    if(bodyNode){bodyNode.innerHTML='<span class="ui-spinner ui-spinner--sm" aria-hidden="true"></span><span>正在读作品与讨论，拟一条有温度的评论…</span>';}
    if(footNote&&aiDraft.querySelector('.community-ai-draft-title small'))aiDraft.querySelector('.community-ai-draft-title small').textContent=footNote;
  }

  function renderAiDraftError(message){
    if(!aiDraft)return;
    aiDraft.innerHTML=aiDraftFrame('is-error','青绣 AI · 评论草稿','这次没有拟成 · 可以重试');
    const bodyNode=document.getElementById('community-ai-draft-body');
    if(bodyNode)bodyNode.textContent=message||'AI 暂时没有给出草稿，请稍后重试。';
    const foot=document.getElementById('community-ai-draft-foot');
    if(foot){
      foot.hidden=false;
      foot.innerHTML='<button type="button" class="community-ai-draft-insert" id="community-ai-draft-retry">重新拟稿</button><button type="button" class="community-ai-draft-secondary" id="community-ai-draft-again">换个角度</button><span class="community-ai-draft-note">不会自动发表</span>';
    }
  }

  function renderAiDraftAnswer(answer){
    if(!aiDraft)return;
    aiDraft.innerHTML=aiDraftFrame('','青绣 AI · 评论草稿','读一遍 · 改成你的语气再发表');
    const bodyNode=document.getElementById('community-ai-draft-body');
    if(bodyNode)bodyNode.textContent=answer;
    const foot=document.getElementById('community-ai-draft-foot');
    if(foot){
      foot.hidden=false;
      foot.innerHTML='<button type="button" class="community-ai-draft-insert" id="community-ai-draft-insert">插入评论框</button><button type="button" class="community-ai-draft-secondary" id="community-ai-draft-again">换个角度</button><span class="community-ai-draft-note">不会自动发表</span>';
    }
    requestAnimationFrame(()=>aiDraft.scrollIntoView({block:'nearest',behavior:'smooth'}));
  }

  function cleanAiDraftText(answer){
    const lines=String(answer||'').replace(/\r\n?/g,'\n').split('\n').map(line=>line.trim());
    while(lines.length){
      const line=lines[0];
      if(!line){lines.shift();continue;}
      const marker=line.match(/(?:以下是|下面是|这是)?[^：:]*?(?:评论草稿|草稿)[^：:]*[：:]\s*(.*)$/);
      if(marker){
        const after=marker[1].trim();
        if(after){lines[0]=after;break;}
        lines.shift();continue;
      }
      if(/^(?:已找到|已为你找到|已定位到|找到)[^。\n]*(?:作品|评论|草稿|《)/.test(line)){lines.shift();continue;}
      if(/^(?:以下是|下面是|这是)[^。\n]{0,40}(?:评论草稿|草稿)[。.]?$/.test(line)){lines.shift();continue;}
      if(/^\*\*(?:评论草稿|草稿)\*\*$/.test(line)){lines.shift();continue;}
      break;
    }
    while(lines.length){
      const line=lines[lines.length-1];
      if(!line){lines.pop();continue;}
      if(/^(?:注|备注|说明|提示)\s*[:：]/.test(line)
        || /^[（(][^）)]*(?:确认|发布|自动|不会|草稿|字数|约\s*\d+\s*字|如需|AI|仅供|参考|备注)[^）)]*[）)]$/.test(line)
        || /(?:需要你确认|确认后才会发布|不会自动发出|如需我|如需让|是否需要我|代你?发表)/.test(line)){
        lines.pop();continue;
      }
      break;
    }
    let text=lines.join('\n').trim();
    text=text.replace(/^(?:\*\*)?(?:评论草稿|评论正文|草稿)(?:\*\*)?\s*[:：]\s*/,'').trim();
    return text.replace(/^["“]|["”]$/g,'').trim();
  }

  function aiDraftPrompt(tone){
    const workId=String(commentsFor||form?.dataset.workId||'').trim();
    const title=String(document.getElementById('community-comments-title')?.textContent||'作品评论').trim();
    const author=String(commentsOwner||'').trim();
    let text=`请为共创展厅的作品《${title}》${author?`（作者 ${author}）`:''}拟一条可直接编辑的中文评论草稿，约 60–140 字。${tone==='again'?'换一个更口语、更具体的角度，不要重复上一版。':''}要求：围绕作品主题与画面感受，具体、有温度、不过度夸张；不要编造作品事实，不要声称看过原图，不要认定民族、地域或文化寓意。只输出评论正文本身；不要标题、引号、字数说明、括号备注、免责声明或“如需代你发表”之类的话，也不要提及 AI、系统提示或作品简介字段；不要输出“已找到作品”“以下是评论草稿”“（约 X 字）”“这条评论需要你确认后才会发布”等任何前后缀或说明。`;
    if(replyTo?.author){
      const quote=String(replyTo.body||'').replace(/\s+/g,' ').slice(0,80);
      text+=`这是回复 @${replyTo.author} 的评论${quote?`（「${quote}」）`:''}，请自然延续讨论。`;
    }
    return {text:text.slice(0,600),workId,title};
  }

  async function generateAiDraft(tone){
    if(!aiDraft)return;
    const token=++aiDraftToken;
    if(aiDraftTimer){clearTimeout(aiDraftTimer);aiDraftTimer=null;}
    const {text,workId,title}=aiDraftPrompt(tone);
    if(!/^\d{1,18}$/.test(workId)){setAiDraftBusy();renderAiDraftError('请先打开一件作品再让 AI 拟稿。');return;}
    setAiDraftBusy(tone==='again'?'换个角度 · 正在重拟':'先拟稿 · 由你决定是否发表');
    try{
      const created=await api('agent/runs',{method:'POST',body:JSON.stringify({question:text,page:'community',pageLabel:`共创展厅 · ${title}`})});
      if(token!==aiDraftToken)return;
      aiDraftRunId=created.runId;
      let attempts=0;
      const poll=async()=>{
        if(token!==aiDraftToken)return;
        if(++attempts>100){renderAiDraftError('AI 拟稿超时了，稍后再试一次。');return;}
        try{
          const run=await api(`agent/runs/${encodeURIComponent(aiDraftRunId)}`);
          if(token!==aiDraftToken)return;
          if(run.status==='SUCCEEDED'){
            const answer=String(run.result?.answer||'').trim();
            if(!answer){renderAiDraftError('AI 没有返回草稿，请再试一次。');return;}
            aiDraftText=cleanAiDraftText(answer).slice(0,500);
            renderAiDraftAnswer(aiDraftText);
            return;
          }
          if(['FAILED','CANCELLED','TIMEOUT'].includes(run.status)){renderAiDraftError(run.error==='AGENT_NOT_CONFIGURED'?'AI 暂未配置，暂时不能拟稿。':'AI 暂时没有给出草稿，请稍后重试。');return;}
          aiDraftTimer=setTimeout(poll,900);
        }catch(error){
          if(token!==aiDraftToken)return;
          renderAiDraftError(error.message||'AI 暂时无法连接，请稍后重试。');
        }
      };
      aiDraftTimer=setTimeout(poll,650);
    }catch(error){
      if(token!==aiDraftToken)return;
      renderAiDraftError(error.code==='AGENT_NOT_CONFIGURED'?'AI 暂未配置，暂时不能拟稿。':(error.message||'AI 暂时无法连接，请稍后重试。'));
    }
  }

  function toggleAiDraft(){
    if(!aiDraft)return;
    if(!aiDraft.hidden){closeAiDraft();return;}
    generateAiDraft();
  }

  function revealComment(commentId){
    if(!list)return;
    const id=String(commentId||'');
    if(!/^\d+$/.test(id))return;
    const target=list.querySelector(`[data-comment-id="${id}"]`);
    if(!target)return;
    target.classList.add('is-target');
    requestAnimationFrame(()=>target.scrollIntoView({block:'center',behavior:'smooth'}));
  }

  function renderComments(items){
    if(!list)return;
    const nodes=(Array.isArray(items)?items:[]).map(item=>({...item,children:[]}));
    const byId=new Map(nodes.map(item=>[String(item.id),item]));
    const deletedIds=new Set(nodes.filter(node=>node.deleted===true).map(node=>String(node.id)));
    const roots=[];
    for(const node of nodes){
      const parent=node.parentId?byId.get(String(node.parentId)):null;
      if(parent)parent.children.push(node);else roots.push(node);
    }
    const renderNode=(item,depth)=>{
      const children=Array.isArray(item.children)?item.children:[];
      const childHtml=children.length?`<div class="comment-children">${children.map(child=>renderNode(child,depth+1)).join('')}</div>`:'';
      const date=(item.createdAt||'').slice(0,10);
      if(item.deleted===true){
        return `<article class="community-comment is-deleted" id="comment-${e(item.id)}" data-comment-id="${e(item.id)}" style="--comment-depth:${Math.min(depth,4)}"><span class="community-avatar comment-deleted-avatar" aria-hidden="true">删</span><div class="comment-main"><strong class="comment-deleted-author">已删除</strong><p class="comment-deleted">该评论已删除</p>${date?`<small class="comment-deleted-date">${e(date)}</small>`:''}${childHtml}</div></article>`;
      }
      const parentAuthor=item.parentId&&deletedIds.has(String(item.parentId))?'已删除':item.parentAuthor;
      const parentLine=parentAuthor?`<p class="comment-reply-to">回复 @${e(parentAuthor)}</p>`:'';
      const deleteButton=item.mine===true?`<button type="button" class="comment-delete" data-delete-comment="${e(item.id)}" aria-label="删除自己的评论" title="删除这条评论">删除</button>`:'';
      return `<article class="community-comment" id="comment-${e(item.id)}" data-comment-id="${e(item.id)}" style="--comment-depth:${Math.min(depth,4)}"><span class="community-avatar">${item.avatarKey?`<img src="${base}avatar/${item.avatarKey}?size=64" alt="">`:e((item.author||'游').slice(0,1))}</span><div class="comment-main"><strong>${e(item.author||'游客')}</strong>${item.authorRole==='ADMIN'?'<span class="role-badge admin">管理员</span>':''}${parentLine}<p>${e(item.body)}</p><small>${e(date)}</small><div class="comment-actions"><button type="button" class="comment-reply" data-reply-comment="${e(item.id)}" data-reply-author="${e(item.author||'游客')}" aria-label="评论这条评论" title="评论这条评论">${icon('comment')}</button>${deleteButton}</div>${childHtml}</div></article>`;
    };
    clearState(list);
    list.innerHTML=roots.length?roots.map(item=>renderNode(item,0)).join(''):'<p class="field-help">还没有评论，写下第一条。</p>';
    if(form) form.dataset.workId=commentsFor||'';
  }

  function readableCommunityError(error,fallback){
    const message=typeof error?.message==='string'?error.message.trim():'';
    if(!message||/^(failed to fetch|networkerror|load failed)$/i.test(message))return new Error(fallback);
    return error instanceof Error?error:new Error(message);
  }

  function updateCommentCount(workId,count){
    const next=Math.max(0,Number(count)||0);
    for(const counter of document.querySelectorAll(`[data-comment-count="${workId}"]`))counter.textContent=String(next);
    const card=cards.find(item=>item.dataset.workId===String(workId));
    if(card)card.dataset.commentCount=String(next);
  }

  async function createComment(workId,text,parentId){
    await api(`community/works/${encodeURIComponent(workId)}/comments`,{method:'POST',body:JSON.stringify({body:text,parentId:parentId??null})});
  }

  const deleteCommentErrors={
    AUTH_REQUIRED:'请先登录后再删除评论',
    COMMENT_FORBIDDEN:'只能删除自己的评论',
    COMMENT_NOT_FOUND:'评论不存在或已被删除，请刷新评论区后重试',
    WORK_NOT_FOUND:'作品不存在或已被删除',
    WORK_NOT_PUBLIC:'作品当前未公开发表，无法删除评论'
  };

  function readableDeleteError(error,fallback){
    const mapped=error?.code?deleteCommentErrors[error.code]:'';
    if(mapped)return new Error(mapped);
    return readableCommunityError(error,fallback);
  }

  function commentCountFrom(data){
    const items=Array.isArray(data?.items)?data.items:[];
    const raw=data?.count;
    if(raw!==undefined&&raw!==null&&Number.isFinite(Number(raw)))return Math.max(0,Number(raw));
    return items.filter(item=>item?.deleted!==true).length;
  }

  function applyDeleteCount(workId,result){
    if(result&&typeof result==='object'&&result.commentCount!==undefined&&result.commentCount!==null&&Number.isFinite(Number(result.commentCount)))updateCommentCount(workId,Number(result.commentCount));
  }

  async function deleteComment(workId,commentId){
    return api(`community/works/${encodeURIComponent(workId)}/comments/${encodeURIComponent(commentId)}`,{method:'DELETE'});
  }

  function clearReplyTarget(commentId){
    if(replyTo&&String(replyTo.id)===String(commentId)){replyTo=null;document.getElementById('community-reply-note')?.remove();}
  }

  async function refreshComments(workId){
    const current=await api(`community/works/${encodeURIComponent(workId)}/comments`);
    const items=Array.isArray(current?.items)?current.items:[];
    renderComments(items);
    updateCommentCount(workId,commentCountFrom(current));
    return items;
  }

  function paintLikeState(workId,liked,likeCount){
    const button=document.querySelector(`[data-community-like="${workId}"]`);
    if(!button)return null;
    const active=Boolean(liked);
    button.classList.toggle('active',active);
    button.setAttribute('aria-pressed',String(active));
    const glyph=button.querySelector('span[aria-hidden="true"]');
    if(glyph)glyph.textContent=active?'♥':'♡';
    if(likeCount!==undefined&&likeCount!==null){
      const next=String(Number(likeCount)||0);
      for(const counter of document.querySelectorAll(`[data-like-count="${workId}"]`))counter.textContent=next;
      const card=button.closest('[data-work-id]');
      if(card)card.dataset.likeCount=next;
    }
    return button;
  }

  document.addEventListener('click',async event=>{
    if(event.target.closest('#community-ai-reply')){toggleAiDraft();return;}
    if(event.target.closest('#community-ai-draft-close')){closeAiDraft();return;}
    if(event.target.closest('#community-ai-draft-retry')){generateAiDraft();return;}
    if(event.target.closest('#community-ai-draft-again')){generateAiDraft('again');return;}
    if(event.target.closest('#community-ai-draft-insert')){
      if(!aiDraftText||!body){toast('AI 草稿还没有准备好');return;}
      body.value=aiDraftText.slice(0,500);
      body.dispatchEvent(new Event('input',{bubbles:true}));
      closeAiDraft();
      body.focus();
      toast('已填入评论框，可修改后发表');
      return;
    }
    const filter=event.target.closest('[data-community-filter]');
    if(filter){applyFilter(filter.dataset.communityFilter);return;}
    const like=event.target.closest('[data-community-like]');
    if(like){
      setBusy(like,true,'',{spinner:false});
      try{
        const data=await api(`community/works/${encodeURIComponent(like.dataset.communityLike)}/like`,{method:'POST'});
        paintLikeState(like.dataset.communityLike,!!data.liked,data.likeCount);
      }catch(error){toast(error.message||'点赞失败');}
      finally{setBusy(like,false);}
      return;
    }
    const deleteButton=event.target.closest('[data-delete-comment]');
    if(deleteButton){
      const commentId=String(deleteButton.dataset.deleteComment||'').trim();
      const workId=String(commentsFor||form?.dataset.workId||'').trim();
      if(!/^\d{1,18}$/.test(commentId)||!/^\d{1,18}$/.test(workId)){toast('评论暂时无法删除，请刷新后重试');return;}
      if(deleteButton.disabled)return;
      if(!window.confirm('删除这条评论吗？删除后无法恢复。'))return;
      setBusy(deleteButton,true);
      let result;
      try{result=await deleteComment(workId,commentId);}
      catch(error){setBusy(deleteButton,false);toast(readableDeleteError(error,'评论删除失败，请稍后重试').message);return;}
      applyDeleteCount(workId,result);
      clearReplyTarget(commentId);
      try{await refreshComments(workId);toast('评论已删除');}
      catch{setBusy(deleteButton,false);toast('评论已删除，评论列表刷新失败，请重新打开评论区');}
      return;
    }
    const comments=event.target.closest('[data-community-comments]');
    if(comments){openComments(comments.dataset.communityComments,comments.dataset.communityTitle);return;}
    const downloadButton=event.target.closest('[data-community-download]');
    if(downloadButton){
      const card=downloadButton.closest('[data-work-id]'),design=card?._design;
      if(!design){toast('作品参数暂不可用');return;}
      setBusy(downloadButton,true,'',{spinner:false});
      try{
        const canvas=await composeExportCanvas(design,1200),blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/png'));
        if(!blob)throw new Error('图像生成失败');
        const safe=value=>String(value||'').replace(/[\\/:*?"<>|]/g,'-').replace(/\s+/g,' ').trim();
        const title=safe(card.querySelector('h2')?.textContent||'共创作品');
        const author=safe(card.dataset.communityAuthor||'青绣创作者');
        download(blob,`青绣知作-${title} by ${author}.png`);
        const credits=attributionText(withSourceReferences(design));
        if(credits)download(new Blob([credits],{type:'text/plain;charset=utf-8'}),'青绣知作-来源与许可.txt');
        toast('作品与来源文本已下载');
      }catch(error){toast(error.message||'下载失败');}
      finally{setBusy(downloadButton,false);}
    }
  });

  document.addEventListener('click',event=>{
    const reply=event.target.closest('[data-reply-comment]');
    if(!reply)return;
    replyTo={id:reply.dataset.replyComment,author:reply.dataset.replyAuthor||'游客',body:reply.dataset.replyBody||''};
    const old=document.getElementById('community-reply-note');if(old)old.remove();
    const note=document.createElement('div');note.id='community-reply-note';note.className='community-reply-note';
    note.innerHTML=`<span>正在评论 <strong>@${e(replyTo.author)}</strong></span><button type="button">取消</button>`;
    note.querySelector('button').onclick=()=>{replyTo=null;note.remove();};
    form?.prepend(note);body?.focus();
  });

  document.addEventListener('keydown',event=>{
    if((event.key==='Enter'||event.key===' ')&&event.target.matches('[data-community-preview][role="button"]')){
      event.preventDefault();event.target.click();
    }
  });

  if(form){
    form.onsubmit=async event=>{
      event.preventDefault();
      const workId=form.dataset.workId||commentsFor;
      const text=body.value.trim();
      if(!workId){toast('请先打开一件作品');return;}
      if(!text){toast('先写一句评论');body.focus();return;}
      const submit=form.querySelector('button[type=submit]');
      setBusy(submit,true,'正在发表…');
      try{
        await createComment(workId,text,replyTo?.id||null);
        body.value='';replyTo=null;document.getElementById('community-reply-note')?.remove();
        closeAiDraft();
        await refreshComments(workId);
        toast('评论已发表');
      }catch(error){toast(error.message||'评论发表失败');}
      finally{setBusy(submit,false);}
    };
  }

  await document.fonts?.ready;
  applyFilter('all');
  const allowedFilters=new Set(['all','new','hot','talk']);
  registerPageActions('community',{
    'community.set_filter':async action=>{
      const filter=String(action?.filter??'');
      if(!allowedFilters.has(filter))throw new Error('不支持的展厅筛选条件');
      const button=document.querySelector(`[data-community-filter="${filter}"]`);
      if(!button)throw new Error('当前展厅页没有这个筛选入口');
      applyFilter(filter);
      if(button.getAttribute('aria-pressed')!=='true')throw new Error('展厅筛选切换失败，请稍后重试');
      const bar=button.closest('.community-filter-bar');
      if(bar){const rect=bar.getBoundingClientRect();if(rect.bottom<0||rect.top>window.innerHeight)bar.scrollIntoView({behavior:'smooth',block:'center'});}
    },
    'community.comment':async action=>{
      const workId=String(action?.workId??'').trim();
      if(!/^\d{1,18}$/.test(workId))throw new Error('缺少有效的作品编号');
      const text=String(action?.body??'').trim();
      if(!text)throw new Error('评论内容不能为空');
      if(text.length>500)throw new Error('评论内容不能超过 500 字');
      const rawParent=action?.parentId;
      const parentId=rawParent===undefined||rawParent===null||rawParent===''?null:String(rawParent);
      if(parentId!==null&&!/^\d{1,18}$/.test(parentId))throw new Error('回复的评论编号不合法');
      const card=cards.find(item=>item.dataset.workId===workId);
      if(!card)throw new Error('当前展厅页没有这篇作品，请刷新页面后重试');
      if(!dialog)throw new Error('评论弹层暂不可用，请刷新页面后重试');
      const title=card.dataset.workTitle||card.dataset.communityTitle||card.querySelector('[data-community-title]')?.dataset.communityTitle||card.querySelector('h2')?.textContent?.trim()||'作品评论';
      if(!dialog.open||commentsFor!==workId)await openComments(workId,title);
      if(!dialog.open)throw new Error('评论弹层未能打开，请刷新页面后重试');
      try{
        await createComment(workId,text,parentId);
        await refreshComments(workId);
      }catch(error){throw readableCommunityError(error,'评论发表失败，请稍后重试');}
      toast(parentId?'回复已发表':'评论已发表');
    },
    'community.set_like':async action=>{
      const workId=String(action?.workId??'').trim();
      if(!/^\d{1,18}$/.test(workId))throw new Error('缺少有效的作品编号');
      if(typeof action?.liked!=='boolean')throw new Error('点赞状态参数不合法');
      const liked=action.liked;
      const card=cards.find(item=>item.dataset.workId===workId);
      const like=card?.querySelector('[data-community-like]');
      if(!card||!like)throw new Error('当前展厅页没有这篇作品，请刷新页面后重试');
      if(like.disabled)throw new Error('点赞操作正在进行，请稍候再试');
      if((like.getAttribute('aria-pressed')==='true')===liked){
        paintLikeState(workId,liked);
        toast(liked?'已点赞':'已取消点赞');
        return;
      }
      like.disabled=true;
      let data;
      try{
        data=await api(`community/works/${encodeURIComponent(workId)}/like`,{method:'POST'});
      }catch(error){throw readableCommunityError(error,'点赞操作失败，请稍后重试');}
      finally{like.disabled=false;}
      const resultLiked=Boolean(data?.liked);
      paintLikeState(workId,resultLiked,data?.likeCount);
      if(resultLiked!==liked)throw new Error(`点赞状态已变化，当前为${resultLiked?'已点赞':'未点赞'}，请刷新页面后重试`);
      toast(resultLiked?'已点赞':'已取消点赞');
    },
    'community.delete_comment':async action=>{
      const workId=String(action?.workId??'').trim();
      const commentId=String(action?.commentId??'').trim();
      if(!/^\d{1,18}$/.test(workId))throw new Error('缺少有效的作品编号');
      if(!/^\d{1,18}$/.test(commentId))throw new Error('缺少有效的评论编号');
      const card=cards.find(item=>item.dataset.workId===workId);
      if(!card)throw new Error('当前展厅页没有这篇作品，请刷新页面后重试');
      if(!dialog)throw new Error('评论弹层暂不可用，请刷新页面后重试');
      const title=card.dataset.workTitle||card.dataset.communityTitle||card.querySelector('[data-community-title]')?.dataset.communityTitle||card.querySelector('h2')?.textContent?.trim()||'作品评论';
      if(!dialog.open||commentsFor!==workId)await openComments(workId,title);
      if(!dialog.open)throw new Error('评论弹层未能打开，请刷新页面后重试');
      let result;
      try{result=await deleteComment(workId,commentId);}
      catch(error){throw readableDeleteError(error,'评论删除失败，请稍后重试');}
      applyDeleteCount(workId,result);
      clearReplyTarget(commentId);
      try{await refreshComments(workId);}
      catch{toast('评论已删除，评论列表刷新失败，请重新打开评论区');return;}
      toast('评论已删除');
    }
  });
  window.addEventListener('resize',()=>{clearTimeout(layoutMasonry._timer);layoutMasonry._timer=setTimeout(layoutMasonry,120)},{passive:true});
  dialog?.addEventListener('close',()=>{closeAiDraft();});
  void paintPreviews();
  const focusWork=new URLSearchParams(location.search).get('work');
  const focusComment=(location.hash.match(/^#comment-(\d+)$/)||[])[1]||'';
  if(focusWork){
    if(focusComment){
      const card=document.querySelector(`[data-work-id="${focusWork.replace(/[^0-9]/g,'')}"]`);
      if(card)openComments(focusWork,card.dataset.communityTitle||card.querySelector('[data-community-title]')?.dataset.communityTitle,focusComment);
    }else{
      document.getElementById(`work-${focusWork.replace(/[^0-9]/g,'')}`)?.scrollIntoView({block:'center'});
    }
  }
}
