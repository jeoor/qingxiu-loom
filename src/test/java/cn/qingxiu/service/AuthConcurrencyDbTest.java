package cn.qingxiu.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * F6 integration test on a real, empty MySQL database: concurrent first registrations must
 * produce exactly one ADMIN. Run through scripts/run_db_tests.ps1 (isolated server).
 */
public final class AuthConcurrencyDbTest {
    private static final String PASSWORD = "Passw0rd!23";

    public static void main(String[] args) throws Exception {
        int count = 8;
        String suffix = Long.toString(System.nanoTime());
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<AuthService.User>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    return AuthService.register("itest_admin_" + suffix + "_" + index, "测试" + index, PASSWORD);
                }));
            }
        check("all registrations reached the barrier", ready.await(10, TimeUnit.SECONDS));
        go.countDown();
        List<AuthService.User> users = new ArrayList<>();
        for (Future<AuthService.User> future : futures) users.add(future.get(30, TimeUnit.SECONDS));
        check("all concurrent registrations succeeded", users.size() == count);
        String duplicateName = users.get(0).username();
        try {
            AuthService.register(duplicateName, "重复", PASSWORD);
            throw new AssertionError("duplicate username must be rejected");
        } catch (AuthService.AuthException expected) {
            check("duplicate registration still returns 409", expected.status() == 409 && "USERNAME_TAKEN".equals(expected.code()));
        }
        } finally {
            pool.shutdownNow();
            try { pool.awaitTermination(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        }

        int admins = scalar("SELECT COUNT(*) FROM app_user WHERE role='ADMIN' AND deleted_at IS NULL");
        int total = scalar("SELECT COUNT(*) FROM app_user WHERE username LIKE 'itest_admin_%' AND deleted_at IS NULL");
        int activeAdmins = scalar("SELECT COUNT(*) FROM app_user WHERE role='ADMIN' AND status='ACTIVE' AND deleted_at IS NULL");
        check("exactly one concurrent registrar became ADMIN", admins == 1 && activeAdmins == 1);
        check("all concurrent users were persisted", total == count);

        AuthService.User ninth = AuthService.register("itest_admin_" + suffix + "_extra", "第九位", PASSWORD);
        int adminAfterNinth = scalar("SELECT COUNT(*) FROM app_user WHERE role='ADMIN' AND deleted_at IS NULL");
        check("first admin decision is not repeated after the empty state ends", adminAfterNinth == 1);
        check("ninth registration is a regular USER", !AuthService.isAdmin(ninth.id()));

        String adminName = string("SELECT username FROM app_user WHERE role='ADMIN' AND deleted_at IS NULL LIMIT 1");
        check("admin username belongs to this test batch", adminName.startsWith("itest_admin_" + suffix + "_"));
        System.out.println("auth concurrency db test passed.");
        Db.close();
    }

    private static int scalar(String sql) throws Exception {
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private static String string(String sql) throws Exception {
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : "";
        }
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
