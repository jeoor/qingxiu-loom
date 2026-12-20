<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<div class="wrap page error-page">
  <section class="ui-loading ui-loading--error error-panel" role="alert" aria-labelledby="error-title">
    <span class="error-code" aria-hidden="true">${errorCode}</span>
    <span class="eyebrow">青绣知作 · 页面状态</span>
    <h1 id="error-title" class="ui-loading__title"><c:out value="${errorTitle}"/></h1>
    <p class="ui-loading__detail"><c:out value="${errorMessage}"/></p>
    <div class="ui-state-actions error-actions">
      <a class="btn primary" href="${base}">返回数字展厅</a>
      <a class="btn secondary" href="${base}catalog">浏览纹样图鉴</a>
      <a class="text-link" href="${base}studio">打开共创工坊</a>
    </div>
  </section>
</div>
