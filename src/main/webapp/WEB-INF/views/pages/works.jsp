<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<div class="wrap page"><div class="page-heading"><div><h1>我的灵感档案</h1><p>留住每一次创作，也留住它的来路。</p></div><a class="btn primary" href="${base}studio?new=1">开始新创作</a></div><div class="works-notice" id="works-notice"></div><div id="works-list" aria-busy="true" data-ui-state="loading"><div class="works-skeleton-grid" aria-hidden="true"><div class="ui-skeleton ui-skeleton--card"></div><div class="ui-skeleton ui-skeleton--card"></div><div class="ui-skeleton ui-skeleton--card"></div></div><div class="ui-loading ui-loading--inline works-loading-label"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在读取作品…</span></div></div></div>
<dialog id="publish-dialog" class="detail-dialog publish-dialog" aria-labelledby="publish-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>发表作品</span><h2 id="publish-title">把作品放进共创展厅</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭发表窗口">×</button></header>
    <div class="detail-body">
            <form id="publish-form"><label for="publish-description">作品说明</label><textarea id="publish-description" maxlength="800" rows="5" placeholder="写下这枚纹样的来源、你的构图想法，或想对观看者说的话。"></textarea><div class="publish-actions"><button class="btn secondary" type="button" data-dialog-close>先不发表</button><button class="btn primary" type="submit">发表到共创展厅</button></div><p id="publish-state" role="status"></p></form>
    </div>
  </div>
</dialog>
