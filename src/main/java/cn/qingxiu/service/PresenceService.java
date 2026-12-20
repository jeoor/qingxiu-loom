package cn.qingxiu.service;

import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Lightweight in-memory presence counter. No database, no WebSocket, bounded map. */
public final class PresenceService {
    private static final int MAX_VISITORS = 5000;
    private static final long WINDOW_MS = 2 * 60 * 1000L;
    private static final ConcurrentHashMap<String, Long> ACTIVE = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService CLEANER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "qingxiu-presence-cleaner");
        thread.setDaemon(true);
        return thread;
    });

    static {
        CLEANER.scheduleAtFixedRate(PresenceService::prune, 30, 30, TimeUnit.SECONDS);
    }

    private PresenceService() { }

    public static void touch(String key) {
        if (key == null || key.isBlank()) return;
        long now = System.currentTimeMillis();
        prune();
        if (!ACTIVE.containsKey(key) && ACTIVE.size() >= MAX_VISITORS) {
            ACTIVE.entrySet().stream()
                .min(Comparator.comparingLong(Map.Entry::getValue))
                .ifPresent(entry -> ACTIVE.remove(entry.getKey(), entry.getValue()));
        }
        ACTIVE.put(key, now);
    }

    public static int activeCount() {
        prune();
        return Math.max(1, ACTIVE.size());
    }

    private static void prune() {
        long cutoff = System.currentTimeMillis() - WINDOW_MS;
        ACTIVE.entrySet().removeIf(entry -> entry.getValue() < cutoff);
    }
}
