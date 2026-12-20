import {api,base,toast} from './api.js?v=20261220a';

/*
 * Unified browser runtime for site-level AI command plans.
 *
 * - Page modules call registerPageActions(routeName, handlers) once on mount.
 * - AI entry points call handleAgentPlan(plan) when a run result carries plan.
 * - site.js calls initSiteCommands() after the page module mounted so a plan
 *   that travelled across pages can be claimed and executed on arrival.
 *
 * The runtime does not interpret natural language or invent plans: it claims a
 * server-validated plan, asks for confirmation when required, executes the
 * whitelisted page handlers in order and reports the terminal status back.
 */

const PENDING_KEY = 'qingxiu:site-plan-pending';
const NAVIGATION_DELAY_MS = 280;
const NAVIGATION_FALLBACK_MS = 8000;
const CONFIRM_REQUIRED_ACTIONS = new Set([
  'studio.apply_proposal',
  'studio.save_design',
  'studio.arrange',
  'works.publish',
  'works.unpublish',
  'works.delete',
  'works.restore_version',
  'community.comment',
  'community.delete_comment'
]);
const DESTRUCTIVE_ACTIONS = new Set(['works.delete', 'community.delete_comment']);
const NOTIFICATION_LABELS = {
  NEW_WORK: '展厅新作品提醒',
  COMMENT: '评论提醒',
  REPLY: '回复提醒',
  LIKE: '点赞提醒'
};
const WORK_LOOKUP_SELECTOR = '[data-work-id], [data-work-title], [data-publish], [data-delete-work], [data-restore-work], [data-open-work], [data-community-like], [data-community-comments]';
const VERSION_LOOKUP_SELECTOR = '[data-version], [data-version-id]';
const COMMENT_LOOKUP_SELECTOR = '[data-comment-id], [data-reply-comment]';
const COMMENT_DELETE_LOOKUP_SELECTOR = '[data-comment-id]';

const ROUTE_LABELS = {
  home: '数字展厅',
  catalog: '纹样图鉴',
  pattern: '纹样档案',
  plate: '图版档案',
  studio: '数字共创工坊',
  works: '我的作品',
  account: '个人中心',
  community: '共创展厅',
  insights: '数据洞察',
  assistant: 'AI 工作台'
};

const ROUTE_PATH_PREFIX = {
  home: '/',
  catalog: '/catalog',
  pattern: '/patterns',
  plate: '/plates',
  studio: '/studio',
  works: '/works',
  account: '/account',
  community: '/community',
  insights: '/insights',
  assistant: '/assistant'
};

const FILTER_LABELS = {all: '全部作品', new: '最新发布', hot: '最热作品', talk: '有讨论'};
const VIEW_LABELS = {flat: '平面编辑', '3d': '3D 绣绷预览'};
const CHART_LABELS = {
  'registry-chart': '纹样名录图',
  'asset-category-chart': '素材类别图',
  'dna-dimension-chart': '六维 DNA 图',
  'sample-chart': '样本分布图',
  'color-chart': '色彩分布图',
  'category-dna-chart': '类别 DNA 图'
};

const pageActions = new Map();
let initPromise = null;
let busy = false;
let navigating = false;

const currentRoute = () => (document.body?.dataset?.page || '').trim();

const createEl = (tag, className, text) => {
  const el = document.createElement(tag);
  if (className) el.className = className;
  if (text !== undefined) el.textContent = String(text);
  return el;
};

const truncate = (value, max) => {
  const text = String(value ?? '').replace(/\s+/g, ' ').trim();
  return text.length > max ? `${text.slice(0, Math.max(0, max - 1))}…` : text;
};

const cleanText = (value, max = 120) => truncate(value, max);

// Preserves line breaks for comment bodies / publish descriptions; truncation is counted in characters.
const clipText = (value, max) => {
  const text = String(value ?? '').replace(/\r\n?/g, '\n').trim();
  return text.length > max ? `${text.slice(0, Math.max(0, max - 1))}…` : text;
};

function eachElement(root, visit) {
  if (!root || !root.children) return;
  const stack = [];
  for (let index = root.children.length - 1; index >= 0; index -= 1) stack.push(root.children[index]);
  while (stack.length) {
    const node = stack.pop();
    if (!node) continue;
    if (visit(node) === false) continue;
    if (node.children) {
      for (let index = node.children.length - 1; index >= 0; index -= 1) stack.push(node.children[index]);
    }
  }
}

function isInsideDialog(node) {
  let current = node;
  let depth = 0;
  while (current && depth < 10) {
    if (String(current.tagName || '').toUpperCase() === 'DIALOG') return true;
    current = current.parentNode;
    depth += 1;
  }
  return false;
}

function closestWorkCard(node) {
  let current = node;
  let depth = 0;
  while (current && depth < 8) {
    const tag = String(current.tagName || '').toUpperCase();
    if (tag === 'DIALOG') return null;
    if (tag === 'ARTICLE' || current.classList?.contains?.('work-card') || current.classList?.contains?.('community-card')) return current;
    current = current.parentNode;
    depth += 1;
  }
  return null;
}

function workIdFromDataset(dataset) {
  if (!dataset) return '';
  return String(
    dataset.workId
    ?? dataset.publish
    ?? dataset.deleteWork
    ?? dataset.restoreWork
    ?? dataset.openWork
    ?? dataset.communityLike
    ?? dataset.communityComments
    ?? ''
  ).trim();
}

/*
 * Looks up a work title from safe DOM text. Page attributes are optional:
 * community cards expose data-community-title, works cards may expose
 * data-work-title, and existing cards always contain an h2 heading. Any
 * missing attribute simply falls back to the work ID.
 */
function lookupWorkTitle(workId) {
  const id = String(workId ?? '').trim();
  if (!id || typeof document === 'undefined' || typeof document.querySelectorAll !== 'function') return '';
  let nodes = [];
  try {
    nodes = [...document.querySelectorAll(WORK_LOOKUP_SELECTOR)];
  } catch {
    return '';
  }
  for (const node of nodes) {
    if (!node || !node.dataset || isInsideDialog(node)) continue;
    if (workIdFromDataset(node.dataset) !== id) continue;
    const sources = [closestWorkCard(node), node].filter(Boolean);
    for (const source of sources) {
      let title = cleanText(source.dataset?.workTitle || source.dataset?.communityTitle || '', 80);
      if (!title) {
        eachElement(source, child => {
          if (title || !child.dataset) return;
          title = cleanText(child.dataset.workTitle || child.dataset.communityTitle || '', 80);
        });
      }
      if (!title) {
        eachElement(source, child => {
          if (title) return;
          const tag = String(child.tagName || '').toUpperCase();
          if (tag === 'H2' || tag === 'H3') title = cleanText(child.textContent, 80);
        });
      }
      if (title) return title;
    }
  }
  return '';
}

function workDisplay(action) {
  const id = String(action?.workId ?? '').trim();
  const title = lookupWorkTitle(id);
  if (title) return `作品《${title}》${id ? `（#${id}）` : ''}`;
  return id ? `作品 #${id}` : '当前作品';
}

function versionLabel(versionId) {
  const target = String(versionId ?? '').trim();
  if (!target) return '当前版本';
  let versionNo = '';
  try {
    const nodes = [...document.querySelectorAll(VERSION_LOOKUP_SELECTOR)];
    for (const node of nodes) {
      if (!node || !node.dataset) continue;
      const value = String(node.dataset.version ?? node.dataset.versionId ?? '').trim();
      if (!value || value !== target) continue;
      versionNo = cleanText(node.dataset.versionNo || node.dataset.versionNumber || '', 12);
      if (!versionNo) {
        const match = cleanText(node.textContent, 120).match(/V\s*(\d+)/i);
        if (match) versionNo = match[1];
      }
      let parent = node.parentNode;
      for (let depth = 0; parent && depth < 2 && !versionNo; depth += 1, parent = parent.parentNode) {
        const match = cleanText(parent.textContent, 160).match(/V\s*(\d+)/i);
        if (match) versionNo = match[1];
      }
      if (versionNo) break;
    }
  } catch { versionNo = ''; }
  return versionNo ? `V${versionNo}（版本 #${target}）` : `版本 #${target}`;
}

function replyTargetLabel(parentId) {
  const target = String(parentId ?? '').trim();
  if (!target) return '';
  let author = '';
  let bodyText = '';
  try {
    const nodes = [...document.querySelectorAll(COMMENT_LOOKUP_SELECTOR)];
    for (const node of nodes) {
      if (!node || !node.dataset) continue;
      const value = String(node.dataset.commentId ?? node.dataset.replyComment ?? '').trim();
      if (value !== target) continue;
      author = cleanText(node.dataset.replyAuthor || node.dataset.commentAuthor || '', 40);
      bodyText = cleanText(node.dataset.replyBody || '', 60);
      if (!author) {
        eachElement(node, child => {
          if (author) return;
          if (String(child.tagName || '').toUpperCase() === 'STRONG') author = cleanText(child.textContent, 40);
        });
      }
      if (!bodyText) {
        eachElement(node, child => {
          if (bodyText) return;
          const tag = String(child.tagName || '').toUpperCase();
          if (tag === 'P' && !child.classList?.contains?.('comment-reply-to')) bodyText = clipText(child.textContent, 60);
        });
      }
      if (author || bodyText) break;
    }
  } catch { /* reply target lookup is best effort */ }
  if (author && bodyText) return `回复 @${author}「${bodyText}」（评论 #${target}）`;
  if (author) return `回复 @${author}（评论 #${target}）`;
  if (bodyText) return `回复评论 #${target}：「${bodyText}」`;
  return `回复评论 #${target}`;
}

function isDeletedCommentNode(node) {
  if (!node) return false;
  if (String(node.dataset?.deleted ?? '').toLowerCase() === 'true') return true;
  if (node.classList?.contains?.('is-deleted') || node.classList?.contains?.('comment-deleted')) return true;
  let deleted = false;
  eachElement(node, child => {
    if (deleted) return false;
    if (child.dataset?.commentId !== undefined) return false;
    if (child.classList?.contains?.('comment-children')) return false;
    if (child.classList?.contains?.('is-deleted') || child.classList?.contains?.('comment-deleted')) {
      deleted = true;
      return false;
    }
    return undefined;
  });
  return deleted;
}

/*
 * Safely extracts a comment body excerpt from the current comments DOM for
 * the delete-comment confirmation. Deleted placeholders and nested replies are
 * never read; when nothing can be read the caller falls back to the comment ID.
 */
function commentSummaryFor(commentId) {
  const target = String(commentId ?? '').trim();
  if (!target || typeof document === 'undefined' || typeof document.querySelectorAll !== 'function') return '';
  let summary = '';
  try {
    const nodes = [...document.querySelectorAll(COMMENT_DELETE_LOOKUP_SELECTOR)];
    for (const node of nodes) {
      if (!node || !node.dataset) continue;
      if (String(node.dataset.commentId ?? '').trim() !== target) continue;
      if (isDeletedCommentNode(node)) return '';
      eachElement(node, child => {
        if (summary) return false;
        if (child.dataset?.commentId !== undefined) return false;
        if (child.classList?.contains?.('comment-children')
          || child.classList?.contains?.('comment-actions')
          || child.classList?.contains?.('comment-reply-to')
          || child.classList?.contains?.('comment-deleted')
          || child.classList?.contains?.('is-deleted')) return false;
        if (String(child.tagName || '').toUpperCase() === 'P') {
          const text = clipText(child.textContent, 80);
          if (text && !/^(?:已删除|(?:该|此)?评论已删除)[。.]?$/.test(text)) summary = text;
          return false;
        }
        return undefined;
      });
      if (summary) break;
    }
  } catch { summary = ''; }
  return summary;
}

function notificationTypeOf(action) {
  const value = action && typeof action === 'object' ? action.notificationType : '';
  return typeof value === 'string' ? value.trim().toUpperCase() : '';
}

function notify(message) {
  if (!message) return;
  try {
    toast(message);
  } catch (error) {
    console.warn?.('[site-commands] toast unavailable', error);
  }
}

function routeLabel(routeName) {
  return ROUTE_LABELS[routeName] || routeName || '目标页面';
}

function errorMessage(error) {
  if (!error) return '';
  if (typeof error === 'string') return error;
  if (typeof error.message === 'string' && error.message.trim()) return error.message.trim();
  return '';
}

function toHref(path) {
  const clean = String(path || '').replace(/^\/+/, '');
  const prefix = (typeof base === 'string' && base ? base : '/').replace(/\/+$/, '');
  return `${prefix}/${clean}`;
}

/*
 * Validates that a server path stays inside the site and points at the route
 * it claims to target. This is a second line of defence: plans are generated
 * by Java, not by the model or the browser.
 */
function safePathForRoute(rawPath, routeName) {
  if (typeof rawPath !== 'string') return '';
  const path = rawPath.trim();
  if (!path || !path.startsWith('/') || path.startsWith('//')) return '';
  if (/[\u0000-\u001f\u007f\\]/.test(path)) return '';
  if (/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(path)) return '';
  if (/(^|\/)\.\.(\/|$)/.test(path)) return '';
  const expected = ROUTE_PATH_PREFIX[routeName];
  if (!expected) return '';
  let url;
  try {
    url = new URL(toHref(path), window.location.origin);
  } catch {
    return '';
  }
  if (url.origin !== window.location.origin) return '';
  const sitePath = stripSiteBase(url.pathname);
  if (routeName === 'home') return sitePath === '/' || sitePath === '/home' ? path : '';
  if (routeName === 'pattern') return sitePath.startsWith('/patterns/') && sitePath.length > '/patterns/'.length ? path : '';
  if (routeName === 'plate') return sitePath.startsWith('/plates/') && sitePath.length > '/plates/'.length ? path : '';
  return sitePath === expected || sitePath.startsWith(`${expected}/`) ? path : '';
}

function stripSiteBase(pathname) {
  const basePath = (typeof base === 'string' && base ? base : '/').replace(/\/+$/, '');
  let sitePath = pathname || '/';
  if (basePath && (sitePath === basePath || sitePath.startsWith(`${basePath}/`))) {
    sitePath = sitePath.slice(basePath.length) || '/';
  }
  return sitePath || '/';
}

/*
 * Canonical site-relative path+search used for path-aware plan matching.
 * Home ("/" and "/home") is treated as one page; query parameter order is
 * normalised; the deployment base path is stripped from browser URLs.
 */
function normalizeSitePath(rawPath, query) {
  let pathname = '';
  let search = '';
  try {
    if (query === undefined) {
      const url = new URL(toHref(rawPath), window.location.origin);
      pathname = stripSiteBase(url.pathname);
      search = url.search;
    } else {
      pathname = stripSiteBase(rawPath);
      search = query || '';
    }
  } catch {
    return '';
  }
  let normalizedPath = pathname.replace(/\/+$/, '') || '/';
  if (normalizedPath === '/') normalizedPath = '/home';
  let normalizedSearch = '';
  try {
    const entries = [...new URLSearchParams(search).entries()]
      .sort((a, b) => (a[0] === b[0] ? a[1].localeCompare(b[1]) : a[0].localeCompare(b[0])));
    if (entries.length) normalizedSearch = `?${new URLSearchParams(entries).toString()}`;
  } catch {
    return '';
  }
  return `${normalizedPath}${normalizedSearch}`;
}

function currentSitePath() {
  return normalizeSitePath(window.location.pathname, window.location.search || '');
}

function readPendingRaw() {
  try {
    return sessionStorage.getItem(PENDING_KEY);
  } catch {
    return null;
  }
}

function writePending(value) {
  try {
    sessionStorage.setItem(PENDING_KEY, JSON.stringify(value));
    return true;
  } catch {
    return false;
  }
}

function clearPending() {
  try {
    sessionStorage.removeItem(PENDING_KEY);
  } catch { /* sessionStorage can be unavailable in private browsing */ }
}

function normalizePlan(raw, fallbackId = '') {
  if (!raw || typeof raw !== 'object') return null;
  const rawId = typeof raw.planId === 'string' || typeof raw.planId === 'number' ? String(raw.planId).trim() : '';
  const planId = rawId || String(fallbackId || '').trim();
  if (!planId) return null;
  const routeRaw = raw.route && typeof raw.route === 'object' ? raw.route : null;
  const routeName = routeRaw && typeof routeRaw.name === 'string' ? routeRaw.name.trim() : '';
  if (!routeName || !Object.prototype.hasOwnProperty.call(ROUTE_LABELS, routeName)) return null;
  const actions = raw.actions === undefined ? [] : raw.actions;
  if (!Array.isArray(actions)) return null;
  const params = routeRaw.params && typeof routeRaw.params === 'object' && !Array.isArray(routeRaw.params) ? routeRaw.params : {};
  return {
    planId,
    route: {name: routeName, params},
    path: typeof raw.path === 'string' ? raw.path.trim() : '',
    actions,
    reason: typeof raw.reason === 'string' ? raw.reason.trim() : '',
    requiresConfirmation: raw.requiresConfirmation === true
  };
}

function resolveHandler(actionType) {
  const handlers = pageActions.get(currentRoute());
  const handler = handlers ? handlers[actionType] : null;
  return typeof handler === 'function' ? handler : null;
}

async function claimPlan(planId) {
  const data = await api(`agent/plans/${encodeURIComponent(planId)}/claim`, {method: 'POST', body: '{}'});
  const plan = data && typeof data === 'object' && data.plan && typeof data.plan === 'object' ? data.plan : null;
  if (!plan) {
    const error = new Error('AI 指令响应格式异常');
    error.code = 'BAD_RESPONSE';
    throw error;
  }
  return plan;
}

async function reportResultSafely(planId, status, error) {
  try {
    const payload = {status};
    if (error) payload.error = truncate(error, 280);
    await api(`agent/plans/${encodeURIComponent(planId)}/result`, {method: 'POST', body: JSON.stringify(payload)});
    return true;
  } catch (reportError) {
    console.warn?.('[site-commands] plan result report failed', reportError);
    return false;
  }
}

function claimErrorMessage(error) {
  if (error?.code === 'BAD_RESPONSE') return 'AI 指令响应异常，请稍后重试';
  const status = Number(error?.status) || 0;
  if (status === 410) return 'AI 指令已过期，请重新发起';
  if (status === 409) return '该 AI 指令已执行或已取消，不会重复执行';
  if (status === 403) {
    if (error?.code === 'CSRF_INVALID') return errorMessage(error) || '页面状态已失效，请刷新后重试';
    return '该 AI 指令不属于当前会话，已忽略';
  }
  if (status === 404) return 'AI 指令不存在或已失效';
  if (status === 400) return 'AI 指令校验未通过，请重新发起';
  if (status === 503) return '站点计划服务暂不可用，请稍后重试';
  if (!status) return '网络异常，AI 指令暂未执行，请稍后重试';
  return 'AI 指令处理失败，请稍后重试';
}

function actionTitle(action) {
  const type = action && typeof action.type === 'string' ? action.type : '';
  const safe = action && typeof action === 'object' ? action : {};
  switch (type) {
    case 'catalog.open_quick_view': return '打开纹样展签';
    case 'pattern.open_reference': return '打开来源对照图版';
    case 'community.set_filter': return '切换展厅筛选';
    case 'community.comment': return safe.parentId ? '回复评论' : '发表评论';
    case 'community.delete_comment': return '删除评论';
    case 'community.set_like': return safe.liked === true ? '点赞作品' : safe.liked === false ? '取消点赞' : '设置点赞状态';
    case 'assistant.new_chat': return '开始新对话';
    case 'insights.focus_chart': return '聚焦数据图表';
    case 'studio.apply_proposal': return '应用 AI 设计提案';
    case 'studio.switch_view': return '切换工坊预览视图';
    case 'studio.undo': return '撤销上一步操作';
    case 'studio.redo': return '重做上一步操作';
    case 'studio.save_design': return action.copy ? '另存设计副本' : '保存设计版本';
    case 'studio.export_png': return '导出 PNG 图片';
    case 'studio.export_json': return '导出设计文件';
    case 'studio.preview_papercraft': return '预览纸模';
    case 'studio.print_papercraft': return '打印 A4 纸模';
    case 'studio.arrange': return String(action.kind) === 'grid' ? '行列排布图案' : '环绕排布图案';
    case 'works.publish': return '发布作品到共创展厅';
    case 'works.unpublish': return '撤回发表';
    case 'works.delete': return '删除作品';
    case 'works.restore_version': return '恢复历史版本';
    case 'account.open_settings': return '打开账户设置';
    case 'account.set_notification': return action.enabled === true ? '开启提醒' : action.enabled === false ? '关闭提醒' : '设置提醒';
    default: return type || '未知动作';
  }
}

function actionDetail(action) {
  const type = action && typeof action.type === 'string' ? action.type : '';
  const safe = action && typeof action === 'object' ? action : {};
  switch (type) {
    case 'catalog.open_quick_view':
      return action.assetId ? `纹样：${String(action.assetId)}` : '';
    case 'pattern.open_reference':
      return '打开当前纹样对应的来源图版';
    case 'community.set_filter': {
      const filter = String(action.filter ?? '');
      return `筛选：${FILTER_LABELS[filter] || filter || '未指定'}`;
    }
    case 'community.comment': {
      const parentId = typeof safe.parentId === 'string' || typeof safe.parentId === 'number' ? String(safe.parentId).trim() : '';
      const bodyText = clipText(safe.body, 200);
      const lines = [workDisplay(safe)];
      if (parentId) lines.push(replyTargetLabel(parentId));
      lines.push(bodyText ? `评论正文：\n${bodyText}` : '评论正文：（未提供正文）');
      return lines.join('\n');
    }
    case 'community.set_like':
      return workDisplay(safe);
    case 'community.delete_comment': {
      const commentId = typeof safe.commentId === 'string' || typeof safe.commentId === 'number' ? String(safe.commentId).trim() : '';
      const summary = commentSummaryFor(commentId);
      const commentLine = summary
        ? (commentId ? `${summary}（评论 #${commentId}）` : summary)
        : (commentId ? `评论 #${commentId}` : '当前评论');
      return `${workDisplay(safe)}\n评论摘要：${commentLine}\n删除后不可恢复。`;
    }
    case 'assistant.new_chat':
      return '清空当前对话视图，开始新的提问';
    case 'insights.focus_chart': {
      const chartId = String(action.chartId ?? '');
      return `图表：${CHART_LABELS[chartId] || chartId || '未指定'}`;
    }
    case 'studio.switch_view': {
      const view = String(action.view ?? '');
      return `视图：${VIEW_LABELS[view] || view || '未指定'}`;
    }
    case 'studio.save_design':
      return action.copy ? '将当前设计保存为一份新副本' : '将当前设计保存为新版本';
    case 'studio.export_png':
      return '导出当前画布为 PNG 图片';
    case 'studio.export_json':
      return '导出当前设计参数、对象与来源引用 JSON';
    case 'studio.preview_papercraft':
      return '打开当前创作的 3D 桶形纸帽与 3 页 A4 纸样预览';
    case 'studio.print_papercraft':
      return '按当前创作生成 3 页 A4 纸样并打开浏览器打印窗口；需在系统打印框中确认';
    case 'studio.arrange': {
      const kind = String(action.kind ?? '');
      if (kind === 'grid') return `行列排布：${Number(action.rows) || 0} 行 × ${Number(action.columns) || 0} 列 · 间距 ${Number(action.gap) || 24}`;
      return `环绕排布：共 ${Number(action.count) || 0} 枚 · 间距 ${Number(action.gap) || 24}`;
    }
    case 'works.publish': {
      const description = typeof safe.description === 'string' ? clipText(safe.description, 80) : '';
      return `${workDisplay(safe)}\n${description ? `简介摘要：${description}` : '简介：沿用作品现有简介'}`;
    }
    case 'works.unpublish':
      return workDisplay(safe);
    case 'works.delete':
      return `${workDisplay(safe)}\n全部版本、评论、点赞、通知将一并删除且不可恢复。`;
    case 'works.restore_version':
      return `${workDisplay(safe)}\n将恢复：${versionLabel(safe.versionId)}`;
    case 'account.open_settings':
      return '打开个人中心的账户设置面板。';
    case 'account.set_notification': {
      const notificationType = notificationTypeOf(safe);
      return `提醒类型：${NOTIFICATION_LABELS[notificationType] || notificationType || '未指定'}`;
    }
    default:
      return '';
  }
}

function actionHint(action) {
  const type = action && typeof action.type === 'string' ? action.type : '';
  if (type === 'studio.apply_proposal') return '确认后将写入当前画布，可撤销一次。';
  if (type === 'studio.save_design') return '写入后沿用现有归属、版本与冲突校验。';
  if (type === 'studio.export_png') return '将在浏览器生成并下载 PNG 文件。';
  if (type === 'studio.export_json') return '将在浏览器生成并下载设计参数 JSON 文件。';
  if (type === 'studio.preview_papercraft') return '只打开预览，不修改画布，也不会自动打印。';
  if (type === 'studio.print_papercraft') return '将按当前创作生成 3 页 A4 横向纸样并打开系统打印窗口；可在打印框中取消。';
  if (type === 'studio.arrange') return '将把所选图案替换为多枚排布，其余图层保留；可一次撤销。';
  if (type === 'works.publish') return '确认后作品将公开展示在共创展厅，可随时撤回。';
  if (type === 'works.unpublish') return '撤回后作品将从共创展厅隐藏，作品本身、版本与评论仍保留。';
  if (type === 'works.delete') return '此操作不可撤销，删除后无法恢复；请确认已备份重要内容。';
  if (type === 'works.restore_version') return '确认后将以所选历史版本更新当前作品，原有历史仍保留。';
  if (type === 'community.comment') return '确认后评论将以当前身份公开展示在作品讨论区。';
  if (type === 'community.delete_comment') return '仅可删除当前用户自己的评论；删除后不可恢复，原评论正文将不再展示。';
  if (type === 'community.set_like') return '点赞状态会立即更新，可再次操作取消。';
  if (type === 'account.open_settings') return '仅打开设置面板，不会修改账户资料。';
  if (type === 'account.set_notification') return '提醒偏好会保存到当前账户，可随时调整。';
  return '';
}

function describeDesignAction(action) {
  if (!action || typeof action !== 'object') return '无法识别的设计动作';
  const text = value => (value === undefined || value === null || value === '' ? '' : String(value));
  switch (action.type) {
    case 'ADD_MOTIF': {
      const pos = `x ${Number(action.x) || 0} / y ${Number(action.y) || 0} / 宽 ${Number(action.width) || 0}`;
      return `加入图案 ${text(action.assetId) || '（未指定）'} · ${pos}${action.rotation ? ` / 旋转 ${Number(action.rotation)}°` : ''}`;
    }
    case 'UPDATE_MOTIF':
      return `调整图案 ${text(action.objectId) || '（未指定）'}${action.assetId ? ` → ${text(action.assetId)}` : ''}`;
    case 'REMOVE_MOTIF':
      return `移除图案 ${text(action.objectId) || '（未指定）'}`;
    case 'DUPLICATE_MOTIF':
      return `复制图案 ${text(action.objectId) || '（未指定）'}`;
    case 'REORDER_MOTIF':
      return `${action.position === 'front' ? '置顶' : '置底'} ${text(action.objectId) || '（未指定）'}`;
    case 'SET_CANVAS':
      return `画布 ${Number(action.width) || 0}×${Number(action.height) || 0} / 底色 ${text(action.background || action.color) || '未指定'}`;
    case 'SET_BACKGROUND':
      return `更换底色 ${text(action.color) || '未指定'}`;
    case 'CLEAR_CANVAS':
      return '清空画布全部图案';
    default:
      return action.type ? `设计动作 ${String(action.type)}` : '无法识别的设计动作';
  }
}

function appendActionItem(item, action) {
  item.append(createEl('strong', 'site-command-action-title', actionTitle(action)));
  const detail = actionDetail(action);
  if (detail) item.append(createEl('span', 'site-command-action-detail', detail));
  if (action && action.type === 'studio.apply_proposal') {
    const box = createEl('div', 'site-command-proposal');
    const proposal = action.proposal && typeof action.proposal === 'object' ? action.proposal : null;
    const proposalActions = proposal && Array.isArray(proposal.actions) ? proposal.actions : [];
    const summary = proposal && typeof proposal.summary === 'string' && proposal.summary.trim() ? proposal.summary.trim() : 'AI 设计提案';
    box.append(createEl('strong', '', summary));
    if (proposalActions.length) {
      const designList = createEl('ul', '');
      for (const designAction of proposalActions) designList.append(createEl('li', '', describeDesignAction(designAction)));
      box.append(designList);
    } else {
      box.append(createEl('span', 'site-command-action-detail', '提案未包含可展示的设计动作'));
    }
    item.append(box);
  }
  const hint = actionHint(action);
  if (hint) item.append(createEl('span', 'site-command-action-hint', hint));
}

function buildConfirmDialog(plan, actions) {
  const destructiveActionTypes = new Set(
    actions
      .map(action => (action && typeof action.type === 'string' ? action.type : ''))
      .filter(type => DESTRUCTIVE_ACTIONS.has(type))
  );
  const destructive = destructiveActionTypes.size > 0;
  const dialog = createEl('dialog', 'site-command-dialog');
  dialog.setAttribute('aria-labelledby', 'site-command-dialog-title');
  dialog.setAttribute('aria-describedby', destructive ? 'site-command-dialog-reason site-command-dialog-danger' : 'site-command-dialog-reason');
  const shell = createEl('div', 'site-command-shell');
  const head = createEl('header', 'site-command-head');
  head.append(createEl('span', 'site-command-eyebrow', 'AI 站点指令'));
  const title = createEl('h2', '', '确认执行以下操作？');
  title.id = 'site-command-dialog-title';
  head.append(title);
  const body = createEl('div', 'site-command-body');
  const reason = createEl(
    'p',
    'site-command-reason',
    plan.reason ? plan.reason : 'AI 已根据你的请求生成以下操作。'
  );
  reason.id = 'site-command-dialog-reason';
  const target = createEl('p', 'site-command-target');
  target.append(createEl('span', '', '目标页面'), createEl('strong', '', routeLabel(plan.route.name)));
  const list = createEl('ul', 'site-command-actions');
  for (const action of actions) {
    const item = createEl('li', '');
    appendActionItem(item, action);
    list.append(item);
  }
  let dangerCheckbox = null;
  const danger = destructive ? createEl('div', 'site-command-danger') : null;
  if (danger) {
    danger.id = 'site-command-dialog-danger';
    danger.setAttribute('role', 'alert');
    danger.append(createEl('strong', '', '危险操作：此操作不可撤销'));
    const dangerMessages = [];
    if (destructiveActionTypes.has('works.delete')) dangerMessages.push('将永久删除作品及其全部版本、评论、点赞和通知，删除后无法恢复。');
    if (destructiveActionTypes.has('community.delete_comment')) dangerMessages.push('将永久删除所选评论，删除后无法恢复；有回复的评论会保留“已删除”占位，原评论正文不再公开展示。');
    if (!dangerMessages.length) dangerMessages.push('此操作不可撤销，删除后无法恢复。');
    for (const message of dangerMessages) danger.append(createEl('p', '', message));
    const checkLabel = createEl('label', 'site-command-check');
    checkLabel.setAttribute('for', 'site-command-destructive-check');
    dangerCheckbox = createEl('input', '');
    dangerCheckbox.type = 'checkbox';
    dangerCheckbox.id = 'site-command-destructive-check';
    checkLabel.append(dangerCheckbox, createEl('span', '', '我已知晓：删除后无法恢复'));
    danger.append(checkLabel);
  }
  body.append(
    reason,
    target,
    list,
    ...(danger ? [danger] : []),
    createEl('p', 'site-command-hint', '确认后 AI 将按顺序执行以上操作；选择取消不会执行，也不会写入数据。')
  );
  const foot = createEl('footer', 'site-command-foot');
  const cancelBtn = createEl('button', 'btn secondary', '取消');
  cancelBtn.type = 'button';
  const confirmBtn = createEl('button', 'btn primary', '确认执行');
  confirmBtn.type = 'button';
  confirmBtn.disabled = destructive;
  if (dangerCheckbox) {
    const syncDangerCheck = () => { confirmBtn.disabled = !dangerCheckbox.checked; };
    dangerCheckbox.addEventListener('change', syncDangerCheck);
    dangerCheckbox.addEventListener('input', syncDangerCheck);
  }
  foot.append(cancelBtn, confirmBtn);
  shell.append(head, body, foot);
  dialog.append(shell);
  return {dialog, cancelBtn, confirmBtn, dangerCheckbox};
}

function askConfirmation(plan) {
  return new Promise(resolve => {
    const actions = Array.isArray(plan.actions) ? plan.actions : [];
    let dialog;
    let cancelBtn;
    let confirmBtn;
    let dangerCheckbox = null;
    try {
      ({dialog, cancelBtn, confirmBtn, dangerCheckbox} = buildConfirmDialog(plan, actions));
    } catch (error) {
      console.warn?.('[site-commands] confirmation dialog failed to build', error);
      resolve(false);
      return;
    }
    let settled = false;
    let previousFocus = null;
    try { previousFocus = document.activeElement; } catch { previousFocus = null; }
    const cleanup = () => {
      cancelBtn.onclick = null;
      confirmBtn.onclick = null;
      dialog.removeEventListener('cancel', onCancel);
      dialog.removeEventListener('close', onClose);
      dialog.removeEventListener('click', onBackdrop);
      dialog.removeEventListener('keydown', onKeydown);
      try { if (dialog.open) dialog.close(); } catch { /* ignore */ }
      if (dialog.parentNode) dialog.parentNode.removeChild(dialog);
      try {
        if (!document.querySelector('dialog[open]')) document.body.classList.remove('dialog-open');
        if (previousFocus && previousFocus.isConnected && typeof previousFocus.focus === 'function') {
          const active = document.activeElement;
          if (!active || active === document.body) previousFocus.focus({preventScroll: true});
        }
      } catch { /* focus restoration is best effort */ }
    };
    const settle = value => {
      if (settled) return;
      settled = true;
      cancelBtn.disabled = true;
      confirmBtn.disabled = true;
      cleanup();
      resolve(Boolean(value));
    };
    const onCancel = event => {
      try { event.preventDefault(); } catch { /* ignore */ }
      settle(false);
    };
    const onClose = () => { if (!settled) settle(false); };
    const onBackdrop = event => {
      if (event.target !== dialog) return;
      const rect = dialog.getBoundingClientRect();
      if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) settle(false);
    };
    const onKeydown = event => {
      if (event.key !== 'Escape') return;
      try { event.preventDefault(); } catch { /* ignore */ }
      settle(false);
    };
    dialog.addEventListener('cancel', onCancel);
    dialog.addEventListener('close', onClose);
    dialog.addEventListener('click', onBackdrop);
    dialog.addEventListener('keydown', onKeydown);
    cancelBtn.onclick = () => settle(false);
    confirmBtn.onclick = () => {
      if (dangerCheckbox && !dangerCheckbox.checked) return;
      settle(true);
    };
    document.body.append(dialog);
    document.body.classList.add('dialog-open');
    try {
      dialog.showModal();
    } catch (error) {
      console.warn?.('[site-commands] confirmation dialog unavailable', error);
      settle(false);
      return;
    }
    try { cancelBtn.focus(); } catch { try { dialog.focus?.(); } catch { /* ignore */ } }
  });
}

async function claimAndRun(planId, {arrival = false} = {}) {
  let claimed;
  try {
    claimed = await claimPlan(planId);
  } catch (error) {
    notify(claimErrorMessage(error));
    return;
  }
  const plan = normalizePlan(claimed, planId);
  if (!plan) {
    const reported = await reportResultSafely(planId, 'FAILED', 'AI 指令响应异常');
    notify(reported ? 'AI 指令响应异常，已取消执行' : 'AI 指令响应异常，已取消执行（回执未送达）');
    return;
  }
  if (plan.route.name !== currentRoute()) {
    const reported = await reportResultSafely(plan.planId, 'FAILED', '目标页面与当前页面不一致');
    notify(`AI 指令与当前页面不一致，已取消${reported ? '' : '（回执未送达）'}`);
    return;
  }
  const actions = plan.actions;
  const needsConfirmation = actions.length > 0
    && (plan.requiresConfirmation || actions.some(action => CONFIRM_REQUIRED_ACTIONS.has(action?.type)));
  if (needsConfirmation) {
    const confirmed = await askConfirmation(plan);
    if (!confirmed) {
      const reported = await reportResultSafely(plan.planId, 'CANCELLED');
      notify(reported ? '已取消 AI 指令' : '已取消 AI 指令（回执未送达）');
      return;
    }
  }
  const label = routeLabel(plan.route.name);
  if (!actions.length) {
    const reported = await reportResultSafely(plan.planId, 'APPLIED');
    const message = arrival ? `已按 AI 指令打开${label}` : '已按 AI 指令完成';
    notify(reported ? message : `${message}（回执未送达）`);
    return;
  }
  notify(actions.length > 1 ? `正在执行 AI 指令（共 ${actions.length} 步）…` : '正在执行 AI 指令…');
  let index = 0;
  try {
    for (const action of actions) {
      index += 1;
      const actionType = typeof action?.type === 'string' ? action.type.trim() : '';
      if (!actionType) throw new Error(`页面动作暂不可用（第 ${index} 个动作缺少类型）`);
      const handler = resolveHandler(actionType);
      if (!handler) throw new Error(`页面动作暂不可用（${actionType}）`);
      await handler(action, plan);
    }
  } catch (error) {
    const detail = errorMessage(error) || '页面动作执行失败';
    const reported = await reportResultSafely(plan.planId, 'FAILED', detail);
    notify(`AI 指令执行失败：${truncate(detail, 140)}${reported ? '' : '（回执未送达）'}`);
    return;
  }
  const reported = await reportResultSafely(plan.planId, 'APPLIED');
  const message = arrival ? `已按 AI 指令打开${label}并完成操作` : '已按 AI 指令完成操作';
  notify(reported ? message : `${message}（回执未送达）`);
}

/**
 * Registers the page action handlers for one route.
 * handlers: { [actionType]: async (action, plan) => void }; throwing means failure.
 */
export function registerPageActions(routeName, handlers) {
  const route = typeof routeName === 'string' ? routeName.trim() : '';
  if (!route || !handlers || typeof handlers !== 'object') return;
  const next = {...(pageActions.get(route) || {})};
  let changed = false;
  for (const [actionType, handler] of Object.entries(handlers)) {
    if (typeof handler !== 'function' || !actionType) continue;
    next[actionType] = handler;
    changed = true;
  }
  if (changed) pageActions.set(route, next);
}

/**
 * Entry point for AI results carrying a canonical site plan.
 * Cross-page plans are stashed in sessionStorage and consumed by the target page.
 */
export async function handleAgentPlan(plan) {
  try {
    if (!plan || typeof plan !== 'object') return;
    if (navigating) {
      notify('正在前往目标页面，请稍候');
      return;
    }
    if (busy) {
      notify('已有 AI 指令正在执行，请稍候');
      return;
    }
    const normalized = normalizePlan(plan);
    if (!normalized) {
      notify('AI 指令信息不完整，已忽略');
      return;
    }
    const current = currentRoute();
    const targetPath = safePathForRoute(normalized.path, normalized.route.name);
    const studioActionsOnCurrentPage = normalized.route.name === current
      && normalized.route.name === 'studio'
      && normalized.actions.length > 0;
    const samePage = normalized.route.name === current
      && (studioActionsOnCurrentPage || (!!targetPath && normalizeSitePath(targetPath) === currentSitePath()));
    if (!samePage) {
      if (!targetPath) {
        notify('AI 指令的页面地址无效，已取消跳转');
        return;
      }
      const pending = {
        planId: normalized.planId,
        route: normalized.route.name,
        targetPath,
        createdAt: Date.now()
      };
      if (!writePending(pending)) {
        notify('当前浏览器无法暂存 AI 指令，已取消跳转');
        return;
      }
      navigating = true;
      notify(`正在前往${routeLabel(normalized.route.name)}…`);
      window.setTimeout(() => {
        try {
          window.location.assign(toHref(targetPath));
        } catch (error) {
          navigating = false;
          console.warn?.('[site-commands] navigation failed', error);
          notify('页面跳转失败，请手动前往');
        }
      }, NAVIGATION_DELAY_MS);
      window.setTimeout(() => { navigating = false; }, NAVIGATION_FALLBACK_MS);
      return;
    }
    clearPending();
    busy = true;
    try {
      await claimAndRun(normalized.planId, {arrival: false});
    } finally {
      busy = false;
    }
  } catch (error) {
    console.warn?.('[site-commands] plan handling failed', error);
    notify('AI 指令处理失败，请稍后重试');
  }
}

async function consumePending() {
  try {
    const raw = readPendingRaw();
    if (!raw) return;
    let pending;
    try {
      pending = JSON.parse(raw);
    } catch {
      pending = null;
    }
    if (!pending || typeof pending !== 'object') {
      clearPending();
      return;
    }
    const planId = typeof pending.planId === 'string' || typeof pending.planId === 'number' ? String(pending.planId).trim() : '';
    const route = typeof pending.route === 'string' ? pending.route.trim() : '';
    if (!planId || !route) {
      clearPending();
      return;
    }
    if (route !== currentRoute()) {
      clearPending();
      return;
    }
    // Studio strips its one-shot ?motif= query during mount and same-page
    // studio actions must never trigger a reload, so route match is enough
    // there. Other routes must still point at the same normalised path.
    if (route !== 'studio') {
      const targetPath = safePathForRoute(pending.targetPath, route);
      if (!targetPath || normalizeSitePath(targetPath) !== currentSitePath()) {
        clearPending();
        return;
      }
    }
    if (busy || navigating) return;
    clearPending();
    busy = true;
    try {
      await claimAndRun(planId, {arrival: true});
    } finally {
      busy = false;
    }
  } catch (error) {
    console.warn?.('[site-commands] pending plan failed', error);
    notify('AI 指令处理失败，请稍后重试');
  }
}

/**
 * Idempotent page-load initialisation. Consumes a pending cross-page plan only
 * when the current route (and, outside studio, the normalised target path)
 * matches the pending plan.
 */
export function initSiteCommands() {
  if (initPromise) return initPromise;
  initPromise = consumePending();
  return initPromise;
}

// A page restored from the back/forward cache keeps its JS state and skips the
// normal page-load init; reset the navigation lock and consume any plan that
// arrived for this route while the page was cached.
try {
  if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
    window.addEventListener('pageshow', event => {
      navigating = false;
      if (!event || !event.persisted) return;
      consumePending().catch(error => {
        console.warn?.('[site-commands] restored pending plan failed', error);
        notify('AI 指令处理失败，请稍后重试');
      });
    });
  }
} catch { /* pageshow support is an enhancement */ }
