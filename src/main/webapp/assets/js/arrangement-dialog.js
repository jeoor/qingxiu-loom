import {escapeHtml as e} from './api.js?v=20261220a';
import {composeCanvas,loadMotifImage} from './raster-assets.js?v=20261220c';
import {openDetails,closeDetails} from './dialogs.js?v=20261226c';
import {proposeArrangement} from './arrangement.js?v=20261220a';
import {setLoading,setError,clearState} from './ui-state.js?v=20261220b';

export function openArrangement({design,selectedId,kind,name,onApply}){
  const baseline=structuredClone(design),item=baseline.objects.find(object=>object.id===selectedId);
  if(!item)return;
  let active=true,sequence=0,proposal=null;
  const controls=kind==='ring'?'<label for="arrange-count">图案总数 <output id="arrange-count-value">6 枚</output></label><input id="arrange-count" type="range" min="3" max="12" value="6">':'<div class="arrange-dimensions"><label>行数<select id="arrange-rows"><option>1</option><option selected>2</option><option>3</option><option>4</option></select></label><label>列数<select id="arrange-columns"><option>1</option><option>2</option><option selected>3</option><option>4</option></select></label></div>';
  openDetails({title:kind==='ring'?'环绕排布':'行列排布',context:'辅助排布 · 预览后应用',body:`<div class="arrange-workspace"><div class="arrange-preview"><img id="arrange-preview" alt="当前作品与所选图案排布的完整预览" hidden><div id="arrange-loading" class="ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在准备预览…</span></div></div><div class="arrange-settings"><p class="arrange-motif">当前图案 <strong>${e(name)}</strong></p><p class="field-help">复制所选图案，其余图层保持原样。每枚图案保持当前朝向，应用后可独立移动。</p>${controls}<label for="arrange-gap">图案间距 <output id="arrange-gap-value">24</output></label><input id="arrange-gap" type="range" min="8" max="64" step="4" value="24"><p id="arrange-summary" role="status" aria-live="polite"></p><p id="arrange-note" class="field-help"></p></div></div>`,footer:'<button class="btn secondary" id="arrange-cancel">取消</button><button class="btn primary" id="arrange-apply" disabled>应用排布</button>',mount(dialog){
    const apply=dialog.querySelector('#arrange-apply'),status=dialog.querySelector('#arrange-summary'),image=dialog.querySelector('#arrange-preview'),loading=dialog.querySelector('#arrange-loading');
    async function refresh(){
      const ticket=++sequence;apply.disabled=true;proposal=null;loading.hidden=false;setLoading(loading,{inline:true,title:'正在更新预览…'});
      const gap=Number(dialog.querySelector('#arrange-gap').value),count=Number(dialog.querySelector('#arrange-count')?.value||6),rows=Number(dialog.querySelector('#arrange-rows')?.value||2),columns=Number(dialog.querySelector('#arrange-columns')?.value||3);
      dialog.querySelector('#arrange-gap-value').textContent=gap;
      const countOutput=dialog.querySelector('#arrange-count-value');if(countOutput)countOutput.textContent=`${count} 枚`;
      try{
        const source=await loadMotifImage(item.asset);
        const candidate=proposeArrangement(baseline,selectedId,{kind,gap,count,rows,columns,ratio:source.height/source.width});
        const preview=await composeCanvas(candidate.design,600);
        if(!active||ticket!==sequence)return;
        image.src=preview.toDataURL('image/webp',.9);image.hidden=false;loading.hidden=true;clearState(loading);
        status.textContent=`所选图案共 ${candidate.total} 枚（新增 ${candidate.added} 枚），其余 ${candidate.otherCount} 枚保持原样。`;
        dialog.querySelector('#arrange-note').textContent=[candidate.autoSized?'已按画布空间缩小图案，避免相互遮挡。':'',candidate.centerAdjusted?'排布中心已移入画布安全区域。':'','应用后可一次撤销。'].filter(Boolean).join('');
        proposal=candidate;apply.disabled=false;
      }catch(error){if(!active||ticket!==sequence)return;image.hidden=true;status.textContent=error.message;setError(loading,{title:'暂时无法生成预览',detail:error.message,retry:()=>refresh()});}
    }
    dialog.querySelectorAll('input,select').forEach(control=>control.addEventListener('input',refresh));
    dialog.querySelector('#arrange-cancel').onclick=()=>closeDetails(true);
    apply.onclick=()=>{if(!proposal)return;onApply(proposal.design,baseline);closeDetails(true);};
    refresh();return ()=>{active=false;++sequence;};
  }});
}
