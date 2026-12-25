package cn.qingxiu.service;

import cn.qingxiu.config.AppConfig;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Resolves the client address for guest identity and rate limiting.
 *
 * Forwarding headers are only read when the TCP peer is a configured trusted proxy
 * (loopback by default, matching the documented same-host Nginx deployment). A direct
 * client can therefore not change its guest hash or trial quota by sending
 * X-Forwarded-For / X-Real-IP. Chain parsing walks from the nearest hop to the left and
 * picks the first untrusted literal, which also handles Nginx's $proxy_add_x_forwarded_for.
 */
public final class ClientIpPolicy {
    public static final String DEFAULT_TRUSTED_PROXIES = "127.0.0.1/32,::1/128";

    private ClientIpPolicy() { }

    public static String resolve(String remoteAddr, String realIp, String forwardedFor) {
        return resolve(remoteAddr, realIp, forwardedFor, AppConfig.get("TRUSTED_PROXIES", DEFAULT_TRUSTED_PROXIES));
    }

    public static String resolve(String remoteAddr, String realIp, String forwardedFor, String trustedProxies) {
        String remote = normalize(remoteAddr);
        if (remote == null) return "unknown";
        List<Cidr> trusted = parseTrusted(trustedProxies);
        if (!isTrusted(remote, trusted)) return remote;
        String real = normalize(realIp);
        if (real != null) return real;
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            String[] hops = forwardedFor.split(",");
            String leftmost = null;
            for (int i = hops.length - 1; i >= 0; i--) {
                String hop = normalize(hops[i]);
                if (hop == null) continue;
                leftmost = hop;
                if (!isTrusted(hop, trusted)) return hop;
            }
            if (leftmost != null) return leftmost;
        }
        return remote;
    }

    /** True when the TCP peer itself is one of the configured trusted proxies. */
    public static boolean trustedPeer(String remoteAddr) {
        String remote = normalize(remoteAddr);
        if (remote == null) return false;
        return isTrusted(remote, parseTrusted(AppConfig.get("TRUSTED_PROXIES", DEFAULT_TRUSTED_PROXIES)));
    }

    private static List<Cidr> parseTrusted(String config) {
        List<Cidr> list = new ArrayList<>();
        if (config == null) return list;
        for (String raw : config.split(",")) {
            String item = raw.strip();
            if (item.isEmpty()) continue;
            try {
                list.add(Cidr.parse(item));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed entries rather than trusting an accidentally broad rule.
            }
        }
        return list;
    }

    private static boolean isTrusted(String ip, List<Cidr> trusted) {
        byte[] bytes = address(ip);
        if (bytes == null) return false;
        for (Cidr cidr : trusted) {
            if (cidr.matches(bytes)) return true;
        }
        return false;
    }

    static String normalize(String raw) {
        if (raw == null) return null;
        String value = raw.strip();
        if (value.isEmpty() || value.length() > 64 || value.startsWith("[") && value.endsWith("]")) {
            if (value.length() > 2 && value.startsWith("[") && value.endsWith("]")) value = value.substring(1, value.length() - 1);
            else return null;
        }
        if (value.indexOf('%') >= 0) return null;
        return address(value) == null ? null : value;
    }

    static byte[] address(String ip) {
        if (ip == null) return null;
        String value = ip.strip();
        if (value.isEmpty()) return null;
        boolean v4 = value.matches("\\d{1,3}(?:\\.\\d{1,3}){3}");
        boolean v6 = value.contains(":") && value.matches("[0-9a-fA-F:.]+");
        if (!v4 && !v6) return null;
        if (v4) {
            String[] parts = value.split("\\.");
            byte[] out = new byte[4];
            for (int i = 0; i < 4; i++) {
                int octet;
                try { octet = Integer.parseInt(parts[i]); } catch (NumberFormatException error) { return null; }
                if (octet < 0 || octet > 255) return null;
                out[i] = (byte) octet;
            }
            return out;
        }
        try {
            // Only numeric IPv6 reaches here, so no name resolution is performed.
            return InetAddress.getByName(value).getAddress();
        } catch (UnknownHostException error) {
            return null;
        }
    }

    private record Cidr(byte[] network, int prefix) {
        static Cidr parse(String raw) {
            String value = raw.strip();
            int prefix = -1;
            if (value.contains("/")) {
                String[] parts = value.split("/", 2);
                value = parts[0];
                prefix = Integer.parseInt(parts[1]);
            }
            byte[] bytes = address(value);
            if (bytes == null) throw new IllegalArgumentException("not an IP literal");
            int bits = bytes.length * 8;
            if (prefix < 0) prefix = bits;
            if (prefix > bits) throw new IllegalArgumentException("prefix too long");
            return new Cidr(bytes, prefix);
        }

        boolean matches(byte[] candidate) {
            if (candidate == null || candidate.length != network.length) return false;
            int full = prefix / 8;
            int remaining = prefix % 8;
            for (int i = 0; i < full; i++) {
                if (candidate[i] != network[i]) return false;
            }
            if (remaining == 0) return true;
            int mask = 0xFF << (8 - remaining) & 0xFF;
            return (candidate[full] & mask) == (network[full] & mask);
        }
    }
}
