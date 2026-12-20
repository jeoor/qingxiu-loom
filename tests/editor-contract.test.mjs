import assert from 'node:assert/strict';
import {test} from 'node:test';
import {readFile} from 'node:fs/promises';
import {proposeArrangement} from '../src/main/webapp/assets/js/arrangement.js';

const motif={id:'selected',asset:'test-fixture',left:300,top:300,width:180,angle:27,flipX:true,flipY:false};
const documentModel={schemaVersion:3,canvas:{width:600,height:600,background:'#182E43'},objects:[{...motif},{...motif,id:'unrelated',left:70,top:85,width:55}]};

test('preview leaves baseline intact and preserves unrelated layers and canvas',()=>{
  const before=structuredClone(documentModel);
  for(const kind of ['ring','grid']){
    const proposal=proposeArrangement(documentModel,'selected',{kind});
    assert.deepEqual(documentModel,before);
    assert.deepEqual(proposal.design.canvas,before.canvas);
    assert.deepEqual(proposal.design.objects.find(item=>item.id==='unrelated'),before.objects[1]);
    assert.equal(proposal.design.objects.length,7);
    assert.equal(new Set(proposal.design.objects.map(item=>item.id)).size,7);
    assert.equal(proposal.design.objects.filter(item=>item.angle===27&&item.flipX).length,7);
  }
});

test('layout stays in bounds and rejects excess objects or invalid dimensions',()=>{
  const edgeModel=structuredClone(documentModel);edgeModel.objects[0].left=-100;edgeModel.objects[0].top=1000;
  const proposal=proposeArrangement(edgeModel,'selected',{kind:'ring',count:8});
  assert.ok(proposal.centerAdjusted);
  for(const item of proposal.design.objects.filter(item=>item.id!=='unrelated')){
    assert.ok(item.left-item.width/2>=0&&item.left+item.width/2<=600);
    assert.ok(item.top-item.width/2>=0&&item.top+item.width/2<=600);
  }
  const crowded=structuredClone(documentModel);crowded.objects.push(...Array.from({length:18},(_,i)=>({...motif,id:`extra-${i}`})));
  assert.throws(()=>proposeArrangement(crowded,'selected',{kind:'ring'}),/20/);
  assert.throws(()=>proposeArrangement(documentModel,'selected',{kind:'grid',rows:4,columns:4}),/12/);
  assert.throws(()=>proposeArrangement(documentModel,'selected',{kind:'grid',gap:NaN}),/参数/);
});

test('unverified artwork is blocked, retained in archived parameters and never automatically re-enabled',async()=>{
  globalThis.document={body:{dataset:{base:'/'}}};
  const manifest=JSON.parse(await readFile(new URL('../src/main/webapp/assets/data/media-manifest.json',import.meta.url),'utf8'));
  globalThis.fetch=async()=>({ok:true,json:async()=>manifest});
  const {loadMediaManifest,isEditableAsset,isStudioAsset,loadMotifImage,ensureComposition}=await import('../src/main/webapp/assets/js/raster-assets.js');
  await loadMediaManifest();
  for(const asset of manifest.assets.filter(item=>item.verificationStatus==='QUARANTINED'))assert.equal(isEditableAsset(asset.id),false);
  for(const asset of manifest.assets.filter(item=>item.editable))assert.equal(isEditableAsset(asset.id),true);
  for(const asset of manifest.assets.filter(item=>item.workbenchEligible))assert.equal(isStudioAsset(asset.id),true);
  await assert.rejects(()=>loadMotifImage('peony'),/停止展示/);
  const old={schemaVersion:2,background:'#244C49',objects:[{...motif,asset:'peony'}]};
  const migrated=ensureComposition(old,'peony');
  assert.deepEqual(migrated.objects,[]);
  assert.deepEqual(migrated.archivedObjects,old.objects);
  assert.deepEqual(migrated.canvas,{width:600,height:600,background:'#244C49'});
  assert.equal(migrated.schemaVersion,3);
  assert.equal(migrated.background,undefined);
  assert.deepEqual(ensureComposition(migrated),migrated);
  assert.equal(old.objects.length,1);
});
