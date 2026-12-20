const petal = 'M0,-28 C-35,-48 -49,-100 -18,-138 C-6,-154 6,-154 18,-138 C49,-100 35,-48 0,-28Z';
const leaf = 'M0,-46 C-18,-60 -48,-79 -35,-112 C-11,-107 7,-83 0,-46Z';
const roundedPetal = 'M0 -20 C-42 -30 -64 -77 -44 -113 C-36 -132 -17 -127 0 -148 C17 -127 36 -132 44 -113 C64 -77 42 -30 0 -20Z';
export const palettes = [
  {name:'丹青',colors:['#BC5B43','#C7A46D','#447B7D']},
  {name:'月白',colors:['#E4D7BD','#B99460','#78999A']},
  {name:'青山',colors:['#447B7D','#C7A46D','#8BA78B']},
  {name:'绛雪',colors:['#9E4352','#D2A56D','#DCC8B3']},
];
export function motif(asset = 'peony', colors = palettes[0].colors, count = 8) {
  const [a,b,c] = colors;
  const n = asset === 'lotus' ? 8 : asset === 'star' ? 8 : asset === 'diamond' ? 4 : count;
  let out = '';
  if (asset === 'peony' || asset === 'rosette' || asset === 'vine') {
    const petals = asset === 'rosette' ? count + 4 : count;
    // These controlled vector elements are digital design materials, not historical reconstructions.
    for (let i=0;i<Math.max(4,Math.round(petals/2));i++) {
      const angle = 360*(i+.5)/Math.max(4,Math.round(petals/2));
      out += `<g transform="rotate(${angle})"><path d="M0 -100C-20 -131 -45 -164 -15 -213C14 -193 29 -147 0 -100Z" fill="${c}" stroke="${b}" stroke-width="1.4"/>
      <path d="M0 -104Q2 -161 -15 -208M-3 -125 -24 -146M-4 -144 -27 -166M-8 -166 -24 -185M-2 -130 14 -151M-4 -149 11 -171M-8 -172 2 -190" fill="none" stroke="${b}" stroke-width=".9"/>
      <path d="M0 -85C64 -135 75 -185 43 -191C17 -197 22 -166 39 -171" fill="none" stroke="${b}" stroke-width="2"/>
      <path d="M43 -191C20 -211 22 -231 41 -238C60 -218 58 -201 43 -191Z" fill="${c}" stroke="${b}" stroke-width="1"/></g>`;
    }
    if (asset === 'vine') {
      for(let i=0;i<6;i++)out+=`<g transform="rotate(${i*60})"><path d="M0 0C-12 -51 96 -62 88 -128C83 -166 32 -169 33 -137C35 -111 67 -118 62 -137" fill="none" stroke="${b}" stroke-width="3"/><path d="M25 -66C-14 -93 -11 -124 4 -138C31 -121 42 -101 25 -66ZM68 -95C101 -77 124 -104 115 -124C89 -127 73 -118 68 -95Z" fill="${c}" stroke="${b}" stroke-width="1.5"/></g>`;
    } else {
      for (const [ring,ratio,offset,fill] of [[petals,1,0,a],[Math.max(5,petals-1),.71,20,a],[Math.max(5,petals-2),.46,8,b]]) {
        for(let i=0;i<ring;i++){
          out+=`<g transform="rotate(${i*360/ring+offset}) scale(${ratio})"><path d="${roundedPetal}" fill="${fill}" stroke="${b}" stroke-width="1.5"/>
          <path d="M0 -29C-25 -51 -35 -91 -24 -117M0 -29C25 -51 35 -91 24 -117M0 -32Q-8 -90 0 -139" fill="none" stroke="${fill===b?a:b}" stroke-width="1" opacity=".85"/>
          <path d="M-35 -106C-38 -84 -22 -41 0 -25C22 -41 38 -84 35 -106" fill="none" stroke="${fill===b?a:b}" stroke-width="1.5" stroke-dasharray="1 3"/>
          ${Array.from({length:6},(_,j)=>`<path d="M${-23+j*9} -90Q${-28+j*11} -110 0 -141" fill="none" stroke="${fill===b?a:b}" stroke-width=".65" opacity=".4"/>`).join('')}</g>`;
        }
      }
    }
    out+=`<circle r="23" fill="${a}" stroke="${b}" stroke-width="2"/><circle r="13" fill="${b}"/><circle r="5" fill="${a}"/>`;
    for(let i=0;i<16;i++)out+=`<circle cx="${Math.cos(i*Math.PI/8)*19}" cy="${Math.sin(i*Math.PI/8)*19}" r="1.1" fill="${b}"/>`;
    return out;
  }
  if (asset === 'diamond' || asset === 'star') {
    for (let i=0;i<n;i++) out += `<g transform="rotate(${360*i/n})"><path d="M0 -18 -30 -86 0 -151 30 -86Z" fill="${a}" stroke="${b}" stroke-width="1.5"/><path d="M0 -35 -17 -85 0 -127 17 -85Z" fill="none" stroke="${b}"/><path d="M0 -42V-120" stroke="${b}" stroke-width=".8"/></g>`;
  } else {
    for (let i=0;i<n;i++) {
      const angle = 360*i/n;
      out += `<g transform="rotate(${angle})"><path d="${leaf}" fill="${c}" stroke="${b}" stroke-width="1.2" transform="rotate(22)"/><path d="M0 -50 -29 -101" stroke="${b}" stroke-width="1" transform="rotate(22)"/>
      <path d="${petal}" fill="${asset==='vine'?c:a}" stroke="${b}" stroke-width="1.4"/>
      <path d="M0 -40C-21 -66 -27 -102 0 -140 M0 -40C21 -66 27 -102 0 -140 M0 -45V-136" fill="none" stroke="${b}" stroke-width=".7" opacity=".8"/>
      ${Array.from({length:9},(_,j)=>`<path d="M${-17+j*4} ${-86-Math.abs(4-j)*3}Q${-30+j*7} -112 0 -141" fill="none" stroke="${b}" opacity=".25" stroke-width=".65"/>`).join('')}</g>`;
    }
    for(let i=0;i<n;i++) out += `<g transform="rotate(${360*(i+.5)/n}) scale(.51)"><path d="${petal}" fill="${b}" stroke="${a}" stroke-width="2"/><path d="M0 -32V-139" stroke="${a}"/></g>`;
  }
  out += `<circle r="29" fill="${b}" stroke="${a}" stroke-width="2"/><circle r="19" fill="${a}" stroke="${b}"/><circle r="8" fill="${b}"/>`;
  for(let i=0;i<12;i++) out += `<circle cx="${Math.cos(i*Math.PI/6)*23}" cy="${Math.sin(i*Math.PI/6)*23}" r="1.6" fill="${a}"/>`;
  return out;
}
export function patternSvg(asset = 'peony', opts = {}) {
  const {colors=palettes[0].colors,rotation=0,scale=1,flipX=false,flipY=false,count=8,layout='SINGLE',background='transparent'}=opts;
  const transform=`rotate(${Number(rotation)}) scale(${Number(scale)*(flipX?-1:1)} ${Number(scale)*(flipY?-1:1)})`;
  let body='';
  if(layout==='GRID') {
    for(let y=-1;y<=1;y++)for(let x=-1;x<=1;x++)body+=`<g transform="translate(${x*185} ${y*185}) scale(.48)">${motif(asset,colors,count)}</g>`;
  } else if(layout==='RADIAL') {
    for(let i=0;i<count;i++)body+=`<g transform="rotate(${i*360/count}) translate(0 -168) scale(.4)">${motif(asset,colors,6)}</g>`;
    body+=`<g transform="scale(.55)">${motif(asset,colors,8)}</g>`;
  } else body=motif(asset,colors,count);
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="-300 -300 600 600" role="img" aria-label="可编辑数字纹样"><rect x="-300" y="-300" width="600" height="600" fill="${background}"/><g transform="${transform}">${body}</g></svg>`;
}
