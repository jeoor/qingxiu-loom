package cn.qingxiu.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;

/** One guest AI question per device. The device key is shared with likes and comments. */
public final class GuestTrialService {
    private GuestTrialService() { }

    public static boolean available(String deviceHash) {
        if (deviceHash == null || deviceHash.isBlank()) return false;
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
            "SELECT 1 FROM ai_guest_trial WHERE device_hash=?")) {
            ps.setString(1, deviceHash);
            try (ResultSet rs = ps.executeQuery()) {
                return !rs.next();
            }
        } catch (SQLException error) {
            return false;
        }
    }

    public static boolean reserve(String deviceHash, String clientIp) {
        if (deviceHash == null || deviceHash.isBlank()) return false;
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
            "INSERT INTO ai_guest_trial(device_hash,ip_hash) VALUES(?,?)")) {
            ps.setString(1, deviceHash);
            ps.setString(2, hashIp(clientIp));
            ps.executeUpdate();
            return true;
        } catch (SQLException duplicate) {
            return false;
        }
    }

    /** Release a reservation that never reached the model (for example when the run queue is full). */
    public static void release(String deviceHash) {
        if (deviceHash == null || deviceHash.isBlank()) return;
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
            "DELETE FROM ai_guest_trial WHERE device_hash=?")) {
            ps.setString(1, deviceHash);
            ps.executeUpdate();
        } catch (SQLException ignored) {
            // The guest simply keeps the trial consumed; never mask the original queue failure.
        }
    }

    private static String hashIp(String clientIp) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(String.valueOf(clientIp == null ? "" : clientIp).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            return null;
        }
    }
}
