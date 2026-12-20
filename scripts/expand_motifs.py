"""Curated regions in licensed source photographs. Emits Java extraction inputs, never synthesizes pixels."""
from pathlib import Path
import json
ROOT=Path(__file__).resolve().parents[1]
def read(path): return json.loads(path.read_text(encoding='utf-8'))
def write(path,value): path.write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
spec=read(ROOT/'data/curation/ahp36-extraction.json')
plates=read(ROOT/'src/main/webapp/assets/data/source-plates.json')['records']
plate_by_figure={p['figure']:p for p in plates}
regions=[
 ('bamboo-bands','竹片针法彩色几何带','几何',13,[90,5,490,165],'KEEP_IMAGE'),
 ('cross-heart','十字绣心形图块','几何',14,[22,80,299,344],'KEEP_IMAGE'),
 ('insole-red-lattice','红底方格鞋垫图块','几何',28,[100,85,125,148],'KEEP_IMAGE'),
 ('insole-diamonds','菱格鞋垫图块','几何',28,[370,85,110,150],'KEEP_IMAGE'),
 ('insole-stepped','阶梯方格鞋垫图块','几何',28,[603,100,125,160],'KEEP_IMAGE'),
 ('insole-cross','十字结构鞋垫图块','几何',28,[884,74,120,140],'KEEP_IMAGE'),
 ('insole-pink-grid','粉色细格鞋垫图块','几何',28,[1170,140,110,160],'KEEP_IMAGE'),
 ('insole-roundels','圆花格鞋垫图块','几何',28,[1450,180,100,145],'KEEP_IMAGE'),
 ('pocket-phoenix-flower','凤凰与花卉绣片','鸟兽',37,[43,52,363,311],'DARK_CLOTH'),
 ('pocket-peacock-lotus','孔雀与莲花绣片','鸟兽',37,[437,55,372,306],'DARK_CLOTH'),
 ('pocket-fruits','佛手与石榴绣片','果实',37,[18,402,168,160],'DARK_CLOTH'),
 ('pocket-butterfly-peony','蝴蝶与牡丹绣片','花蝶',37,[221,395,180,171],'DARK_CLOTH'),
 ('pocket-butterfly-lotus','蝴蝶与莲花绣片','花蝶',37,[438,400,175,174],'DARK_CLOTH'),
 ('pocket-begonia-cat','海棠与猫绣片','鸟兽',37,[655,405,165,174],'DARK_CLOTH'),
 ('vest-phoenix-fish','凤凰金鱼花蝶绣片','鸟兽',38,[5,111,185,157],'DARK_CLOTH'),
]
known={x['id'] for x in spec['items']}
for suffix,name,category,figure,region,background in regions:
    id='minhe-'+suffix
    if id in known: continue
    plate=plate_by_figure[figure]
    spec['items'].append({'id':id,'name':name,'category':category,'figure':figure,
      'source':plate['originalFile'],'region':region,'background':background,
      'output':f'src/main/webapp/assets/images/motifs/{id}.png',
      'preview':f'src/main/webapp/assets/images/gallery/{id}.png'})
write(ROOT/'data/curation/ahp36-extraction.json',spec)
print(f'Extraction plan: {len(spec["items"])} individually located photographic samples. Cloth-inclusive geometry blocks labelled explicitly.')
