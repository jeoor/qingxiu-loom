<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<div class="wrap page account-page">
  <div class="page-heading account-heading">
    <div><h1>我的创作空间</h1></div>
    <div class="account-head-actions">
      <button class="btn secondary" id="account-settings-open" type="button" ${signedIn ? '' : 'hidden'}>账户设置</button>
      <button class="btn primary" id="account-open" data-dialog-open="account-dialog" type="button" ${signedIn ? 'hidden' : ''}>登录 / 注册</button>
    </div>
  </div>

  <section class="account-hero" aria-label="创作者档案与数据">
    <aside class="account-portrait">
      <div class="account-portrait-avatar">
        <img id="account-identity-avatar" alt="账户头像" src="${viewerAvatarUrl}" ${empty viewerAvatarUrl ? 'hidden' : ''}>
        <span id="account-identity-fallback" ${empty viewerAvatarUrl ? '' : 'hidden'}><c:out value="${viewerInitial}"/></span>
      </div>
      <span class="eyebrow">青绣创作者</span>
      <h2 id="account-identity-name"><c:out value="${viewerName}"/></h2>
      <p class="account-state" id="account-identity-state" data-auth-status>${signedIn ? '已登录' : '未登录'}</p>
      <p class="account-portrait-note">把喜欢的纹样留下，也把自己的版本留下。</p>
    </aside>
    <div class="account-dashboard is-loading" aria-busy="true">
      <div class="account-loading-note ui-loading ui-loading--inline" role="status" aria-live="polite"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在整理作品数据</span></div>
      <div class="account-stat-grid">
        <div><span>作品</span><strong id="stat-works">0</strong><small>件</small></div>
        <div><span>版本</span><strong id="stat-versions">0</strong><small>个</small></div>
        <div><span>使用纹样</span><strong id="stat-assets">0</strong><small>枚</small></div>
        <div><span>放置次数</span><strong id="stat-placement">0</strong><small>次</small></div>
      </div>
      <div class="account-viz-grid">
        <section class="account-viz"><div class="account-viz-head"><h3>纹样类别</h3></div><div id="account-category-chart" class="account-bars"></div></section>
        <section class="account-viz"><div class="account-viz-head"><h3>近半年创作</h3></div><div id="account-activity-chart" class="account-activity"></div></section>
      </div>
      <section class="account-calendar is-loading" id="account-calendar" aria-busy="true" aria-labelledby="account-calendar-title">
        <div class="account-calendar-head"><div><span class="eyebrow">创作日历</span><h3 id="account-calendar-title"><strong id="calendar-total">0</strong> 次创作更新</h3></div></div>
        <div class="account-calendar-loading" aria-hidden="true"><span class="ui-spinner ui-spinner--sm"></span><span>正在整理创作记录</span></div><div class="account-calendar-frame">
          <div class="calendar-weekdays" aria-hidden="true"><span>日</span><span>一</span><span>二</span><span>三</span><span>四</span><span>五</span><span>六</span></div>
          <div class="calendar-scroll"><div id="calendar-months" class="calendar-months"></div><div id="calendar-weeks" class="calendar-weeks"></div></div>
        </div>
        <div class="calendar-footer"><span class="calendar-legend"><i>少</i><b data-level="0"></b><b data-level="1"></b><b data-level="2"></b><b data-level="3"></b><b data-level="4"></b><i>多</i></span></div>
      </section>
      <c:if test="${not empty accountCalendarJson}"><script type="application/json" id="account-calendar-data"><c:out value="${accountCalendarJson}" escapeXml="false"/></script></c:if>
      <p class="account-personal-note" id="account-personal-note"></p>
    </div>
  </section>

  <section class="account-works" aria-labelledby="account-works-title">
    <div class="account-works-head"><div><span>作品</span><h2 id="account-works-title">我的作品</h2></div><a class="text-link" href="${base}works">管理作品 ↗</a></div>
    <div id="account-work-grid" class="account-work-grid" aria-busy="true" data-ui-state="loading"><div class="ui-loading ui-loading--compact"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在读取作品…</span></div></div>
  </section>
</div>

<dialog id="account-settings-dialog" class="detail-dialog account-settings-dialog" aria-labelledby="account-settings-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>账户</span><h2 id="account-settings-title">账户设置</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭账户设置">×</button></header>
    <div class="detail-body">
      <div class="account-settings-profile">
        <div class="account-avatar" id="avatar-box"><img id="profile-avatar" alt="账户头像" hidden><span id="avatar-fallback">青</span></div>
        <div><h2 id="profile-name">访客创作者</h2><p id="profile-status">未登录</p><button class="text-link avatar-upload" type="button" id="avatar-upload" hidden>更换头像</button><input id="avatar-input" type="file" accept="image/jpeg,image/png" hidden><span id="avatar-state" class="field-help" role="status"></span></div>
      </div>
      <section class="account-security" aria-labelledby="account-security-title">
        <h2 id="account-security-title">登录与安全</h2>
        <div class="security-row"><div><h3>账户密码</h3><p>修改后其他设备会退出登录。</p></div><button class="text-link" type="button" id="password-change-open">修改密码</button></div>
        <div class="security-panel" id="password-change-panel" hidden>
          <label for="current-password">当前密码</label><input id="current-password" type="password" autocomplete="current-password">
          <label for="new-password">新密码</label><input id="new-password" type="password" minlength="8" maxlength="128" autocomplete="new-password">
          <label for="confirm-password">再次输入新密码</label><input id="confirm-password" type="password" minlength="8" maxlength="128" autocomplete="new-password">
          <div class="security-panel-actions"><button class="btn primary" type="button" id="confirm-password-change">更新密码</button><span id="password-change-state" class="field-help" role="status"></span></div>
        </div>
      </section>
      <section class="account-notifications" id="notification-preferences" aria-labelledby="notification-preferences-title" hidden>
        <div class="account-notifications-head">
          <h2 id="notification-preferences-title">消息提醒</h2>
          <p>选择要在站内接收的提醒。展厅新作品提醒默认关闭，开启后其他创作者首次公开发布作品时会通知你；评论、回复和点赞提醒默认开启。这里只提供站内通知，不会发送邮件或系统推送。</p>
        </div>
        <form id="notification-preferences-form" class="notification-preferences-form" novalidate>
          <fieldset class="notification-toggle-list">
            <legend>消息提醒类型</legend>
            <label class="notification-toggle" for="notify-new-work">
              <span class="notification-toggle-copy"><strong>展厅新作品提醒</strong><small>其他创作者首次公开发布新作品时提醒我</small></span>
              <input id="notify-new-work" type="checkbox" role="switch" data-notify-preference="NEW_WORK" disabled>
              <span class="notification-switch" aria-hidden="true"></span>
            </label>
            <label class="notification-toggle" for="notify-comment">
              <span class="notification-toggle-copy"><strong>评论提醒</strong><small>有人评论我的作品时提醒我</small></span>
              <input id="notify-comment" type="checkbox" role="switch" data-notify-preference="COMMENT" disabled>
              <span class="notification-switch" aria-hidden="true"></span>
            </label>
            <label class="notification-toggle" for="notify-reply">
              <span class="notification-toggle-copy"><strong>回复提醒</strong><small>有人回复我的评论时提醒我</small></span>
              <input id="notify-reply" type="checkbox" role="switch" data-notify-preference="REPLY" disabled>
              <span class="notification-switch" aria-hidden="true"></span>
            </label>
            <label class="notification-toggle" for="notify-like">
              <span class="notification-toggle-copy"><strong>点赞提醒</strong><small>有人点赞我的作品时提醒我</small></span>
              <input id="notify-like" type="checkbox" role="switch" data-notify-preference="LIKE" disabled>
              <span class="notification-switch" aria-hidden="true"></span>
            </label>
          </fieldset>
          <div class="notification-preferences-actions">
            <button class="btn primary" type="submit" id="notification-preferences-save" disabled>保存提醒设置</button>
            <button class="text-link" type="button" id="notification-preferences-retry" hidden>重新加载</button>
            <span id="notification-preferences-state" class="field-help notification-preferences-state" role="status" aria-live="polite"></span>
          </div>
        </form>
      </section>
      <form id="preferences-form" class="account-preferences">
        <label for="profile-nickname">显示昵称</label>
        <input id="profile-nickname" maxlength="30" placeholder="访客创作者" autocomplete="nickname">
        <label for="preferred-cloth">新作品默认底色</label>
        <select id="preferred-cloth"><option value="#182E43">靛青</option><option value="#F7F5EF">纸白</option><option value="#244C49">松绿</option></select>
        <div class="account-settings-actions"><button class="btn primary" type="submit">保存</button><button class="text-link" type="button" id="account-logout" hidden>退出登录</button></div>
        <div class="account-danger"><span>注销账户</span><button class="text-link danger" type="button" id="account-delete-open">注销账户</button></div>
        <span id="preference-state" role="status"></span>
      </form>
    </div>
  </div>
</dialog>

<dialog id="account-delete-dialog" class="detail-dialog account-delete-dialog" aria-labelledby="account-delete-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>账户</span><h2 id="account-delete-title">确定注销吗？</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭注销窗口">×</button></header>
    <div class="detail-body">
      <p class="account-delete-warning">注销后您的作品、评论、点赞、AI 对话、头像和账户信息将全部清除，无法恢复。</p>
      <label for="delete-password">当前密码</label><input id="delete-password" type="password" autocomplete="current-password">
      <label for="delete-confirm">输入“注销”确认</label><input id="delete-confirm" type="text" autocomplete="off" placeholder="注销">
      <div class="account-delete-actions"><button class="btn secondary" type="button" data-dialog-close>取消</button><button class="btn primary danger" type="button" id="account-delete-confirm">确认注销</button></div>
      <p id="account-delete-state" role="status"></p>
    </div>
  </div>
</dialog>
<dialog id="account-dialog" class="detail-dialog account-dialog" aria-labelledby="account-dialog-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>账户</span><h2 id="account-dialog-title">登录账户</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭账户窗口">×</button></header>
    <div class="detail-body">
      <form id="account-form">
        <div id="account-display-field" hidden><label for="account-display">昵称（注册时使用）</label>
        <input id="account-display" maxlength="30" autocomplete="nickname" placeholder="例如：青绣学习者"></div>
        <label for="account-username">邮箱 / 用户名</label>
        <input id="account-username" type="text" maxlength="64" required autocomplete="username" placeholder="3–64 位字母、数字或邮箱">
        <label for="account-password">密码</label>
        <div class="password-input"><input id="account-password" type="password" minlength="8" maxlength="128" required autocomplete="current-password"><button type="button" id="toggle-password" aria-label="显示密码" aria-pressed="false">显示</button></div>
        <div id="account-confirm-field" hidden><label for="account-confirm-password">确认密码</label>
        <input id="account-confirm-password" type="password" minlength="8" maxlength="128" autocomplete="new-password" placeholder="再次输入密码"></div>
        
        <div class="account-actions"><button class="btn primary" type="submit" id="account-submit" data-action="login">登录</button></div>
        <button class="auth-mode-switch" type="button" id="account-mode-switch">没有账号？点击注册</button>
        <p class="auth-privacy">继续即表示你已阅读 <a href="${base}privacy">《隐私说明》</a>。</p>
        <p id="account-result" role="status"></p>
      </form>
    </div>
  </div>
</dialog>
