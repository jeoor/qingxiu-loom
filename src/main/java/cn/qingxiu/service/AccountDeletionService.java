package cn.qingxiu.service;

import cn.qingxiu.repository.AccountRepository;

import java.sql.Connection;
import java.sql.SQLException;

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
                AccountRepository.deleteAccountData(con, userId);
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

}
