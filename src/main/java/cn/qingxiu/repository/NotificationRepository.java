package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JDBC persistence for in-app notifications and per-user notification switches. */
public final class NotificationRepository {
    private NotificationRepository() { }

    public record WorkOwner(String visibility, long ownerId) { }

    public record Actor(String displayName, String role) { }

    public record Item(long id, String type, String actorName, String actorRole, long workId,
                       Long commentId, String workTitle, boolean read, Timestamp createdAt) { }

    public static Map<String, Boolean> preferences(Connection con, long userId) throws SQLException {
        Map<String, Boolean> values = new LinkedHashMap<>();
        String sql = "SELECT type,enabled FROM notification_preference WHERE user_id=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) values.put(rs.getString("type"), rs.getBoolean("enabled"));
            }
        }
        return values;
    }

    public static Boolean preferenceEnabled(Connection con, long userId, String type) throws SQLException {
        String sql = "SELECT enabled FROM notification_preference WHERE user_id=? AND type=? LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setString(2, type);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Boolean.valueOf(rs.getBoolean(1)) : null;
            }
        }
    }

    public static void insert(Connection con, long userId, Long actorId, String actorName,
                              String actorRole, String type, long workId, Long commentId) throws SQLException {
        String sql = "INSERT INTO notification(user_id,actor_id,actor_name,actor_role,type,work_id,comment_id) VALUES(?,?,?,?,?,?,?)";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            if (actorId == null) ps.setNull(2, Types.BIGINT); else ps.setLong(2, actorId);
            ps.setString(3, actorName);
            ps.setString(4, actorRole);
            ps.setString(5, type);
            ps.setLong(6, workId);
            if (commentId == null) ps.setNull(7, Types.BIGINT); else ps.setLong(7, commentId);
            ps.executeUpdate();
        }
    }

    public static WorkOwner findWorkOwner(Connection con, long workId) throws SQLException {
        String sql = "SELECT visibility,owner_id FROM design_work WHERE id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new WorkOwner(rs.getString("visibility"), rs.getLong("owner_id")) : null;
            }
        }
    }

    public static Actor findActor(Connection con, long actorId) throws SQLException {
        String sql = "SELECT display_name,role FROM app_user WHERE id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, actorId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Actor(rs.getString("display_name"), rs.getString("role")) : null;
            }
        }
    }

    public static List<Long> newWorkRecipients(Connection con, long actorId) throws SQLException {
        List<Long> recipients = new ArrayList<>();
        String sql = "SELECT u.id FROM app_user u "
            + "JOIN notification_preference p ON p.user_id=u.id AND p.type='NEW_WORK' AND p.enabled=1 "
            + "WHERE u.deleted_at IS NULL AND u.status='ACTIVE' AND u.role<>'VISITOR' AND u.id<>? "
            + "ORDER BY u.id ASC";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, actorId);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) recipients.add(rs.getLong(1)); }
        }
        return recipients;
    }

    public static void insertNewWorkBatch(Connection con, List<Long> recipients, long actorId,
                                          String actorName, String actorRole, long workId) throws SQLException {
        String insert = "INSERT INTO notification(user_id,actor_id,actor_name,actor_role,type,work_id,comment_id) "
            + "VALUES(?,?,?,?,'NEW_WORK',?,NULL)";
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
    }

    public static List<Item> list(Connection con, long userId, int limit) throws SQLException {
        String sql = "SELECT n.id,n.type,n.actor_name,n.actor_role,n.work_id,n.comment_id,n.read_at,n.created_at,w.title AS work_title "
            + "FROM notification n JOIN design_work w ON w.id=n.work_id WHERE n.user_id=? ORDER BY n.id DESC LIMIT ?";
        List<Item> items = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setInt(2, Math.max(1, Math.min(100, limit)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long commentValue = rs.getLong("comment_id");
                    Long commentId = rs.wasNull() ? null : commentValue;
                    items.add(new Item(
                        rs.getLong("id"),
                        rs.getString("type"),
                        rs.getString("actor_name"),
                        rs.getString("actor_role"),
                        rs.getLong("work_id"),
                        commentId,
                        rs.getString("work_title"),
                        rs.getTimestamp("read_at") != null,
                        rs.getTimestamp("created_at")));
                }
            }
        }
        return items;
    }

    public static int countUnread(Connection con, long userId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM notification WHERE user_id=? AND read_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    public static void markAllRead(Connection con, long userId) throws SQLException {
        String sql = "UPDATE notification SET read_at=CURRENT_TIMESTAMP(3) WHERE user_id=? AND read_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.executeUpdate();
        }
    }

    public static void upsertPreferences(Connection con, long userId, Map<String, Boolean> changes) throws SQLException {
        String sql = "INSERT INTO notification_preference(user_id,type,enabled,updated_at) VALUES(?,?,?,CURRENT_TIMESTAMP(3)) "
            + "ON DUPLICATE KEY UPDATE enabled=?,updated_at=CURRENT_TIMESTAMP(3)";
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
    }
}
