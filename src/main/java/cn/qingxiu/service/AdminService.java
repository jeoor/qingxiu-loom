package cn.qingxiu.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Site-owner operations. Every method re-checks the ADMIN role server-side. */
public final class AdminService {
    public static final class AdminException extends Exception {
        private final int status;
        private final String code;
        public AdminException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    private AdminService() { }

    private static Connection connection() throws SQLException { return Db.connection(); }

    private static void requireAdmin(long adminId) throws AdminException {
        try {
            if (!AuthService.isAdmin(adminId)) throw new AdminException(403, "ADMIN_REQUIRED", "只有站长可以进入管理页");
        } catch (AuthService.AuthException error) {
            throw new AdminException(503, "ADMIN_CHECK_FAILED", "管理员权限检查暂不可用");
        }
    }

    public static Map<String, Object> load(long adminId) throws AdminException {
        requireAdmin(adminId);
        Map<String, Object> result = new LinkedHashMap<>();
        try (Connection con = connection()) {
            result.put("users", query(con, "SELECT id,display_name,avatar_key,username,role,status,created_at FROM app_user WHERE deleted_at IS NULL ORDER BY id ASC LIMIT 100"));
            result.put("works", query(con, "SELECT w.id,w.title,w.published_at,w.updated_at,u.display_name AS author,"
                + "(SELECT COUNT(*) FROM work_like l WHERE l.work_id=w.id) AS likes,"
                + "(SELECT COUNT(*) FROM work_comment c WHERE c.work_id=w.id AND c.deleted_at IS NULL) AS comments "
                + "FROM design_work w JOIN app_user u ON u.id=w.owner_id WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL "
                + "ORDER BY w.published_at DESC LIMIT 100"));
            result.put("comments", query(con, "SELECT c.id,c.work_id,c.body,c.created_at,"
                + "COALESCE(u.display_name,c.guest_name,'游客') AS author,w.title AS work_title "
                + "FROM work_comment c JOIN design_work w ON w.id=c.work_id LEFT JOIN app_user u ON u.id=c.user_id "
                + "WHERE c.deleted_at IS NULL ORDER BY c.created_at DESC LIMIT 200"));
            result.put("stats", Map.of(
                "users", scalar(con, "SELECT COUNT(*) FROM app_user WHERE deleted_at IS NULL"),
                "publicWorks", scalar(con, "SELECT COUNT(*) FROM design_work WHERE visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL"),
                "comments", scalar(con, "SELECT COUNT(*) FROM work_comment WHERE deleted_at IS NULL"),
                "likes", scalar(con, "SELECT COUNT(*) FROM work_like")));
            return result;
        } catch (SQLException error) {
            throw new AdminException(503, "ADMIN_DB_UNAVAILABLE", "管理数据暂不可用");
        }
    }

    public static void deleteComment(long adminId, long commentId) throws AdminException {
        requireAdmin(adminId);
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(
            "UPDATE work_comment SET deleted_at=CURRENT_TIMESTAMP(3) WHERE id=? AND deleted_at IS NULL")) {
            ps.setLong(1, commentId);
            if (ps.executeUpdate() != 1) throw new AdminException(404, "COMMENT_NOT_FOUND", "评论不存在");
        } catch (SQLException error) {
            throw new AdminException(503, "ADMIN_DB_UNAVAILABLE", "评论处理失败");
        }
    }

    public static void unpublishWork(long adminId, long workId) throws AdminException {
        requireAdmin(adminId);
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(
            "UPDATE design_work SET visibility='PRIVATE',published_at=NULL WHERE id=? AND deleted_at IS NULL")) {
            ps.setLong(1, workId);
            if (ps.executeUpdate() != 1) throw new AdminException(404, "WORK_NOT_FOUND", "作品不存在");
        } catch (SQLException error) {
            throw new AdminException(503, "ADMIN_DB_UNAVAILABLE", "作品下架失败");
        }
    }

    public static void setUserStatus(long adminId, long targetId, String status) throws AdminException {
        requireAdmin(adminId);
        if (adminId == targetId) throw new AdminException(400, "CANNOT_DISABLE_SELF", "不能停用当前站长账号");
        if (!"ACTIVE".equals(status) && !"DISABLED".equals(status)) throw new AdminException(400, "BAD_STATUS", "账户状态无效");
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(
            "UPDATE app_user SET status=? WHERE id=? AND deleted_at IS NULL")) {
            ps.setString(1, status);
            ps.setLong(2, targetId);
            if (ps.executeUpdate() != 1) throw new AdminException(404, "USER_NOT_FOUND", "用户不存在");
        } catch (SQLException error) {
            throw new AdminException(503, "ADMIN_DB_UNAVAILABLE", "用户状态更新失败");
        }
        RememberService.revokeAll(targetId);
    }

    /**
     * Change a user's role. Only an active admin may call this; a station owner cannot
     * change their own role and the last active admin cannot be demoted, so the console
     * cannot lock itself out. Remember tokens of the target are revoked after commit.
     */
    public static void setUserRole(long adminId, long targetId, String role) throws AdminException {
        requireAdmin(adminId);
        if (adminId == targetId) throw new AdminException(400, "CANNOT_CHANGE_OWN_ROLE", "不能修改当前站长自己的角色");
        if (!"USER".equals(role) && !"ADMIN".equals(role)) throw new AdminException(400, "BAD_ROLE", "角色只能是 USER 或 ADMIN");
        boolean changed = false;
        boolean committed = false;
        try (Connection con = connection()) {
            boolean previousAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                String currentRole;
                try (PreparedStatement ps = con.prepareStatement(
                    "SELECT role FROM app_user WHERE id=? AND deleted_at IS NULL FOR UPDATE")) {
                    ps.setLong(1, targetId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new AdminException(404, "USER_NOT_FOUND", "用户不存在");
                        currentRole = rs.getString(1);
                    }
                }
                if (role.equals(currentRole)) {
                    con.commit();
                    committed = true;
                    return;
                }
                if ("ADMIN".equals(currentRole) && "USER".equals(role)) {
                    try (PreparedStatement ps = con.prepareStatement(
                        "SELECT COUNT(*) FROM app_user WHERE role='ADMIN' AND status='ACTIVE' AND deleted_at IS NULL AND id<>?")) {
                        ps.setLong(1, targetId);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next() || rs.getInt(1) < 1) throw new AdminException(400, "LAST_ADMIN", "至少保留一个启用中的管理员，不能降级最后一个管理员");
                        }
                    }
                }
                try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE app_user SET role=? WHERE id=? AND deleted_at IS NULL")) {
                    ps.setString(1, role);
                    ps.setLong(2, targetId);
                    if (ps.executeUpdate() != 1) throw new AdminException(404, "USER_NOT_FOUND", "用户不存在");
                }
                con.commit();
                committed = true;
                changed = true;
            } catch (AdminException error) {
                try { con.rollback(); } catch (SQLException ignored) { }
                throw error;
            } catch (SQLException error) {
                try { con.rollback(); } catch (SQLException ignored) { }
                throw error;
            } finally {
                try { con.setAutoCommit(previousAutoCommit); } catch (SQLException ignored) { }
            }
        } catch (SQLException error) {
            throw new AdminException(503, "ADMIN_DB_UNAVAILABLE", "用户角色更新失败");
        }
        if (committed && changed) RememberService.revokeAll(targetId);
    }

    private static List<Map<String, Object>> query(Connection con, String sql) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= columns; i++) {
                    Object value = rs.getObject(i);
                    row.put(rs.getMetaData().getColumnLabel(i), value instanceof java.sql.Timestamp stamp ? stamp.toInstant().toString() : value);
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
