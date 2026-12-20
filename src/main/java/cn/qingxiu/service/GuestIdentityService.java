package cn.qingxiu.service;

import jakarta.servlet.http.HttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

/**
 * A device-scoped guest code derived server-side from network address + OS platform.
 * No browser cookie is used, so two browsers on the same device share the same guest identity.
 * Users behind the same NAT and matching OS will collide; that is the deliberate trade-off for
 * cross-browser consistency without a hardware identifier.
 */
public final class GuestIdentityService {
    private GuestIdentityService() { }

    public static String deviceHash(HttpServletRequest request) {
        String ip = clientIp(request);
        String platform = platform(request.getHeader("User-Agent"));
        return hash("v1|" + ip + "|" + platform);
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].strip();
            if (!first.isBlank() && first.length() <= 64) return first;
        }
        String real = request.getHeader("X-Real-IP");
        if (real != null && !real.isBlank() && real.length() <= 64) return real.strip();
        return String.valueOf(request.getRemoteAddr());
    }

    private static String platform(String raw) {
        String ua = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (ua.contains("android")) return "android";
        if (ua.contains("iphone") || ua.contains("ipad") || ua.contains("ios")) return "ios";
        if (ua.contains("windows")) return "windows";
        if (ua.contains("mac os") || ua.contains("macintosh")) return "macos";
        if (ua.contains("cros")) return "chromeos";
        if (ua.contains("linux")) return "linux";
        return "unknown";
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }
}
