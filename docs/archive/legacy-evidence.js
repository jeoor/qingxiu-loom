import {base,escapeHtml as e} from './api.js';
import {openDetails} from './dialogs.js';

let registry;
export async function loadEvidence(){
  if(!registry){const response=await fetch(`${base}assets/data/pattern-evidence.json`);if(!response.ok)throw new Error('资料依据暂不可用');registry=await response.json();}
  return registry;
}
export function evidenceCards(records){
  return records.map(record=>`<article class="evidence-card"><div class="evidence-status">文献名称已核对 <span>H01</span></div><h2>${e(record.name)}</h2><p>${e(record.description)}</p><div class="evidence-card-bottom"><span>${e(record.project)}</span><button class="text-link" data-evidence="${e(record.id)}">查阅依据 ↗</button></div></article>`).join('');
}
export function showEvidence(id){
  const record=registry?.records.find(item=>item.id===id);if(!record)return;
  const source=registry.sources.find(item=>record.sourceIds.includes(item.id));
  openDetails({title:record.name,context:'土族盘绣 / 文献图样',body:`<p class="evidence-lead">${e(record.description)}</p><dl class="detail-facts"><div><dt>已确认</dt><dd>官方名录正文记载该图样名称</dd></div><div><dt>实物原图</dt><dd>尚未取得逐图对应的可用图片</dd></div><div><dt>文化寓意 / 具体色彩</dt><dd>未依据名称推断</dd></div><div><dt>工坊使用</dt><dd>待原图核验与使用条件确认</dd></div></dl><section class="detail-evidence"><h3>资料定位</h3><p>${e(source.locator)}</p><p>${e(source.publisher)} · 核对日期 ${e(source.verifiedAt)}</p><a class="text-link" href="${e(source.url)}" target="_blank" rel="noopener noreferrer">${e(source.title)} · 查看官方原文 ↗</a></section>`,footer:'<span class="field-help">名称记载、图像核验、文化解释分别举证。</span>'});
}
