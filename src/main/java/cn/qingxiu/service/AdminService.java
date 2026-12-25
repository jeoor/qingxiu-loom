package cn.qingxiu.service;

import cn.qingxiu.repository.AdminRepository;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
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
        try (Connection con = connection()) {
            AdminRepository.Dashboard data = AdminRepository.load(con);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("users", data.users());
            result.put("works", data.works());
            result.put("comments", data.comments());
            result.put("stats", data.stats());
            return result;
        } catch (SQLException error) {
            throw new AdminException(503, "ADMIN_DB_UNAVAILABLE", "管理数据暂不可用");
        }
    }

    public static void deleteComment(long adminId, long commentId) throws AdminException {
        requireAdmin(adminId);
        try (Connection con = connection()) {
            if (AdminRepository.softDeleteComment(con, commentId) != 1) {
                throw new AdminException(404, "COMMENT_NOT_FOUND", "评论不存在");
            }
        } catch (SQLException error) {
            throw new AdminException(503, "ADMIN_DB_UNAVAILABLE", "评论处理失败");
        }
    }

    public static void unpublishWork(long adminId, long workId) throws AdminException {
        requireAdmin(adminId);
        try (Connection con = connection()) {
            if (AdminRepository.unpublishWork(con, workId) != 1) {
                throw new AdminException(404, "WORK_NOT_FOUND", "作品不存在");
            }
        } catch (SQLException error) {
            throw new AdminException(503, "ADMIN_DB_UNAVAILABLE", "作品下架失败");
        }
    }

    public static void setUserStatus(long adminId, long targetId, String status) throws AdminException {
        requireAdmin(adminId);
        if (adminId == targetId) throw new AdminException(400, "CANNOT_DISABLE_SELF", "不能停用当前站长账号");
        if (!"ACTIVE".equals(status) && !"DISABLED".equals(status)) throw new AdminException(400, "BAD_STATUS", "账户状态无效");
        try (Connection con = connection()) {
            if (AdminRepository.updateUserStatus(con, targetId, status) != 1) {
                throw new AdminException(404, "USER_NOT_FOUND", "用户不存在");
            }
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
                String currentRole = AdminRepository.findRoleForUpdate(con, targetId);
                if (currentRole == null) throw new AdminException(404, "USER_NOT_FOUND", "用户不存在");
                if (role.equals(currentRole)) {
                    con.commit();
                    committed = true;
                    return;
                }
                if ("ADMIN".equals(currentRole) && "USER".equals(role)) {
                    if (AdminRepository.countOtherActiveAdmins(con, targetId) < 1) {
                        throw new AdminException(400, "LAST_ADMIN", "至少保留一个启用中的管理员，不能降级最后一个管理员");
                    }
                }
                if (AdminRepository.updateRole(con, targetId, role) != 1) {
                    throw new AdminException(404, "USER_NOT_FOUND", "用户不存在");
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
}
