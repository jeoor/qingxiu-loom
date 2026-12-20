import {palettes} from './patterns.js';
import {renderStudio} from './studio.js';
import {composeCanvas,loadMediaManifest,isEditableAsset} from './raster-assets.js';
import {loadEvidence,evidenceCards,showEvidence} from './evidence.js';
import {showSources} from './heritage.js';
import {closeDetails} from './dialogs.js';
import {api,base,connect,session,readLocal,writeLocal,escapeHtml as e,toast,download} from './api.js';

const main=document.querySelector('main');
let patterns=[], evidence=[], charts=[], cleanup=()=>{}, catalogFilter='全部', search='', region='全部';
const favorites=new Set(readLocal('favorites',[]));
let design=readLocal('draft',{patternId:'1',rotation:0,scale:1,count:8,layout:'SINGLE',flipX:false,flipY:false,background:'#182E43',colors:[...palettes[0].colors]});


const findPattern=id=>patterns.find(p=>p.id===String(id))||patterns[0];
const icon=name=>{const file={flower:'flower-2',grid:'pencil-ruler',spark:'scan-line'}[name];return file?`<span class="lucide-mark" aria-hidden="true" style="--icon:url('${base}assets/images/icons/${file}.svg')"></span>`:({arrow:'↗',plus:'＋',check:'✓'}[name]||'◇');};
const tag=()=>`<button class="source-note" data-open-sources>资料有据 · 查阅来源 ↗</button>`;
const pageHead=(title,desc,aside='')=>`<div class="page-heading"><div><h1>${title}</h1><p>${desc}</p></div>${aside}</div>`;

function home(){
  main.innerHTML=`<section class="hero" data-enter><div class="hero-copy"><h1>一针一线，<br>皆有来处<span>。</span></h1><div class="gold-rule"></div><p>从真实资料理解青绣。<br>每一枚图案，都从可以核查的来源开始。</p><div class="button-row"><a class="btn primary" href="#/catalog">查阅纹样依据 ↗</a><a class="btn secondary" href="#/studio">打开数字工坊</a></div></div><aside class="hero-evidence"><span>国家级非物质文化遗产代表性项目</span><h2>土族盘绣</h2><p>从项目名录进入，逐步核对图样名称、实物原图与文化资料。</p><dl><div><dt>项目编号</dt><dd>Ⅶ-24</dd></div><div><dt>申报地区</dt><dd>青海省互助土族自治县</dd></div><div><dt>资料来源</dt><dd>中国非物质文化遗产网</dd></div></dl><a href="https://www.ihchina.cn/project_details/13993/" target="_blank" rel="noopener noreferrer">查看官方项目页 ↗</a><small>本区域呈现项目资料，不以生成图代替实物。</small></aside></section><section class="collection wrap"><div class="section-heading"><div><h2>先找到依据，再理解纹样。</h2><p>以下为官方名录正文记载的图样名称。原图尚待核验，暂不作为可编辑素材。</p></div><a class="text-link" href="#/catalog">查看全部资料 ↗</a></div><div class="evidence-grid">${evidenceCards(evidence)}</div></section>`;
}

function catalog(){
  main.innerHTML=`<div class="wrap page">${pageHead('纹样与依据','名称、原图与解释，分别核查。',tag())}<div class="catalog-toolbar"><div class="tabs"><span>文献图样</span></div><label class="search-field"><span>⌕</span><input id="catalog-search" aria-label="搜索文献图样" placeholder="搜索图样名称或项目" value="${e(search)}"></label></div><div class="catalog-summary"><span id="catalog-count"></span><span>名称有据 · 实物图片待逐张核验</span></div><div class="evidence-grid" id="catalog-grid"></div><section class="catalog-admission"><h2>可编辑图案 · ${patterns.length} 枚</h2><p>原图与来源未完成对应核验前，不生成替代纹样。旧版六张 AI 图像已移出素材库。</p><button class="text-link" data-open-sources>查看来源与准入规则 ↗</button></section></div>`;
  refreshCatalog();document.querySelector('#catalog-search').addEventListener('input',event=>{search=event.target.value;refreshCatalog();});
}
function refreshCatalog(){const list=evidence.filter(item=>`${item.name}${item.project}${item.description}`.includes(search));document.querySelector('#catalog-count').textContent=`${list.length} 条文献记录`;document.querySelector('#catalog-grid').innerHTML=list.length?evidenceCards(list):'<div class="empty-state">没有找到对应记载，试试其他关键词。</div>';}

function dna(id){
  const record=evidence.find(item=>item.id===id);
  catalog();
  if(record)showEvidence(id);else toast('该旧图案没有逐图依据，已移出资料库；请查阅有来源的文献条目。');
}

function recognize(){
 main.innerHTML=`<div class="wrap page">${pageHead('从图像，读懂纹样。','先提取视觉色彩，再以六维 DNA 连接你的创作。',tag())}<div class="recognize-layout"><div><div class="upload-zone" id="upload-zone"><div id="upload-preview"><div class="upload-mark">${icon('spark')}</div><h2>放入一幅纹样</h2><p>拖拽图像到这里，或选择本地图片</p></div><label class="btn secondary upload-button">选择图片<input id="image-input" type="file" accept="image/jpeg,image/png,image/webp"></label><small>JPG / PNG / WebP · 最大 5 MB</small></div><div class="upload-colors" id="upload-colors"></div></div><div class="recognize-info"><h2>看见纹样的六个维度</h2><p>类别、元素、色彩、构图、寓意与地域。<br>把视觉信息转化为可继续探索的结构。</p><div class="recognize-steps"><div><span>01</span><strong>提取图像主色</strong><p>在浏览器本地完成，图像不会发送给 AI。</p></div><div><span>02</span><strong>选择一枚参考纹样</strong><p>人工选择，用样例了解六维 DNA。</p></div><div><span>03</span><strong>进入数字共创</strong><p>将提取的配色应用到可编辑纹样。</p></div></div><label class="field-label" for="sample-pattern">参考纹样</label><select id="sample-pattern">${patterns.map(p=>`<option value="${p.id}">${e(p.name)}</option>`).join('')}</select><button id="analyze-image" class="btn primary full">使用样例探索 DNA <span>↗</span></button><p class="notice">当前为主色提取与人工选择演示。DeepSeek 仅提供文本创作建议；真实图像识别尚未接入。</p></div></div></div>`;
 let colors=null,objectUrl=null,uploaded=false,alive=true;
 cleanup=()=>{alive=false;if(objectUrl)URL.revokeObjectURL(objectUrl);};
 const process=async file=>{
  if(!file)return;
  if(!['image/jpeg','image/png','image/webp'].includes(file.type)||file.size>5*1024*1024){toast('请选择 5 MB 以内的 JPG、PNG 或 WebP 图片');return;}
  try{const bitmap=await createImageBitmap(file);if(bitmap.width*bitmap.height>20000000){bitmap.close();throw new Error('图片像素过大，请先缩小');}const canvas=document.createElement('canvas');canvas.width=80;canvas.height=80;const ctx=canvas.getContext('2d',{willReadFrequently:true});ctx.drawImage(bitmap,0,0,80,80);bitmap.close();const data=ctx.getImageData(0,0,80,80).data,bins=new Map();for(let i=0;i<data.length;i+=4){if(data[i+3]<128)continue;const rgb=[data[i],data[i+1],data[i+2]].map(v=>Math.min(255,Math.round(v/32)*32));const key=rgb.map(v=>v.toString(16).padStart(2,'0')).join('');bins.set(key,(bins.get(key)||0)+1);}colors=[...bins].sort((a,b)=>b[1]-a[1]).slice(0,3).map(x=>'#'+x[0]);while(colors.length<3)colors.push(palettes[0].colors[colors.length]);if(!alive)return;if(objectUrl)URL.revokeObjectURL(objectUrl);objectUrl=URL.createObjectURL(file);document.querySelector('#upload-preview').innerHTML=`<img src="${objectUrl}" alt="待提取主色的本地图像">`;document.querySelector('#upload-colors').innerHTML=`<span>图像主色</span>${colors.map(c=>`<span class="color-chip"><i style="background:${c}"></i>${c}</span>`).join('')}`;if(patterns.length)document.querySelector('#analyze-image').innerHTML='使用主色进入共创 ↗';uploaded=true;}catch(err){toast(err.message||'无法读取这张图片，请检查格式');}
 };
 document.querySelector('#image-input').onchange=event=>process(event.target.files[0]);
 const zone=document.querySelector('#upload-zone');zone.ondragover=ev=>{ev.preventDefault();zone.classList.add('dragover');};zone.ondragleave=()=>zone.classList.remove('dragover');zone.ondrop=ev=>{ev.preventDefault();zone.classList.remove('dragover');process(ev.dataTransfer.files[0]);};
 document.querySelector('#analyze-image').disabled=!patterns.length;document.querySelector('#sample-pattern').disabled=!patterns.length;if(!patterns.length){document.querySelector('#analyze-image').textContent='等待经核验的图案素材';document.querySelector('.notice').textContent='可提取本地图像主色；图案原图待核验，暂不提供样例识别与自动套用。';}
 document.querySelector('#analyze-image').onclick=()=>{const id=document.querySelector('#sample-pattern').value;if(uploaded){design.patternId=id;design.colors=colors;delete design.objects;delete design.schemaVersion;persistDraft();location.hash='/studio';}else location.hash=`/dna/${id}`;};
}

function persistDraft(){try{writeLocal('draft',design);}catch{toast('浏览器存储不可用，请导出 JSON 保留设计');}}
function studio(){
 cleanup=renderStudio({root:main,patterns,getDesign:()=>design,onChange:next=>{design=next;persistDraft();},onSave:saveVersion,onExport:exportPng,onExportJson:()=>{download(new Blob([JSON.stringify(design,null,2)],{type:'application/json'}),'青绣-设计参数.json');toast('设计参数已导出');}});
}
function saveVersion(){try{const works=readLocal('works',[]);let work=works.find(x=>x.id===design.workId);if(!work){work={id:crypto.randomUUID(),title:design.title||'我的青绣创作',versions:[]};works.unshift(work);design.workId=work.id;}work.title=design.title||work.title;work.design=structuredClone(design);work.updatedAt=new Date().toISOString();work.versions.push({id:crypto.randomUUID(),date:work.updatedAt,design:structuredClone(design)});writeLocal('works',works);persistDraft();toast(`已在当前浏览器保存版本 V${work.versions.length}`);}catch{toast('保存失败，浏览器存储已满或不可用，请导出作品');}}
async function exportPng(){
 if(!design.objects||design.objects.some(item=>!isEditableAsset(item.asset))){toast('含未经核验的图案，暂停图像导出；可导出 JSON 保留参数');return;}
 try{const canvas=await composeCanvas(design,1200);const blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/png'));if(!blob)throw new Error('图像导出失败');download(blob,'青绣-共创作品.png');toast('1200 × 1200 PNG 已导出');}catch(error){toast(error.message||'导出失败，请先导出 JSON');}
}

function workPreviewHtml(document,id){if(!document.objects||document.objects.some(item=>!isEditableAsset(item.asset)))return '<p class="work-blocked-preview">旧图案未通过来源核验<br>保留参数，暂停图片展示</p>';return `<img data-composition-preview="${id}" alt="多图案共创作品预览">`;}
function hydrateWorkPreviews(list){for(const work of list){if(!work.design.objects||work.design.objects.some(item=>!isEditableAsset(item.asset)))continue;const element=main.querySelector(`[data-composition-preview="${work.id}"]`);composeCanvas(work.design,600).then(canvas=>{if(element?.isConnected)element.src=canvas.toDataURL('image/webp',.9);}).catch(()=>{if(element?.isConnected)element.alt='预览暂不可用，可继续编辑';});}}
function works(){
 const list=readLocal('works',[]);
 main.innerHTML=`<div class="wrap page">${pageHead('我的灵感档案','留住每一次创作，也留住它的来路。','<a class="btn primary" href="#/studio" data-new-design>开始新创作</a>')}<div class="works-notice">作品与版本保存在当前浏览器；清理浏览器数据会移除记录。可导出 JSON 留存。</div>${list.length?`<div class="pattern-grid works-grid">${list.map(w=>`<article class="work-card"><div class="work-preview" style="background:${e(w.design.background)}">${workPreviewHtml(w.design,w.id)}</div><div class="work-body"><small>${new Date(w.updatedAt).toLocaleString('zh-CN')} · ${w.versions.length} 个版本</small><h2>${e(w.title)}</h2><div class="work-actions"><button class="btn secondary" data-open-work="${w.id}">继续编辑</button><button class="text-link" data-show-history="${w.id}">版本历史</button></div><div class="version-list" id="versions-${w.id}" hidden>${w.versions.map((v,i)=>`<div><span>V${i+1} · ${new Date(v.date).toLocaleTimeString('zh-CN')}</span><button data-restore-work="${w.id}" data-version="${i}">恢复此版</button></div>`).join('')}</div></div></article>`).join('')}</div>`:`<div class="empty-state large"><span>✳</span><h2>你的第一枚数字纹样，从这里开始。</h2><p>进入共创工坊，调整纹样并点击“保存版本”。</p><a class="btn primary" href="#/studio">打开共创工坊</a></div>`}</div>`;
 hydrateWorkPreviews(list);
}

function insights(){
 main.innerHTML=`<div class="wrap page">${pageHead('让纹样，也让数据说话。','从分类、色彩与地域，观察纹样之间的联系。',tag())}<div class="insight-filters"><div><label for="region-filter">地域</label><select id="region-filter"><option>全部</option>${[...new Set(patterns.map(p=>p.region))].map(r=>`<option ${r===region?'selected':''}>${e(r)}</option>`).join('')}</select></div><span>基于当前 ${patterns.length} 枚样例纹样 · 地域关联仅用于演示</span><button class="text-link" id="reset-filter">重置筛选</button></div><div class="kpi-row" id="kpis"></div><div class="chart-grid"><section class="chart-panel wide"><div class="chart-title"><h2>纹样元素与地域的连接</h2><small>点击节点可切换地域筛选</small></div><div id="relation-chart" class="chart graph-chart"></div></section><section class="chart-panel"><div class="chart-title"><h2>纹样类别</h2><small>按当前筛选聚合</small></div><div id="category-chart" class="chart"></div></section><section class="chart-panel"><div class="chart-title"><h2>地域样例分布</h2><small>纹样数量 / 枚</small></div><div id="region-chart" class="chart"></div></section><section class="chart-panel wide"><div class="chart-title"><h2>传统色彩的数字切片</h2><small>样例 DNA 色值出现次数</small></div><div id="color-chart" class="chart short-chart"></div></section></div><p class="notice">统计来自课程样例的实际聚合，不代表青海非遗总量、真实地域分布或平台运营数据。</p></div>`;
 document.querySelector('#region-filter').onchange=ev=>{region=ev.target.value;renderCharts();};document.querySelector('#reset-filter').onclick=()=>{region='全部';document.querySelector('#region-filter').value='全部';renderCharts();};renderCharts();
}
function renderCharts(){
 cleanup();cleanup=()=>{};
 charts.forEach(x=>x.dispose());charts=[];
 const list=patterns.filter(p=>region==='全部'||p.region===region),cats={},regions={},colors={};
 list.forEach(p=>{cats[p.category]=(cats[p.category]||0)+1;regions[p.region]=(regions[p.region]||0)+1;(p.dna?.colors||palettes[0].colors).forEach(c=>colors[c]=(colors[c]||0)+1);});
 document.querySelector('#kpis').innerHTML=[['纹样样例',list.length,'枚可探索纹样'],['纹样类别',Object.keys(cats).length,'类创作语言'],['地域关联',Object.keys(regions).length,'个演示地域'],['六维 DNA',6,'个结构化维度']].map(([label,n,unit])=>`<div><span>${label}</span><strong>${n.toString().padStart(2,'0')}</strong><small>${unit}</small></div>`).join('');
 if(!window.echarts){document.querySelector('.chart-grid').innerHTML='<p class="notice">ECharts 文件未加载，请检查本地依赖。</p>';return;}
 const reduced=matchMedia('(prefers-reduced-motion: reduce)').matches;
 const common={animation:!reduced,color:['#24495E','#BE925B','#4C8581','#B7614C'],textStyle:{fontFamily:'Microsoft YaHei, sans-serif',color:'#607078'},tooltip:{trigger:'item'},aria:{enabled:true}};
 const create=(id,option)=>{const chart=echarts.init(document.getElementById(id),null,{renderer:'svg'});chart.setOption({...common,...option});charts.push(chart);return chart;};
 create('category-chart',{legend:{bottom:0,icon:'circle'},series:[{type:'pie',radius:['47%','72%'],center:['50%','44%'],label:{show:false},emphasis:{label:{show:true,formatter:'{b}\n{c} 枚',fontSize:18}},data:Object.entries(cats).map(([name,value])=>({name,value}))}]});
 const bar=create('region-chart',{grid:{top:24,bottom:32,left:48,right:20},xAxis:{type:'category',data:Object.keys(regions),axisLine:{lineStyle:{color:'#D5D8D4'}},axisTick:{show:false}},yAxis:{type:'value',minInterval:1,splitLine:{lineStyle:{color:'#E9EBE7'}}},series:[{type:'bar',barWidth:36,data:Object.values(regions),itemStyle:{borderRadius:[3,3,0,0]}}]});bar.on('click',x=>{region=x.name;document.querySelector('#region-filter').value=region;renderCharts();});
 const allRegions=[...new Set(patterns.map(p=>p.region))];const nodes=[{name:'青绣 DNA',x:300,y:150,symbolSize:76,itemStyle:{color:'#182E43'},label:{color:'#F7F5EF'}}],links=[];
 allRegions.forEach((r,i)=>{const angle=i*2*Math.PI/allRegions.length;nodes.push({name:r,x:300+Math.cos(angle)*170,y:150+Math.sin(angle)*100,symbolSize:region===r?58:48,itemStyle:{color:region===r?'#BC5B43':'#B99560'},label:{color:'#fff'}});links.push({source:'青绣 DNA',target:r});});
 list.forEach((p,i)=>{const angle=(i+.3)*2*Math.PI/Math.max(list.length,1);nodes.push({name:p.name,x:300+Math.cos(angle)*270,y:150+Math.sin(angle)*145,symbolSize:24,itemStyle:{color:'#608E8A'},label:{position:'bottom',fontSize:12}});links.push({source:p.region,target:p.name});});
 const graph=create('relation-chart',{series:[{type:'graph',layout:'none',roam:false,data:nodes,links,label:{show:true,fontSize:13},lineStyle:{color:'#B99560',opacity:.5,curveness:.1},emphasis:{focus:'adjacency'},edgeSymbol:['none','none']}]});graph.on('click',x=>{if(allRegions.includes(x.name)){region=region===x.name?'全部':x.name;document.querySelector('#region-filter').value=region;renderCharts();}});
 create('color-chart',{grid:{left:80,right:30,top:15,bottom:24},xAxis:{type:'value',minInterval:1,splitLine:{lineStyle:{color:'#E9EBE7'}}},yAxis:{type:'category',data:Object.keys(colors),axisTick:{show:false},axisLine:{show:false}},series:[{type:'bar',barWidth:18,data:Object.entries(colors).map(([name,value])=>({value,itemStyle:{color:name,borderColor:'#CCD2CC',borderWidth:1}})),label:{show:true,position:'right',color:'#607078'}}]});
 const observer=new ResizeObserver(()=>charts.forEach(x=>x.resize()));document.querySelectorAll('.chart').forEach(el=>observer.observe(el));cleanup=()=>observer.disconnect();
}

async function explain(prompt,targetId,buttonId){const target=document.getElementById(targetId),button=document.getElementById(buttonId);button.disabled=true;target.textContent='正在整理创作建议…';try{if(!session.deepseekConfigured){await new Promise(r=>setTimeout(r,500));target.textContent='本地样例说明：以靛青作底，金色勾勒结构，朱红作为花瓣主色。可试试径向阵列，先用八次重复建立秩序，再调整旋转角度。以上为创作建议，不是经考证的文化解释。配置后端 DeepSeek 密钥后，可切换为真实文本生成。';}else{const result=await api('ai/explain',{method:'POST',body:JSON.stringify({prompt})});target.textContent=`DeepSeek · AI 生成，待核验\n${result.text}`;}}catch(err){target.textContent=err.message;}finally{button.disabled=false;}}

function route(){
 closeDetails(true);
 if(document.querySelector('#studio-canvas'))persistDraft();
 cleanup();cleanup=()=>{};charts.forEach(x=>x.dispose());charts=[];
 const [page='home',id]=location.hash.replace(/^#\/?/,'').split('/');
 const name=page||'home';document.querySelectorAll('[data-nav]').forEach(el=>{el.classList.toggle('active',el.dataset.nav===name);if(el.dataset.nav===name)el.setAttribute('aria-current','page');else el.removeAttribute('aria-current');});
 document.querySelector('.site-header').classList.remove('menu-open');document.querySelector('.menu-toggle').setAttribute('aria-expanded','false');
 ({home,catalog,recognize,studio,works,insights,dna:()=>dna(id)}[name]||home)();
 window.scrollTo({top:0,behavior:'instant'});document.title=`${({home:'数字展厅',catalog:'纹样图鉴',recognize:'图像与 DNA',studio:'数字共创工坊',works:'我的作品',insights:'数据洞察',dna:'纹样 DNA'}[name]||'数字展厅')} · 青绣 DNA`;
}

document.addEventListener('click',event=>{
 const newDesign=event.target.closest('[data-new-design]');if(newDesign){design={patternId:'1',rotation:0,scale:1,count:8,layout:'SINGLE',flipX:false,flipY:false,background:'#182E43',colors:[...palettes[0].colors]};persistDraft();}
 const b=event.target.closest('button');if(!b)return;
 if(b.hasAttribute('data-open-sources'))showSources();
 if(b.dataset.evidence)showEvidence(b.dataset.evidence);
 if(b.dataset.favorite){const id=b.dataset.favorite;favorites.has(id)?favorites.delete(id):favorites.add(id);try{writeLocal('favorites',[...favorites]);}catch{toast('收藏存储不可用');}b.textContent=favorites.has(id)?'♥':'♡';b.classList.toggle('active',favorites.has(id));b.setAttribute('aria-pressed',favorites.has(id));b.setAttribute('aria-label',`${favorites.has(id)?'取消收藏':'收藏'}${findPattern(id).name}`);if(catalogFilter==='我的收藏'&&document.querySelector('#catalog-grid'))refreshCatalog();}
 if(b.dataset.category){catalogFilter=b.dataset.category;catalog();}
 if(b.dataset.startPattern&&!patterns.some(item=>item.id===b.dataset.startPattern)){toast('该图案来源尚未核验，暂不可使用');return;}
 if(b.dataset.startPattern){design={...design,patternId:b.dataset.startPattern,colors:findPattern(b.dataset.startPattern).dna?.colors||[...palettes[0].colors]};delete design.workId;delete design.objects;delete design.schemaVersion;persistDraft();location.hash='/studio';}
 if(b.dataset.dnaDimension){const copy={类别:'类别将纹样归入可检索的结构。点击图鉴分类，可找到使用相近视觉语言的样例。',元素:'元素是形态的基本单元。进入工坊后，同一花瓣可以通过旋转与重复形成新构图。',色彩:'色值可直接用于数字设计。上传页面能在本地提取图像主色，再应用到这枚纹样。',构图:'对称与重复是可计算的设计参数。工坊提供单纹、环形和平铺三种构图。',寓意:'这里记录的是数字创作联想。文化事实需参考可靠来源，并经过人工审核。',地域:'地域仅用于关联查询演示，不能根据一张纹样图片直接确认来源。'};document.querySelector('#dna-detail').textContent=copy[b.dataset.dnaDimension];document.querySelectorAll('.dna-row').forEach(el=>el.classList.toggle('selected',el===b));}
 if(b.dataset.openWork){const w=readLocal('works',[]).find(x=>x.id===b.dataset.openWork);if(w){design={...w.design,workId:w.id};persistDraft();location.hash='/studio';}}
 if(b.dataset.showHistory){const el=document.getElementById('versions-'+b.dataset.showHistory);el.hidden=!el.hidden;}
 if(b.dataset.restoreWork){try{const list=readLocal('works',[]),w=list.find(x=>x.id===b.dataset.restoreWork);const v=w.versions[Number(b.dataset.version)];w.design=structuredClone(v.design);w.updatedAt=new Date().toISOString();w.versions.push({id:crypto.randomUUID(),date:w.updatedAt,restoredFrom:v.id,design:structuredClone(v.design)});writeLocal('works',list);toast(`已恢复为新版本 V${w.versions.length}，原历史已保留`);works();}catch{toast('恢复失败，请先导出保留设计');}}
});
document.querySelector('.menu-toggle').onclick=event=>{const open=document.querySelector('.site-header').classList.toggle('menu-open');event.currentTarget.setAttribute('aria-expanded',open);};
window.addEventListener('hashchange',route);
window.addEventListener('beforeunload',persistDraft);
try{await connect();const data=await api('catalog');patterns=data.items;await loadMediaManifest();patterns=patterns.filter(item=>isEditableAsset(item.asset));evidence=(await loadEvidence()).records;route();}catch(err){main.innerHTML=`<div class="wrap page empty-state"><h1>暂时无法展开纹样</h1><p>${e(err.message)}</p><button class="btn primary" id="retry-app">重新加载</button></div>`;document.querySelector('#retry-app').onclick=()=>location.reload();}


