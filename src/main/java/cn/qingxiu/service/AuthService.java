package cn.qingxiu.service;

import cn.qingxiu.config.AppConfig;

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
        String sql = "INSERT INTO app_user(public_id,username,password_hash,display_name,role,status) VALUES(?,?,?,?,?,'ACTIVE')";
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            boolean lockHeld = false;
            try {
                // Serialize the "is this the first account?" decision and its INSERT across
                // connections/instances. Counting on one connection and inserting on another
                // allowed two simultaneous first registrations to both become ADMIN.
                lockHeld = acquireBootstrapLock(con);
                if (!lockHeld) throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
                String role = "USER";
                try (PreparedStatement count = con.prepareStatement(
                    "SELECT COUNT(*) FROM app_user WHERE deleted_at IS NULL")) {
                    try (ResultSet rs = count.executeQuery()) {
                        if (rs.next() && rs.getInt(1) == 0) role = "ADMIN";
                    }
                }
                try (PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, publicId);
                    ps.setString(2, username);
                    ps.setString(3, hash);
                    ps.setString(4, displayName);
                    ps.setString(5, role);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (keys.next()) {
                            con.commit();
                            return new User(keys.getLong(1), publicId, username, displayName);
                        }
                    }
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
                if (lockHeld) releaseBootstrapLock(con);
                try { con.setAutoCommit(true); } catch (SQLException ignored) { }
            }
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    private static boolean acquireBootstrapLock(Connection con) throws SQLException {
        try (PreparedStatement lock = con.prepareStatement("SELECT GET_LOCK('qingxiu_first_admin', 10)");
             ResultSet rs = lock.executeQuery()) {
            return rs.next() && rs.getInt(1) == 1;
        }
    }

    private static void releaseBootstrapLock(Connection con) {
        try (PreparedStatement lock = con.prepareStatement("SELECT RELEASE_LOCK('qingxiu_first_admin')")) {
            lock.executeQuery();
        } catch (SQLException ignored) {
            // The connection close releases a named lock as well; never mask the real error.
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
        String sql = "SELECT id,public_id,username,display_name,password_hash,status FROM app_user "
            + "WHERE username=? AND deleted_at IS NULL LIMIT 1";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || !"ACTIVE".equals(rs.getString("status"))) {
                    throw new AuthException(401, "INVALID_CREDENTIALS", "用户名或密码不正确");
                }
                String stored = rs.getString("password_hash");
                if (stored == null || !verify(password, stored)) {
                    throw new AuthException(401, "INVALID_CREDENTIALS", "用户名或密码不正确");
                }
                long userId = rs.getLong("id");
                if (!stored.startsWith("$2")) {
                    try (PreparedStatement upgrade = con.prepareStatement("UPDATE app_user SET password_hash=? WHERE id=? AND password_hash=?")) {
                        upgrade.setString(1, hash(password));
                        upgrade.setLong(2, userId);
                        upgrade.setString(3, stored);
                        upgrade.executeUpdate();
                    } catch (RuntimeException ignored) {
                        // Login remains valid even if opportunistic rehash fails.
                    }
                }
                return new User(userId, rs.getString("public_id"), rs.getString("username"), rs.getString("display_name"));
            }
        } catch (AuthException error) {
            throw error;
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    public static boolean isAdmin(long userId) throws AuthException {
        String sql = "SELECT 1 FROM app_user WHERE id=? AND role='ADMIN' AND status='ACTIVE' AND deleted_at IS NULL";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    public static User find(long id) throws AuthException {
        String sql = "SELECT id,public_id,username,display_name FROM app_user WHERE id=? AND status='ACTIVE' AND deleted_at IS NULL";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new User(rs.getLong("id"), rs.getString("public_id"), rs.getString("username"), rs.getString("display_name"));
            }
        } catch (SQLException error) {
            throw new AuthException(503, "AUTH_UNAVAILABLE", "账户数据库暂不可用");
        }
    }

    public static void verifyCurrentPassword(long userId, String password) throws AuthException {
        if (password == null || password.isEmpty()) throw new AuthException(401, "INVALID_PASSWORD", "请输入当前密码");
        String sql = "SELECT password_hash FROM app_user WHERE id=? AND status='ACTIVE' AND deleted_at IS NULL";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || !verify(password, rs.getString("password_hash"))) {
                    throw new AuthException(401, "INVALID_PASSWORD", "当前密码不正确");
                }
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
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(
            "UPDATE app_user SET password_hash=? WHERE id=? AND status='ACTIVE' AND deleted_at IS NULL")) {
            ps.setString(1, hash);
            ps.setLong(2, userId);
            if (ps.executeUpdate() != 1) throw new AuthException(404, "USER_NOT_FOUND", "账户不存在");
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
