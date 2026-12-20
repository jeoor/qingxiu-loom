<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fn" uri="jakarta.tags.functions" %>
<div class="wrap page community-page">
  <div class="page-heading community-heading">
    <div><span class="eyebrow">公共展厅</span><h1>看见别人，也让别人看见你。</h1></div>
    <a class="btn secondary" href="${base}works">管理我的作品</a>
  </div>

  <div class="community-filter-bar" role="group" aria-label="浏览方式">
    <button type="button" class="community-filter active" data-community-filter="all" aria-pressed="true">全部作品</button>
    <button type="button" class="community-filter" data-community-filter="new" aria-pressed="false">最新</button>
    <button type="button" class="community-filter" data-community-filter="hot" aria-pressed="false">最热</button>
    <button type="button" class="community-filter" data-community-filter="talk" aria-pressed="false">有讨论</button>
  </div>
  <c:choose>
    <c:when test="${not empty communityError}">
      <div class="empty-state large"><h2>展厅暂时无法载入</h2><p><c:out value="${communityError}"/></p></div>
    </c:when>
    <c:when test="${empty communityWorks.items}">
      <div class="empty-state large"><h2>还没有公开作品。</h2><a class="btn primary" href="${base}studio">开始创作</a></div>
    </c:when>
    <c:otherwise>
      <p class="catalog-summary"><span>${communityWorks.total} 件作品</span><c:if test="${communityWorks.pages gt 1}"><span>第 ${communityWorks.page} / ${communityWorks.pages} 页</span></c:if></p>
      <div class="community-grid">
        <c:forEach items="${communityWorks.items}" var="work">
          <article class="community-card" id="work-${work.id}" data-work-id="${work.id}" data-work-title="<c:out value='${work.title}'/>" data-community-author-role="${work.authorRole}" data-community-author="<c:out value='${work.author}'/>" data-community-design="<c:out value='${work.design}' escapeXml='true'/>" data-published-at="${work.publishedAt}" data-like-count="${work.likeCount}" data-comment-count="${work.commentCount}">
            <div class="community-preview is-loading" data-community-preview data-community-comments="${work.id}" data-community-title="<c:out value='${work.title}'/>" role="button" tabindex="0" aria-label="打开《<c:out value='${work.title}'/>》的讨论" aria-busy="true"><div class="ui-loading ui-loading--inline community-preview-loading"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在显影作品…</span></div></div>
            <div class="community-body">
              <div class="community-byline">
                <span class="community-avatar">
                  <c:choose><c:when test="${not empty work.avatarKey}"><img src="${base}avatar/${work.avatarKey}?size=64" alt=""></c:when><c:otherwise><c:out value="${fn:substring(work.author,0,1)}"/></c:otherwise></c:choose>
                </span>
                <span><c:out value="${work.author}"/><c:if test="${work.authorRole eq 'ADMIN'}"><span class="role-badge admin">管理员</span></c:if></span>
                <small><c:out value="${fn:substring(work.publishedAt,0,10)}"/></small>
              </div>
              <h2><c:out value="${work.title}"/></h2>
              <c:if test="${not empty work.description}"><p class="community-description"><c:out value="${work.description}"/></p></c:if>
              <c:if test="${not empty work.latestComment}"><p class="community-latest-comment"><span>最新讨论</span><strong><c:out value="${work.latestCommentAuthor}"/></strong><c:out value="${fn:substring(work.latestComment,0,54)}"/><c:if test="${fn:length(work.latestComment) gt 54}">…</c:if></p></c:if>
              <div class="community-actions">
                <button type="button" class="community-action ${work.liked ? 'active' : ''}" data-community-like="${work.id}" aria-pressed="${work.liked ? 'true' : 'false'}"><span aria-hidden="true">${work.liked ? '♥' : '♡'}</span><span data-like-count="${work.id}">${work.likeCount}</span></button>
                <button type="button" class="community-action" data-community-comments="${work.id}" data-community-title="<c:out value='${work.title}'/>" aria-label="评论" title="评论"><svg class="icon" aria-hidden="true"><use href="#icon-comment"></use></svg><span data-comment-count="${work.id}">${work.commentCount}</span></button>
                <button type="button" class="community-action" data-community-download="${work.id}" aria-label="下载作品" title="下载作品"><svg class="icon" aria-hidden="true"><use href="#icon-download"></use></svg></button>
              </div>
            </div>
          </article>
        </c:forEach>
      </div>
      <c:if test="${communityWorks.pages gt 1}">
        <nav class="community-pagination" aria-label="作品分页">
          <c:if test="${communityWorks.page gt 1}"><a class="text-link" href="${base}community?p=${communityWorks.page - 1}">← 上一页</a></c:if>
          <span>第 ${communityWorks.page} / ${communityWorks.pages} 页</span>
          <c:if test="${communityWorks.page lt communityWorks.pages}"><a class="text-link" href="${base}community?p=${communityWorks.page + 1}">下一页 →</a></c:if>
        </nav>
      </c:if>
    </c:otherwise>
  </c:choose>
</div>

<dialog id="community-comments-dialog" class="detail-dialog community-comments-dialog" aria-labelledby="community-comments-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>作品评论</span><h2 id="community-comments-title">说说你的感受</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭评论">×</button></header>
    <div class="detail-body community-detail-body">
      <div class="community-detail-grid">
        <div class="community-detail-visual">
          <div id="community-detail-preview" class="community-detail-preview"><div class="ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在显影作品…</span></div></div>
          <h3 id="community-detail-title"></h3>
          <p id="community-detail-author" class="community-detail-author"></p>
        </div>
        <div class="community-detail-discussion">
          <p id="community-comments-owner" class="community-comments-owner"></p>
          <div id="community-comments-list" class="community-comments-list"><div class="ui-loading ui-loading--compact"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在读取评论…</span></div></div>
          <form id="community-comment-form"><label class="sr-only" for="community-comment-body">评论</label><textarea id="community-comment-body" maxlength="500" rows="3" placeholder="写下你对这件作品的具体感受，或引用一条评论继续讨论"></textarea>
            <section class="community-ai-draft" id="community-ai-draft" aria-live="polite" hidden></section>
            <div class="community-comment-actions"><button class="btn primary" type="submit">发表评论</button><button class="community-ai-reply" id="community-ai-reply" type="button" aria-controls="community-ai-draft" aria-expanded="false"><span class="ai-reply-spark" aria-hidden="true">✦</span><span>AI 回复</span></button><c:if test="${not signedIn}"><span class="comment-as-guest">未登录将以“游客”显示</span></c:if></div></form>
        </div>
      </div>
    </div>
  </div>
</dialog>
