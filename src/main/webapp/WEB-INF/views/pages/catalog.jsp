<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<div class="wrap page">
  <div class="page-heading"><div><h1><span class="hand-mark" data-rough="circle">纹样图鉴</span></h1><p>看见原图，也看见它的来处。</p></div><button class="source-note" data-dialog-open="sources-dialog">资料来源 ↗</button></div>
  <p class="catalog-summary"><a class="text-link" href="${base}embroidery-review">查看刺绣原图与提取图对照 ↗</a></p>
  <form action="${base}catalog" method="get" class="catalog-toolbar" role="search">
    <div class="catalog-switch" role="group" aria-label="资料类型"><a class="${catalogType eq 'assets' ? 'selected' : ''}" href="${base}catalog?type=assets">创作素材 <span>${catalog.assetCount}</span></a><a class="${catalogType eq 'plates' ? 'selected' : ''}" href="${base}catalog?type=plates">原始图版 <span>${catalog.plateCount}</span></a><a class="${catalogType eq 'documents' ? 'selected' : ''}" href="${base}catalog?type=documents">文献图样 <span>${catalog.documentCount}</span></a></div>
    <input type="hidden" name="type" value="${catalogType}">
    <c:if test="${catalogType eq 'plates'}"><input type="hidden" name="context" value="${plateContext}"></c:if>
    <label class="search-field"><span aria-hidden="true">⌕</span><input name="q" aria-label="搜索纹样或项目" placeholder="搜索纹样或项目" maxlength="100" value="<c:out value='${query}'/>"><button type="submit">搜索</button></label>
  </form>
  <c:choose><c:when test="${catalogType eq 'plates'}"><jsp:include page="../fragments/plate-grid.jsp"/></c:when><c:otherwise>
  <p class="catalog-summary"><span>${entries.size()} 条记录</span></p>
  <c:choose><c:when test="${not empty entries}"><div class="${catalogType eq 'assets' ? 'pattern-grid' : 'evidence-grid'}">
    <c:forEach items="${entries}" var="entry"><article class="${entry.editable ? 'pattern-card' : 'evidence-card'}" data-pattern-id="${entry.id}">
      <c:choose><c:when test="${entry.editable}"><a href="${base}patterns/${entry.id}" class="pattern-picture ${entry.hasRedraw ? 'redraw-picture' : ''} ${entry.sampleType eq 'RECTANGULAR_SAMPLE' ? 'sample-picture' : ''}"><img src="${base}${entry.displayImage}" alt="<c:out value='${entry.name}'/>${entry.sampleType eq 'AI_EXTRACTION_REDRAW' ? ' · AI 提取重绘' : entry.hasRedraw ? ' · AI 辅助展示复绘' : entry.sampleType eq 'RECTANGULAR_SAMPLE' ? ' · 矩形取样' : ' · 原图提取'}" loading="lazy" decoding="async"><c:if test="${entry.sampleType eq 'AI_EXTRACTION_REDRAW'}"><span class="image-version">AI 提取重绘</span></c:if><c:if test="${entry.sampleType ne 'AI_EXTRACTION_REDRAW' and entry.hasRedraw}"><span class="image-version">AI 展示复绘</span></c:if><c:if test="${not entry.hasRedraw and entry.sampleType eq 'RECTANGULAR_SAMPLE'}"><span class="image-version">矩形取样</span></c:if><span class="picture-open">查看来源 ↗</span></a><button class="quick-view-trigger" type="button" data-quick-view data-quick-image="${base}${entry.displayImage}" data-quick-name="<c:out value='${entry.name}'/>" data-quick-category="<c:out value='${entry.category}'/>" data-quick-project="<c:out value='${entry.project}'/>" data-quick-sample="<c:out value='${entry.sampleLabel}'/>" data-quick-license="<c:out value='${entry.license}'/>" data-quick-region="<c:out value='${entry.region}'/>" data-quick-description="<c:out value='${entry.description}'/>" data-quick-href="${base}patterns/${entry.id}">展签</button><div class="pattern-info"><div><small><c:out value="${entry.project}"/></small><h3><a href="${base}patterns/${entry.id}"><c:out value="${entry.name}"/></a></h3></div><button class="favorite" data-favorite="${entry.id}" aria-label="收藏<c:out value='${entry.name}'/>" aria-pressed="false">♡</button></div></c:when><c:otherwise><div class="evidence-status">文献名称有据<span><c:out value="${entry.sourceIds[0]}"/></span></div><h2><c:out value="${entry.name}"/></h2><p><c:out value="${entry.description}"/></p><div class="evidence-card-bottom"><span><c:out value="${entry.project}"/></span><a class="text-link" href="${base}patterns/${entry.id}">查阅依据 ↗</a></div></c:otherwise></c:choose>
    </article></c:forEach>
  </div></c:when><c:otherwise><div class="empty-state large"><h2><c:choose><c:when test="${not empty query}">没有找到对应资料</c:when><c:otherwise>原件素材正在核验</c:otherwise></c:choose></h2><p>可以先查阅已有的文献记录，查看图样名称的实际依据。</p><a class="btn secondary" href="${base}catalog?type=documents">查阅文献图样</a></div></c:otherwise></c:choose>
  </c:otherwise></c:choose>
</div>

<dialog id="quick-view-dialog" class="detail-dialog quick-view-dialog" aria-labelledby="quick-view-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>展签</span><h2 id="quick-view-title">这一枚，从哪里来</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭展签">×</button></header>
    <div class="detail-body quick-view-body">
      <figure class="quick-view-figure"><img id="quick-view-image" src="" alt=""><figcaption id="quick-view-caption"></figcaption></figure>
      <div class="quick-view-copy">
        <p class="quick-view-kicker" id="quick-view-kicker"></p>
        <h3 id="quick-view-name"></h3>
        <p id="quick-view-description"></p>
        <dl class="quick-view-meta">
          <div><dt>取样</dt><dd id="quick-view-sample"></dd></div>
          <div><dt>地域</dt><dd id="quick-view-region"></dd></div>
          <div><dt>使用条件</dt><dd id="quick-view-license"></dd></div>
        </dl>
        <div class="quick-view-actions"><a class="btn primary" id="quick-view-link" href="">看完整档案</a><button class="btn secondary" type="button" data-dialog-close>继续看展</button></div>
      </div>
    </div>
  </div>
</dialog>
