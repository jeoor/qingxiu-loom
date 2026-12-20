package cn.qingxiu.web;

import cn.qingxiu.service.PresenceService;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;

/** Counts page views and the lightweight presence heartbeat; never touches static assets. */
public final class PresenceFilter implements Filter {
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse res = (HttpServletResponse) response;
        String uri = req.getRequestURI();
        String context = req.getContextPath();
        String path = uri.startsWith(context) ? uri.substring(context.length()) : uri;
        boolean heartbeat = path.equals("/api/presence");
        boolean page = req.getMethod().equals("GET") && !path.startsWith("/assets/")
            && !path.startsWith("/avatar/") && !path.startsWith("/api/") && !path.equals("/favicon.ico");
        String userAgent = req.getHeader("User-Agent");
        boolean browser = userAgent != null && !userAgent.isBlank()
            && !userAgent.matches("(?i).*(bot|crawler|spider|headless|lighthouse|curl|wget|python|node|httpclient|uptime|monitor).*");
        if (heartbeat) {
            HttpSession session = req.getSession(false);
            if (session != null && Boolean.TRUE.equals(session.getAttribute("presenceSeen"))) {
                PresenceService.touch(session.getId());
            }
        } else if (page && browser) {
            HttpSession session = req.getSession(true);
            session.setAttribute("presenceSeen", Boolean.TRUE);
            PresenceService.touch(session.getId());
        }
        chain.doFilter(request, response);
    }
}
