import {base} from './api.js?v=20261220a';
import {registerPageActions} from './site-commands.js?v=20261220a';

export async function mountPattern(){
  registerPageActions('pattern',{
    'pattern.open_reference':async()=>{
      const button=document.querySelector('[data-dialog-open="reference-dialog"]');
      const dialog=document.getElementById('reference-dialog');
      if(!button||!dialog)throw new Error('当前纹样没有可对照的来源图版');
      button.click();
      if(!dialog.open)throw new Error('来源图版弹窗未能打开，请刷新页面后重试');
    }
  });
  const element=document.getElementById('pattern-dna-chart');
  if(!element)return;
  let dna={};
  try{dna=JSON.parse(element.dataset.dna||'{}');}catch{dna={};}
  const swatchMap={'墨绿':'#1f4d3a','明黄':'#f2c14e','朱红':'#c43b2f','橘红':'#e56b3f','橙红':'#d9542b','橙黄':'#e8a33d','正红':'#b52a2a','洋红':'#c2185b','深红':'#7f1d1d','深绿':'#14532d','湖蓝':'#2a7f8f','灰':'#8a8f8c','玫红':'#d94f70','白色':'#f5f2e9','米白':'#e8dfcf','粉红':'#e8a0b0','粉色':'#e6b3c0','紫红':'#7e2a53','翠绿':'#2e8b57','金黄':'#d4a017','靛蓝':'#264e70'};
  document.querySelectorAll('.dna-swatch').forEach(swatch=>{swatch.style.background=swatchMap[swatch.dataset.color]||'#BE925B';});
  const dimensions=[
    ['category','类别','dna'],
    ['elements','元素','dna'],
    ['colors','色彩','dna'],
    ['composition','构图','dna'],
    ['meaning','寓意','dna'],
    ['region','地域','dna'],
  ];
  const names=dimensions.map(([,name])=>name);
  const counts=dimensions.map(([key])=>{
    const value=dna[key];
    if(Array.isArray(value))return value.filter(item=>String(item||'').trim()).length;
    return value===null||value===undefined||String(value).trim()===''?0:1;
  });
  if(!counts.some(Boolean)){
    element.innerHTML='<p class="chart-empty">这枚图样暂无可展示的维度记录。</p>';
    return;
  }
  const recorded=counts.filter(Boolean).length;
  const center=180,radius=112,labelRadius=146;
  const points=dimensions.map(([,name],index)=>{
    const angle=-Math.PI/2+index*Math.PI/3;
    const x=center+Math.cos(angle)*radius,y=center+Math.sin(angle)*radius;
    const lx=center+Math.cos(angle)*labelRadius,ly=center+Math.sin(angle)*labelRadius;
    const anchor=Math.cos(angle)>.2?'start':Math.cos(angle)<-.2?'end':'middle';
    return {name,count:counts[index],x,y,lx,ly,anchor,angle};
  });
  const nodes=points.map(point=>`<circle cx="${point.x.toFixed(1)}" cy="${point.y.toFixed(1)}" r="7" class="dna-node ${point.count?'recorded':'unknown'}"><title>${point.name}：${point.count?point.count+' 项':'未记录'}</title></circle>`).join('');
  const labels=points.map(point=>`<text x="${point.lx.toFixed(1)}" y="${point.ly.toFixed(1)}" text-anchor="${point.anchor}" class="dna-axis-label">${point.name}<tspan x="${point.lx.toFixed(1)}" dy="15" class="dna-axis-count">${point.count?point.count+' 项':'未记录'}</tspan></text>`).join('');
  const spokes=points.map(point=>`<line x1="${center}" y1="${center}" x2="${point.x.toFixed(1)}" y2="${point.y.toFixed(1)}" class="dna-spoke"/>`).join('');
  element.innerHTML=`<div class="dna-wheel"><svg viewBox="0 0 360 360" role="img" aria-label="六维证据轮，已记录 ${recorded} 个维度"><circle cx="${center}" cy="${center}" r="${radius}" class="dna-ring"/><circle cx="${center}" cy="${center}" r="${radius*.62}" class="dna-ring faint"/>${spokes}${nodes}${labels}<text x="${center}" y="${center-2}" text-anchor="middle" class="dna-center-number">${recorded}<tspan class="dna-center-total">/6</tspan></text><text x="${center}" y="${center+19}" text-anchor="middle" class="dna-center-label">有记录维度</text></svg><p class="dna-wheel-legend"><span><i class="recorded"></i>有记录</span><span><i class="unknown"></i>未记录</span></p></div>`;
  window.addEventListener('pagehide',()=>{element.innerHTML='';},{once:true});
}



