import {newId} from './ids.js';
import {registerPageActions} from './site-commands.js?v=20261220b';
import {base,escapeHtml as e,toast} from './api.js?v=20261220a';
import {setBusy,createStitchLoader} from './ui-state.js?v=20261220c';
import {ensureComposition,makeMotifObject,galleryUrl,validateComposition,canvasSettings,isStudioAsset,loadMotifImage} from './raster-assets.js?v=20261220c';
import {createPatternEditor} from './pattern-editor.js?v=20261220a';
import {openArrangement} from './arrangement-dialog.js?v=20261226c';
import {proposeArrangement} from './arrangement.js?v=20261220a';
import {closeDetails} from './dialogs.js?v=20261226c';

export function renderStudio({root,patterns,getDesign,onChange,onSave,onExport,onExportJson}){
  const first=patterns.find(p=>p.id===getDesign().patternId);
  let design=ensureComposition(structuredClone(getDesign()),first?.asset),selectedId=null;
  let editor=null,hatView=null,mode='flat',viewToken=0,alive=true,past=[],future=[],rangeBefore=null,transformBefore=null,saveTimer,printing=false;
  const patternByAsset=asset=>patterns.find(p=>p.asset===asset)||{name:'图案'};
  const host=root.querySelector('#studio-canvas');
  const touchLayout=matchMedia('(pointer: coarse)').matches||innerWidth<700;
  const hint3d=touchLayout?'纸帽 3D 成品预览 · 单指旋转 · 双指缩放':'纸帽 3D 成品预览';
  function selected(){return design.objects.find(x=>x.id===selectedId);}
  function persist(){onChange(structuredClone(design));const state=root.querySelector('#draft-state');if(state)state.textContent='草稿已保存';}
  function update(){
    if(!alive)return;validateComposition(design);
    if(selectedId&&!selected())selectedId=null;
    const item=selected();
    root.querySelector('#selected-motif').textContent=item?patternByAsset(item.asset).name:'未选中图案';
    root.querySelector('#object-status').textContent=`${design.objects.length} 个图案${item?' · 已选 '+patternByAsset(item.asset).name:''}`;
    root.querySelector('#layer-count').textContent=design.objects.length;
    root.querySelector('#undo-design').disabled=!past.length;root.querySelector('#redo-design').disabled=!future.length;
    for(const input of root.querySelectorAll('[data-transform]')){
      const key=input.dataset.transform,value=key==='rotation'?(item?.angle||0):(item?.width||360);
      input.value=value;input.disabled=!item;root.querySelector(`[data-object-value="${key}"]`).textContent=key==='rotation'?`${Math.round(value)}°`:`${Math.round(value)} px`;
    }
    for(const button of root.querySelectorAll('[data-object-action],[data-object-flip],[data-arrange]'))button.disabled=!item;
    root.querySelectorAll('[data-object-flip]').forEach(button=>button.setAttribute('aria-pressed',String(!!item?.[button.dataset.objectFlip==='x'?'flipX':'flipY'])));
    root.querySelectorAll('[data-add-asset]').forEach(button=>button.classList.toggle('selected',button.dataset.addAsset===item?.asset));
    root.querySelector('#motif-layers').innerHTML=[...design.objects].reverse().map(object=>`<button data-select-layer="${object.id}" class="${object.id===selectedId?'selected':''}"><img src="${galleryUrl(object.asset)}" alt=""><span>${e(patternByAsset(object.asset).name)}</span></button>`).join('')||'<p class="field-help">从左侧添加第一枚图案。</p>';
    root.querySelector('#canvas-size').value=canvasSettings(design).width;
    root.querySelector('#work-title').value=design.title||'我的青绣创作';
    root.querySelector('#canvas-hint').textContent=mode==='3d'?hint3d:design.objects.length?(touchLayout?'':'拖动图案调整位置，右侧可改大小和角度。'):'选择一枚图案，开始你的绣样。';
    root.querySelectorAll('[data-cloth]').forEach(button=>button.setAttribute('aria-pressed',String(button.dataset.cloth===design.canvas.background)));
    refreshSelection();editor?.update(design,selectedId);hatView?.update(design);
    clearTimeout(saveTimer);root.querySelector('#draft-state').textContent='正在保存…';saveTimer=setTimeout(persist,450);
  }
  function commit(next,remember=true){if(remember){past.push(structuredClone(design));if(past.length>50)past.shift();future=[];}design=next;update();}
  function add(asset,position){
    if(!isStudioAsset(asset)){toast('图案尚无当前 AI 提取重绘版本，暂不可使用');return;}
    if(design.objects.length>=20){toast('单幅作品最多放置 20 个图案');return;}
    const surface=canvasSettings(design),count=design.objects.length;
    const points=[[.76,.24],[.24,.76],[.76,.76],[.24,.24]];
    const item=makeMotifObject(asset,position||{left:surface.width*(count?points[(count-1)%4][0]:.5),top:surface.height*(count?points[(count-1)%4][1]:.5),width:count?180:360});
    const next=structuredClone(design);next.objects.push(item);selectedId=item.id;commit(next);toast('图案已添加，可独立拖动和旋转');
  }
  async function setMode(nextMode){
    const ticket=++viewToken;mode=nextMode;const oldEditor=editor;editor=null;hatView?.dispose();hatView=null;if(oldEditor)await oldEditor.dispose();
    if(!alive||ticket!==viewToken)return;
    root.querySelectorAll('[data-mode]').forEach(button=>{button.classList.toggle('selected',button.dataset.mode===mode);button.setAttribute('aria-pressed',String(button.dataset.mode===mode));});
    host.classList.toggle('is-three',mode==='3d');root.querySelector('.canvas-ground').classList.toggle('has-three',mode==='3d');
    root.querySelector('#canvas-hint').textContent=mode==='3d'?hint3d:design.objects.length?(touchLayout?'':'拖动图案调整位置，右侧可改大小和角度。'):'选择一枚图案，开始你的绣样。';
    const slot=document.createElement('div');slot.className='studio-stage-slot is-loading';slot.setAttribute('aria-busy','true');
    const panel=document.createElement('div');panel.className='canvas-preparing ui-loading ui-loading--dark';panel.setAttribute('role','status');panel.setAttribute('aria-live','polite');
    const spinner=createStitchLoader();
    const title=document.createElement('strong');title.className='ui-loading__title';title.textContent=mode==='3d'?'正在准备 3D 预览…':'正在生成画布…';
    const detail=document.createElement('small');detail.className='ui-loading__detail';
    panel.append(spinner,title,detail);slot.append(panel);host.replaceChildren(slot);
    const settle=()=>{slot.classList.remove('is-loading');slot.removeAttribute('aria-busy');host.classList.remove('is-loading','is-error');host.removeAttribute('aria-busy');};
    try{
      if(mode==='flat'){
        const instance=await createPatternEditor(slot,{onBeforeChange(){transformBefore=structuredClone(design);},onCommit(next,id){if(transformBefore){past.push(transformBefore);future=[];transformBefore=null;}selectedId=id;commit(next,false);},onSelect(id){if(id===selectedId)return;selectedId=id;refreshSelection();},onError:toast});
        if(!alive||ticket!==viewToken){instance?.dispose();return;}editor=instance;editor?.update(design,selectedId);
      }else{
        const {createStudioHatPreview}=await import('./hat-pattern.js?v=20261226a');if(!alive||ticket!==viewToken)return;
        slot.textContent='';hatView=createStudioHatPreview(slot,message=>{toast(message);setMode('flat');});hatView?.update(design);
      }
      settle();
    }catch(error){
      toast(error.message||'画布暂不可用');
      if(mode==='3d'){setMode('flat');return;}
      slot.classList.remove('is-loading');slot.classList.add('is-error');slot.setAttribute('aria-busy','false');
      panel.classList.add('ui-loading--error');
      const message=slot.querySelector('.canvas-preparing strong');if(message)message.textContent='画布暂时不可用';
      const hint=slot.querySelector('.canvas-preparing small');if(hint)hint.textContent='请刷新重试';
      host.classList.remove('is-loading');host.classList.add('is-error');
    }
  }
  function refreshSelection(){
    const item=selected();root.querySelector('#selected-motif').textContent=item?patternByAsset(item.asset).name:'未选中图案';
    root.querySelector('#motif-selection-help').hidden=!!item;
    for(const control of root.querySelectorAll('[data-transform],[data-position],[data-object-action],[data-object-flip],[data-arrange]'))control.disabled=!item;
    root.querySelectorAll('[data-select-layer]').forEach(button=>button.classList.toggle('selected',button.dataset.selectLayer===selectedId));
    root.querySelectorAll('[data-object-flip]').forEach(button=>button.setAttribute('aria-pressed',String(!!item?.[button.dataset.objectFlip==='x'?'flipX':'flipY'])));
    if(item){for(const key of ['rotation','width']){const value=key==='rotation'?item.angle:item.width;root.querySelector(`[data-transform="${key}"]`).value=value;root.querySelector(`[data-object-value="${key}"]`).textContent=key==='rotation'?`${Math.round(value)}°`:`${Math.round(value)} px`;}root.querySelectorAll('[data-position]').forEach(input=>input.value=Math.round(item[input.dataset.position]));}
  }
  root.querySelector('.studio-page').addEventListener('click',event=>{
    const button=event.target.closest('button');if(!button)return;
    if(button.dataset.addAsset)add(button.dataset.addAsset);
    if(button.dataset.mode)setMode(button.dataset.mode);
    if(button.dataset.selectLayer){selectedId=button.dataset.selectLayer;editor?.select(selectedId);refreshSelection();}
    if(button.dataset.arrange&&selected())openArrangement({design,selectedId,kind:button.dataset.arrange,name:patternByAsset(selected().asset).name,onApply(next,baseline){if(!alive||JSON.stringify(design)!==JSON.stringify(baseline)){toast('画布已有变化，请重新预览排布');return;}commit(next);toast('排布已应用，可逐个编辑或一次撤销');}});
    const item=selected();
    if(button.dataset.objectFlip&&item){const next=structuredClone(design);const target=next.objects.find(x=>x.id===selectedId),key=button.dataset.objectFlip==='x'?'flipX':'flipY';target[key]=!target[key];commit(next);}
    if(button.dataset.cloth){const next=structuredClone(design);next.canvas.background=button.dataset.cloth;commit(next);}
    if(button.dataset.objectAction&&item){const next=structuredClone(design),index=next.objects.findIndex(x=>x.id===selectedId);const action=button.dataset.objectAction;
      if(action==='remove')next.objects.splice(index,1);
      if(action==='duplicate'){if(next.objects.length>=20){toast('最多放置 20 个图案');return;}const copy={...next.objects[index],id:newId(),left:item.left+22,top:item.top+22,groupId:null};next.objects.push(copy);selectedId=copy.id;}
      if(action==='front')next.objects.push(...next.objects.splice(index,1));if(action==='back')next.objects.unshift(...next.objects.splice(index,1));commit(next);
    }
  });
  root.querySelectorAll('[data-transform]').forEach(input=>{
    const begin=()=>{rangeBefore??=structuredClone(design);};input.addEventListener('pointerdown',begin);input.addEventListener('keydown',begin);
    input.oninput=()=>{const item=selected();if(!item)return;const next=structuredClone(design),target=next.objects.find(x=>x.id===selectedId);if(input.dataset.transform==='rotation')target.angle=Number(input.value);if(input.dataset.transform==='width')target.width=Number(input.value);commit(next,false);};
    input.onchange=()=>{if(rangeBefore){past.push(rangeBefore);future=[];rangeBefore=null;update();}};
  });
  root.querySelectorAll('[data-position]').forEach(input=>input.onchange=()=>{const item=selected();if(!item)return;if(input.value===''||!input.checkValidity()){input.value=Math.round(item[input.dataset.position]);return;}const next=structuredClone(design);next.objects.find(object=>object.id===selectedId)[input.dataset.position]=Number(input.value);commit(next);});
  function undoDesign(){if(!past.length)return false;future.push(structuredClone(design));design=past.pop();update();return true;}
  function redoDesign(){if(!future.length)return false;past.push(structuredClone(design));design=future.pop();update();return true;}
  root.querySelector('#undo-design').onclick=()=>{undoDesign();};
  root.querySelector('#redo-design').onclick=()=>{redoDesign();};
  root.querySelector('#work-title').onchange=event=>{const next=structuredClone(design);next.title=event.target.value.trim().slice(0,60)||'我的青绣创作';commit(next);};
  let saving=false;
  async function save(options){
    if(saving)return false;
    saving=true;
    const saveButton=root.querySelector('#save-design'),copyButton=root.querySelector('#save-copy');
    setBusy(saveButton,true,options.copy?'':'正在保存…');
    setBusy(copyButton,true,options.copy?'正在另存…':'');
    try{
      persist();
      if(await onSave(options)){design=structuredClone(getDesign());update();return true;}
      return false;
    }finally{saving=false;setBusy(saveButton,false);setBusy(copyButton,false);}
  }
  root.querySelector('#save-design').onclick=()=>save({copy:false});root.querySelector('#save-copy').onclick=()=>save({copy:true});
  root.querySelector('#export-design').onclick=async()=>{
    const button=root.querySelector('#export-design');if(button.disabled)return;
    persist();setBusy(button,true,'正在导出…');
    try{await onExport();}finally{setBusy(button,false);}
  };
  root.querySelector('#export-json').onclick=()=>{persist();onExportJson();};
  root.querySelector('#select-canvas').onclick=()=>{
    selectedId=null;editor?.select(null);refreshSelection();
    if(window.matchMedia('(max-width:700px)').matches){document.querySelector('[data-studio-sheet="canvas"]')?.click();return;}
    root.querySelector('#canvas-size')?.focus();
  };
  root.querySelector('#canvas-size').onchange=event=>{const next=structuredClone(design),size=Number(event.target.value);next.canvas.width=next.canvas.height=size;commit(next);toast('画布尺寸已调整，图案参数保持原样');};
  root.querySelectorAll('[data-add-asset]').forEach(button=>button.ondragstart=event=>event.dataTransfer.setData('application/x-qingxiu-motif',button.dataset.addAsset));
  host.ondragover=event=>event.preventDefault();host.ondrop=event=>{event.preventDefault();if(mode!=='flat'){toast('请返回平面编辑后添加图案');return;}const asset=event.dataTransfer.getData('application/x-qingxiu-motif');if(!patterns.some(p=>p.asset===asset))return;const rect=host.getBoundingClientRect(),surface=canvasSettings(design);add(asset,{left:(event.clientX-rect.left)/rect.width*surface.width,top:(event.clientY-rect.top)/rect.width*surface.height,width:220});};
  root.querySelector('#studio-archive-notice').hidden=!design.archivedObjects?.length;
  const aiBridge = {
    getDesign: () => structuredClone(design),
    reviewProposal(proposal) {
      const invalid = message => ({ ok: false, message, steps: [], issues: [message] });
      if (!proposal || !Array.isArray(proposal.actions) || !proposal.actions.length) return invalid('AI 没有生成可执行的操作。');
      if (proposal.actions.length > 6) return invalid('AI 提案操作数超过 6，已停止应用。');
      const next = structuredClone(design);
      const allowed = new Set(['#182E43', '#F7F5EF', '#244C49']);
      let surface = canvasSettings(next);
      const margin = 24;
      const steps = [], issues = [];
      let added = 0, last = null, changed = false;

      const boxes = () => (next.objects || []).map(object => {
        const w = Math.max(1, Number(object.width) || 1);
        const h = Math.max(1, Number(object.height) || w);
        return { x: Number(object.left) || 0, y: Number(object.top) || 0, w, h };
      });
      const overlapArea = (a, b) => Math.max(0, Math.min(a.x + a.w / 2, b.x + b.w / 2) - Math.max(a.x - a.w / 2, b.x - b.w / 2))
        * Math.max(0, Math.min(a.y + a.h / 2, b.y + b.h / 2) - Math.max(a.y - a.h / 2, b.y - b.h / 2));

      for (let index = 0; index < proposal.actions.length; index++) {
        const action = proposal.actions[index];
        if (action.type === 'CLEAR_CANVAS') {
          const had = Array.isArray(next.objects) ? next.objects.length : 0;
          next.objects = [];
          if (had) changed = true;
          steps.push({ index: index + 1, ok: true, message: had ? `清空画布图案（${had} 枚）` : '画布已是空的' });
          continue;
        }
        if (action.type === 'SET_BACKGROUND') {
          const color = String(action.color || '').toUpperCase();
          if (!allowed.has(color)) {
            issues.push(`第 ${index + 1} 步底色不可用`);
            steps.push({ index: index + 1, ok: false, message: '底色不可用' });
            continue;
          }
          next.canvas.background = color;
          steps.push({ index: index + 1, ok: true, message: `更换底色 ${color}` });
          continue;
        }
        if (action.type === 'SET_CANVAS') {
          const width = Number(action.width), height = Number(action.height);
          const color = String(action.background || action.color || surface.background).toUpperCase();
          if (![width, height].every(value => Number.isInteger(value) && value >= 300 && value <= 1200) || width !== height) {
            issues.push(`第 ${index + 1} 步画布尺寸不合法`);
            steps.push({ index: index + 1, ok: false, message: '画布须为 300–1200 的正方形' });
            continue;
          }
          if (!allowed.has(color)) {
            issues.push(`第 ${index + 1} 步画布底色不可用`);
            steps.push({ index: index + 1, ok: false, message: '画布底色不可用' });
            continue;
          }
          next.canvas = { width, height, background: color };
          surface = canvasSettings(next);
          changed = true;
          steps.push({ index: index + 1, ok: true, message: `画布 ${width}×${height} / ${color}` });
          continue;
        }
        if (action.type === 'UPDATE_MOTIF') {
          const target = next.objects.find(object => object.id === action.objectId);
          if (!target) {
            issues.push(`第 ${index + 1} 步找不到目标图案`);
            steps.push({ index: index + 1, ok: false, message: '找不到目标图案' });
            continue;
          }
          const width = action.width == null ? Number(target.width) : Math.max(20, Math.min(1000, Number(action.width)));
          const x = action.x == null ? Number(target.left) : Number(action.x);
          const y = action.y == null ? Number(target.top) : Number(action.y);
          if (![x, y, width].every(Number.isFinite) || x - width / 2 < margin || x + width / 2 > surface.width - margin || y - width / 2 < margin || y + width / 2 > surface.height - margin) {
            issues.push(`第 ${index + 1} 步调整后图案越界`);
            steps.push({ index: index + 1, ok: false, message: '调整后越界，未应用' });
            continue;
          }
          if (action.assetId && (!isStudioAsset(String(action.assetId)) || !patterns.some(pattern => pattern.asset === action.assetId))) {
            issues.push(`第 ${index + 1} 步替换素材未核验`);
            steps.push({ index: index + 1, ok: false, message: '替换素材未核验' });
            continue;
          }
          if (action.assetId) target.asset = String(action.assetId);
          target.left = x;
          target.top = y;
          target.width = width;
          if (action.rotation != null) target.angle = Math.max(0, Math.min(360, Number(action.rotation) || 0));
          if (action.flipX != null) target.flipX = Boolean(action.flipX);
          if (action.flipY != null) target.flipY = Boolean(action.flipY);
          changed = true;
          steps.push({ index: index + 1, ok: true, message: `调整 ${target.asset} · x ${Math.round(x)} / y ${Math.round(y)} / 宽 ${Math.round(width)} / 角度 ${Math.round(target.angle || 0)}°` });
          continue;
        }
        if (action.type === 'REMOVE_MOTIF') {
          const indexToRemove = next.objects.findIndex(object => object.id === action.objectId);
          if (indexToRemove < 0) {
            issues.push(`第 ${index + 1} 步找不到要移除的图案`);
            steps.push({ index: index + 1, ok: false, message: '找不到要移除的图案' });
            continue;
          }
          const removed = next.objects.splice(indexToRemove, 1)[0];
          changed = true;
          steps.push({ index: index + 1, ok: true, message: `移除 ${removed.asset}` });
          continue;
        }
        if (action.type === 'DUPLICATE_MOTIF') {
          const source = next.objects.find(object => object.id === action.objectId);
          if (!source) {
            issues.push(`第 ${index + 1} 步找不到要复制的图案`);
            steps.push({ index: index + 1, ok: false, message: '找不到要复制的图案' });
            continue;
          }
          if (next.objects.length >= 12) {
            issues.push('复制后超过 12 个图案上限');
            steps.push({ index: index + 1, ok: false, message: '达到图案上限' });
            continue;
          }
          const copy = structuredClone(source);
          copy.id = newId();
          copy.left += 24;copy.top += 24;
          next.objects.push(copy);
          changed = true;
          steps.push({ index: index + 1, ok: true, message: `复制 ${source.asset}` });
          continue;
        }
        if (action.type === 'REORDER_MOTIF') {
          const from = next.objects.findIndex(object => object.id === action.objectId);
          if (from < 0 || !['front', 'back'].includes(action.position)) {
            issues.push(`第 ${index + 1} 步图层调整不合法`);
            steps.push({ index: index + 1, ok: false, message: '图层调整不合法' });
            continue;
          }
          const [object] = next.objects.splice(from, 1);
          if (action.position === 'front') next.objects.push(object); else next.objects.unshift(object);
          changed = true;
          steps.push({ index: index + 1, ok: true, message: `${action.position === 'front' ? '置顶' : '置底'} ${object.asset}` });
          continue;
        }
        if (action.type !== 'ADD_MOTIF') {
          issues.push(`第 ${index + 1} 步操作类型不支持`);
          steps.push({ index: index + 1, ok: false, message: '操作类型不支持' });
          continue;
        }
        const asset = String(action.assetId || '');
        if (!isStudioAsset(asset)) {
          issues.push(`第 ${index + 1} 步素材未核验`);
          steps.push({ index: index + 1, ok: false, message: '素材未核验' });
          continue;
        }
        if (next.objects.length >= 12) {
          issues.push(`作品已有 ${next.objects.length} 个图案，达到 12 个上限`);
          steps.push({ index: index + 1, ok: false, message: '达到图案上限' });
          break;
        }
        const width = Math.max(40, Math.min(1000, Number(action.width) || 360));
        const half = width / 2;
        const x = Number(action.x) || surface.width / 2;
        const y = Number(action.y) || surface.height / 2;
        if (x - half < margin || x + half > surface.width - margin || y - half < margin || y + half > surface.height - margin) {
          issues.push(`第 ${index + 1} 步图案越界，安全区至少留 ${margin}px`);
          steps.push({ index: index + 1, ok: false, message: '图案越界，未应用' });
          continue;
        }
        const item = makeMotifObject(asset, { left: x, top: y, width });
        item.angle = Math.max(0, Math.min(360, Number(action.rotation) || 0));
        const candidate = { x, y, w: width, h: Number(item.height) || width };
        const before = boxes();
        next.objects.push(item);
        const severe = before.filter(box => overlapArea(candidate, box) > Math.min(candidate.w * candidate.h, box.w * box.h) * .35);
        if (severe.length) {
          issues.push(`第 ${index + 1} 步与其他图案重叠过多`);
          steps.push({ index: index + 1, ok: false, message: `与 ${severe.length} 个已有图案严重重叠` });
        } else {
          steps.push({ index: index + 1, ok: true, message: `加入 ${asset} · x ${Math.round(x)} / y ${Math.round(y)} / 宽 ${Math.round(width)}` });
          added++;
          changed = true;
          last = item.id;
        }
      }

      const covered = boxes().reduce((sum, box) => sum + Math.min(box.w * box.h, surface.width * surface.height), 0) / (surface.width * surface.height);
      if (covered > .92) issues.push('图案总密度超过 92%，画面过满');
      if (next.objects.length > 12) issues.push('总图案超过 12 个，AI 操作已停止');
      if (!changed) issues.push('提案没有产生可用变化');
      return { ok: issues.length === 0, message: issues[0] || '', steps, issues, next, added, last };
    },
    applyProposal(proposal) {
      const review = this.reviewProposal(proposal);
      if (!review.ok) return { ok: false, message: review.message || '提案未通过版面审查，未应用。', review };
      if (review.last) selectedId = review.last;
      commit(review.next);
      return { ok: true, added: review.added, review };
    },
    setView(view) {
      if (!alive) return Promise.reject(new Error('工坊尚未就绪，请刷新页面后重试'));
      if (view !== 'flat' && view !== '3d') return Promise.reject(new Error('不支持的预览模式'));
      if (mode === view) return Promise.resolve(view);
      return setMode(view).then(() => {
        if (!alive) throw new Error('工坊已关闭，未完成预览切换');
        if (mode !== view) throw new Error(view === '3d' ? '3D 预览暂不可用，已保留平面编辑' : '平面编辑暂不可用');
        return view;
      });
    },
    undo() {
      if (!alive) throw new Error('工坊尚未就绪，请刷新页面后重试');
      if (!undoDesign()) throw new Error('当前没有可撤销的操作');
      return true;
    },
    redo() {
      if (!alive) throw new Error('工坊尚未就绪，请刷新页面后重试');
      if (!redoDesign()) throw new Error('当前没有可重做的操作');
      return true;
    },
    async saveDesign(copy = false) {
      if (!alive) throw new Error('工坊尚未就绪，请刷新页面后重试');
      if (typeof copy !== 'boolean') throw new Error('另存副本参数不合法');
      if (saving) throw new Error('作品正在保存，请稍候再试');
      const saved = await save({ copy });
      if (!saved) throw new Error(copy ? '另存副本失败，请检查网络或登录状态后重试' : '保存版本失败，请检查网络或登录状态后重试');
      return true;
    },
    async exportPng() {
      if (!alive) throw new Error('工坊尚未就绪，请刷新页面后重试');
      persist();
      let exported;
      try { exported = await onExport(); }
      catch (error) { throw new Error(error?.message || 'PNG 导出失败，请稍后重试'); }
      if (exported === false) throw new Error('PNG 导出失败，请稍后重试');
      return true;
    }
  };

  function setupMobileSheets(){
    const backdrop = document.getElementById('studio-sheet-backdrop');
    const canvasHost = document.getElementById('canvas-settings-host');
    const canvasSheet = document.getElementById('studio-canvas-sheet-content');
    const settings = canvasHost?.querySelector('.canvas-settings');
    const body = document.body;
    const restoreCanvas = () => { if (settings && canvasHost && settings.parentElement !== canvasHost) canvasHost.append(settings); };
    const close = () => {
      restoreCanvas();
      delete body.dataset.studioSheet;
      body.classList.remove('studio-sheet-open');
      if (backdrop) backdrop.hidden = true;
    };
    const open = sheet => {
      if (sheet !== 'canvas') restoreCanvas();
      if (sheet === 'canvas' && canvasSheet && settings) canvasSheet.append(settings);
      body.dataset.studioSheet = sheet;
      body.classList.add('studio-sheet-open');
      if (backdrop) backdrop.hidden = false;
      if (sheet === 'layers') requestAnimationFrame(() => {
        const layers = root.querySelector('.motif-layers');
        layers?.scrollIntoView({ block: 'center', behavior: 'smooth' });
      });
    };
    document.querySelectorAll('[data-studio-sheet]').forEach(button => button.onclick = () => open(button.dataset.studioSheet));
    document.querySelectorAll('[data-sheet-close]').forEach(button => button.onclick = close);
    backdrop?.addEventListener('click', close);
    document.querySelectorAll('[data-studio-ai]').forEach(button => button.onclick = () => {
      const api = window.qingxiuStudioAi;
      if (api) { api.isOpen() ? api.close() : api.open(); return; }
      document.getElementById('studio-ai-open')?.click();
    });
    document.addEventListener('keydown', event => { if (event.key === 'Escape' && body.dataset.studioSheet) close(); });
  }
  setupMobileSheets();

  const clearDialog = document.getElementById('clear-design-dialog');
  function requestClear(){
    if (!design.objects.length) { toast('画布已经是空的'); return; }
    clearDialog?.showModal();
    document.body.classList.add('dialog-open');
  }
  function clearDesign(){
    const next = structuredClone(design);
    next.objects = [];
    next.title = '我的青绣创作';
    next.canvas = { width: 600, height: 600, background: '#182E43' };
    selectedId = null;
    clearDialog?.close();
    document.body.classList.remove('dialog-open');
    commit(next);
    toast('作品已清空，可撤销');
  }
  document.querySelectorAll('[data-clear-design]').forEach(button => button.onclick = requestClear);
  document.getElementById('clear-design-confirm')?.addEventListener('click', clearDesign);

  async function printPapercraft(trigger) {
    if (printing) throw new Error('正在生成纸模，请稍候');
    const buttons = [trigger, root.querySelector('#studio-print-open'), ...root.querySelectorAll('[data-studio-print]')].filter(Boolean);
    printing = true;
    buttons.forEach(button => { button.disabled = true; });
    try {
      toast('正在生成 3 页 A4 纸模…');
    const {printHatPattern} = await import('./hat-pattern.js?v=20261226a');
      const count = await printHatPattern(structuredClone(design));
      toast(`已生成 ${count} 页 A4 纸模，正在打开打印窗口`);
      return true;
    } catch (error) {
      toast(error?.message || '纸模生成失败，请稍后重试');
      throw error;
    } finally {
      printing = false;
      buttons.forEach(button => { button.disabled = false; });
    }
  }
  root.querySelector('#studio-print-open')?.addEventListener('click', event => { printPapercraft(event.currentTarget).catch(() => {}); });
  root.querySelectorAll('[data-studio-print]').forEach(button => button.addEventListener('click', () => { printPapercraft(button).catch(() => {}); }));

  const appliedPlanIds = new Set();
  let proposalApplying = false;
  function applyProposalFromPlan(action, plan) {
    if (!alive) throw new Error('工坊尚未就绪，请刷新页面后重试');
    const proposal = action?.proposal;
    if (!proposal || typeof proposal !== 'object' || !Array.isArray(proposal.actions) || !proposal.actions.length || proposal.actions.length > 6 || proposal.actions.some(item => !item || typeof item !== 'object')) {
      throw new Error('AI 提案格式不完整，未应用');
    }
    if (proposalApplying) throw new Error('AI 提案正在应用，请稍候');
    const planId = plan?.planId ? String(plan.planId) : '';
    if (planId && appliedPlanIds.has(planId)) throw new Error('这份 AI 提案已应用过，未重复执行');
    proposalApplying = true;
    try {
      const review = aiBridge.reviewProposal(proposal);
      if (!review?.ok) throw new Error(review?.message || '提案未通过版面审查，未应用');
      const applied = aiBridge.applyProposal(proposal);
      if (!applied?.ok) throw new Error(applied?.message || '提案未能应用到当前画布');
      if (planId) appliedPlanIds.add(planId);
      return true;
    } finally {
      proposalApplying = false;
    }
  }

  registerPageActions('studio', {
    'studio.apply_proposal': async (action, plan) => { applyProposalFromPlan(action, plan); },
    'studio.switch_view': async action => {
      const view = String(action?.view ?? '');
      if (view !== 'flat' && view !== '3d') throw new Error('不支持的预览模式');
      await aiBridge.setView(view);
    },
    'studio.undo': async () => { aiBridge.undo(); },
    'studio.redo': async () => { aiBridge.redo(); },
    'studio.save_design': async action => {
      if (action?.copy !== undefined && typeof action.copy !== 'boolean') throw new Error('另存副本参数不合法');
      await aiBridge.saveDesign(action?.copy === true);
    },
    'studio.export_png': async () => { await aiBridge.exportPng(); },
    'studio.export_json': async () => { onExportJson(); },
    'studio.print_papercraft': async () => { await printPapercraft(null); },
    'studio.arrange': async action => {
      const objectId = String(action?.objectId ?? '').trim();
      const item = design.objects.find(object => object.id === objectId);
      if (!item) throw new Error('找不到要排布的图案，请先确认设计中的图案');
      const kind = String(action?.kind ?? '');
      if (!['ring', 'grid'].includes(kind)) throw new Error('排布方式只支持 ring 或 grid');
      const count = action?.count === undefined ? 6 : Number(action.count);
      const rows = action?.rows === undefined ? 2 : Number(action.rows);
      const columns = action?.columns === undefined ? 3 : Number(action.columns);
      const gap = action?.gap === undefined ? 24 : Number(action.gap);
      if (!Number.isInteger(gap) || gap < 8 || gap > 80) throw new Error('排布间距必须在 8–80 之间');
      if (kind === 'ring' && (!Number.isInteger(count) || count < 2 || count > 12)) throw new Error('环绕排布数量必须在 2–12 之间');
      if (kind === 'grid' && (![rows, columns].every(Number.isInteger) || rows < 1 || rows > 4 || columns < 1 || columns > 4)) throw new Error('行列排布行列必须在 1–4 之间');
      const source = await loadMotifImage(item.asset);
      const candidate = proposeArrangement(design, objectId, {kind, count, rows, columns, gap, ratio: source.height / source.width});
      selectedId = objectId;
      commit(candidate.design);
      toast(`已应用${kind === 'ring' ? '环绕' : '行列'}排布，可逐个编辑或一次撤销`);
      return true;
    }
  });

  window.__studioAi = aiBridge;
  update();setMode('flat');
  return ()=>{alive=false;++viewToken;closeDetails(true);clearTimeout(saveTimer);persist();editor?.dispose();hatView?.dispose();if(window.__studioAi===aiBridge)window.__studioAi=null;};
}
