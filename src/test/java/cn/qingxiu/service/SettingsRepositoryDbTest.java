package cn.qingxiu.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Real-MySQL regression for the low-risk F2 migration: profile, remember tokens,
 * guest trials, notification preferences/list, and admin read/write paths.
 */
public final class SettingsRepositoryDbTest {
    private static final String PASSWORD = "Passw0rd!23";
    private static final String ASSET = "minhe-layered-flower";

    public static void main(String[] args) throws Exception {
        String suffix = Long.toString(System.nanoTime());
        AuthService.User owner = AuthService.register("itest_settings_owner_" + suffix, "设置用户", PASSWORD);
        AuthService.User recipient = AuthService.register("itest_settings_rcpt_" + suffix, "通知接收者", PASSWORD);

        ProfileService.Profile updated = ProfileService.updateDisplayName(owner.id(), "设置用户新名");
        check("profile display name round-trips through repository",
            updated.displayName().equals("设置用户新名")
                && ProfileService.get(owner.id()).displayName().equals("设置用户新名"));

        String remember = RememberService.issue(owner.id()).orElseThrow();
        check("remember token validates through repository",
            RememberService.validate(remember).orElse(-1L) == owner.id());
        RememberService.revoke(remember);
        check("revoked remember token is rejected after repository revoke",
            RememberService.validate(remember).isEmpty());

        String device = "itest-settings-device-" + suffix;
        check("guest trial starts available through repository", GuestTrialService.available(device));
        check("guest trial reserve uses repository", GuestTrialService.reserve(device, "127.0.0.1"));
        check("reserved guest trial becomes unavailable", !GuestTrialService.available(device));
        GuestTrialService.release(device);
        check("released guest trial becomes available again", GuestTrialService.available(device));

        Map<String, Boolean> changes = new HashMap<>();
        changes.put("NEW_WORK", true);
        changes.put("LIKE", false);
        Map<String, Object> saved = NotificationService.savePreferences(recipient.id(), changes);
        @SuppressWarnings("unchecked")
        Map<String, Boolean> effective = (Map<String, Boolean>) saved.get("preferences");
        check("notification preferences persist and merge over defaults",
            Boolean.TRUE.equals(effective.get("NEW_WORK"))
                && Boolean.FALSE.equals(effective.get("LIKE"))
                && Boolean.TRUE.equals(effective.get("COMMENT")));

        Map<String, Object> created = WorkService.create(owner.id(), "设置迁移作品", design(), Set.of(ASSET));
        long workId = Long.parseLong((String) created.get("id"));
        WorkService.publish(owner.id(), workId, true, "验证新作品提醒");
        Map<String, Object> notifications = NotificationService.list(recipient.id(), 20);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) notifications.get("items");
        check("publish creates a NEW_WORK notification through repository",
            items.stream().anyMatch(item -> "NEW_WORK".equals(item.get("type"))
                && String.valueOf(workId).equals(item.get("workId"))));
        check("notification list reports unread count", ((Number) notifications.get("unread")).intValue() >= 1);
        NotificationService.markAllRead(recipient.id());
        check("mark all read clears unread count",
            ((Number) NotificationService.list(recipient.id(), 20).get("unread")).intValue() == 0);

        promoteAdmin(owner.id());
        Map<String, Object> dashboard = AdminService.load(owner.id());
        @SuppressWarnings("unchecked")
        Map<String, Object> stats = (Map<String, Object>) dashboard.get("stats");
        check("admin dashboard loads users/works/comments/stats through repository",
            dashboard.containsKey("users") && dashboard.containsKey("works")
                && dashboard.containsKey("comments") && stats.containsKey("users")
                && ((Number) stats.get("publicWorks")).intValue() >= 1);

        AdminService.setUserStatus(owner.id(), recipient.id(), "DISABLED");
        check("admin status update disables target through repository", !userActive(recipient.id()));
        AdminService.setUserStatus(owner.id(), recipient.id(), "ACTIVE");
        check("admin status update reactivates target", userActive(recipient.id()));

        AdminService.setUserRole(owner.id(), recipient.id(), "ADMIN");
        check("admin role transaction promotes target through repository", AuthService.isAdmin(recipient.id()));
        AdminService.setUserRole(owner.id(), recipient.id(), "USER");
        check("admin role transaction demotes target through repository", !AuthService.isAdmin(recipient.id()));

        System.out.println("settings repository DB test passed.");
        Db.close();
    }

    private static void promoteAdmin(long userId) throws Exception {
        try (Connection con = Db.connection();
             PreparedStatement ps = con.prepareStatement("UPDATE app_user SET role='ADMIN' WHERE id=?")) {
            ps.setLong(1, userId);
            ps.executeUpdate();
        }
    }

    private static boolean userActive(long userId) throws Exception {
        try (Connection con = Db.connection();
             PreparedStatement ps = con.prepareStatement("SELECT status FROM app_user WHERE id=?")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && "ACTIVE".equals(rs.getString(1));
            }
        }
    }

    private static JsonObject design() {
        JsonObject design = new JsonObject();
        design.addProperty("schemaVersion", 3);
        JsonObject canvas = new JsonObject();
        canvas.addProperty("width", 600);
        canvas.addProperty("height", 600);
        canvas.addProperty("background", "#F7F5EF");
        design.add("canvas", canvas);
        JsonArray objects = new JsonArray();
        JsonObject object = new JsonObject();
        object.addProperty("id", "object-" + ASSET);
        object.addProperty("asset", ASSET);
        object.addProperty("left", 300);
        object.addProperty("top", 300);
        object.addProperty("width", 200);
        objects.add(object);
        design.add("objects", objects);
        design.addProperty("title", "设置迁移作品");
        return design;
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
