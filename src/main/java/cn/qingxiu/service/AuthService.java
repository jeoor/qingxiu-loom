package cn.qingxiu.service;

import cn.qingxiu.config.AppConfig;
import cn.qingxiu.repository.AuthRepository;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.mindrot.jbcrypt.BCrypt;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

/** Account service. New passwords use BCrypt cost 12; legacy PBKDF2 hashes remain verifiable. */
public final class AuthService {
    private static final int ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();

    public record User(long id, String publicId, String username, String displayName) { }

    public static final class AuthException extends Exception {
        private final int status;
        private final String code;
        public AuthException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    private static Connection connection() throws SQLException {
        return Db.connection();
    }

    public static User register(String rawUsername, String rawDisplayName, String password) throws AuthException {
        String username = normalizeUsername(rawUsername);
        validateUsername(username);
        validatePassword(password);
        String displayName = rawDisplayName == null ? "" : rawDisplayName.strip();
        if (displayName.isBlank()) displayName = username.contains("@") ? username.substring(0, username.indexOf('@')) : username;
        if (displayName.length() > 30) throw new AuthException(400, "INVALID_DISPLAY_NAME", "昵称不能超过 30 个字符");
        String hash = hash(password);
        String publicId = UUID.randomUUID().toString();
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            boolean lockHeld = false;
            try {
                // Serialize the "is this the first account?" decision and its INSERT across
                // connections/instances. Counting on one connection and inserting on another
                // allowed two simultaneous first registrations to both become ADMIN.
                lockHeld = AuthRepository.acquireBootstrapLock(con);
                if (!lockHeld) throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
                String role = AuthRepository.countAccounts(con) == 0 ? "ADMIN" : "USER";
                long userId = AuthRepository.insertUser(con, publicId, username, hash, displayName, role);
                if (userId > 0) {
                    con.commit();
                    return new User(userId, publicId, username, displayName);
                }
                throw new AuthException(500, "ACCOUNT_CREATE_FAILED", "账户创建失败");
            } catch (SQLIntegrityConstraintViolationException duplicate) {
                rollbackQuietly(con);
                throw new AuthException(409, "USERNAME_TAKEN", "这个用户名已被使用");
            } catch (AuthException error) {
                rollbackQuietly(con);
                throw error;
            } catch (SQLException error) {
                rollbackQuietly(con);
                throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
            } finally {
                if (lockHeld) AuthRepository.releaseBootstrapLock(con);
                try { con.setAutoCommit(true); } catch (SQLException ignored) { }
            }
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    private static void rollbackQuietly(Connection con) {
        try { con.rollback(); } catch (SQLException ignored) { }
    }

    public static User login(String rawUsername, String password) throws AuthException {
        String username = normalizeUsername(rawUsername);
        if (username.isBlank() || password == null || password.isEmpty()) {
            throw new AuthException(401, "INVALID_CREDENTIALS", "用户名或密码不正确");
        }
        try (Connection con = connection()) {
            AuthRepository.UserRow row = AuthRepository.findByUsername(con, username);
            if (row == null || !"ACTIVE".equals(row.status())
                || row.passwordHash() == null || !verify(password, row.passwordHash())) {
                throw new AuthException(401, "INVALID_CREDENTIALS", "用户名或密码不正确");
            }
            if (!row.passwordHash().startsWith("$2")) {
                try {
                    AuthRepository.updatePasswordHash(con, row.id(), row.passwordHash(), hash(password));
                } catch (RuntimeException ignored) {
                    // Login remains valid even if opportunistic rehash fails.
                }
            }
            return new User(row.id(), row.publicId(), row.username(), row.displayName());
        } catch (AuthException error) {
            throw error;
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    public static boolean isAdmin(long userId) throws AuthException {
        try (Connection con = connection()) {
            return AuthRepository.isAdmin(con, userId);
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    public static User find(long id) throws AuthException {
        try (Connection con = connection()) {
            AuthRepository.UserRow row = AuthRepository.findActive(con, id);
            return row == null ? null : new User(row.id(), row.publicId(), row.username(), row.displayName());
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    public static void verifyCurrentPassword(long userId, String password) throws AuthException {
        if (password == null || password.isEmpty()) throw new AuthException(401, "INVALID_PASSWORD", "请输入当前密码");
        try (Connection con = connection()) {
            String stored = AuthRepository.findActivePasswordHash(con, userId);
            if (stored == null || !verify(password, stored)) {
                throw new AuthException(401, "INVALID_PASSWORD", "当前密码不正确");
            }
        } catch (AuthException error) {
            throw error;
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    public static void changePassword(long userId, String currentPassword, String newPassword) throws AuthException {
        validatePassword(newPassword);
        verifyCurrentPassword(userId, currentPassword);
        String hash = hash(newPassword);
        try (Connection con = connection()) {
            if (AuthRepository.updatePassword(con, userId, hash) != 1) {
                throw new AuthException(404, "USER_NOT_FOUND", "账户不存在");
            }
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    private static String normalizeUsername(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static void validateUsername(String username) throws AuthException {
        if (username.length() < 3 || username.length() > 64 || !username.matches("[a-z0-9@._+\\-]+")) {
            throw new AuthException(400, "INVALID_USERNAME", "用户名需为 3–64 位字母、数字或邮箱字符");
        }
    }

    private static void validatePassword(String password) throws AuthException {
        if (password == null || password.length() < 8 || password.length() > 128
            || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new AuthException(400, "INVALID_PASSWORD", "密码需为 8–72 字节（BCrypt 安全上限）");
        }
    }

    private static String hash(String password) throws AuthException {
        try {
            return BCrypt.hashpw(password, BCrypt.gensalt(12));
        } catch (RuntimeException error) {
            throw new AuthException(500, "PASSWORD_HASH_FAILED", "密码处理失败");
        }
    }

    private static boolean verify(String password, String stored) {
        try {
            if (stored != null && (stored.startsWith("$2a$") || stored.startsWith("$2b$") || stored.startsWith("$2y$"))) {
                return BCrypt.checkpw(password, stored);
            }
            String[] parts = stored == null ? new String[0] : stored.split("\\$");
            if (parts.length != 4 || !parts[0].equals("pbkdf2_sha256")) return false;
            int iterations = Integer.parseInt(parts[1]);
            if (iterations < 100_000 || iterations > 1_000_000) return false;
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            byte[] actual = derive(password, salt, iterations);
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException error) {
            return false;
        } catch (AuthException error) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt, int iterations) throws AuthException {
        char[] chars = password.toCharArray();
        try {
            PBEKeySpec spec = new PBEKeySpec(chars, salt, iterations, KEY_BITS);
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            } finally {
                spec.clearPassword();
            }
        } catch (Exception error) {
            throw new AuthException(500, "PASSWORD_HASH_FAILED", "密码处理失败");
        } finally {
            java.util.Arrays.fill(chars, '\0');
        }
    }
}
