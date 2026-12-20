package cn.qingxiu.service;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/** Persistent login token: random raw cookie, SHA-256 hash at rest, 30-day expiry. */
public final class RememberService {
    public static final String COOKIE = "QX_REMEMBER";
    private static final int DAYS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();

    private RememberService() { }

    public static Optional<String> issue(long userId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String sql = "INSERT INTO remember_token(user_id,token_hash,expires_at) VALUES(?,?,?)";
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setString(2, hash(raw));
            ps.setTimestamp(3, java.sql.Timestamp.from(Instant.now().plus(DAYS, ChronoUnit.DAYS)));
            ps.executeUpdate();
            return Optional.of(raw);
        } catch (SQLException error) {
            return Optional.empty();
        }
    }

    public static Optional<Long> validate(String raw) {
        if (raw == null || raw.length() < 32 || raw.length() > 128) return Optional.empty();
        String sql = "SELECT r.id,r.user_id FROM remember_token r JOIN app_user u ON u.id=r.user_id "
            + "WHERE r.token_hash=? AND r.revoked_at IS NULL AND r.expires_at>CURRENT_TIMESTAMP(3) "
            + "AND u.status='ACTIVE' AND u.deleted_at IS NULL LIMIT 1";
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, hash(raw));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                long tokenId = rs.getLong(1);
                long userId = rs.getLong(2);
                try (PreparedStatement touch = con.prepareStatement("UPDATE remember_token SET last_used_at=CURRENT_TIMESTAMP(3) WHERE id=?")) {
                    touch.setLong(1, tokenId);
                    touch.executeUpdate();
                }
                return Optional.of(userId);
            }
        } catch (SQLException error) {
            return Optional.empty();
        }
    }

    public static void revoke(String raw) {
        if (raw == null || raw.isBlank()) return;
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
            "UPDATE remember_token SET revoked_at=CURRENT_TIMESTAMP(3) WHERE token_hash=? AND revoked_at IS NULL")) {
            ps.setString(1, hash(raw));
            ps.executeUpdate();
        } catch (SQLException ignored) {
        }
    }

    public static void revokeAll(long userId) {
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
            "UPDATE remember_token SET revoked_at=CURRENT_TIMESTAMP(3) WHERE user_id=? AND revoked_at IS NULL")) {
            ps.setLong(1, userId);
            ps.executeUpdate();
        } catch (SQLException ignored) {
        }
    }

    public static String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) if (COOKIE.equals(cookie.getName())) return cookie.getValue();
        return null;
    }

    public static void writeCookie(HttpServletRequest request, HttpServletResponse response, String raw) {
        if (raw == null || raw.isBlank()) return;
        String cookie = COOKIE + "=" + raw
            + "; Path=" + (request.getContextPath().isBlank() ? "/" : request.getContextPath())
            + "; Max-Age=" + (DAYS * 24 * 60 * 60)
            + "; HttpOnly; SameSite=Lax"
            + (isSecure(request) ? "; Secure" : "");
        response.addHeader("Set-Cookie", cookie);
    }

    public static void clearCookie(HttpServletRequest request, HttpServletResponse response) {
        String cookie = COOKIE + "=; Path=" + (request.getContextPath().isBlank() ? "/" : request.getContextPath())
            + "; Max-Age=0; HttpOnly; SameSite=Lax" + (isSecure(request) ? "; Secure" : "");
        response.addHeader("Set-Cookie", cookie);
    }

    public static void restore(HttpServletRequest request, HttpServletResponse response) {
        Object existing = request.getSession(false) == null ? null : request.getSession(false).getAttribute("authUserId");
        if (existing instanceof Long) return;
        String raw = read(request);
        if (raw == null || raw.isBlank()) return;
        Optional<Long> userId = validate(raw);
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

    private static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private static boolean isSecure(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-Proto");
        return request.isSecure() || "https".equalsIgnoreCase(forwarded);
    }
}

