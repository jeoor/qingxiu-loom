package cn.qingxiu.web;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.util.Objects;

/**
 * Renders 400/403/404/500 through the shared layout and unified error state.
 * The static not-found.html could not show navigation, account state or the
 * project's failure language; this servlet keeps error pages inside the same
 * server-rendered page shell without exposing exception details.
 */
public final class ErrorServlet extends HttpServlet {
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        int code = statusCode(request);
        String title;
        String message;
        if (code == 403) {
            title = "没有权限访问";
            message = "当前账户没有访问这个页面的权限。可以返回数字展厅，或登录有权限的账户后再试。";
        } else if (code == 404) {
            title = "页面未找到";
            message = "这个地址不存在，可能已经移动或被删除。可以回到数字展厅，或继续浏览纹样图鉴。";
        } else if (code == 400) {
            title = "请求无法处理";
            message = "请求参数有误，请返回上一页检查后重试。";
        } else if (code == 500) {
            title = "页面暂时无法打开";
            message = "服务暂时不可用，请稍后刷新重试；已保存的作品与草稿不受影响。";
        } else {
            title = "页面暂时无法打开";
            message = "请求没有完成，请稍后重试；如果问题持续出现，可以回到数字展厅继续浏览。";
        }

        HttpSession session = request.getSession(false);
        Object authId = session == null ? null : session.getAttribute("authUserId");
        boolean signedIn = authId instanceof Long;
        String viewerName = signedIn ? Objects.toString(session.getAttribute("authDisplayName"), "").strip() : "";
        String avatarKey = signedIn ? Objects.toString(session.getAttribute("authAvatarKey"), "").strip() : "";
        if (viewerName.isBlank()) viewerName = signedIn ? "青绣创作者" : "访客创作者";

        request.setAttribute("errorCode", code);
        request.setAttribute("errorTitle", title);
        request.setAttribute("errorMessage", message);
        request.setAttribute("page", "error");
        request.setAttribute("pageTitle", title);
        request.setAttribute("signedIn", signedIn);
        request.setAttribute("viewerName", viewerName);
        request.setAttribute("viewerInitial", viewerName.substring(0, 1));
        request.setAttribute("viewerAvatarUrl", avatarKey.isBlank() ? "" : request.getContextPath() + "/avatar/" + avatarKey);
        request.setAttribute("viewerUsername", signedIn ? Objects.toString(session.getAttribute("authUsername"), "") : "");
        request.setAttribute("isAdmin", false);
        request.setAttribute("viewPath", "/WEB-INF/views/pages/error.jsp");
        request.setAttribute("catalog", null);
        response.setStatus(code);
        response.setHeader("Cache-Control", "no-store");
        request.getRequestDispatcher("/WEB-INF/views/layout.jsp").forward(request, response);
    }

    private static int statusCode(HttpServletRequest request) {
        Object raw = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        if (raw instanceof Number number) {
            int value = number.intValue();
            if (value == 400 || value == 403 || value == 404 || value == 500) return value;
        }
        return 404;
    }
}
