package cn.qingxiu.service;

import jakarta.servlet.http.HttpServletRequest;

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

    public static boolean available(HttpServletRequest request) {
        String deviceHash = GuestIdentityService.deviceHash(request);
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

    public static boolean reserve(HttpServletRequest request) {
        String deviceHash = GuestIdentityService.deviceHash(request);
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
            "INSERT INTO ai_guest_trial(device_hash,ip_hash) VALUES(?,?)")) {
            ps.setString(1, deviceHash);
            ps.setString(2, ipHash(request));
            ps.executeUpdate();
            return true;
        } catch (SQLException duplicate) {
            return false;
        }
    }

    private static String ipHash(HttpServletRequest request) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(String.valueOf(request.getRemoteAddr()).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            return null;
        }
    }
}
