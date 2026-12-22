<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<header class="site-header" id="site-header">
  <a class="brand" href="${base}" aria-label="青绣知作首页"><span class="brand-symbol"><img src="${base}assets/images/brand/qingxiu-mark.png" alt="" width="34" height="34"></span><span>青绣知作<small>从真实纹样，到你的作品</small></span></a>
  <nav aria-label="主要导航" id="site-nav">
    <a href="${base}" data-nav="home" class="${page eq 'home' ? 'active' : ''}">数字展厅</a>
    <a href="${base}catalog" data-nav="catalog" class="${page eq 'catalog' or page eq 'pattern' ? 'active' : ''}">纹样图鉴</a>
    <a href="${base}recognize" data-nav="recognize" class="${page eq 'recognize' ? 'active' : ''}">识图</a>
    <a href="${base}community" data-nav="community" class="${page eq 'community' ? 'active' : ''}">共创展厅</a>
    <a href="${base}assistant" data-nav="assistant" class="${page eq 'assistant' ? 'active' : ''}">AI 工作台</a>
    <a href="${base}studio" data-nav="studio" class="${page eq 'studio' ? 'active' : ''}">共创工坊</a>
    <a href="${base}insights" data-nav="insights" class="${page eq 'insights' ? 'active' : ''}">数据洞察</a>
    <a href="${base}works" class="mobile-nav-work ${page eq 'works' ? 'active' : ''}">我的作品</a>
    <a href="${base}account" class="mobile-nav-account ${page eq 'account' ? 'active' : ''}" data-auth-open="${signedIn ? '' : 'true'}" aria-haspopup="${signedIn ? 'false' : 'dialog'}">${signedIn ? viewerName : '登录 / 注册'}</a>
  </nav>
  <div class="header-personal">
    <c:choose>
      <c:when test="${signedIn}">
        <button class="header-notice" type="button" data-notification-open aria-label="通知" title="通知"><svg class="icon icon-bell" aria-hidden="true"><use href="#icon-bell"></use></svg><span class="notice-count" data-notice-count hidden>0</span></button>
        <a class="header-account" href="${base}account" aria-label="个人中心 · <c:out value='${viewerName}'/>"><span class="header-account-name"><c:out value="${viewerName}"/></span><span class="avatar" id="header-avatar"><img id="header-avatar-img" alt="" src="${viewerAvatarUrl}" ${empty viewerAvatarUrl ? 'hidden' : ''}><span id="header-avatar-fallback" ${empty viewerAvatarUrl ? '' : 'hidden'}><c:out value="${viewerInitial}"/></span></span></a>
      </c:when>
      <c:otherwise><a class="header-login" href="${base}account" data-auth-open="true" aria-haspopup="dialog">登录 / 注册</a></c:otherwise>
    </c:choose>
  </div>
  <span class="presence-badge" aria-live="polite" title="最近两分钟活跃访客"><i aria-hidden="true"></i><span id="presence-count">—</span><span class="presence-label"> 人正在看展</span></span>
  <button class="menu-toggle" aria-label="打开菜单" aria-controls="site-nav" aria-expanded="false"><span class="menu-bars" aria-hidden="true"><i></i><i></i><i></i></span></button>
</header>
