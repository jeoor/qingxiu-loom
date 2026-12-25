package cn.qingxiu.service;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** F10: bounded queue rejects fast, and cancelling a queued task prevents execution. */
public final class BoundedExecutorTest {
    public static void main(String[] args) throws Exception {
        BoundedExecutor executor = new BoundedExecutor(1, 2, "test-run-");
        try {
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch thirdRan = new CountDownLatch(1);
            AtomicInteger ran = new AtomicInteger();
            Future<?> running = executor.submit(() -> {
                started.countDown();
                try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            });
            check("first task starts", started.await(2, TimeUnit.SECONDS));
            Future<?> queued = executor.submit(() -> ran.incrementAndGet());
            Future<?> queuedSecond = executor.submit(() -> { ran.incrementAndGet(); thirdRan.countDown(); });
            Future<?> rejected = executor.submit(() -> ran.incrementAndGet());
            check("queue-full submission returns null (429 path)", rejected == null);
            Map<String, Object> stats = executor.stats();
            check("queue stats report the bound", Integer.valueOf(2).equals(stats.get("queued"))
                && Integer.valueOf(2).equals(stats.get("queueCapacity")));
            check("queued future can be cancelled", executor.cancel(queued, false));
            check("cancelling a queued task frees its queue slot",
                Integer.valueOf(1).equals(executor.stats().get("queued")));
            release.countDown();
            check("remaining queued task still runs", thirdRan.await(2, TimeUnit.SECONDS));
            check("cancelled queued task never ran", ran.get() == 1);
        } finally {
            executor.shutdown();
        }
        System.out.println("bounded executor test passed.");
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
