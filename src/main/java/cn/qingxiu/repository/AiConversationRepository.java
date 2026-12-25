package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/** JDBC persistence for encrypted AI conversation history and rolling summaries. */
public final class AiConversationRepository {
    private AiConversationRepository() { }

    public record ConversationRow(long id, long userId, String title, String summary, long summarizedUntil,
                                  Timestamp createdAt, Timestamp updatedAt) { }

    public record MessageRow(long id, String role, String content, String image, Timestamp createdAt) { }

    public static long insertConversation(Connection con, long userId, String title) throws SQLException {
        String sql = "INSERT INTO ai_conversation(user_id,title) VALUES(?,?)";
        try (PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setString(2, title);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0;
            }
        }
    }

    public static List<ConversationRow> listConversations(Connection con, long userId, int limit) throws SQLException {
        String sql = "SELECT id,user_id,title,COALESCE(rolling_summary,'') AS rolling_summary,summarized_until,created_at,updated_at "
            + "FROM ai_conversation WHERE user_id=? ORDER BY updated_at DESC,id DESC LIMIT ?";
        List<ConversationRow> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) rows.add(conversation(rs));
            }
        }
        return rows;
    }

    public static ConversationRow findOwned(Connection con, long conversationId, long userId) throws SQLException {
        String sql = "SELECT id,user_id,title,COALESCE(rolling_summary,'') AS rolling_summary,summarized_until,created_at,updated_at "
            + "FROM ai_conversation WHERE id=? AND user_id=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, conversationId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? conversation(rs) : null; }
        }
    }

    public static List<MessageRow> messages(Connection con, long conversationId, int limit) throws SQLException {
        String sql = "SELECT id,role,content,image,created_at FROM ai_message WHERE conversation_id=? ORDER BY id ASC LIMIT ?";
        return messageRows(con, sql, conversationId, -1L, limit);
    }

    public static void insertMessage(Connection con, long conversationId, String role, String content,
                                     String image) throws SQLException {
        String sql = "INSERT INTO ai_message(conversation_id,role,content,image) VALUES(?,?,?,?)";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, conversationId);
            ps.setString(2, role);
            ps.setString(3, content);
            if (image == null) ps.setNull(4, Types.VARCHAR); else ps.setString(4, image);
            ps.executeUpdate();
        }
    }

    public static void touchConversation(Connection con, long conversationId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
            "UPDATE ai_conversation SET updated_at=CURRENT_TIMESTAMP(3) WHERE id=?")) {
            ps.setLong(1, conversationId);
            ps.executeUpdate();
        }
    }

    public static List<MessageRow> recentAfter(Connection con, long conversationId, long until, int limit) throws SQLException {
        String sql = "SELECT id,role,content,image,created_at FROM ai_message WHERE conversation_id=? AND id>? ORDER BY id DESC LIMIT ?";
        return messageRows(con, sql, conversationId, until, limit);
    }

    public static List<MessageRow> pendingAfter(Connection con, long conversationId, long until, int limit) throws SQLException {
        String sql = "SELECT id,role,content,image,created_at FROM ai_message WHERE conversation_id=? AND id>? ORDER BY id ASC LIMIT ?";
        return messageRows(con, sql, conversationId, until, limit);
    }

    public static int updateTitle(Connection con, long conversationId, long userId, String oldTitle, String newTitle) throws SQLException {
        String sql = "UPDATE ai_conversation SET title=? WHERE id=? AND user_id=? AND title=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, newTitle);
            ps.setLong(2, conversationId);
            ps.setLong(3, userId);
            ps.setString(4, oldTitle);
            return ps.executeUpdate();
        }
    }

    public static int updateSummary(Connection con, long conversationId, long userId, String encryptedSummary, long until) throws SQLException {
        String sql = "UPDATE ai_conversation SET rolling_summary=?,summarized_until=GREATEST(summarized_until,?) WHERE id=? AND user_id=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, encryptedSummary);
            ps.setLong(2, until);
            ps.setLong(3, conversationId);
            ps.setLong(4, userId);
            return ps.executeUpdate();
        }
    }

    private static List<MessageRow> messageRows(Connection con, String sql, long conversationId, long afterId, int limit)
        throws SQLException {
        List<MessageRow> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, conversationId);
            if (afterId >= 0) {
                ps.setLong(2, afterId);
                ps.setInt(3, limit);
            } else {
                ps.setInt(2, limit);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new MessageRow(rs.getLong("id"), rs.getString("role"), rs.getString("content"),
                        rs.getString("image"), rs.getTimestamp("created_at")));
                }
            }
        }
        return rows;
    }

    private static ConversationRow conversation(ResultSet rs) throws SQLException {
        return new ConversationRow(rs.getLong("id"), rs.getLong("user_id"), rs.getString("title"),
            rs.getString("rolling_summary"), rs.getLong("summarized_until"),
            rs.getTimestamp("created_at"), rs.getTimestamp("updated_at"));
    }
}
