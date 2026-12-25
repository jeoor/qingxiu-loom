package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** JDBC persistence for account registration, password checks and admin-role lookup. */
public final class AuthRepository {
    private AuthRepository() { }

    public record UserRow(long id, String publicId, String username, String displayName,
                          String passwordHash, String status) { }

    public static boolean acquireBootstrapLock(Connection con) throws SQLException {
        try (PreparedStatement lock = con.prepareStatement("SELECT GET_LOCK('qingxiu_first_admin', 10)");
             ResultSet rs = lock.executeQuery()) {
            return rs.next() && rs.getInt(1) == 1;
        }
    }

    public static void releaseBootstrapLock(Connection con) {
        try (PreparedStatement lock = con.prepareStatement("SELECT RELEASE_LOCK('qingxiu_first_admin')")) {
            lock.executeQuery();
        } catch (SQLException ignored) {
            // The connection close releases a named lock as well; never mask the real error.
        }
    }

    public static int countAccounts(Connection con) throws SQLException {
        try (PreparedStatement count = con.prepareStatement(
            "SELECT COUNT(*) FROM app_user WHERE deleted_at IS NULL");
             ResultSet rs = count.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    public static long insertUser(Connection con, String publicId, String username, String passwordHash,
                                  String displayName, String role) throws SQLException {
        String sql = "INSERT INTO app_user(public_id,username,password_hash,display_name,role,status) VALUES(?,?,?,?,?,'ACTIVE')";
        try (PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, publicId);
            ps.setString(2, username);
            ps.setString(3, passwordHash);
            ps.setString(4, displayName);
            ps.setString(5, role);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0;
            }
        }
    }

    public static UserRow findByUsername(Connection con, String username) throws SQLException {
        String sql = "SELECT id,public_id,username,display_name,password_hash,status FROM app_user "
            + "WHERE username=? AND deleted_at IS NULL LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new UserRow(rs.getLong("id"), rs.getString("public_id"), rs.getString("username"),
                    rs.getString("display_name"), rs.getString("password_hash"), rs.getString("status"));
            }
        }
    }

    public static int updatePasswordHash(Connection con, long userId, String expectedHash, String newHash) throws SQLException {
        String sql = "UPDATE app_user SET password_hash=? WHERE id=? AND password_hash=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, newHash);
            ps.setLong(2, userId);
            ps.setString(3, expectedHash);
            return ps.executeUpdate();
        }
    }

    public static boolean isAdmin(Connection con, long userId) throws SQLException {
        String sql = "SELECT 1 FROM app_user WHERE id=? AND role='ADMIN' AND status='ACTIVE' AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    public static UserRow findActive(Connection con, long userId) throws SQLException {
        String sql = "SELECT id,public_id,username,display_name FROM app_user WHERE id=? AND status='ACTIVE' AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new UserRow(rs.getLong("id"), rs.getString("public_id"), rs.getString("username"),
                    rs.getString("display_name"), null, "ACTIVE");
            }
        }
    }

    public static String findActivePasswordHash(Connection con, long userId) throws SQLException {
        String sql = "SELECT password_hash FROM app_user WHERE id=? AND status='ACTIVE' AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        }
    }

    public static int updatePassword(Connection con, long userId, String passwordHash) throws SQLException {
        String sql = "UPDATE app_user SET password_hash=? WHERE id=? AND status='ACTIVE' AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, passwordHash);
            ps.setLong(2, userId);
            return ps.executeUpdate();
        }
    }
}
