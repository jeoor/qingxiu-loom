import * as THREE from '../vendor/three/three.module.js';
import {OrbitControls} from '../vendor/three/OrbitControls.js';
import {composeCanvas} from './raster-assets.js?v=20261220b';

/** A procedural embroidery hoop. Uses the same canvas/object document as the flat editor and PNG export. */
export function createHoopPreview(host, onUnavailable) {
  const view = document.createElement('div');
  view.className = 'hoop-view';
  view.innerHTML = `<div class="hoop-stage" role="img" aria-label="可旋转的木质绣绷与当前纹样三维模型" tabindex="0"></div>
    <div class="hoop-controls" role="group" aria-label="三维模型视角"><button type="button" data-view="left" aria-label="向左旋转模型">↶</button><button type="button" data-view="front">正面</button><button type="button" data-view="angle">立体</button><button type="button" data-view="zoom-in" aria-label="放大模型">＋</button><button type="button" data-view="zoom-out" aria-label="缩小模型">−</button><button type="button" data-view="touch" class="hoop-touch" aria-pressed="false">开启拖动</button></div>`;
  host.replaceChildren(view);
  const stage = view.querySelector('.hoop-stage');
  let renderer;
  try { renderer = new THREE.WebGLRenderer({alpha:true,antialias:true,powerPreference:'low-power'}); }
  catch { view.remove(); onUnavailable('这台设备暂不支持 3D，已保留平面画布。'); return null; }
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.75));
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.35;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFShadowMap;
  renderer.domElement.setAttribute('aria-label','三维绣绷画布，使用下方按钮调整视角');
  stage.append(renderer.domElement);

  const scene = new THREE.Scene();
  const camera = new THREE.PerspectiveCamera(39,1,.1,40);
  const controls = new OrbitControls(camera,renderer.domElement);
  controls.enablePan = false;
  controls.enableDamping = false;
  controls.minDistance = 6.5;
  controls.maxDistance = 12;
  controls.minPolarAngle = .15;
  controls.maxPolarAngle = Math.PI - .15;
  controls.target.set(0,.15,0);
  const coarse = matchMedia('(pointer: coarse)').matches || innerWidth < 700;
  controls.enabled = !coarse;
  renderer.domElement.style.touchAction = coarse ? 'pan-y' : 'none';
  const textures = new Set();
  const geometries = new Set();
  const materials = new Set();
  let disposed = false, frame = 0, revision = 0, textureTimer = 0;
  const textureCanvas = document.createElement('canvas');
  textureCanvas.width = textureCanvas.height = 1024;
  const textureContext = textureCanvas.getContext('2d');
  const bumpCanvas = document.createElement('canvas');
  bumpCanvas.width = bumpCanvas.height = 1024;
  const bumpContext = bumpCanvas.getContext('2d');
  const textile = new THREE.CanvasTexture(textureCanvas);
  textile.colorSpace = THREE.SRGBColorSpace;
  textile.anisotropy = Math.min(8,renderer.capabilities.getMaxAnisotropy());
  const relief = new THREE.CanvasTexture(bumpCanvas);
  textures.add(textile);textures.add(relief);

  const woodCanvas = document.createElement('canvas');
  woodCanvas.width = 512;woodCanvas.height = 128;
  const woodContext = woodCanvas.getContext('2d');
  woodContext.fillStyle = '#c39a64';woodContext.fillRect(0,0,512,128);
  for(let i=0;i<58;i++){
    woodContext.strokeStyle = i%3 ? 'rgba(111,67,28,.16)' : 'rgba(255,230,175,.32)';
    woodContext.lineWidth = i%3 ? .6 : 1.6;
    woodContext.beginPath();woodContext.moveTo(0,i*2.3);
    woodContext.bezierCurveTo(130,i*2.3-5,340,i*2.3+7,512,i*2.3);woodContext.stroke();
  }
  const woodTexture = new THREE.CanvasTexture(woodCanvas);
  woodTexture.colorSpace=THREE.SRGBColorSpace;
  woodTexture.wrapS=THREE.RepeatWrapping;woodTexture.repeat.set(5,1);textures.add(woodTexture);
  const wood = new THREE.MeshStandardMaterial({map:woodTexture,roughness:.48,metalness:0});
  const innerWood = new THREE.MeshStandardMaterial({color:'#a87842',roughness:.55});
  const brass = new THREE.MeshStandardMaterial({color:'#c9a567',metalness:.72,roughness:.29});
  const clothMaterial = new THREE.MeshStandardMaterial({map:textile,bumpMap:relief,bumpScale:.022,roughness:.92,metalness:0,side:THREE.DoubleSide});
  [wood,innerWood,brass,clothMaterial].forEach(m=>materials.add(m));
  const hoop = new THREE.Group();scene.add(hoop);
  const mesh = (geometry,material,x=0,y=0,z=0) => {
    geometries.add(geometry);const object=new THREE.Mesh(geometry,material);
    object.position.set(x,y,z);object.castShadow=true;object.receiveShadow=true;hoop.add(object);return object;
  };
  mesh(new THREE.TorusGeometry(2.14,.13,20,144),wood);
  mesh(new THREE.TorusGeometry(2.12,.09,16,144),innerWood,0,0,-.13);
  mesh(new THREE.TorusGeometry(2.02,.025,10,144),wood,0,0,.025);
  mesh(new THREE.CircleGeometry(2.055,144),clothMaterial,0,0,-.015);
  // Brass clamp and screw provide recognizable depth at the top of the hoop.
  for(const x of [-.26,.26]){
    mesh(new THREE.BoxGeometry(.17,.34,.18),wood,x,2.19,-.01);
    mesh(new THREE.BoxGeometry(.11,.28,.22),brass,x,2.28,.06);
  }
  const screw=mesh(new THREE.CylinderGeometry(.045,.045,.91,18),brass,0,2.37,.08);screw.rotation.z=Math.PI/2;
  const knob=mesh(new THREE.CylinderGeometry(.115,.115,.16,24),brass,.49,2.37,.08);knob.rotation.z=Math.PI/2;
  for(let i=0;i<5;i++){
    const ridge=mesh(new THREE.TorusGeometry(.05,.008,6,18),brass,.06+i*.05,2.37,.08);ridge.rotation.y=Math.PI/2;
  }
  const shadowMaterial=new THREE.ShadowMaterial({color:0x26352d,opacity:.15});materials.add(shadowMaterial);
  const shadowGeometry=new THREE.PlaneGeometry(16,16);geometries.add(shadowGeometry);
  const shadow=new THREE.Mesh(shadowGeometry,shadowMaterial);shadow.position.z=-.4;shadow.receiveShadow=true;scene.add(shadow);
  scene.add(new THREE.HemisphereLight(0xfff7e6,0x59716d,2.6));
  const key=new THREE.DirectionalLight(0xffedcf,3.2);key.position.set(-3,5,6);key.castShadow=true;
  key.shadow.mapSize.set(1024,1024);key.shadow.camera.left=-4;key.shadow.camera.right=4;key.shadow.camera.top=4;key.shadow.camera.bottom=-4;key.shadow.bias=-.0005;scene.add(key);
  const fill=new THREE.DirectionalLight(0xc9e2ea,1.4);fill.position.set(4,-2,3);scene.add(fill);

  function requestRender(){
    if(disposed||frame||document.hidden)return;
    frame=requestAnimationFrame(()=>{frame=0;if(!disposed)renderer.render(scene,camera);});
  }
  function setAngle(front=false){camera.position.set(front ? 0 : 3.1,front ? .15 : 1.65,front ? 8.2 : 7.7);controls.update();requestRender();}
  function resize(){
    if(disposed||!stage.clientWidth||!stage.clientHeight)return;
    renderer.setSize(stage.clientWidth,stage.clientHeight,false);
    camera.aspect=stage.clientWidth/stage.clientHeight;camera.updateProjectionMatrix();requestRender();
  }
  function visibility(){if(document.hidden){cancelAnimationFrame(frame);frame=0;}else requestRender();}
  function contextLost(event){event.preventDefault();if(!disposed)onUnavailable('3D 显示已中断，可切回平面继续编辑。');}
  function keyDown(event){
    if(!['ArrowLeft','ArrowRight','ArrowUp','ArrowDown','+','-','Home'].includes(event.key))return;
    event.preventDefault();
    if(event.key==='Home'){setAngle();return;}
    if(event.key==='+'||event.key==='-'){zoom(event.key==='+' ? .9 : 1.1);return;}
    const spherical=new THREE.Spherical().setFromVector3(camera.position.clone().sub(controls.target));
    if(event.key==='ArrowLeft')spherical.theta-=.18;if(event.key==='ArrowRight')spherical.theta+=.18;
    if(event.key==='ArrowUp')spherical.phi-=.1;if(event.key==='ArrowDown')spherical.phi+=.1;
    spherical.makeSafe();camera.position.setFromSpherical(spherical).add(controls.target);controls.update();
  }
  function zoom(ratio){const offset=camera.position.clone().sub(controls.target);offset.multiplyScalar(ratio).clampLength(controls.minDistance,controls.maxDistance);camera.position.copy(controls.target).add(offset);controls.update();}
  function click(event){
    const action=event.target.closest('[data-view]')?.dataset.view;if(!action)return;
    if(action==='front'||action==='angle')setAngle(action==='front');
    if(action==='left'){const offset=camera.position.clone().sub(controls.target).applyAxisAngle(new THREE.Vector3(0,1,0),-.3);camera.position.copy(controls.target).add(offset);controls.update();}
    if(action==='zoom-in')zoom(.9);if(action==='zoom-out')zoom(1.1);
    if(action==='touch'){controls.enabled=!controls.enabled;renderer.domElement.style.touchAction=controls.enabled?'none':'pan-y';event.target.textContent=controls.enabled?'退出拖动':'开启拖动';event.target.setAttribute('aria-pressed',String(controls.enabled));}
  }
  controls.addEventListener('change',requestRender);
  stage.addEventListener('keydown',keyDown);
  renderer.domElement.addEventListener('webglcontextlost',contextLost);
  view.addEventListener('click',click);
  document.addEventListener('visibilitychange',visibility);
  const observer=new ResizeObserver(resize);observer.observe(stage);
  setAngle();resize();

  function update(asset,design){
    const token=++revision;clearTimeout(textureTimer);
    textureTimer=setTimeout(async()=>{
      if(disposed)return;
      if(!Array.isArray(design.objects)){onUnavailable('请返回平面编辑，先迁移旧设计参数。');return;}
      {
        try{
          const image=await composeCanvas(structuredClone(design),1024);if(disposed||token!==revision)return;
          textureContext.clearRect(0,0,1024,1024);textureContext.drawImage(image,0,0,1024,1024);
          bumpContext.fillStyle='#808080';bumpContext.fillRect(0,0,1024,1024);
          for(let i=0;i<1024;i+=4){textureContext.fillStyle=i%8?'rgba(255,255,255,.027)':'rgba(0,0,0,.035)';textureContext.fillRect(i,0,1,1024);textureContext.fillRect(0,i,1024,1);bumpContext.fillStyle=i%8?'#949494':'#737373';bumpContext.fillRect(i,0,1,1024);bumpContext.fillRect(0,i,1024,1);}
          textile.needsUpdate=true;relief.needsUpdate=true;host.dataset.renderState='ready';host.dataset.textureRevision=String(token);requestRender();
        }catch{if(!disposed&&token===revision)onUnavailable('图片纹样暂时无法加载，已保留编辑稿。');}
        return;
      }
    },80);
  }
  return {
    update,
    dispose(){
      if(disposed)return;disposed=true;++revision;clearTimeout(textureTimer);cancelAnimationFrame(frame);observer.disconnect();
      controls.removeEventListener('change',requestRender);controls.dispose();
      stage.removeEventListener('keydown',keyDown);view.removeEventListener('click',click);
      document.removeEventListener('visibilitychange',visibility);renderer.domElement.removeEventListener('webglcontextlost',contextLost);
      geometries.forEach(g=>g.dispose());materials.forEach(m=>m.dispose());textures.forEach(t=>t.dispose());
      key.shadow.dispose();renderer.dispose();renderer.forceContextLoss();view.remove();delete host.dataset.renderState;delete host.dataset.textureRevision;
    }
  };
}
