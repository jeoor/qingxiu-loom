<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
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
