import {newId} from './ids.js';
/** Pure geometry: only the selected motif is replaced. Other layers and the canvas stay intact. */
export function proposeArrangement(design,selectedId,{kind,count=6,rows=2,columns=3,gap=24,ratio=1}={}){
  const item=design.objects.find(object=>object.id===selectedId);
  if(!item)throw new Error('请先选择一个图案');
  if(!['ring','grid'].includes(kind))throw new Error('不支持的排布方式');
  if(!Number.isFinite(gap)||gap<8||gap>80||!Number.isFinite(ratio)||ratio<=0||ratio>10)throw new Error('排布参数无效');
  if(!Number.isInteger(rows)||!Number.isInteger(columns)||rows<1||rows>4||columns<1||columns>4)throw new Error('行列范围为 1–4');
  const total=kind==='grid'?rows*columns:count;
  if(!Number.isInteger(total)||total<2||total>12)throw new Error('一次排布支持 2–12 枚图案');
  if(design.objects.length-1+total>20)throw new Error('应用后将超过 20 枚图案，请减少数量');
  const {width,height}=design.canvas;
  const edge=32,extent=Math.min(width,height)-edge*2;
  const diameterFactor=Math.hypot(1,ratio);
  let motifWidth,spacing,radius=0;
  if(kind==='ring'){
    const chord=2*Math.sin(Math.PI/total);
    radius=(extent-gap)/2/(1+chord/2);
    motifWidth=Math.min(item.width,(chord*radius-gap)/diameterFactor);
  }else motifWidth=Math.min(item.width,(extent-gap*(columns-1))/(columns*diameterFactor),(extent-gap*(rows-1))/(rows*diameterFactor));
  if(motifWidth<20)throw new Error('当前数量和间距无法放入画布，请减少数量或间距');
  const box=motifWidth*diameterFactor;
  spacing=box+gap;
  const halfX=kind==='ring'?radius+box/2:((columns-1)*spacing+box)/2;
  const halfY=kind==='ring'?radius+box/2:((rows-1)*spacing+box)/2;
  const cx=Math.max(edge+halfX,Math.min(width-edge-halfX,item.left));
  const cy=Math.max(edge+halfY,Math.min(height-edge-halfY,item.top));
  const motifs=Array.from({length:total},(_,index)=>{
    const angle=index*Math.PI*2/total-Math.PI/2;
    const left=cx+(kind==='ring'?Math.cos(angle)*radius:(index%columns-(columns-1)/2)*spacing);
    const top=cy+(kind==='ring'?Math.sin(angle)*radius:(Math.floor(index/columns)-(rows-1)/2)*spacing);
    const copy={...item,id:index===0?item.id:newId(),left,top,width:motifWidth};
    delete copy.groupId;delete copy.layoutOrigin;return copy;
  });
  const next=structuredClone(design),index=next.objects.findIndex(object=>object.id===selectedId);
  next.objects.splice(index,1,...motifs);
  return {design:next,added:total-1,total,otherCount:design.objects.length-1,autoSized:motifWidth<item.width,centerAdjusted:cx!==item.left||cy!==item.top};
}


