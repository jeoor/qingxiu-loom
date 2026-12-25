package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/** JDBC persistence for the public gallery, likes and comments. */
public final class CommunityRepository {
    private CommunityRepository() { }

    public record GalleryRow(long id, String title, String description, String designJson,
                             Timestamp publishedAt, Timestamp updatedAt, String displayName,
                             String avatarKey, String authorRole, int likeCount, int commentCount,
                             String latestComment, String latestCommentAuthor, boolean liked) { }

    public record Parent(long userId, long rootId, int depth) { }

    public record CommentOwnership(Long userId, String guestHash, boolean deleted) { }

    public record CommentRow(long id, Long parentId, long rootId, int depth, Long userId, String guestHash,
                             boolean deleted, String body, Timestamp createdAt, String displayName,
                             String avatarKey, String authorRole) { }

    public record CommentView(long id, String body, String author, String avatarKey, String authorRole,
                              Long parentId, String parentBody, long rootId, int depth,
                              String parentAuthor, Timestamp createdAt) { }

    public record AgentSearchRow(long id, String title, String displayName, String authorRole,
                                 String description, Timestamp publishedAt, int likeCount,
                                 int commentCount, int beforeCount) { }

    public record AgentCommentRow(long id, Long parentId, String body, Timestamp createdAt,
                                  String displayName, String authorRole, Long userId) { }

    public record Actor(String name, String role) { }

    public static int countPublic(Connection con) throws SQLException {
        String sql = "SELECT COUNT(*) FROM design_work w WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    public static List<GalleryRow> galleryItems(Connection con, long viewerId, String guestHash,
                                                int limit, int offset) throws SQLException {
        String sql = "SELECT w.id,w.title,w.description,w.design_json,w.published_at,w.updated_at,u.display_name,u.avatar_key,"
            + "(SELECT COUNT(*) FROM work_like l WHERE l.work_id=w.id) AS like_count,"
            + "(SELECT COUNT(*) FROM work_comment c WHERE c.work_id=w.id AND c.deleted_at IS NULL) AS comment_count,"
            + "(SELECT c.body FROM work_comment c WHERE c.work_id=w.id AND c.deleted_at IS NULL ORDER BY c.created_at DESC,c.id DESC LIMIT 1) AS latest_comment,"
            + "(SELECT COALESCE(u2.display_name,c.guest_name,'游客') FROM work_comment c LEFT JOIN app_user u2 ON u2.id=c.user_id WHERE c.work_id=w.id AND c.deleted_at IS NULL ORDER BY c.created_at DESC,c.id DESC LIMIT 1) AS latest_comment_author,"
            + "EXISTS(SELECT 1 FROM work_like l2 WHERE l2.work_id=w.id AND ((l2.user_id IS NOT NULL AND l2.user_id=?) OR (l2.guest_hash IS NOT NULL AND l2.guest_hash=?))) AS liked "
            + ",u.role AS author_role FROM design_work w JOIN app_user u ON u.id=w.owner_id "
            + "WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL "
            + "ORDER BY w.published_at DESC,w.id DESC LIMIT ? OFFSET ?";
        List<GalleryRow> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, viewerId);
            ps.setString(2, guestHash == null ? "" : guestHash);
            ps.setInt(3, limit);
            ps.setInt(4, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new GalleryRow(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getString("description") == null ? "" : rs.getString("description"),
                        rs.getString("design_json"),
                        rs.getTimestamp("published_at"),
                        rs.getTimestamp("updated_at"),
                        rs.getString("display_name"),
                        rs.getString("avatar_key") == null ? "" : rs.getString("avatar_key"),
                        rs.getString("author_role"),
                        rs.getInt("like_count"),
                        rs.getInt("comment_count"),
                        rs.getString("latest_comment") == null ? "" : rs.getString("latest_comment"),
                        rs.getString("latest_comment_author") == null ? "" : rs.getString("latest_comment_author"),
                        rs.getBoolean("liked")));
                }
            }
        }
        return rows;
    }

    public static Timestamp findPublishedAt(Connection con, long workId) throws SQLException {
        String sql = "SELECT published_at FROM design_work WHERE id=? AND visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getTimestamp(1) : null; }
        }
    }

    public static int countAfterPublished(Connection con, long workId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM design_work w JOIN design_work target ON target.id=? "
            + "WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL "
            + "AND (w.published_at>target.published_at OR (w.published_at=target.published_at AND w.id>target.id))";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    public static boolean isPublic(Connection con, long workId) throws SQLException {
        String sql = "SELECT 1 FROM design_work WHERE id=? AND visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    public static int unlike(Connection con, long workId, Long userId, String guestHash) throws SQLException {
        String sql = userId != null
            ? "DELETE FROM work_like WHERE work_id=? AND user_id=?"
            : "DELETE FROM work_like WHERE work_id=? AND guest_hash=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            if (userId != null) ps.setLong(2, userId); else ps.setString(2, guestHash);
            return ps.executeUpdate();
        }
    }

    public static void insertLike(Connection con, long workId, Long userId, String guestHash) throws SQLException {
        String sql = userId != null
            ? "INSERT INTO work_like(work_id,user_id) VALUES(?,?)"
            : "INSERT INTO work_like(work_id,guest_hash) VALUES(?,?)";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            if (userId != null) ps.setLong(2, userId); else ps.setString(2, guestHash);
            ps.executeUpdate();
        }
    }

    public static int likeCount(Connection con, long workId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM work_like WHERE work_id=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    public static long ownerId(Connection con, long workId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("SELECT owner_id FROM design_work WHERE id=?")) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getLong(1) : 0; }
        }
    }

    public static Actor actor(Connection con, Long userId) throws SQLException {
        if (userId == null) return new Actor("游客", "GUEST");
        try (PreparedStatement ps = con.prepareStatement("SELECT display_name,role FROM app_user WHERE id=? LIMIT 1")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return new Actor(rs.getString("display_name"), rs.getString("role"));
            }
        }
        return new Actor("用户", "USER");
    }

    public static Parent findParent(Connection con, long parentId, long workId) throws SQLException {
        String sql = "SELECT user_id,root_id,depth FROM work_comment WHERE id=? AND work_id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, parentId);
            ps.setLong(2, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                long userValue = rs.getLong("user_id");
                Long userId = rs.wasNull() ? null : userValue;
                return new Parent(userId, rs.getLong("root_id"), rs.getInt("depth"));
            }
        }
    }

    public static long insertComment(Connection con, long workId, Long parentId, long rootId, int depth,
                                     Long userId, String guestHash, String body) throws SQLException {
        String sql = "INSERT INTO work_comment(work_id,parent_id,root_id,depth,user_id,guest_name,guest_hash,body) VALUES(?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = con.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, workId);
            if (parentId == null) ps.setNull(2, Types.BIGINT); else ps.setLong(2, parentId);
            if (rootId > 0) ps.setLong(3, rootId); else ps.setNull(3, Types.BIGINT);
            ps.setInt(4, depth);
            if (userId == null) ps.setNull(5, Types.BIGINT); else ps.setLong(5, userId);
            ps.setString(6, "游客");
            ps.setString(7, guestHash);
            ps.setString(8, body);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0;
            }
        }
    }

    public static void setRootId(Connection con, long commentId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("UPDATE work_comment SET root_id=id WHERE id=?")) {
            ps.setLong(1, commentId);
            ps.executeUpdate();
        }
    }

    public static CommentView commentById(Connection con, long commentId) throws SQLException {
        String sql = "SELECT c.id,c.parent_id,c.root_id,c.depth,c.body,c.created_at,COALESCE(u.display_name,c.guest_name,'游客') AS display_name,u.avatar_key,u.role AS author_role,"
            + "pc.body AS parent_body,"
            + "CASE WHEN c.parent_id IS NULL THEN NULL ELSE COALESCE(pu.display_name,pc.guest_name,'游客') END AS parent_author "
            + "FROM work_comment c LEFT JOIN app_user u ON u.id=c.user_id "
            + "LEFT JOIN work_comment pc ON pc.id=c.parent_id LEFT JOIN app_user pu ON pu.id=pc.user_id WHERE c.id=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, commentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                long parentValue = rs.getLong("parent_id");
                Long parentId = rs.wasNull() ? null : parentValue;
                return new CommentView(
                    rs.getLong("id"),
                    rs.getString("body"),
                    rs.getString("display_name"),
                    rs.getString("avatar_key") == null ? "" : rs.getString("avatar_key"),
                    rs.getString("author_role") == null ? "GUEST" : rs.getString("author_role"),
                    parentId,
                    rs.getString("parent_body") == null ? "" : rs.getString("parent_body"),
                    rs.getLong("root_id"),
                    rs.getInt("depth"),
                    rs.getString("parent_author") == null ? "" : rs.getString("parent_author"),
                    rs.getTimestamp("created_at"));
            }
        }
    }

    public static CommentOwnership lockComment(Connection con, long commentId, long workId) throws SQLException {
        String sql = "SELECT user_id,guest_hash,deleted_at FROM work_comment WHERE id=? AND work_id=? FOR UPDATE";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, commentId);
            ps.setLong(2, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                long userValue = rs.getLong("user_id");
                Long userId = rs.wasNull() ? null : userValue;
                return new CommentOwnership(userId, rs.getString("guest_hash"), rs.getTimestamp("deleted_at") != null);
            }
        }
    }

    public static int softDeleteComment(Connection con, long commentId, long workId) throws SQLException {
        String sql = "UPDATE work_comment SET deleted_at=NOW(3) WHERE id=? AND work_id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, commentId);
            ps.setLong(2, workId);
            return ps.executeUpdate();
        }
    }

    public static int commentCount(Connection con, long workId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM work_comment WHERE work_id=? AND deleted_at IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    public static List<CommentRow> listComments(Connection con, long workId) throws SQLException {
        String sql = "SELECT c.id,c.parent_id,c.root_id,c.depth,c.user_id,c.guest_hash,c.deleted_at,c.body,c.created_at,"
            + "COALESCE(u.display_name,c.guest_name,'游客') AS display_name,u.avatar_key,u.role AS author_role "
            + "FROM work_comment c LEFT JOIN app_user u ON u.id=c.user_id "
            + "WHERE c.work_id=? ORDER BY c.created_at ASC,c.id ASC LIMIT 500";
        List<CommentRow> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long parentValue = rs.getLong("parent_id");
                    Long parentId = rs.wasNull() ? null : parentValue;
                    long userValue = rs.getLong("user_id");
                    Long userId = rs.wasNull() ? null : userValue;
                    rows.add(new CommentRow(
                        rs.getLong("id"),
                        parentId,
                        rs.getLong("root_id"),
                        rs.getInt("depth"),
                        userId,
                        rs.getString("guest_hash"),
                        rs.getTimestamp("deleted_at") != null,
                        rs.getString("body"),
                        rs.getTimestamp("created_at"),
                        rs.getString("display_name"),
                        rs.getString("avatar_key") == null ? "" : rs.getString("avatar_key"),
                        rs.getString("author_role") == null ? "GUEST" : rs.getString("author_role")));
                }
            }
        }
        return rows;
    }

    public static List<AgentSearchRow> searchPublic(Connection con, String query, int limit) throws SQLException {
        String sql = "SELECT w.id,w.title,w.description,w.published_at,u.display_name,u.role AS author_role,"
            + "(SELECT COUNT(*) FROM work_like l WHERE l.work_id=w.id) AS like_count,"
            + "(SELECT COUNT(*) FROM work_comment c WHERE c.work_id=w.id AND c.deleted_at IS NULL) AS comment_count,"
            + "(SELECT COUNT(*) FROM design_work w2 WHERE w2.visibility='PUBLIC' AND w2.published_at IS NOT NULL AND w2.deleted_at IS NULL "
            + "AND (w2.published_at>w.published_at OR (w2.published_at=w.published_at AND w2.id>w.id))) AS before_count "
            + "FROM design_work w JOIN app_user u ON u.id=w.owner_id "
            + "WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL "
            + "AND (?='' OR w.title LIKE ? OR u.display_name LIKE ? OR w.description LIKE ?) "
            + "ORDER BY w.published_at DESC,w.id DESC LIMIT ?";
        String like = "%" + query + "%";
        List<AgentSearchRow> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, query);
            ps.setString(2, like);
            ps.setString(3, like);
            ps.setString(4, like);
            ps.setInt(5, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new AgentSearchRow(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getString("display_name"),
                        rs.getString("author_role") == null ? "USER" : rs.getString("author_role"),
                        rs.getString("description") == null ? "" : rs.getString("description"),
                        rs.getTimestamp("published_at"),
                        rs.getInt("like_count"),
                        rs.getInt("comment_count"),
                        rs.getInt("before_count")));
                }
            }
        }
        return rows;
    }

    public static String publicWorkTitle(Connection con, long workId) throws SQLException {
        String sql = "SELECT title FROM design_work WHERE id=? AND visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        }
    }

    public static List<AgentCommentRow> agentComments(Connection con, long workId) throws SQLException {
        String sql = "SELECT c.id,c.parent_id,c.user_id,c.body,c.created_at,COALESCE(u.display_name,c.guest_name,'游客') AS display_name,"
            + "CASE WHEN c.user_id IS NULL THEN 'GUEST' ELSE COALESCE(u.role,'USER') END AS author_role "
            + "FROM work_comment c LEFT JOIN app_user u ON u.id=c.user_id "
            + "WHERE c.work_id=? AND c.deleted_at IS NULL ORDER BY c.created_at ASC,c.id ASC LIMIT 100";
        List<AgentCommentRow> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long parentValue = rs.getLong("parent_id");
                    Long parentId = rs.wasNull() ? null : parentValue;
                    long userValue = rs.getLong("user_id");
                    Long userId = rs.wasNull() ? null : userValue;
                    rows.add(new AgentCommentRow(
                        rs.getLong("id"),
                        parentId,
                        rs.getString("body"),
                        rs.getTimestamp("created_at"),
                        rs.getString("display_name"),
                        rs.getString("author_role") == null ? "GUEST" : rs.getString("author_role"),
                        userId));
                }
            }
        }
        return rows;
    }
}
