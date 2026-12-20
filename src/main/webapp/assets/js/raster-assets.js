import {newId} from './ids.js';
import {base} from './api.js?v=20261220a';

let manifest,imagebedMap={};
const images = new Map();
function assetCdnOrigin(){
  if(typeof document==='undefined'||typeof document.querySelector!=='function')return '';
  const meta=document.querySelector('meta[name="qingxiu-asset-cdn"]');
  const value=meta?.content?.trim()||'';
  if(!value)return '';
  try{
    const url=new URL(value);
    return url.protocol==='https:'?url.origin:'';
  }catch{return '';}
}
export async function loadMediaManifest(){
  if(!manifest){
    const cdnOrigin=assetCdnOrigin();
    const [mediaResponse,mapResponse]=await Promise.all([
      fetch(`${base}assets/data/media-manifest.json?v=20261220b`,{cache:'no-cache'}),
      cdnOrigin?fetch(`${base}assets/data/imagebed-map.json?v=20261220b`,{cache:'no-cache'}).catch(()=>null):Promise.resolve(null)
    ]);
    if(!mediaResponse.ok)throw new Error('素材清单暂不可用');
    manifest=(await mediaResponse.json()).assets;
    imagebedMap=mapResponse?.ok?await mapResponse.json():{};
  }
  return manifest;
}
function assetSrc(pathValue){
  if(!pathValue)return '';
  if(/^https?:\/\//i.test(pathValue))return pathValue;
  // Historical imagebed URLs are only an explicit opt-in for deployments that
  // configure ASSET_CDN_ORIGIN; clones and local dev always serve bundled assets.
  const cdnOrigin=assetCdnOrigin();
  if(cdnOrigin){
    const mapped=imagebedMap[pathValue]?.url;
    if(mapped){
      try{if(new URL(mapped).origin===cdnOrigin)return mapped;}catch{/* fall through to local */}
    }
  }
  return base+pathValue;
}
function approvedDisplayVariant(entry){
  const variant=entry?.displayVariant;
  const approved=variant?.reviewStatus==='APPROVED_FOR_DISPLAY'
    ||(entry?.workbenchEligible===true&&variant?.reviewStatus==='APPROVED_FOR_WORKBENCH');
  if(!variant||!approved||variant.sourceType!=='AI_GENERATED'||variant.masterMotifId!==entry.id)return null;
  if(typeof variant.image!=='string'||!/^assets\/images\/[A-Za-z0-9/_-]+\.(png|webp|jpg|jpeg)$/.test(variant.image))return null;
  return variant;
}
export function galleryUrl(asset){
  const entry=manifest?.find(item=>item.id===asset),variant=approvedDisplayVariant(entry);
  return isStudioAsset(asset)&&variant?assetSrc(variant.image):'';
}
export async function refreshMediaManifest(){
  manifest=undefined;imagebedMap={};
  return loadMediaManifest();
}
export function isEditableAsset(asset){
  const entry=manifest?.find(item=>item.id===asset);
  return !!(entry?.editable===true&&entry.displayAllowed===true&&entry.verificationStatus==='VERIFIED'&&entry.sourceType==='REAL'&&entry.rightsStatus==='CLEARED'&&entry.originEvidence?.sourceId&&entry.originEvidence?.referenceImageId);
}
export function isStudioAsset(asset){
  const entry=manifest?.find(item=>item.id===asset);
  if(!entry||!approvedDisplayVariant(entry))return false;
  return isEditableAsset(asset)||entry.workbenchEligible===true;
}
export function canvasSettings(design){return design.canvas||{width:600,height:600,background:design.background||'#182E43'};}
export async function loadMotifImage(asset){
  await loadMediaManifest();
  const initial=manifest?.find(item=>item.id===asset);
  if(!isEditableAsset(asset)&&initial?.workbenchEligible!==true)throw new Error('该图案缺少真实原图及对应依据，已停止展示与使用');
  if(!images.has(asset))images.set(asset,(async()=>{
    const entry=(await loadMediaManifest()).find(x=>x.id===asset);
    const variant=approvedDisplayVariant(entry);
    if(!variant)throw new Error('该图案尚无当前 AI 提取重绘版本，暂不可用于工作台');
    // Canvas/PNG export needs readable pixels; the same-origin archive copy avoids unreliable CDN CORS.
    const response=await fetch(base+variant.image);if(!response.ok)throw new Error('纹样图片加载失败');
    const blob=await response.blob();
    const dataUrl=await new Promise((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(reader.result);reader.onerror=reject;reader.readAsDataURL(blob);});
    const image=new Image();image.src=dataUrl;await image.decode();
    return {image,dataUrl,width:image.naturalWidth,height:image.naturalHeight,sourceType:variant.sourceType};
  })().catch(error=>{images.delete(asset);throw error;}));
  return images.get(asset);
}
export function makeMotifObject(asset,options={}){
  if(!isStudioAsset(asset))throw new Error('图案素材尚未通过来源核验');
  return {id:newId(),asset,left:300,top:300,width:360,angle:0,flipX:false,flipY:false,...options};
}
export function ensureComposition(design,asset){
  const next=structuredClone(design),objects=Array.isArray(next.objects)?next.objects:(isStudioAsset(asset)?[makeMotifObject(asset,{angle:Number(next.rotation)||0,width:360*(Number(next.scale)||1),flipX:!!next.flipX,flipY:!!next.flipY})]:[]);
  next.canvas={...canvasSettings(next)};next.schemaVersion=3;
  next.objects=objects.filter(item=>isStudioAsset(item.asset));
  const rejected=objects.filter(item=>!isStudioAsset(item.asset));
  if(rejected.length)next.archivedObjects=[...(next.archivedObjects||[]),...rejected];
  delete next.background;
  return next;
}
export function validateComposition(design){
  const surface=canvasSettings(design);
  if(![surface.width,surface.height].every(value=>Number.isInteger(value)&&value>=300&&value<=1200)||surface.width!==surface.height||!/^#[0-9a-f]{6}$/i.test(surface.background))throw new Error('画布须为 300–1200 的正方形，并设置有效底色');
  if(!Array.isArray(design.objects)||design.objects.length>20)throw new Error('画布最多保留 20 个图案');
  const seen=new Set();
  for(const item of design.objects){
    if(!item.id||seen.has(item.id)||!isStudioAsset(item.asset))throw new Error('图案 ID、素材或来源核验不合法');seen.add(item.id);
    if(![item.left,item.top,item.width,item.angle].every(Number.isFinite)||item.width<20||item.width>1000||Math.abs(item.left)>1200||Math.abs(item.top)>1200)throw new Error('图案变换超出允许范围');
  }
}
export async function composeCanvas(design,size=1200){
  validateComposition(design);
  const loaded=await Promise.all(design.objects.map(item=>loadMotifImage(item.asset)));
  const canvas=document.createElement('canvas');canvas.width=canvas.height=size;
  const surface=canvasSettings(design);
  const ctx=canvas.getContext('2d');ctx.scale(size/surface.width,size/surface.height);ctx.fillStyle=surface.background;ctx.fillRect(0,0,surface.width,surface.height);
  design.objects.forEach((item,index)=>{const source=loaded[index];const height=item.width*source.height/source.width;ctx.save();ctx.translate(item.left,item.top);ctx.rotate(item.angle*Math.PI/180);ctx.scale(item.flipX?-1:1,item.flipY?-1:1);ctx.drawImage(source.image,-item.width/2,-height/2,item.width,height);ctx.restore();});
  return canvas;
}

export function withSourceReferences(design){
  const ids=new Set(design.objects.map(item=>item.asset));
  const sourceReferences=(manifest||[]).filter(entry=>ids.has(entry.id)&&isStudioAsset(entry.id)).map(entry=>({assetId:entry.id,attribution:entry.attribution,license:entry.license,licenseUrl:entry.licenseUrl,referenceUrl:entry.originEvidence.referenceUrl,sourceSha256:entry.originEvidence.sourceSha256,extraction:entry.processing}));
  return {...design,sourceReferences};
}

export function attributionText(design){
  const references=withSourceReferences(design).sourceReferences;
  if(!references.length)return '';
  const credits=[...new Set(references.map(entry=>entry.attribution))];
  return ['青绣知作 · 共创作品署名与许可','本作品由数字提取的刺绣母题进行当代排布，不是历史原件复原。','',...credits,'','数字提取 / 当代排布。','许可：CC BY-NC 3.0（署名、非商业）','https://creativecommons.org/licenses/by-nc/3.0/'].join('\n');
}

export async function composeExportCanvas(design,size=1200){
  return composeCanvas(design,size);
}
