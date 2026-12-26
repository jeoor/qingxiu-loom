<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<c:set var="base" value="${pageContext.request.contextPath}/" scope="request"/>
<!DOCTYPE html>
<html lang="zh-CN" data-type="software" data-radius="sharp">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover,interactive-widget=resizes-content">
  <title><c:out value="${pageTitle}"/> · 青绣知作</title>
  <meta name="description" content="有来源的青绣图样资料与可控数字共创。查阅原件，理解纹样，再开始自己的设计。">
  <meta name="qingxiu-asset-cdn" content="<c:out value='${assetCdnOrigin}'/>">
  <link rel="icon" type="image/webp" sizes="64x64" href="${base}assets/images/favicon-64.png">
  <link rel="icon" type="image/webp" sizes="32x32" href="${base}assets/images/favicon-32.png">
  <link rel="apple-touch-icon" sizes="180x180" href="${base}assets/images/apple-touch-icon.png">
  <link rel="manifest" href="${base}assets/site.webmanifest?v=20261225a">
  <c:if test="${page eq 'home' and catalog.assetCount gt 0}"><link rel="preload" as="image" href="${base}${catalog.heroImage}" fetchpriority="high"></c:if>
  <script src="${base}assets/js/motion-init.js?v=20261220a" defer></script>
  <link rel="stylesheet" href="${base}assets/css/tokens.css?v=20261220a">
<link rel="stylesheet" href="${base}assets/css/app.css?v=20261220a">
  <c:if test="${page eq 'studio' or page eq 'works'}">
    <link rel="stylesheet" href="${base}assets/css/studio.css?v=20261226b">
  </c:if>
  <c:if test="${page eq 'studio'}"><link rel="stylesheet" href="${base}assets/css/hat-pattern.css?v=20261220b"></c:if>
  <link rel="stylesheet" href="${base}assets/css/dialogs.css?v=20261226b">
  <link rel="stylesheet" href="${base}assets/css/product.css?v=20261220a">
  <link rel="stylesheet" href="${base}assets/css/source-archive.css?v=20261220a">
  <link rel="stylesheet" href="${base}assets/css/motion.css?v=20261225a">
<link rel="stylesheet" href="${base}assets/css/embroidery.css?v=20261225e">
  <link rel="stylesheet" href="${base}assets/css/ai-widget.css?v=20261225d">
  <link rel="stylesheet" href="${base}assets/css/site-commands.css?v=20261220a">
  <link rel="stylesheet" href="${base}assets/css/notifications.css?v=20261220a">
<link rel="stylesheet" href="${base}assets/css/polish.css?v=20261222c">
  <c:if test="${page eq 'recognize'}"><link rel="stylesheet" href="${base}assets/css/recognize.css?v=20261222e"></c:if>
<link rel="stylesheet" href="${base}assets/css/ui-state.css?v=20261222c">
  <c:if test="${page eq 'pattern' or page eq 'plate'}"><link rel="stylesheet" href="${base}assets/vendor/photoswipe/photoswipe.css?v=5.4.4"></c:if>
</head>
<body data-base="${base}" data-page="${page}">
  <div class="ui-route-progress" aria-hidden="true"></div>
  <jsp:include page="fragments/icons.jsp"/>
  <a href="#main" class="skip-link">跳到主要内容</a>
  <jsp:include page="fragments/navigation.jsp"/>
  <main id="main" tabindex="-1"><div class="stitch-line" aria-hidden="true"><svg viewBox="0 0 1200 48" preserveAspectRatio="none"><path class="stitch-thread" pathLength="1" d="M0 26 C 180 6, 320 44, 520 22 S 900 8, 1200 24"/><g class="stitch-needle" transform="translate(1178 24) rotate(-16)"><path d="M0 0 L26 0" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round"/><circle cx="0" cy="0" r="2" fill="currentColor"/></g></svg></div><jsp:include page="${viewPath}"/></main>
  <jsp:include page="fragments/footer.jsp"/>
  <jsp:include page="fragments/sources.jsp"/>
  <c:if test="${page ne 'assistant' and page ne 'studio' and page ne 'recognize'}"><jsp:include page="fragments/ai-widget.jsp"/></c:if>
  <c:if test="${not signedIn and page ne 'account'}"><jsp:include page="fragments/auth-dialog.jsp"/></c:if>
  <div id="toast" role="status" aria-live="polite"></div>
  <dialog id="notification-dialog" class="detail-dialog notification-dialog" aria-labelledby="notification-title">
    <div class="detail-shell"><header class="detail-header"><div><span>账户</span><h2 id="notification-title">通知</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭通知">×</button></header><div class="detail-body"><div id="notification-list" class="notification-list"></div><div class="notification-foot"><button class="text-link" type="button" data-notification-read>全部标为已读</button></div></div></div>
  </dialog>
  <c:if test="${page ne 'assistant' and page ne 'studio' and page ne 'recognize'}">
    <script src="${base}assets/vendor/gsap/gsap.min.js?v=3.13.0"></script>
    <script src="${base}assets/vendor/gsap/Flip.min.js?v=3.13.0"></script>
  </c:if>
  <c:if test="${page eq 'home'}">
    <script src="${base}assets/vendor/gsap/ScrollTrigger.min.js?v=3.13.0"></script>
  </c:if>
  <c:if test="${page eq 'home' or page eq 'catalog' or page eq 'about' or page eq 'pattern'}">
    <script src="${base}assets/vendor/rough-notation/rough-notation.iife.js?v=0.5.1"></script>
  </c:if>
  <script type="module" src="${base}assets/js/auth-dialog.js?v=20261226b"></script>
<script type="module" src="${base}assets/js/site.js?v=20261226b"></script>
</body>
</html>











































