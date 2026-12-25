package cn.qingxiu.service;

/** F11: bounded TTL failure buckets across ip+account, ip and account dimensions. */
public final class LoginAttemptGuardTest {
    public static void main(String[] args) {
        long[] now = {1_000_000L};
        LoginAttemptGuard guard = new LoginAttemptGuard(() -> now[0], 60_000L, 50, 2, 5, 3);

        guard.failed("198.51.100.1", "alice");
        check("one failure does not block", !guard.blocked("198.51.100.1", "alice"));
        guard.failed("198.51.100.1", "alice");
        check("ip+account bucket blocks at limit", guard.blocked("198.51.100.1", "alice"));
        check("other account from same ip is not blocked yet", !guard.blocked("198.51.100.1", "bob"));
        guard.succeeded("198.51.100.1", "alice");
        check("successful login clears the ip+account bucket", !guard.blocked("198.51.100.1", "alice"));
        check("successful login clears the account counter", guard.accountFailureCount("alice") == 0);

        guard.failed("198.51.100.1", "alice");
        guard.failed("198.51.100.1", "alice");
        check("account failures are counted for observation", guard.accountFailureCount("alice") == 2);
        check("a global account bucket must not pre-auth lock other IPs",
            !guard.blocked("203.0.113.5", "alice"));
        check("other accounts are unaffected", !guard.blocked("203.0.113.5", "carol"));

        LoginAttemptGuard crossIp = new LoginAttemptGuard(() -> now[0], 60_000L, 200, 2, 100, 3);
        for (int i = 0; i < 10; i++) crossIp.failed("203.0.113." + i, "victim");
        check("distributed failures do not lock the victim account globally",
            !crossIp.blocked("198.51.100.99", "victim") && crossIp.accountFailureCount("victim") >= 3);

        LoginAttemptGuard ipPersistence = new LoginAttemptGuard(() -> now[0], 60_000L, 200, 2, 3, 100);
        ipPersistence.failed("198.51.100.30", "bob");
        ipPersistence.failed("198.51.100.30", "bob");
        ipPersistence.succeeded("198.51.100.30", "bob");
        check("successful login leaves the IP counter intact", !ipPersistence.blocked("198.51.100.30", "bob"));
        ipPersistence.failed("198.51.100.30", "carol");
        check("IP counter still trips after a success on another account", ipPersistence.blocked("198.51.100.30", "dave"));

        now[0] += 61_000L;
        check("window expiry clears blocks", !guard.blocked("198.51.100.1", "alice"));
        guard.purgeExpired();
        check("expired entries are purged", guard.size() == 0);

        LoginAttemptGuard bounded = new LoginAttemptGuard(() -> now[0], 60_000L, 10, 2, 5, 3);
        for (int i = 0; i < 200; i++) bounded.failed("10.1." + (i / 250) + "." + (i % 250), "user" + i);
        check("rotating usernames cannot grow the map beyond capacity", bounded.size() <= 10);
        check("capacity eviction does not throw or corrupt blocking", bounded.size() > 0);

        // IP-wide limit prevents one source from spraying many usernames.
        LoginAttemptGuard ipGuard = new LoginAttemptGuard(() -> now[0], 60_000L, 100, 5, 4, 100);
        ipGuard.failed("198.51.100.9", "u1");
        ipGuard.failed("198.51.100.9", "u2");
        ipGuard.failed("198.51.100.9", "u3");
        ipGuard.failed("198.51.100.9", "u4");
        check("ip bucket blocks credential spraying across usernames", ipGuard.blocked("198.51.100.9", "u5"));
        check("another ip remains allowed", !ipGuard.blocked("198.51.100.10", "u1"));
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
