package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read models and admin mutations used by the station-owner console. */
public final class AdminRepository {
    private AdminRepository() { }

    public record Dashboard(List<Map<String, Object>> users,
                            List<Map<String, Object>> works,
                            List<Map<String, Object>> comments,
                            Map<String, Integer> stats) { }

    public static Dashboard load(Connection con) throws SQLException {
        List<Map<String, Object>> users = query(con,
            "SELECT id,display_name,avatar_key,username,role,status,created_at FROM app_user WHERE deleted_at IS NULL ORDER BY id ASC LIMIT 100");
        List<Map<String, Object>> works = query(con,
            "SELECT w.id,w.title,w.published_at,w.updated_at,u.display_name AS author,"
                + "(SELECT COUNT(*) FROM work_like l WHERE l.work_id=w.id) AS likes,"
                + "(SELECT COUNT(*) FROM work_comment c WHERE c.work_id=w.id AND c.deleted_at IS NULL) AS comments "
                + "FROM design_work w JOIN app_user u ON u.id=w.owner_id WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL "
                + "ORDER BY w.published_at DESC LIMIT 100");
        List<Map<String, Object>> comments = query(con,
            "SELECT c.id,c.work_id,c.body,c.created_at,"
                + "COALESCE(u.display_name,c.guest_name,'游客') AS author,w.title AS work_title "
                + "FROM work_comment c JOIN design_work w ON w.id=c.work_id LEFT JOIN app_user u ON u.id=c.user_id "
                + "WHERE c.deleted_at IS NULL ORDER BY c.created_at DESC LIMIT 200");
        Map<String, Integer> stats = new LinkedHashMap<>();
        stats.put("users", scalar(con, "SELECT COUNT(*) FROM app_user WHERE deleted_at IS NULL"));
        stats.put("publicWorks", scalar(con,
            "SELECT COUNT(*) FROM design_work WHERE visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL"));
        stats.put("comments", scalar(con, "SELECT COUNT(*) FROM work_comment WHERE deleted_at IS NULL"));
        stats.put("likes", scalar(con, "SELECT COUNT(*) FROM work_like"));
        return new Dashboard(users, works, comments, stats);
    }

    public static int softDeleteComment(Connection con, long commentId) throws SQLException {
        String sql = "UPDATE work_comment SET deleted_at=CURRENT_TIMESTAMP(3) WHERE id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, commentId);
            return ps.executeUpdate();
        }
    }

    public static int unpublishWork(Connection con, long workId) throws SQLException {
        String sql = "UPDATE design_work SET visibility='PRIVATE',published_at=NULL WHERE id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            return ps.executeUpdate();
        }
    }

    public static int updateUserStatus(Connection con, long targetId, String status) throws SQLException {
        String sql = "UPDATE app_user SET status=? WHERE id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setLong(2, targetId);
            return ps.executeUpdate();
        }
    }

    public static String findRoleForUpdate(Connection con, long targetId) throws SQLException {
        String sql = "SELECT role FROM app_user WHERE id=? AND deleted_at IS NULL FOR UPDATE";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, targetId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        }
    }

    public static int countOtherActiveAdmins(Connection con, long targetId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM app_user WHERE role='ADMIN' AND status='ACTIVE' AND deleted_at IS NULL AND id<>?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, targetId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    public static int updateRole(Connection con, long targetId, String role) throws SQLException {
        String sql = "UPDATE app_user SET role=? WHERE id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, role);
            ps.setLong(2, targetId);
            return ps.executeUpdate();
        }
    }

    private static List<Map<String, Object>> query(Connection con, String sql) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= columns; i++) {
                    Object value = rs.getObject(i);
                    row.put(rs.getMetaData().getColumnLabel(i),
                        value instanceof java.sql.Timestamp stamp ? stamp.toInstant().toString() : value);
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private static int scalar(Connection con, String sql) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }
}
