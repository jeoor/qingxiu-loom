<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<footer class="site-footer"><a href="${base}" class="footer-brand">青绣知作</a><span>每一次创作，都能找到它的来处。</span><a class="text-link" href="${base}privacy">隐私说明</a><c:if test="${isAdmin}"><a class="text-link" href="${base}admin">站长管理</a></c:if><button class="text-link" data-dialog-open="sources-dialog">资料来源与使用范围</button><span class="footer-copy">© 2026 kayro · 青绣知作</span><small class="footer-legal">原创界面与代码 © 2026 kayro；图像、纹样与研究资料版权归原权利人，许可见 <a class="text-link" href="${base}about#code-sources">来源与代码说明</a>。本站为非商业课程项目。</small></footer>

