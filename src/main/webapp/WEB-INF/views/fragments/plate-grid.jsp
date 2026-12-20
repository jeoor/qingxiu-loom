<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<section class="plate-intro"><div><span class="eyebrow">田野图录 / AHP 36 · 2015</span><h2>先看见，一件绣品的完整面貌。</h2><p>来自《Mangghuer Embroidery: A Vanishing Tradition》的全部 58 幅正式图版。原图与图注一起保存，从绣线、针法到日用器物，保留纹样所处的生活。</p></div><div class="plate-inventory"><strong>${catalog.plateCount}<span>幅原始图版</span></strong><p>${catalog.patternPlateCount} 幅纹样与器物<br>8 幅工具与生活 · 7 幅礼俗资料</p></div></section>
<nav class="plate-filters" aria-label="图版语境筛选">
  <c:forTokens items="all,patterns,background,ritual" delims="," var="context">
    <c:url var="filterUrl" value="/catalog"><c:param name="type" value="plates"/><c:param name="context" value="${context}"/><c:param name="q" value="${query}"/></c:url>
    <a href="${filterUrl}" class="${plateContext eq context ? 'selected' : ''}" ${plateContext eq context ? 'aria-current="true"' : ''}><c:choose><c:when test="${context eq 'all'}">全部图版</c:when><c:when test="${context eq 'patterns'}">纹样与器物</c:when><c:when test="${context eq 'background'}">工具与生活</c:when><c:otherwise>礼俗语境</c:otherwise></c:choose></a>
  </c:forTokens>
  <span>${plateTotal} 幅 · 第 ${platePage} / ${platePages} 页</span>
</nav>
<c:if test="${plateContext eq 'ritual'}"><p class="notice">这些图版记录特定礼俗，原文包括丧葬用途。保留研究语境，不将其作为通用装饰素材。</p></c:if>
<div class="plate-grid">
  <c:forEach items="${plates}" var="plate"><article class="plate-card"><a class="plate-picture" href="${base}plates/${plate.id}"><img src="${base}${plate.thumbnail}" alt="图${plate.figure}：<c:out value='${plate.title}'/>" loading="lazy" decoding="async"><span>查看原图 ↗</span></a><div class="plate-caption"><span class="plate-number">FIG. <c:out value="${plate.figure}"/></span><div><h3><a href="${base}plates/${plate.id}"><c:out value="${plate.title}"/></a></h3><p><c:out value="${plate.contextLabel}"/> · 第 ${plate.printedPage} 页</p><small>摄影 / <c:out value="${plate.photographer}"/></small></div></div></article></c:forEach>
</div>
<c:if test="${empty plates}"><div class="empty-state large"><h2>没有找到相符的图版</h2><p>试试花卉、鞋垫、枕端或图号。</p></div></c:if>
<nav class="plate-pagination" aria-label="图版分页"><c:forEach begin="1" end="${platePages}" var="number"><c:url var="pageUrl" value="/catalog"><c:param name="type" value="plates"/><c:param name="context" value="${plateContext}"/><c:param name="q" value="${query}"/><c:param name="p" value="${number}"/></c:url><a href="${pageUrl}" class="${platePage eq number ? 'selected' : ''}" ${platePage eq number ? 'aria-current="page"' : ''} aria-label="第 ${number} 页">${number}</a></c:forEach></nav>
<p class="plate-license">资料整理译名以原书图注为准。摄影署名随图保留 · CC BY-NC 3.0 · 原始图版与可编辑局部分别计数。</p>
