package cn.qingxiu.web;

import cn.qingxiu.service.AuthService;
import cn.qingxiu.service.ClientIpPolicy;
import cn.qingxiu.service.ProfileService;
import cn.qingxiu.service.RememberService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Optional;

/**
 * Web-layer adapter for the persistent-login cookie and session restoration. Token
 * issuance/validation/revocation stay in RememberService without any Servlet types.
 */
public final class RememberSession {
    private static final int DAYS = 30;

    private RememberSession() { }

    public static String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) if (RememberService.COOKIE.equals(cookie.getName())) return cookie.getValue();
        return null;
    }

    public static void writeCookie(HttpServletRequest request, HttpServletResponse response, String raw) {
        if (raw == null || raw.isBlank()) return;
        String cookie = RememberService.COOKIE + "=" + raw
            + "; Path=" + (request.getContextPath().isBlank() ? "/" : request.getContextPath())
            + "; Max-Age=" + (DAYS * 24 * 60 * 60)
            + "; HttpOnly; SameSite=Lax"
            + (isSecure(request) ? "; Secure" : "");
        response.addHeader("Set-Cookie", cookie);
    }

    public static void clearCookie(HttpServletRequest request, HttpServletResponse response) {
        String cookie = RememberService.COOKIE + "=; Path=" + (request.getContextPath().isBlank() ? "/" : request.getContextPath())
            + "; Max-Age=0; HttpOnly; SameSite=Lax" + (isSecure(request) ? "; Secure" : "");
        response.addHeader("Set-Cookie", cookie);
    }

    public static void restore(HttpServletRequest request, HttpServletResponse response) {
        Object existing = request.getSession(false) == null ? null : request.getSession(false).getAttribute("authUserId");
        if (existing instanceof Long) return;
        String raw = read(request);
        if (raw == null || raw.isBlank()) return;
        Optional<Long> userId = RememberService.validate(raw);
        if (userId.isEmpty()) {
            clearCookie(request, response);
            return;
        }
        try {
            AuthService.User user = AuthService.find(userId.get());
            if (user == null) {
                clearCookie(request, response);
                return;
            }
            var session = request.getSession(true);
            request.changeSessionId();
            session.setAttribute("authUserId", user.id());
            session.setAttribute("authPublicId", user.publicId());
            session.setAttribute("authUsername", user.username());
            session.setAttribute("authDisplayName", user.displayName());
            try { session.setAttribute("authRole", AuthService.isAdmin(user.id()) ? "ADMIN" : "USER"); }
            catch (AuthService.AuthException ignored) { session.setAttribute("authRole", "USER"); }
            try {
                ProfileService.Profile profile = ProfileService.get(user.id());
                session.setAttribute("authDisplayName", profile.displayName());
                if (profile.avatarKey() != null && !profile.avatarKey().isBlank()) session.setAttribute("authAvatarKey", profile.avatarKey());
            } catch (ProfileService.ProfileException ignored) {
            }
        } catch (AuthService.AuthException error) {
            clearCookie(request, response);
        }
    }

    private static boolean isSecure(HttpServletRequest request) {
        if (request.isSecure()) return true;
        // Forwarded protocol is only meaningful from a configured trusted proxy.
        if (!ClientIpPolicy.trustedPeer(request.getRemoteAddr())) return false;
        return "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
    }
}
