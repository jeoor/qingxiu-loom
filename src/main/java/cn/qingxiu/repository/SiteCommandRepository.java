package cn.qingxiu.repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;

/** JDBC persistence for single-use site command plans and target existence checks. */
public final class SiteCommandRepository {
    private SiteCommandRepository() { }

    public record PlanRow(Long ownerId, String sessionHash, String status, String planJson, long expiresAt) { }

    public record WorkState(String visibility, Timestamp publishedAt, boolean deleted) { }

    public record CommentState(Long userId, boolean deleted) { }

    public static void insertPlan(Connection con, String planId, Long userId, String sessionHash, String runId,
                                  String routeName, String targetPath, String planJson, long expiresAt) throws SQLException {
        String sql = "INSERT INTO ai_site_command_plan (id, owner_id, session_hash, run_id, route_name, target_path, plan_json, status, created_at, expires_at) "
            + "VALUES (?,?,?,?,?,?,?,'PLANNED',CURRENT_TIMESTAMP(3),FROM_UNIXTIME(? / 1000))";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, planId);
            if (userId == null) ps.setNull(2, Types.BIGINT); else ps.setLong(2, userId);
            ps.setString(3, sessionHash);
            ps.setString(4, runId);
            ps.setString(5, routeName);
            ps.setString(6, targetPath);
            ps.setString(7, planJson);
            ps.setLong(8, expiresAt);
            ps.executeUpdate();
        }
    }

    public static PlanRow lockPlan(Connection con, String id) throws SQLException {
        String sql = "SELECT owner_id, session_hash, status, plan_json, UNIX_TIMESTAMP(expires_at) AS expires_epoch FROM ai_site_command_plan WHERE id=? FOR UPDATE";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                long ownerRaw = rs.getLong("owner_id");
                Long ownerId = rs.wasNull() ? null : ownerRaw;
                BigDecimal expiresEpoch = rs.getBigDecimal("expires_epoch");
                long expiresAt = expiresEpoch == null ? 0L
                    : expiresEpoch.movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValue();
                return new PlanRow(ownerId, rs.getString("session_hash"), rs.getString("status"),
                    rs.getString("plan_json"), expiresAt);
            }
        }
    }

    public static int markClaimed(Connection con, String id, long now) throws SQLException {
        String sql = "UPDATE ai_site_command_plan SET status='CLAIMED', claimed_at=FROM_UNIXTIME(? / 1000) WHERE id=? AND status='PLANNED'";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, now);
            ps.setString(2, id);
            return ps.executeUpdate();
        }
    }

    public static int markExpired(Connection con, String id, long now) throws SQLException {
        String sql = "UPDATE ai_site_command_plan SET status='EXPIRED', completed_at=FROM_UNIXTIME(? / 1000) WHERE id=? AND status='PLANNED'";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, now);
            ps.setString(2, id);
            return ps.executeUpdate();
        }
    }

    public static int complete(Connection con, String id, String status, String error, long now) throws SQLException {
        String sql = "UPDATE ai_site_command_plan SET status=?, completed_at=FROM_UNIXTIME(? / 1000), error=? WHERE id=? AND status='CLAIMED'";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setLong(2, now);
            if (error == null) ps.setNull(3, Types.VARCHAR); else ps.setString(3, error);
            ps.setString(4, id);
            return ps.executeUpdate();
        }
    }

    public static Long findWorkOwner(Connection con, long workId) throws SQLException {
        String sql = "SELECT owner_id FROM design_work WHERE id=? AND deleted_at IS NULL LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getLong(1) : null; }
        }
    }

    public static boolean publicWorkExists(Connection con, long workId) throws SQLException {
        String sql = "SELECT 1 FROM design_work WHERE id=? AND visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    public static boolean versionExists(Connection con, long workId, long versionId) throws SQLException {
        String sql = "SELECT 1 FROM work_version WHERE id=? AND work_id=? LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, versionId);
            ps.setLong(2, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    public static boolean liveCommentExists(Connection con, long workId, long parentId) throws SQLException {
        String sql = "SELECT 1 FROM work_comment WHERE id=? AND work_id=? AND deleted_at IS NULL LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, parentId);
            ps.setLong(2, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    public static WorkState findWorkState(Connection con, long workId) throws SQLException {
        String sql = "SELECT visibility,published_at,deleted_at FROM design_work WHERE id=? LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new WorkState(rs.getString("visibility"), rs.getTimestamp("published_at"),
                    rs.getTimestamp("deleted_at") != null);
            }
        }
    }

    public static CommentState findCommentState(Connection con, long commentId, long workId) throws SQLException {
        String sql = "SELECT user_id,deleted_at FROM work_comment WHERE id=? AND work_id=? LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, commentId);
            ps.setLong(2, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                long authorRaw = rs.getLong("user_id");
                Long userId = rs.wasNull() ? null : authorRaw;
                return new CommentState(userId, rs.getTimestamp("deleted_at") != null);
            }
        }
    }
}
