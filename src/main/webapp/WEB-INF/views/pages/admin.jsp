<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ taglib prefix="fn" uri="jakarta.tags.functions" %>
<div class="wrap page admin-page">
  <div class="page-heading admin-heading">
    <div><span class="eyebrow">站长管理</span><h1>把展厅看住。</h1><p>用户、公开作品、评论与互动数据。</p></div>
    <span class="admin-mark"><svg class="icon" aria-hidden="true"><use href="#icon-shield"></use></svg>ADMIN</span>
  </div>

  <section class="admin-kpis" aria-label="管理概览">
    <div><span>用户</span><strong>${adminData.stats.users}</strong></div>
    <div><span>公开作品</span><strong>${adminData.stats.publicWorks}</strong></div>
    <div><span>评论</span><strong>${adminData.stats.comments}</strong></div>
    <div><span>点赞</span><strong>${adminData.stats.likes}</strong></div>
  </section>

  <section class="admin-section" aria-labelledby="admin-users-title">
    <div class="admin-section-head"><h2 id="admin-users-title">用户</h2><span>${adminData.users.size()} 个账户</span></div>
    <div class="source-table-wrap"><table class="source-table admin-table">
      <thead><tr><th>账户</th><th>角色</th><th>状态</th><th>注册时间</th><th>操作</th></tr></thead>
      <tbody><c:forEach items="${adminData.users}" var="user">
        <tr><td><span class="admin-user"><span class="admin-avatar" aria-hidden="true"><c:choose><c:when test="${not empty user.avatar_key}"><img src="${base}avatar/${user.avatar_key}?size=64" alt=""></c:when><c:otherwise><c:out value="${empty user.display_name ? '·' : fn:substring(user.display_name,0,1)}"/></c:otherwise></c:choose></span><span class="admin-user-info"><strong><c:out value="${user.display_name}"/></strong><small><c:out value="${user.username}"/></small></span></span></td><td><select class="admin-role-select" data-admin-role="${user.id}" data-current="${user.role}" data-username="<c:out value='${user.username}'/>" aria-label="<c:out value='${user.username}'/> 的角色" <c:if test="${user.id eq adminSelfId}">disabled title="不能修改当前站长自己的角色"</c:if>><option value="USER"${user.role eq 'USER' ? ' selected' : ''}>USER</option><option value="ADMIN"${user.role eq 'ADMIN' ? ' selected' : ''}>ADMIN</option></select></td><td><c:out value="${user.status}"/></td><td><c:out value="${user.created_at}"/></td><td><c:choose><c:when test="${user.id eq adminSelfId}"><span class="admin-self-note">当前账号</span></c:when><c:otherwise><button class="text-link" type="button" data-admin-user="${user.id}" data-status="${user.status eq 'ACTIVE' ? 'DISABLED' : 'ACTIVE'}">${user.status eq 'ACTIVE' ? '停用' : '启用'}</button></c:otherwise></c:choose></td></tr>
      </c:forEach></tbody>
    </table></div>
  </section>

  <section class="admin-section" aria-labelledby="admin-works-title">
    <div class="admin-section-head"><h2 id="admin-works-title">公开作品</h2><span>${adminData.works.size()} 件在展厅</span></div>
    <div class="source-table-wrap"><table class="source-table admin-table">
      <thead><tr><th>作品</th><th>作者</th><th>发表时间</th><th>互动</th><th>操作</th></tr></thead>
      <tbody><c:forEach items="${adminData.works}" var="work">
        <tr><td><a href="${base}community"><c:out value="${work.title}"/></a></td><td><c:out value="${work.author}"/></td><td><c:out value="${work.published_at}"/></td><td>${work.likes} 赞 · ${work.comments} 评论</td><td><button class="text-link" type="button" data-admin-work="${work.id}">下架</button></td></tr>
      </c:forEach></tbody>
    </table></div>
  </section>

  <section class="admin-section" aria-labelledby="admin-comments-title">
    <div class="admin-section-head"><h2 id="admin-comments-title">评论</h2><span>${adminData.comments.size()} 条可见评论</span></div>
    <div class="source-table-wrap"><table class="source-table admin-table admin-comments">
      <thead><tr><th>作者</th><th>评论</th><th>作品</th><th>时间</th><th>操作</th></tr></thead>
      <tbody><c:forEach items="${adminData.comments}" var="comment">
        <tr><td><c:out value="${comment.author}"/></td><td><c:out value="${comment.body}"/></td><td><c:out value="${comment.work_title}"/></td><td><c:out value="${comment.created_at}"/></td><td><button class="text-link" type="button" data-admin-comment="${comment.id}">删除</button></td></tr>
      </c:forEach></tbody>
    </table></div>
  </section>
</div>
