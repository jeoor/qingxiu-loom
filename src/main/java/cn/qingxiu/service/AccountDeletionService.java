package cn.qingxiu.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Irreversible account erasure. All row deletions happen in one transaction. */
public final class AccountDeletionService {
    public static final class DeleteException extends Exception {
        private final int status;
        private final String code;
        public DeleteException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    private AccountDeletionService() { }

    public static void delete(long userId, String password, String confirmation) throws DeleteException {
        if (!"注销".equals(confirmation == null ? "" : confirmation.strip())) {
            throw new DeleteException(400, "CONFIRM_REQUIRED", "请输入“注销”确认");
        }
        try {
            AuthService.verifyCurrentPassword(userId, password);
        } catch (AuthService.AuthException error) {
            throw new DeleteException(error.status(), error.code(), error.getMessage());
        }
        String avatarKey;
        try {
            avatarKey = ProfileService.get(userId).avatarKey();
        } catch (ProfileService.ProfileException error) {
            throw new DeleteException(error.status(), error.code(), error.getMessage());
        }
        try (Connection con = Db.connection()) {
            con.setAutoCommit(false);
            try {
                List<Long> works = ids(con, "SELECT id FROM design_work WHERE owner_id=?", userId);
                for (Long workId : works) {
                    exec(con, "DELETE FROM work_version WHERE work_id=?", workId);
                    exec(con, "DELETE FROM work_comment WHERE work_id=?", workId);
                    exec(con, "DELETE FROM work_like WHERE work_id=?", workId);
                }
                exec(con, "DELETE FROM design_work WHERE owner_id=?", userId);
                exec(con, "DELETE FROM work_comment WHERE user_id=?", userId);
                exec(con, "DELETE FROM work_like WHERE user_id=?", userId);
                exec(con, "DELETE FROM favorite WHERE user_id=?", userId);
                exec(con, "DELETE FROM visit_event WHERE user_id=?", userId);
                exec(con, "DELETE FROM audit_log WHERE actor_id=?", userId);
                exec(con, "UPDATE ai_task SET retry_of_id=NULL WHERE owner_id=?", userId);
                exec(con, "DELETE FROM ai_task WHERE owner_id=?", userId);
                exec(con, "DELETE FROM media_resource WHERE owner_id=?", userId);
                exec(con, "DELETE FROM ai_conversation WHERE user_id=?", userId);
                exec(con, "DELETE FROM account_verification WHERE user_id=?", userId);
                exec(con, "DELETE FROM remember_token WHERE user_id=?", userId);
                exec(con, "DELETE FROM notification_preference WHERE user_id=?", userId);
                String role = string(con, "SELECT role FROM app_user WHERE id=?", userId);
                exec(con, "DELETE FROM app_user WHERE id=?", userId);
                if ("ADMIN".equals(role)) {
                    execNoArg(con, "UPDATE app_user SET role='ADMIN' WHERE deleted_at IS NULL AND status='ACTIVE' "
                        + "AND NOT EXISTS(SELECT 1 FROM (SELECT 1 FROM app_user WHERE role='ADMIN' AND deleted_at IS NULL) x) "
                        + "ORDER BY id ASC LIMIT 1");
                }
                con.commit();
                con.setAutoCommit(true);
            } catch (SQLException error) {
                con.rollback();
                throw new DeleteException(503, "ACCOUNT_DELETE_FAILED", "注销未完成，数据没有删除");
            } finally {
                try { con.setAutoCommit(true); } catch (SQLException ignored) { }
            }
        } catch (SQLException error) {
            throw new DeleteException(503, "ACCOUNT_DELETE_UNAVAILABLE", "账户数据库暂不可用");
        }
        if (avatarKey != null && !avatarKey.isBlank()) {
            try {
                java.nio.file.Path dir = java.nio.file.Path.of(cn.qingxiu.config.AppConfig.get("AVATAR_DIR", "avatars")).toAbsolutePath().normalize();
                java.nio.file.Files.deleteIfExists(dir.resolve(avatarKey + ".jpg"));
                java.nio.file.Files.deleteIfExists(dir.resolve(avatarKey + "-64.jpg"));
            } catch (Exception ignored) {
                // Rows are already gone; an orphaned avatar cannot be associated with the account.
            }
        }
    }

    private static List<Long> ids(Connection con, String sql, long value) throws SQLException {
        List<Long> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, value);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) rows.add(rs.getLong(1)); }
        }
        return rows;
    }

    private static void exec(Connection con, String sql, long value) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, value);
            ps.executeUpdate();
        }
    }

    private static void execNoArg(Connection con, String sql) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) { ps.executeUpdate(); }
    }

    private static String string(Connection con, String sql, long value) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, value);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : ""; }
        }
    }
}
