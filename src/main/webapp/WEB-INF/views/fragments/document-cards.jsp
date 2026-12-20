<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<div class="evidence-grid">
  <c:forEach items="${catalog.records}" var="record">
    <article class="evidence-card"><div class="evidence-status">文献名称有据<span><c:out value="${record.sourceIds[0]}"/></span></div><h2><c:out value="${record.name}"/></h2><p><c:out value="${record.description}"/></p><div class="evidence-card-bottom"><span><c:out value="${record.project}"/></span><a class="text-link" href="${base}patterns/${record.id}">查阅依据 ↗</a></div></article>
  </c:forEach>
</div>
