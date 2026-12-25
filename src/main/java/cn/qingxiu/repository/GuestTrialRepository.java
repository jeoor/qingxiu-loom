package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** JDBC persistence for the one-question guest AI trial reservation. */
public final class GuestTrialRepository {
    private GuestTrialRepository() { }

    public static boolean exists(Connection con, String deviceHash) throws SQLException {
        String sql = "SELECT 1 FROM ai_guest_trial WHERE device_hash=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, deviceHash);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    public static void insert(Connection con, String deviceHash, String ipHash) throws SQLException {
        String sql = "INSERT INTO ai_guest_trial(device_hash,ip_hash) VALUES(?,?)";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, deviceHash);
            ps.setString(2, ipHash);
            ps.executeUpdate();
        }
    }

    public static void delete(Connection con, String deviceHash) throws SQLException {
        String sql = "DELETE FROM ai_guest_trial WHERE device_hash=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, deviceHash);
            ps.executeUpdate();
        }
    }
}
