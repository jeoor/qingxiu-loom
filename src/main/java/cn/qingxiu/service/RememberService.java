package cn.qingxiu.service;

import cn.qingxiu.repository.RememberRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/** Persistent login token: random raw cookie, SHA-256 hash at rest, 30-day expiry. */
public final class RememberService {
    public static final String COOKIE = "QX_REMEMBER";
    private static final int DAYS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();

    private RememberService() { }

    public static Optional<String> issue(long userId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        try (Connection con = Db.connection()) {
            RememberRepository.insert(con, userId, hash(raw),
                Timestamp.from(Instant.now().plus(DAYS, ChronoUnit.DAYS)));
            return Optional.of(raw);
        } catch (SQLException error) {
            return Optional.empty();
        }
    }

    public static Optional<Long> validate(String raw) {
        if (raw == null || raw.length() < 32 || raw.length() > 128) return Optional.empty();
        try (Connection con = Db.connection()) {
            RememberRepository.Token token = RememberRepository.findValid(con, hash(raw));
            if (token == null) return Optional.empty();
            RememberRepository.touch(con, token.id());
            return Optional.of(token.userId());
        } catch (SQLException error) {
            return Optional.empty();
        }
    }

    public static void revoke(String raw) {
        if (raw == null || raw.isBlank()) return;
        try (Connection con = Db.connection()) {
            RememberRepository.revoke(con, hash(raw));
        } catch (SQLException ignored) {
        }
    }

    public static void revokeAll(long userId) {
        try (Connection con = Db.connection()) {
            RememberRepository.revokeAll(con, userId);
        } catch (SQLException ignored) {
        }
    }

    private static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }
}
