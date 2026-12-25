package cn.qingxiu.service;

/** F12: forwarding headers are only trusted from configured proxies. */
public final class ClientIpPolicyTest {
    public static void main(String[] args) {
        String trusted = ClientIpPolicy.DEFAULT_TRUSTED_PROXIES;
        check("direct clients cannot spoof X-Forwarded-For",
            "203.0.113.9".equals(ClientIpPolicy.resolve("203.0.113.9", "198.51.100.1", "1.2.3.4, 5.6.7.8", trusted)));
        check("trusted proxy X-Real-IP wins",
            "198.51.100.7".equals(ClientIpPolicy.resolve("127.0.0.1", "198.51.100.7", "6.6.6.6", trusted)));
        check("append-style chain uses the nearest untrusted hop",
            "198.51.100.7".equals(ClientIpPolicy.resolve("127.0.0.1", null, "6.6.6.6, 198.51.100.7", trusted)));
        check("internal proxy hops are skipped",
            "6.6.6.6".equals(ClientIpPolicy.resolve("127.0.0.1", null, "6.6.6.6, 10.0.0.5",
                "127.0.0.1/32,10.0.0.0/8")));
        check("IPv6 peer and forwarded value are supported",
            "2001:db8::1".equals(ClientIpPolicy.resolve("::1", null, "2001:db8::1", trusted)));
        check("invalid header values fall back to the trusted peer",
            "127.0.0.1".equals(ClientIpPolicy.resolve("127.0.0.1", "not-an-ip", "bad", trusted)));
        check("malformed header entries are ignored",
            "198.51.100.8".equals(ClientIpPolicy.resolve("127.0.0.1", null, "bad, 198.51.100.8", trusted)));
        check("untrusted peer with a private-looking header stays direct",
            "198.51.100.20".equals(ClientIpPolicy.resolve("198.51.100.20", "10.0.0.1", "10.0.0.2", trusted)));
        check("trustedPeer is true only for configured proxies",
            ClientIpPolicy.trustedPeer("127.0.0.1") && ClientIpPolicy.trustedPeer("::1")
                && !ClientIpPolicy.trustedPeer("198.51.100.20"));

        String a = GuestIdentityService.deviceHash("198.51.100.7", "Mozilla/5.0 (Windows NT 10.0)");
        String b = GuestIdentityService.deviceHash("198.51.100.7", "Mozilla/5.0 (Windows NT 10.0)");
        String c = GuestIdentityService.deviceHash("198.51.100.8", "Mozilla/5.0 (Windows NT 10.0)");
        String d = GuestIdentityService.deviceHash("198.51.100.7", "Mozilla/5.0 (Linux; Android 14)");
        check("guest hash is stable for the same resolved address and platform", a.equals(b) && a.length() == 64);
        check("guest hash changes with resolved address", !a.equals(c));
        check("guest hash changes with OS platform", !a.equals(d));
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
