package cn.qingxiu.service;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Bounded, time-windowed login failure accounting with three counters: ip+account,
 * ip and account. The map has a hard capacity and evicts least-recently-used entries;
 * expired entries are purged opportunistically, so rotating usernames can no longer grow
 * memory without bound. Pre-auth blocking uses ip+account and ip only: a global account
 * bucket would let one attacker lock a victim out from every address (DoS). The account
 * counter is still maintained for observation and is cleared by a successful login.
 */
public final class LoginAttemptGuard {
    public static final long DEFAULT_WINDOW_MS = 10 * 60 * 1000L;
    public static final int DEFAULT_MAX_ENTRIES = 4096;
    public static final int DEFAULT_PER_IP_ACCOUNT = 5;
    public static final int DEFAULT_PER_IP = 30;
    public static final int DEFAULT_PER_ACCOUNT = 20;

    private final long windowMs;
    private final int maxEntries;
    private final int perIpAccount;
    private final int perIp;
    private final int perAccount;
    private final LongSupplier clock;
    private final LinkedHashMap<String, Bucket> buckets = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
            return size() > maxEntries;
        }
    };
    private long lastCleanup;

    public LoginAttemptGuard() {
        this(System::currentTimeMillis, DEFAULT_WINDOW_MS, DEFAULT_MAX_ENTRIES,
            DEFAULT_PER_IP_ACCOUNT, DEFAULT_PER_IP, DEFAULT_PER_ACCOUNT);
    }

    public LoginAttemptGuard(LongSupplier clock, long windowMs, int maxEntries,
                             int perIpAccount, int perIp, int perAccount) {
        this.clock = clock;
        this.windowMs = windowMs;
        this.maxEntries = Math.max(1, maxEntries);
        this.perIpAccount = Math.max(1, perIpAccount);
        this.perIp = Math.max(1, perIp);
        this.perAccount = Math.max(1, perAccount);
        this.lastCleanup = clock.getAsLong();
    }

    public synchronized boolean blocked(String ip, String username) {
        long now = clock.getAsLong();
        cleanupIfDue(now);
        return limitReached(ipKey(ip, username), perIpAccount, now)
            || limitReached(ipOnlyKey(ip), perIp, now);
    }

    public synchronized void failed(String ip, String username) {
        long now = clock.getAsLong();
        cleanupIfDue(now);
        increment(ipKey(ip, username), now);
        increment(ipOnlyKey(ip), now);
        increment(accountKey(username), now);
    }

    public synchronized void succeeded(String ip, String username) {
        buckets.remove(ipKey(ip, username));
        // A legitimate login clears the account counter but not the ip counter: one
        // successful account must not reset an attacker's cross-username failures.
        buckets.remove(accountKey(username));
    }

    /** Observation helper: account failures inside the current window (not used to block). */
    public synchronized int accountFailureCount(String username) {
        Bucket bucket = buckets.get(accountKey(username));
        if (bucket == null) return 0;
        return clock.getAsLong() - bucket.first > windowMs ? 0 : bucket.count;
    }

    public synchronized int size() {
        return buckets.size();
    }

    public synchronized void purgeExpired() {
        purge(clock.getAsLong());
    }

    private boolean limitReached(String key, int limit, long now) {
        Bucket bucket = buckets.get(key);
        if (bucket == null) return false;
        if (now - bucket.first > windowMs) {
            buckets.remove(key);
            return false;
        }
        return bucket.count >= limit;
    }

    private void increment(String key, long now) {
        Bucket bucket = buckets.get(key);
        if (bucket == null || now - bucket.first > windowMs) {
            Bucket fresh = new Bucket(now);
            fresh.count = 1;
            buckets.put(key, fresh);
        } else {
            bucket.count++;
        }
    }

    private void cleanupIfDue(long now) {
        if (now - lastCleanup >= windowMs) purge(now);
    }

    private void purge(long now) {
        Iterator<Map.Entry<String, Bucket>> iterator = buckets.entrySet().iterator();
        while (iterator.hasNext()) {
            if (now - iterator.next().getValue().first > windowMs) iterator.remove();
        }
        lastCleanup = now;
    }

    private static String ipKey(String ip, String username) {
        return "ip_account|" + safe(ip) + "|" + safe(username);
    }

    private static String ipOnlyKey(String ip) {
        return "ip|" + safe(ip);
    }

    private static String accountKey(String username) {
        return "account|" + safe(username);
    }

    private static String safe(String value) {
        return value == null ? "" : value.strip().toLowerCase(java.util.Locale.ROOT);
    }

    private static final class Bucket {
        int count;
        final long first;
        Bucket(long first) { this.first = first; }
    }
}
