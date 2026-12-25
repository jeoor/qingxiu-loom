package cn.qingxiu.service;

import cn.qingxiu.repository.NotificationRepository;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** In-app notifications and per-user notification preferences. */
public final class NotificationService {
    /** Display order: the opt-in gallery alert first, then the default-on interaction alerts. */
    public static final List<String> TYPES = List.of("NEW_WORK", "COMMENT", "REPLY", "LIKE");
    private static final Map<String, Boolean> DEFAULTS = Map.of(
        "NEW_WORK", false,
        "COMMENT", true,
        "REPLY", true,
        "LIKE", true
    );

    private NotificationService() { }

    public static boolean knownType(String type) {
        return type != null && TYPES.contains(type);
    }

    public static boolean defaultEnabled(String type) {
        return Boolean.TRUE.equals(DEFAULTS.get(type));
    }

    /** Effective switches: defaults overlaid with the user's explicit rows, in display order. */
    private static Map<String, Boolean> effective(Connection con, long userId) throws SQLException {
        Map<String, Boolean> values = new LinkedHashMap<>();
        for (String type : TYPES) values.put(type, defaultEnabled(type));
        for (Map.Entry<String, Boolean> entry : NotificationRepository.preferences(con, userId).entrySet()) {
            if (knownType(entry.getKey())) values.put(entry.getKey(), entry.getValue());
        }
        return values;
    }

    /** Reads one recipient switch before inserting anything; absent rows fall back to defaults. */
    private static boolean enabled(Connection con, long userId, String type) throws SQLException {
        if (!knownType(type)) return false;
        Boolean explicit = NotificationRepository.preferenceEnabled(con, userId, type);
        return explicit != null ? explicit : defaultEnabled(type);
    }

    /**
     * Creates a COMMENT/REPLY/LIKE notification when the recipient has not switched that type off.
     * Best effort: notification problems must never make a successful comment or like fail.
     */
    public static void notify(long userId, Long actorId, String actorName, String actorRole,
                              String type, long workId, Long commentId) {
        if (userId <= 0 || !knownType(type)) return;
        if (actorId != null && actorId == userId) return;
        try (Connection con = Db.connection()) {
            if (!enabled(con, userId, type)) return;
            NotificationRepository.insert(con, userId, actorId,
                actorName == null ? "游客" : actorName,
                actorRole == null ? "GUEST" : actorRole,
                type, workId, commentId);
        } catch (SQLException ignored) {
            // Notification must never make a successful comment/like fail.
        }
    }

    /**
     * Alerts eligible users about a real PRIVATE -> PUBLIC publication transition. The caller
     * (WorkService.publish) detects the transition while holding the work row lock, so repeated
     * saves, withdrawals or publishes while already PUBLIC never reach this method.
     *
     * Recipients are active, non-guest accounts with NEW_WORK explicitly enabled and the work
     * author is excluded. Best effort: this method never throws, so publishing still succeeds
     * when the preference table or notification insert is unavailable.
     */
    public static int notifyNewWork(long workId, long actorId) {
        if (workId <= 0 || actorId <= 0) return 0;
        try (Connection con = Db.connection()) {
            NotificationRepository.WorkOwner work = NotificationRepository.findWorkOwner(con, workId);
            if (work == null || !"PUBLIC".equals(work.visibility()) || work.ownerId() != actorId) return 0;

            String actorName = "创作者";
            String actorRole = "USER";
            NotificationRepository.Actor actor = NotificationRepository.findActor(con, actorId);
            if (actor != null) {
                if (actor.displayName() != null && !actor.displayName().isBlank()) actorName = actor.displayName();
                if (actor.role() != null && !actor.role().isBlank()) actorRole = actor.role();
            }

            List<Long> recipients = NotificationRepository.newWorkRecipients(con, actorId);
            if (recipients.isEmpty()) return 0;

            con.setAutoCommit(false);
            try {
                NotificationRepository.insertNewWorkBatch(con, recipients, actorId, actorName, actorRole, workId);
                con.commit();
                return recipients.size();
            } catch (SQLException error) {
                try { con.rollback(); } catch (SQLException ignored) { }
                return 0;
            } finally {
                try { con.setAutoCommit(true); } catch (SQLException ignored) { }
            }
        } catch (SQLException ignored) {
            return 0;
        }
    }

    public static Map<String, Object> list(long userId, int limit) throws SQLException {
        List<Map<String, Object>> items = new ArrayList<>();
        int unread;
        try (Connection con = Db.connection()) {
            for (NotificationRepository.Item item : NotificationRepository.list(con, userId, limit)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", String.valueOf(item.id()));
                row.put("type", item.type());
                row.put("actorName", item.actorName());
                row.put("actorRole", item.actorRole());
                row.put("workId", String.valueOf(item.workId()));
                row.put("commentId", item.commentId() == null ? "" : String.valueOf(item.commentId()));
                row.put("workTitle", item.workTitle());
                row.put("read", item.read());
                Timestamp createdAt = item.createdAt();
                row.put("createdAt", createdAt == null ? "" : Instant.ofEpochMilli(createdAt.getTime()).toString());
                items.add(row);
            }
            unread = NotificationRepository.countUnread(con, userId);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("unread", unread);
        return result;
    }

    public static void markAllRead(long userId) throws SQLException {
        try (Connection con = Db.connection()) {
            NotificationRepository.markAllRead(con, userId);
        }
    }

    /** Returns the four switches plus their defaults and canonical type order. */
    public static Map<String, Object> preferences(long userId) throws SQLException {
        try (Connection con = Db.connection()) {
            return state(con, userId);
        }
    }

    /**
     * Saves the supplied switches (partial updates are merged over current values) for the
     * calling user only. Null/unknown values are rejected so SQL only sees typed booleans.
     */
    public static Map<String, Object> savePreferences(long userId, Map<String, Boolean> changes) throws SQLException {
        if (changes == null || changes.isEmpty()) throw new IllegalArgumentException("preferences_required");
        for (Map.Entry<String, Boolean> entry : changes.entrySet()) {
            if (!knownType(entry.getKey()) || entry.getValue() == null) throw new IllegalArgumentException("invalid_preference");
        }
        try (Connection con = Db.connection()) {
            con.setAutoCommit(false);
            try {
                NotificationRepository.upsertPreferences(con, userId, changes);
                con.commit();
            } catch (SQLException error) {
                try { con.rollback(); } catch (SQLException ignored) { }
                throw error;
            } finally {
                try { con.setAutoCommit(true); } catch (SQLException ignored) { }
            }
            return state(con, userId);
        }
    }

    private static Map<String, Object> state(Connection con, long userId) throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Boolean> defaults = new LinkedHashMap<>();
        for (String type : TYPES) defaults.put(type, defaultEnabled(type));
        result.put("types", new ArrayList<>(TYPES));
        result.put("preferences", effective(con, userId));
        result.put("defaults", defaults);
        return result;
    }
}
