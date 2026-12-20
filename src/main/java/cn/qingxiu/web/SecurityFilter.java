package cn.qingxiu.web;

import jakarta.servlet.*;
import cn.qingxiu.service.RememberService;
import cn.qingxiu.config.AppConfig;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public final class SecurityFilter implements Filter {
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        var req = (HttpServletRequest) request;
        var res = (HttpServletResponse) response;
        req.setCharacterEncoding("UTF-8");
        res.setCharacterEncoding("UTF-8");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Referrer-Policy", "same-origin");
        res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Cross-Origin-Resource-Policy", "same-site");
        res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Cross-Origin-Resource-Policy", "same-site");
        res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        // Images are served locally by default. Deployments that mirror images to a
        // CDN (for example via Nginx sub_filter) opt in with a single https origin;
        // never allow arbitrary schemes/hosts from configuration.
        String assetCdnOrigin = AppConfig.get("ASSET_CDN_ORIGIN", "").strip();
        if (!assetCdnOrigin.matches("https://[A-Za-z0-9.-]+(?::\\d{1,5})?")) assetCdnOrigin = "";
        req.setAttribute("assetCdnOrigin", assetCdnOrigin);
        String assetCdnSource = assetCdnOrigin.isEmpty() ? "" : " " + assetCdnOrigin;
        res.setHeader("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:" + assetCdnSource + "; font-src 'self'; connect-src 'self'" + assetCdnSource + "; object-src 'none'; base-uri 'self'; frame-ancestors 'none'");
        String context = req.getContextPath();
        String uri = req.getRequestURI();
        if (!uri.startsWith(context + "/assets/") && !uri.startsWith(context + "/avatar/")) {
            // HTML must reference the current asset versions; never let a stale shell win.
            res.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");
            res.setHeader("Pragma", "no-cache");
        }
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Referrer-Policy", "same-origin");
        res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Cross-Origin-Resource-Policy", "same-site");
        res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        if (!uri.startsWith(context + "/assets/") && !uri.startsWith(context + "/avatar/") && !uri.endsWith("/favicon.svg")) {
            RememberService.restore(req, res);
        }
        if (req.getRequestURI().startsWith(req.getContextPath() + "/api/")) {
            res.setHeader("Cache-Control", "no-store");
            var session = req.getSession(true);
            if (session.getAttribute("csrf") == null) session.setAttribute("csrf", java.util.UUID.randomUUID().toString());
            if (!req.getMethod().equals("GET") && !req.getMethod().equals("HEAD")) {
                String token = req.getHeader("X-CSRF-Token");
                if (token == null || token.isBlank() || token.length() > 128) {
                    res.setStatus(403); res.setContentType("application/json");
                    res.getWriter().write("{\"error\":\"缺少页面安全令牌，请重新登录后重试\",\"code\":\"CSRF_INVALID\"}"); return;
                }
                byte[] expected = String.valueOf(session.getAttribute("csrf")).getBytes(StandardCharsets.UTF_8);
                byte[] supplied = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
                if (!MessageDigest.isEqual(expected, supplied)) {
                    res.setStatus(403); res.setContentType("application/json");
                    res.getWriter().write("{\"error\":\"登录状态已更新，请重新登录后重试\",\"code\":\"CSRF_INVALID\"}"); return;
                }
            }
        }
        chain.doFilter(request, response);
    }
}
