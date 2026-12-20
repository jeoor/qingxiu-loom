import {base} from './api.js?v=20261220a';
import {loadMotifImage,validateComposition,canvasSettings} from './raster-assets.js?v=20261220a';

let library;
function loadFabric(){
  if(window.fabric)return Promise.resolve(window.fabric);
  if(!library)library=new Promise((resolve,reject)=>{const script=document.createElement('script');script.src=`${base}assets/vendor/fabric/fabric.min.js`;script.onload=()=>resolve(window.fabric);script.onerror=()=>{library=null;script.remove();reject(new Error('画布组件加载失败'));};document.head.append(script);});
  return library;
}

/** Fabric owns pointer transforms; this adapter keeps the portable domain document authoritative. */
export async function createPatternEditor(host,{onBeforeChange,onCommit,onSelect,onError}){
  const fabric=await loadFabric();
  if(!host.isConnected)return null;
  const element=document.createElement('canvas');element.setAttribute('aria-label','多图案编辑画布，可选择后拖放，使用边角缩放和上方手柄旋转');
  host.replaceChildren(element);host.classList.add('has-object-editor');
  const canvas=new fabric.Canvas(element,{width:600,height:600,selection:false,selectionKey:null,preserveObjectStacking:true,backgroundColor:'#182E43'});
  let disposed=false,renderRevision=0,currentDocument=null,currentSignature='',selectedId=null,loading=false;
  const registry=new Map();
  const select=()=>{if(loading)return;const object=canvas.getActiveObject();selectedId=object?.motifId||null;onSelect(selectedId);};
  canvas.on('selection:created',select);canvas.on('selection:updated',select);canvas.on('selection:cleared',select);
  canvas.on('before:transform',()=>{if(!loading)onBeforeChange();});
  canvas.on('object:modified',({target})=>{
    if(loading||!currentDocument||!target?.motifId)return;
    const next=structuredClone(currentDocument),item=next.objects.find(x=>x.id===target.motifId);if(!item)return;
    const surface=canvasSettings(next);
    item.left=Math.max(-300,Math.min(1200,surface.width+300,Math.round(target.left*10)/10));item.top=Math.max(-300,Math.min(1200,surface.height+300,Math.round(target.top*10)/10));
    item.width=Math.max(20,Math.min(1000,Math.round(target.getScaledWidth()*10)/10));item.angle=Math.round((target.angle%360+360)%360);item.flipX=!!target.flipX;item.flipY=!!target.flipY;
    target.set({left:item.left,top:item.top,angle:item.angle,scaleX:item.width/target.width,scaleY:item.width/target.width});target.setCoords();canvas.requestRenderAll();
    currentDocument=next;currentSignature=JSON.stringify(next);onCommit(next,selectedId);
  });
  function resize(){
    if(disposed)return;
    const parent=host.parentElement;
    const maxWidth=Math.max(1,parent?.clientWidth||host.clientWidth);
    const maxHeight=Math.max(1,parent?.clientHeight||host.clientHeight);
    const size=Math.max(160,Math.floor(Math.min(maxWidth,maxHeight)));
    host.style.width=size+'px';host.style.height=size+'px';
    const logical=canvasSettings(currentDocument||{}).width;
    canvas.setDimensions({width:size,height:size});
    canvas.setViewportTransform([size/logical,0,0,size/logical,0,0]);
    canvas.requestRenderAll();
  }
  const observer=new ResizeObserver(resize);observer.observe(host);resize();
  async function update(design,selectId=selectedId){
    if(disposed)return;
    const signature=JSON.stringify(design);if(signature===currentSignature){if(selectId!==selectedId){selectedId=selectId;if(selectId&&registry.has(selectId))canvas.setActiveObject(registry.get(selectId));else canvas.discardActiveObject();canvas.requestRenderAll();}return;}
    validateComposition(design);const token=++renderRevision;loading=true;
    try{
      const sources=await Promise.all(design.objects.map(item=>loadMotifImage(item.asset)));
      if(disposed||token!==renderRevision)return;
      const validIds=new Set(design.objects.map(item=>item.id));
      for(const [id,object] of registry)if(!validIds.has(id)){canvas.remove(object);object.dispose();registry.delete(id);}
      for(let index=0;index<design.objects.length;index++){
        const item=design.objects[index];let object=registry.get(item.id);
        if(!object||object.assetId!==item.asset){
          if(object){canvas.remove(object);object.dispose();}
          object=new fabric.FabricImage(sources[index].image,{originX:'center',originY:'center',cornerStyle:'circle',cornerColor:'#F7F5EF',cornerStrokeColor:'#AD8148',borderColor:'#AD8148',transparentCorners:false,cornerSize:12,padding:5,lockScalingFlip:true});
          object.motifId=item.id;object.assetId=item.asset;registry.set(item.id,object);canvas.add(object);
        }
        object.set({left:item.left,top:item.top,angle:item.angle,flipX:item.flipX,flipY:item.flipY,scaleX:item.width/sources[index].width,scaleY:item.width/sources[index].width});
        object.setCoords();canvas.moveObjectTo(object,index);
      }
      canvas.backgroundColor=canvasSettings(design).background;currentDocument=structuredClone(design);currentSignature=signature;selectedId=selectId;
      if(selectId&&registry.has(selectId))canvas.setActiveObject(registry.get(selectId));
      else canvas.discardActiveObject();
      resize();
      canvas.requestRenderAll();host.dataset.editorReady='true';host.dataset.objectCount=String(design.objects.length);
    }catch(error){if(!disposed&&token===renderRevision)onError(error.message);}
    finally{if(token===renderRevision)loading=false;}
  }
  return {update,select(id){if(id&&registry.has(id))canvas.setActiveObject(registry.get(id));else canvas.discardActiveObject();canvas.requestRenderAll();},dispose(){if(disposed)return;disposed=true;++renderRevision;observer.disconnect();host.classList.remove('has-object-editor');delete host.dataset.editorReady;delete host.dataset.objectCount;return canvas.dispose();}};
}
