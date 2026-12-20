package cn.qingxiu.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** In-app notifications and per-user notification preferences. */
public final class NotificationService {
    /** Display order: the opt-in gallery alert first, then the default-on interaction alerts. */
    public static final List<String> TYPES = List.of("NEW_WORK", "COMMENT", "REPLY", "LIKE");
    private static final Map<String, Boolean> DEFAULTS = Map.of(
        "NEW_WORK", false,
        "COMMENT", true,
        "REPLY", true,
        "LIKE", true
    );

    private NotificationService() { }

    public static boolean knownType(String type) {
        return type != null && TYPES.contains(type);
    }

    public static boolean defaultEnabled(String type) {
        return Boolean.TRUE.equals(DEFAULTS.get(type));
    }

    /** Effective switches: defaults overlaid with the user's explicit rows, in display order. */
    private static Map<String, Boolean> effective(Connection con, long userId) throws SQLException {
        Map<String, Boolean> values = new LinkedHashMap<>();
        for (String type : TYPES) values.put(type, defaultEnabled(type));
        String sql = "SELECT type,enabled FROM notification_preference WHERE user_id=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String type = rs.getString("type");
                    if (knownType(type)) values.put(type, rs.getBoolean("enabled"));
                }
            }
        }
        return values;
    }

    /** Reads one recipient switch before inserting anything; absent rows fall back to defaults. */
    private static boolean enabled(Connection con, long userId, String type) throws SQLException {
        if (!knownType(type)) return false;
        String sql = "SELECT enabled FROM notification_preference WHERE user_id=? AND type=? LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setString(2, type);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBoolean(1) : defaultEnabled(type);
            }
        }
    }

    /**
     * Creates a COMMENT/REPLY/LIKE notification when the recipient has not switched that type off.
     * Best effort: notification problems must never make a successful comment or like fail.
     */
    public static void notify(long userId, Long actorId, String actorName, String actorRole,
                              String type, long workId, Long commentId) {
        if (userId <= 0 || !knownType(type)) return;
        if (actorId != null && actorId == userId) return;
        String sql = "INSERT INTO notification(user_id,actor_id,actor_name,actor_role,type,work_id,comment_id) VALUES(?,?,?,?,?,?,?)";
        try (Connection con = Db.connection()) {
            if (!enabled(con, userId, type)) return;
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setLong(1, userId);
                if (actorId == null) ps.setNull(2, java.sql.Types.BIGINT); else ps.setLong(2, actorId);
                ps.setString(3, actorName == null ? "游客" : actorName);
                ps.setString(4, actorRole == null ? "GUEST" : actorRole);
                ps.setString(5, type);
                ps.setLong(6, workId);
                if (commentId == null) ps.setNull(7, java.sql.Types.BIGINT); else ps.setLong(7, commentId);
                ps.executeUpdate();
            }
        } catch (SQLException ignored) {
            // Notification must never make a successful comment/like fail.
        }
    }

    /**
     * Alerts eligible users about a real PRIVATE -> PUBLIC publication transition. The caller
     * (WorkService.publish) detects the transition while holding the work row lock, so repeated
     * saves, withdrawals or publishes while already PUBLIC never reach this method.
     *
     * Recipients are active, non-guest accounts with NEW_WORK explicitly enabled and the work
     * author is excluded. Best effort: this method never throws, so publishing still succeeds
     * when the preference table or notification insert is unavailable.
     */
    public static int notifyNewWork(long workId, long actorId) {
        if (workId <= 0 || actorId <= 0) return 0;
        try (Connection con = Db.connection()) {
            String visibility;
            long ownerId;
            try (PreparedStatement ps = con.prepareStatement(
                "SELECT visibility,owner_id FROM design_work WHERE id=? AND deleted_at IS NULL")) {
                ps.setLong(1, workId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return 0;
                    visibility = rs.getString("visibility");
                    ownerId = rs.getLong("owner_id");
                }
            }
            if (!"PUBLIC".equals(visibility) || ownerId != actorId) return 0;

            String actorName = "创作者";
            String actorRole = "USER";
            try (PreparedStatement ps = con.prepareStatement(
                "SELECT display_name,role FROM app_user WHERE id=? AND deleted_at IS NULL")) {
                ps.setLong(1, actorId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        String name = rs.getString("display_name");
                        if (name != null && !name.isBlank()) actorName = name;
                        String role = rs.getString("role");
                        if (role != null && !role.isBlank()) actorRole = role;
                    }
                }
            }

            List<Long> recipients = new ArrayList<>();
            String sql = "SELECT u.id FROM app_user u "
                + "JOIN notification_preference p ON p.user_id=u.id AND p.type='NEW_WORK' AND p.enabled=1 "
                + "WHERE u.deleted_at IS NULL AND u.status='ACTIVE' AND u.role<>'VISITOR' AND u.id<>? "
                + "ORDER BY u.id ASC";
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setLong(1, actorId);
                try (ResultSet rs = ps.executeQuery()) { while (rs.next()) recipients.add(rs.getLong(1)); }
            }
            if (recipients.isEmpty()) return 0;

            String insert = "INSERT INTO notification(user_id,actor_id,actor_name,actor_role,type,work_id,comment_id) "
                + "VALUES(?,?,?,?,'NEW_WORK',?,NULL)";
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement(insert)) {
                    for (long recipient : recipients) {
                        ps.setLong(1, recipient);
                        ps.setLong(2, actorId);
                        ps.setString(3, actorName);
                        ps.setString(4, actorRole);
                        ps.setLong(5, workId);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                con.commit();
                return recipients.size();
            } catch (SQLException error) {
                try { con.rollback(); } catch (SQLException ignored) { }
                return 0;
            } finally {
                try { con.setAutoCommit(true); } catch (SQLException ignored) { }
            }
        } catch (SQLException ignored) {
            return 0;
        }
    }

    public static Map<String, Object> list(long userId, int limit) throws SQLException {
        String sql = "SELECT n.id,n.type,n.actor_name,n.actor_role,n.work_id,n.comment_id,n.read_at,n.created_at,w.title AS work_title "
            + "FROM notification n JOIN design_work w ON w.id=n.work_id WHERE n.user_id=? ORDER BY n.id DESC LIMIT ?";
        List<Map<String, Object>> items = new ArrayList<>();
        int unread = 0;
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setInt(2, Math.max(1, Math.min(100, limit)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", String.valueOf(rs.getLong("id")));
                    row.put("type", rs.getString("type"));
                    row.put("actorName", rs.getString("actor_name"));
                    row.put("actorRole", rs.getString("actor_role"));
                    row.put("workId", String.valueOf(rs.getLong("work_id")));
                    long commentId = rs.getLong("comment_id");
                    row.put("commentId", rs.wasNull() ? "" : String.valueOf(commentId));
                    row.put("workTitle", rs.getString("work_title"));
                    row.put("read", rs.getTimestamp("read_at") != null);
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    row.put("createdAt", createdAt == null ? "" : Instant.ofEpochMilli(createdAt.getTime()).toString());
                    if (rs.getTimestamp("read_at") == null) unread++;
                    items.add(row);
                }
            }
            try (PreparedStatement count = con.prepareStatement("SELECT COUNT(*) FROM notification WHERE user_id=? AND read_at IS NULL")) {
                count.setLong(1, userId);
                try (ResultSet rs = count.executeQuery()) { if (rs.next()) unread = rs.getInt(1); }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("unread", unread);
        return result;
    }

    public static void markAllRead(long userId) throws SQLException {
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
            "UPDATE notification SET read_at=CURRENT_TIMESTAMP(3) WHERE user_id=? AND read_at IS NULL")) {
            ps.setLong(1, userId);
            ps.executeUpdate();
        }
    }

    /** Returns the four switches plus their defaults and canonical type order. */
    public static Map<String, Object> preferences(long userId) throws SQLException {
        try (Connection con = Db.connection()) {
            return state(con, userId);
        }
    }

    /**
     * Saves the supplied switches (partial updates are merged over current values) for the
     * calling user only. Null/unknown values are rejected so SQL only sees typed booleans.
     */
    public static Map<String, Object> savePreferences(long userId, Map<String, Boolean> changes) throws SQLException {
        if (changes == null || changes.isEmpty()) throw new IllegalArgumentException("preferences_required");
        for (Map.Entry<String, Boolean> entry : changes.entrySet()) {
            if (!knownType(entry.getKey()) || entry.getValue() == null) throw new IllegalArgumentException("invalid_preference");
        }
        String sql = "INSERT INTO notification_preference(user_id,type,enabled,updated_at) VALUES(?,?,?,CURRENT_TIMESTAMP(3)) "
            + "ON DUPLICATE KEY UPDATE enabled=?,updated_at=CURRENT_TIMESTAMP(3)";
        try (Connection con = Db.connection()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    for (Map.Entry<String, Boolean> entry : changes.entrySet()) {
                        ps.setLong(1, userId);
                        ps.setString(2, entry.getKey());
                        ps.setBoolean(3, entry.getValue());
                        ps.setBoolean(4, entry.getValue());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                con.commit();
            } catch (SQLException error) {
                try { con.rollback(); } catch (SQLException ignored) { }
                throw error;
            } finally {
                try { con.setAutoCommit(true); } catch (SQLException ignored) { }
            }
            return state(con, userId);
        }
    }

    private static Map<String, Object> state(Connection con, long userId) throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Boolean> defaults = new LinkedHashMap<>();
        for (String type : TYPES) defaults.put(type, defaultEnabled(type));
        result.put("types", new ArrayList<>(TYPES));
        result.put("preferences", effective(con, userId));
        result.put("defaults", defaults);
        return result;
    }
}
