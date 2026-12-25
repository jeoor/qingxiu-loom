package cn.qingxiu.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

/**
 * A device-scoped guest code derived server-side from a trusted client address + OS platform.
 * No browser cookie is used, so two browsers on the same device share the same guest identity.
 * Users behind the same NAT and matching OS will collide; that is the deliberate trade-off for
 * cross-browser consistency without a hardware identifier. The address must come from
 * {@link ClientIpPolicy} (via the web request adapter), never straight from a client header.
 */
public final class GuestIdentityService {
    private GuestIdentityService() { }

    public static String deviceHash(String clientIp, String userAgent) {
        String platform = platform(userAgent);
        return hash("v1|" + (clientIp == null ? "" : clientIp) + "|" + platform);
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
