<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<dialog id="sources-dialog" class="detail-dialog" aria-labelledby="sources-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>图像与出处</span><h2 id="sources-title">来源与使用范围</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭来源窗口">×</button></header>
    <div class="detail-body"><div class="source-list">
      <c:forEach items="${catalog.sources}" var="source">
        <article><div><span><c:out value="${source.id}"/></span><a href="<c:out value='${source.url}'/>" target="_blank" rel="noopener noreferrer"><c:out value="${source.title}"/> ↗</a></div><small><c:out value="${source.publisher}"/></small><p><c:out value="${source.locator}"/></p><c:if test="${not empty source.license}"><p>使用条件：<c:out value="${source.license}"/></p></c:if></article>
      </c:forEach>
    </div><p class="notice">每张图都保留对应出处与使用许可。</p></div>
    <footer class="detail-footer"><a class="text-link" href="${base}about#code-sources">代码与依赖来源 ↗</a><a class="text-link" href="${base}about">完整来源页 ↗</a><button class="btn primary" data-dialog-close>知道了</button></footer>
  </div>
</dialog>

