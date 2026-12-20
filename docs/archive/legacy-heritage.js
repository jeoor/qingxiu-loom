import {base,escapeHtml as e} from './api.js';
import {openDetails} from './dialogs.js';

export const heritageSources=[
 {id:'H01',title:'土族盘绣 · 国家级名录项目',publisher:'中国非物质文化遗产网',url:'https://www.ihchina.cn/project_details/13993/',scope:'支持项目、互助地区、针法和文中所列图样信息；盘绣直接用双手操作，不用棚架。'},
 {id:'H02',title:'“绣在青海”保护传承成果展',publisher:'中国非物质文化遗产网',url:'https://www.ihchina.cn/project_details/28609.html',scope:'支持青绣品牌与工艺门类背景；不证明本平台的 AI 图片属于展览或真实作品。'},
 {id:'H03',title:'贵南藏绣研修与传承资料',publisher:'中国非物质文化遗产网',url:'https://www.ihchina.cn/news2_details/27050.html',scope:'支持贵南藏绣保护传承背景；不能推导任意图片的产地和寓意。'},
 {id:'H04',title:'科技赋能湟中堆绣保护与传承',publisher:'中华人民共和国科学技术部',url:'https://www.most.gov.cn/dfkj/qh/zxdt/202304/t20230406_185425.html',scope:'支持数字资源库与计算机辅助设计背景；本站没有取得原数据库或原作品授权。'}
];
export function sourceList(ids=heritageSources.map(source=>source.id)){
 return `<div class="source-list">${heritageSources.filter(source=>ids.includes(source.id)).map(source=>`<article><div><span>${source.id}</span><a href="${source.url}" target="_blank" rel="noopener noreferrer">${e(source.title)} ↗</a></div><small>${e(source.publisher)}</small><p>${e(source.scope)}</p></article>`).join('')}</div>`;
}
export function showSources(){return openDetails({title:'资料来源与创作边界',context:'青绣资料',body:sourceList()+'<p class="notice">参考资料与创作图像分别记录。公开资料不等于取得图片复制或模型训练许可。</p>'});}
