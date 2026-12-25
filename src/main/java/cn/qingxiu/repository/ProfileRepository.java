package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** JDBC persistence for the signed-in user's display name and avatar key. */
public final class ProfileRepository {
    private ProfileRepository() { }

    public record ProfileRow(String displayName, String avatarKey) { }

    public static ProfileRow find(Connection con, long userId) throws SQLException {
        String sql = "SELECT display_name,avatar_key FROM app_user WHERE id=? AND deleted_at IS NULL LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new ProfileRow(rs.getString("display_name"), rs.getString("avatar_key"));
            }
        }
    }

    public static boolean updateDisplayName(Connection con, long userId, String name) throws SQLException {
        String sql = "UPDATE app_user SET display_name=? WHERE id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setLong(2, userId);
            return ps.executeUpdate() == 1;
        }
    }

    public static boolean updateAvatarKey(Connection con, long userId, String key) throws SQLException {
        String sql = "UPDATE app_user SET avatar_key=?,avatar_updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, key);
            ps.setLong(2, userId);
            return ps.executeUpdate() == 1;
        }
    }

    public static boolean avatarExists(Connection con, String key) throws SQLException {
        String sql = "SELECT 1 FROM app_user WHERE avatar_key=? AND deleted_at IS NULL LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }
}
