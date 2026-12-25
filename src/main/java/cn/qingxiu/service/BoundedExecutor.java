package cn.qingxiu.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Small fixed-size executor with a hard queue bound and fail-fast rejection. Callers get
 * {@code null} instead of an unbounded queue when saturated, so HTTP endpoints can return
 * 429 and avoid creating work that can never run. Queued tasks are returned as Futures and
 * can be cancelled without waiting for execution.
 */
public final class BoundedExecutor {
    private final ThreadPoolExecutor pool;
    private final int queueCapacity;

    public BoundedExecutor(int threads, int queueCapacity, String namePrefix) {
        if (threads < 1) throw new IllegalArgumentException("threads must be >= 1");
        if (queueCapacity < 1) throw new IllegalArgumentException("queueCapacity must be >= 1");
        this.queueCapacity = queueCapacity;
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, namePrefix + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.pool = new ThreadPoolExecutor(
            threads, threads, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(queueCapacity),
            factory,
            new ThreadPoolExecutor.AbortPolicy());
    }

    /** Submit or return null when the queue is full (never blocks the request thread). */
    public Future<?> submit(Runnable task) {
        FutureTask<Object> future = new FutureTask<>(task, null);
        if (!execute(future)) return null;
        return future;
    }

    /** Execute an already-created task (for callers that need the handle before submission). */
    public boolean execute(Runnable task) {
        try {
            pool.execute(task);
            return true;
        } catch (RejectedExecutionException rejected) {
            return false;
        }
    }

    public boolean cancel(Future<?> future, boolean interrupt) {
        if (future == null) return false;
        boolean cancelled = future.cancel(interrupt);
        if (cancelled && future instanceof Runnable task) pool.remove(task);
        return cancelled;
    }

    public boolean remove(Runnable task) { return pool.remove(task); }

    public Map<String, Object> stats() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("threads", pool.getCorePoolSize());
        row.put("active", pool.getActiveCount());
        row.put("queued", pool.getQueue().size());
        row.put("queueCapacity", queueCapacity);
        row.put("completed", pool.getCompletedTaskCount());
        row.put("rejectionPolicy", "AbortPolicy");
        return row;
    }

    public void shutdown() {
        pool.shutdownNow();
    }
}
