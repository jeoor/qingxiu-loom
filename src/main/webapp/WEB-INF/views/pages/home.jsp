<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<section class="hero" data-enter>
  <div class="hero-copy"><h1>一针一线，<br>皆有<span class="hand-mark" data-rough="underline">来处</span><span>。</span></h1><div class="gold-rule"></div><p>从青海的真实刺绣资料出发，<br>看见纹样，读懂来处，再创作自己的作品。</p><div class="button-row"><a class="btn primary" href="${base}catalog">探索纹样 <span>↗</span></a><a class="btn secondary" href="${base}studio">开始数字共创</a></div></div>
  <c:choose><c:when test="${catalog.assetCount gt 0}"><a class="home-art" href="${base}patterns/${catalog.assets[0].id}"><img src="${base}${catalog.heroImage}" alt="Aila Pullinen 研究图9：民和土族刺绣实物照片" loading="eager" decoding="async" fetchpriority="high"><span>实物资料图 · Aila Pullinen，2015，图9 · CC BY-NC 3.0</span></a></c:when><c:otherwise><aside class="hero-evidence"><span>国家级非物质文化遗产代表性项目</span><h2>土族盘绣</h2><p>项目资料与原件图片逐项对应，每枚基础图案都有可以核查的来处。</p><dl><div><dt>项目编号</dt><dd>Ⅶ-24</dd></div><div><dt>申报地区</dt><dd>青海省互助土族自治县</dd></div><div><dt>项目来源</dt><dd>中国非物质文化遗产网</dd></div></dl><a href="https://www.ihchina.cn/project_details/13993/" target="_blank" rel="noopener noreferrer">查看官方项目页 ↗</a></aside></c:otherwise></c:choose>

  <nav class="hero-rail" aria-label="展厅章节"><span class="hero-rail-label">展厅导览</span><a href="#collection">壹 · 看原件</a><a href="#journey">贰 · 读纹样</a><a href="${base}studio">叁 · 再创作</a></nav>
</section>
<section class="journey-strip" id="journey" aria-label="创作流程"><svg class="journey-thread" aria-hidden="true" viewBox="0 0 1200 80" preserveAspectRatio="none"><path d="M0 42 C 150 20, 280 64, 440 42 S 760 20, 900 46 S 1080 58, 1200 34"/></svg>
  <a href="${base}catalog"><span class="journey-icon"><img src="${base}assets/images/icons/flower-2.svg" alt=""></span><div><h2>看见原件</h2><p>从原图和资料，找到纹样的来处。</p></div><span>↗</span></a>
  <a href="${base}assistant"><span class="journey-icon"><img src="${base}assets/images/icons/scan-line.svg" alt=""></span><div><h2>理解纹样</h2><p>把形态观察与文化依据分开读。</p></div><span>↗</span></a>
  <a href="${base}studio"><span class="journey-icon"><img src="${base}assets/images/icons/pencil-ruler.svg" alt=""></span><div><h2>开始共创</h2><p>选择图案，在独立画布中慢慢排布。</p></div><span>↗</span></a>
</section>
<section class="collection wrap" id="collection"><div class="section-heading"><div><h2>从真实纹样，发现新的灵感。</h2><p>原件、资料、创作，在这里连接起来。</p></div><a class="text-link" href="${base}catalog">浏览纹样图鉴 ↗</a></div>
  <c:choose><c:when test="${catalog.assetCount gt 0}"><div class="pattern-grid"><c:forEach items="${catalog.assets}" var="entry" end="2"><article class="pattern-card"><a class="pattern-picture" href="${base}patterns/${entry.id}"><img src="${base}${entry.image}" alt="<c:out value='${entry.name}'/>" loading="lazy" decoding="async"></a><div class="pattern-info"><div><small><c:out value="${entry.project}"/></small><h3><a href="${base}patterns/${entry.id}"><c:out value="${entry.name}"/></a></h3></div><span class="source-note">原图有据</span></div></article></c:forEach></div></c:when><c:otherwise><jsp:include page="../fragments/document-cards.jsp"/></c:otherwise></c:choose>
</section>




