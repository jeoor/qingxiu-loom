package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;

/** JDBC persistence for hashed remember-me tokens. */
public final class RememberRepository {
    private RememberRepository() { }

    public record Token(long id, long userId) { }

    public static void insert(Connection con, long userId, String tokenHash, Timestamp expiresAt) throws SQLException {
        String sql = "INSERT INTO remember_token(user_id,token_hash,expires_at) VALUES(?,?,?)";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setString(2, tokenHash);
            ps.setTimestamp(3, expiresAt);
            ps.executeUpdate();
        }
    }

    public static Token findValid(Connection con, String tokenHash) throws SQLException {
        String sql = "SELECT r.id,r.user_id FROM remember_token r JOIN app_user u ON u.id=r.user_id "
            + "WHERE r.token_hash=? AND r.revoked_at IS NULL AND r.expires_at>CURRENT_TIMESTAMP(3) "
            + "AND u.status='ACTIVE' AND u.deleted_at IS NULL LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, tokenHash);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Token(rs.getLong(1), rs.getLong(2)) : null;
            }
        }
    }

    public static void touch(Connection con, long tokenId) throws SQLException {
        String sql = "UPDATE remember_token SET last_used_at=CURRENT_TIMESTAMP(3) WHERE id=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, tokenId);
            ps.executeUpdate();
        }
    }

    public static void revoke(Connection con, String tokenHash) throws SQLException {
        String sql = "UPDATE remember_token SET revoked_at=CURRENT_TIMESTAMP(3) WHERE token_hash=? AND revoked_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, tokenHash);
            ps.executeUpdate();
        }
    }

    public static void revokeAll(Connection con, long userId) throws SQLException {
        String sql = "UPDATE remember_token SET revoked_at=CURRENT_TIMESTAMP(3) WHERE user_id=? AND revoked_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.executeUpdate();
        }
    }
}
