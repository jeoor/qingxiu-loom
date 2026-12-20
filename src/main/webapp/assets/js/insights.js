import {api,base} from './api.js?v=20261220a';
import {registerPageActions} from './site-commands.js?v=20261220b';
import {setError,clearState} from './ui-state.js?v=20261220b';

const FOCUSABLE_CHARTS=new Set(['registry-chart','asset-category-chart','dna-dimension-chart','sample-chart','color-chart','category-dna-chart']);
const focusTimers=new WeakMap();
const focusOriginalStyles=new WeakMap();
function focusChart(chartId){
  if(!FOCUSABLE_CHARTS.has(chartId))throw new Error('不支持聚焦这张图表');
  const element=document.getElementById(chartId);
  if(!element)throw new Error('当前洞察页找不到这张图表');
  const panel=element.closest('.chart-panel')||element;
  if(!focusOriginalStyles.has(panel))focusOriginalStyles.set(panel,{outline:panel.style.outline,outlineOffset:panel.style.outlineOffset,boxShadow:panel.style.boxShadow,transition:panel.style.transition});
  clearTimeout(focusTimers.get(panel));
  panel.style.transition='outline-color .25s ease, box-shadow .25s ease';
  panel.style.outline='2px solid #BE925B';
  panel.style.outlineOffset='6px';
  panel.style.boxShadow='0 0 0 6px rgba(190,146,91,.18)';
  element.scrollIntoView({behavior:'smooth',block:'center'});
  const timer=setTimeout(()=>{
    focusTimers.delete(panel);
    const previous=focusOriginalStyles.get(panel);
    focusOriginalStyles.delete(panel);
    if(!previous)return;
    panel.style.outline=previous.outline;
    panel.style.outlineOffset=previous.outlineOffset;
    panel.style.boxShadow=previous.boxShadow;
    panel.style.transition=previous.transition;
  },2200);
  focusTimers.set(panel,timer);
}

export async function mountInsights(){
  try{return await renderInsights();}
  catch(error){
    document.querySelectorAll('.chart').forEach(element=>setError(element,{title:'图表暂时无法绘制',detail:error.message||'请稍后重试。',retry:()=>location.reload()}));
    throw error;
  }
}

async function renderInsights(){
  const data=await api('analytics');
  if(!window.echarts)await new Promise((resolve,reject)=>{const script=document.createElement('script');script.src=base+'assets/vendor/echarts.min.js';script.onload=resolve;script.onerror=()=>reject(new Error('图表组件暂不可用'));document.head.append(script);});
  const reduced=false;
  const ink='#182E43', muted='#607078', gold='#BE925B';
  const common={animation:!reduced,color:['#1c3a4f','#b1834f','#3f7269','#a94b43'],textStyle:{fontFamily:'Microsoft YaHei, sans-serif',color:muted},axisLine:{lineStyle:{color:'#b9a98f'}},axisTick:{lineStyle:{color:'#b9a98f'}},tooltip:{trigger:'item'},aria:{enabled:true}};
  const charts=[];
  function create(id,option){const element=document.getElementById(id);if(!element)return null;element.replaceChildren();clearState(element);const chart=echarts.init(element,null,{renderer:'svg'});chart.setOption({...common,...option});charts.push(chart);return chart;}
  const total=data.assetCount||0;

  create('registry-chart',{legend:{bottom:10,icon:'circle'},title:{text:String(total+(data.documentCount||0)),subtext:'条登记记录',left:'center',top:'35%',textStyle:{fontSize:34,fontWeight:400,color:ink},subtextStyle:{fontSize:12}},series:[{type:'pie',radius:['55%','76%'],center:['50%','46%'],label:{show:false},data:[{name:'数字提取图案',value:total},{name:'文献名称',value:data.documentCount||0}]}]});

  const entries=Object.entries(data.categories||{});
  create('asset-category-chart',entries.length?{grid:{left:92,right:42,top:18,bottom:22},xAxis:{type:'value',axisLabel:{fontSize:10},splitLine:{lineStyle:{color:'#ddd0b9',type:'dashed'}}},yAxis:{type:'category',data:entries.map(([name])=>name),axisLabel:{fontSize:11,color:muted},axisLine:{show:false},axisTick:{show:false}},series:[{type:'bar',barWidth:14,data:entries.map(([name,value])=>({value})),itemStyle:{color:'#24495E'},label:{show:true,position:'right',fontSize:10}}]}:{title:{text:'暂无合格原图',subtext:'核验后按实际素材聚合',left:'center',top:'40%',textStyle:{fontSize:20,fontWeight:400},subtextStyle:{fontSize:13}}});

  const dimensionLabels=[['category','类别'],['elements','元素'],['colors','色彩'],['composition','构图'],['meaning','寓意'],['region','地域']];
  const dimensions=data.dimensions||{};
  const dnaData=dimensionLabels.map(([key,label])=>({name:label,value:dimensions[key]||0}));
  create('dna-dimension-chart',{grid:{left:66,right:52,top:18,bottom:24},xAxis:{type:'value',max:Math.max(total,1),axisLabel:{fontSize:10},splitLine:{lineStyle:{color:'#ddd0b9',type:'dashed'}}},yAxis:{type:'category',data:dnaData.map(item=>item.name),axisLabel:{fontSize:11,color:muted},axisLine:{show:false},axisTick:{show:false}},tooltip:{trigger:'axis',formatter:params=>{const item=dnaData[params[0].dataIndex];return `${item.name}：${item.value}/${total} 枚有记录`;}},series:[{type:'bar',barWidth:16,data:dnaData.map(item=>({value:item.value,itemStyle:{color:item.name==='寓意'?'#B7614C':item.name==='色彩'?'#BE925B':'#24495E'}})),label:{show:true,position:'right',fontSize:10,formatter:params=>`${params.value}/${total}`}}]});

  const sampleLabels={RECTANGULAR_SAMPLE:'矩形取样',MASKED_CUTOUT:'背景剥离'};
  const sampleData=Object.entries(data.sampleTypes||{}).map(([name,value])=>({name:sampleLabels[name]||name,value}));
  create('sample-chart',sampleData.length?{legend:{bottom:6,icon:'circle',textStyle:{fontSize:11}},series:[{type:'pie',radius:['44%','70%'],center:['50%','44%'],label:{show:false},data:sampleData}]}:{title:{text:'暂无取样记录',left:'center',top:'40%',textStyle:{fontSize:18,fontWeight:400}}});

  const colorHex={'墨绿':'#1f4d3a','明黄':'#f2c14e','朱红':'#c43b2f','橘红':'#e56b3f','橙红':'#d9542b','橙黄':'#e8a33d','正红':'#b52a2a','洋红':'#c2185b','深红':'#7f1d1d','深绿':'#14532d','湖蓝':'#2a7f8f','灰':'#8a8f8c','玫红':'#d94f70','白色':'#f5f2e9','米白':'#e8dfcf','粉红':'#e8a0b0','粉色':'#e6b3c0','紫红':'#7e2a53','翠绿':'#2e8b57','金黄':'#d4a017','靛蓝':'#264e70'};
  const colorData=Object.entries(data.colors||{}).sort((a,b)=>b[1]-a[1]).slice(0,10);
  create('color-chart',colorData.length?{grid:{left:70,right:42,top:14,bottom:24},xAxis:{type:'value',axisLabel:{fontSize:10},splitLine:{lineStyle:{color:'#ddd0b9',type:'dashed'}}},yAxis:{type:'category',data:colorData.map(([name])=>name),axisLabel:{fontSize:10,color:muted},axisLine:{show:false},axisTick:{show:false}},tooltip:{trigger:'axis',formatter:params=>`${params[0].name}：${params[0].value} 次`},series:[{type:'bar',barWidth:13,data:colorData.map(([name,value])=>({value,itemStyle:{color:colorHex[name]||'#BE925B'}})),label:{show:true,position:'right',fontSize:10}}]}:{title:{text:'暂无颜色记录',subtext:'空字段保持未知，不补造',left:'center',top:'36%',textStyle:{fontSize:18,fontWeight:400},subtextStyle:{fontSize:12}}});

  const categoryDimensions=data.categoryDimensions||{};
  const heatCategories=Object.keys(categoryDimensions);
  const heatData=[];
  heatCategories.forEach((category,y)=>{
    const totalForCategory=data.categories?.[category]||0;
    dimensionLabels.forEach(([key],x)=>{
      const count=categoryDimensions[category]?.[key]||0;
      const percent=totalForCategory?Math.round(count/totalForCategory*100):0;
      heatData.push([x,y,percent,count,totalForCategory]);
    });
  });
  create('category-dna-chart',heatCategories.length?{
    grid:{left:92,right:34,top:24,bottom:78},
    tooltip:{trigger:'item',formatter:params=>{const [x,y,percent,count,sum]=params.data;return `${heatCategories[y]} · ${dimensionLabels[x][1]}：${count}/${sum}（${percent}%）`;}},
    xAxis:{type:'category',data:dimensionLabels.map(([,label])=>label),axisLabel:{fontSize:10,color:muted},splitArea:{show:true}},
    yAxis:{type:'category',data:heatCategories,axisLabel:{fontSize:10,color:muted},splitArea:{show:true}},
    visualMap:{dimension:2,min:0,max:100,calculable:false,orient:'horizontal',left:'center',bottom:12,itemWidth:12,itemHeight:80,text:['有记录','未知'],textStyle:{fontSize:10,color:muted},inRange:{color:['#f4f0e6','#d8c6a0','#24495e']}},
    series:[{type:'heatmap',data:heatData,label:{show:true,fontSize:10,formatter:params=>String(params.data[3])},emphasis:{itemStyle:{shadowBlur:8,shadowColor:'#182e4350'}}}]
  }:{title:{text:'暂无类别数据',left:'center',top:'40%',textStyle:{fontSize:18,fontWeight:400}}});

  registerPageActions('insights',{
    'insights.focus_chart':async action=>{
      focusChart(String(action?.chartId??''));
    }
  });
  const observer=new ResizeObserver(()=>charts.forEach(chart=>chart.resize()));document.querySelectorAll('.chart').forEach(element=>observer.observe(element));
  window.addEventListener('pagehide',()=>{observer.disconnect();charts.forEach(chart=>chart.dispose());},{once:true});
}



