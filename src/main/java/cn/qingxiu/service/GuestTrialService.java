package cn.qingxiu.service;

import cn.qingxiu.repository.GuestTrialRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;

/** One guest AI question per device. The device key is shared with likes and comments. */
public final class GuestTrialService {
    private GuestTrialService() { }

    public static boolean available(String deviceHash) {
        if (deviceHash == null || deviceHash.isBlank()) return false;
        try (Connection con = Db.connection()) {
            return !GuestTrialRepository.exists(con, deviceHash);
        } catch (SQLException error) {
            return false;
        }
    }

    public static boolean reserve(String deviceHash, String clientIp) {
        if (deviceHash == null || deviceHash.isBlank()) return false;
        try (Connection con = Db.connection()) {
            GuestTrialRepository.insert(con, deviceHash, hashIp(clientIp));
            return true;
        } catch (SQLException duplicate) {
            return false;
        }
    }

    /** Release a reservation that never reached the model (for example when the run queue is full). */
    public static void release(String deviceHash) {
        if (deviceHash == null || deviceHash.isBlank()) return;
        try (Connection con = Db.connection()) {
            GuestTrialRepository.delete(con, deviceHash);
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
