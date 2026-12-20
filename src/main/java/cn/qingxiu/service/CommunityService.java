package cn.qingxiu.service;

import com.google.gson.JsonParser;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Public gallery, likes and flat comments. Visibility is always checked server-side. */
public final class CommunityService {
    public static final class CommunityException extends Exception {
        private final int status;
        private final String code;
        public CommunityException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    private CommunityService() { }

    private static Connection connection() throws SQLException {
        return Db.connection();
    }

    public static Map<String, Object> gallery(long viewerId, String guestHash, int page, int size) throws CommunityException {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(24, size));
        int offset = (safePage - 1) * safeSize;
        String countSql = "SELECT COUNT(*) FROM design_work w WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL";
        String sql = "SELECT w.id,w.title,w.description,w.design_json,w.published_at,w.updated_at,u.display_name,u.avatar_key,"
            + "(SELECT COUNT(*) FROM work_like l WHERE l.work_id=w.id) AS like_count,"
            + "(SELECT COUNT(*) FROM work_comment c WHERE c.work_id=w.id AND c.deleted_at IS NULL) AS comment_count,"
            + "(SELECT c.body FROM work_comment c WHERE c.work_id=w.id AND c.deleted_at IS NULL ORDER BY c.created_at DESC,c.id DESC LIMIT 1) AS latest_comment,"
            + "(SELECT COALESCE(u2.display_name,c.guest_name,'游客') FROM work_comment c LEFT JOIN app_user u2 ON u2.id=c.user_id WHERE c.work_id=w.id AND c.deleted_at IS NULL ORDER BY c.created_at DESC,c.id DESC LIMIT 1) AS latest_comment_author,"
            + "EXISTS(SELECT 1 FROM work_like l2 WHERE l2.work_id=w.id AND ((l2.user_id IS NOT NULL AND l2.user_id=?) OR (l2.guest_hash IS NOT NULL AND l2.guest_hash=?))) AS liked "
            + ",u.role AS author_role FROM design_work w JOIN app_user u ON u.id=w.owner_id "
            + "WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL "
            + "ORDER BY w.published_at DESC,w.id DESC LIMIT ? OFFSET ?";
        try (Connection con = connection()) {
            int total;
            try (PreparedStatement ps = con.prepareStatement(countSql); ResultSet rs = ps.executeQuery()) {
                rs.next();
                total = rs.getInt(1);
            }
            List<Map<String, Object>> items = new ArrayList<>();
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setLong(1, viewerId);
                ps.setString(2, guestHash == null ? "" : guestHash);
                ps.setInt(3, safeSize);
                ps.setInt(4, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("id", String.valueOf(rs.getLong("id")));
                        row.put("title", rs.getString("title"));
                        row.put("description", rs.getString("description") == null ? "" : rs.getString("description"));
                        row.put("design", JsonParser.parseString(rs.getString("design_json")));
                        row.put("publishedAt", instant(rs.getTimestamp("published_at")));
                        row.put("updatedAt", instant(rs.getTimestamp("updated_at")));
                        row.put("author", rs.getString("display_name"));
                        row.put("avatarKey", rs.getString("avatar_key") == null ? "" : rs.getString("avatar_key"));
                        row.put("authorRole", rs.getString("author_role"));
                        row.put("likeCount", rs.getInt("like_count"));
                        row.put("commentCount", rs.getInt("comment_count"));
                        row.put("latestComment", rs.getString("latest_comment") == null ? "" : rs.getString("latest_comment"));
                        row.put("latestCommentAuthor", rs.getString("latest_comment_author") == null ? "" : rs.getString("latest_comment_author"));
                        row.put("liked", rs.getBoolean("liked"));
                        items.add(row);
                    }
                }
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("items", items);
            result.put("page", safePage);
            result.put("pageSize", safeSize);
            result.put("total", total);
            result.put("pages", Math.max(1, (total + safeSize - 1) / safeSize));
            return result;
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "共创展厅暂不可用");
        }
    }

    /** Page containing a public work in the gallery's published-at order, or 0 when it is not public. */
    public static int pageForWork(long workId, int size) throws CommunityException {
        int safeSize = Math.max(1, Math.min(24, size));
        try (Connection con = connection()) {
            try (PreparedStatement target = con.prepareStatement(
                "SELECT published_at FROM design_work WHERE id=? AND visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL")) {
                target.setLong(1, workId);
                try (ResultSet rs = target.executeQuery()) {
                    if (!rs.next()) return 0;
                }
            }
            String sql = "SELECT COUNT(*) FROM design_work w JOIN design_work target ON target.id=? "
                + "WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL "
                + "AND (w.published_at>target.published_at OR (w.published_at=target.published_at AND w.id>target.id))";
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setLong(1, workId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return 0;
                    return rs.getInt(1) / safeSize + 1;
                }
            }
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "共创展厅暂不可用");
        }
    }

    public static Map<String, Object> toggleLike(Long userId, String guestHash, long workId) throws CommunityException {
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                requirePublic(con, workId);
                if (userId == null && (guestHash == null || guestHash.isBlank())) {
                    throw new CommunityException(400, "GUEST_ID_REQUIRED", "无法识别游客设备");
                }
                int deleted;
                if (userId != null) {
                    try (PreparedStatement ps = con.prepareStatement("DELETE FROM work_like WHERE work_id=? AND user_id=?")) {
                        ps.setLong(1, workId);
                        ps.setLong(2, userId);
                        deleted = ps.executeUpdate();
                    }
                } else {
                    try (PreparedStatement ps = con.prepareStatement("DELETE FROM work_like WHERE work_id=? AND guest_hash=?")) {
                        ps.setLong(1, workId);
                        ps.setString(2, guestHash);
                        deleted = ps.executeUpdate();
                    }
                }
                boolean liked;
                if (deleted == 0) {
                    String insert = userId != null
                        ? "INSERT INTO work_like(work_id,user_id) VALUES(?,?)"
                        : "INSERT INTO work_like(work_id,guest_hash) VALUES(?,?)";
                    try (PreparedStatement ps = con.prepareStatement(insert)) {
                        ps.setLong(1, workId);
                        if (userId != null) ps.setLong(2, userId); else ps.setString(2, guestHash);
                        ps.executeUpdate();
                    } catch (SQLException duplicate) {
                        con.rollback();
                        throw new CommunityException(409, "ALREADY_LIKED", "已经点过赞");
                    }
                    liked = true;
                } else {
                    liked = false;
                }
                int count;
                try (PreparedStatement ps = con.prepareStatement("SELECT COUNT(*) FROM work_like WHERE work_id=?")) {
                    ps.setLong(1, workId);
                    try (ResultSet rs = ps.executeQuery()) { rs.next(); count = rs.getInt(1); }
                }
                con.commit();
                if (liked) {
                    long ownerId = owner(con, workId);
                    Actor actor = actor(con, userId);
                    NotificationService.notify(ownerId, userId, actor.name(), actor.role(), "LIKE", workId, null);
                }
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("liked", liked);
                result.put("likeCount", count);
                return result;
            } catch (CommunityException | SQLException error) {
                con.rollback();
                throw error instanceof CommunityException ? (CommunityException) error : new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "点赞失败");
            } finally {
                con.setAutoCommit(true);
            }
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "点赞失败");
        }
    }

    public static Map<String, Object> addComment(Long userId, String guestHash, long workId, Long parentId, String body) throws CommunityException {
        String text = body == null ? "" : body.strip();
        if (text.isBlank()) throw new CommunityException(400, "COMMENT_EMPTY", "写一句评论再发表");
        if (text.length() > 500) throw new CommunityException(400, "COMMENT_TOO_LONG", "评论最多 500 字");
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                requirePublic(con, workId);
                long id;
                long rootId = 0;
                int depth = 0;
                Long parentUserId = null;
                if (parentId != null) {
                    try (PreparedStatement parent = con.prepareStatement(
                        "SELECT user_id,root_id,depth FROM work_comment WHERE id=? AND work_id=? AND deleted_at IS NULL")) {
                        parent.setLong(1, parentId);
                        parent.setLong(2, workId);
                        try (ResultSet parentRs = parent.executeQuery()) {
                            if (!parentRs.next()) throw new CommunityException(400, "PARENT_NOT_FOUND", "回复的评论不存在");
                            long value = parentRs.getLong("user_id");
                            if (!parentRs.wasNull()) parentUserId = value;
                            long parentRoot = parentRs.getLong("root_id");
                            rootId = parentRoot > 0 ? parentRoot : parentId;
                            depth = parentRs.getInt("depth") + 1;
                            if (depth > 12) throw new CommunityException(400, "THREAD_TOO_DEEP", "讨论层级过深，请直接回复主评论");
                        }
                    }
                }
                try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO work_comment(work_id,parent_id,root_id,depth,user_id,guest_name,guest_hash,body) VALUES(?,?,?,?,?,?,?,?)",
                    PreparedStatement.RETURN_GENERATED_KEYS)) {
                    ps.setLong(1, workId);
                    if (parentId == null) ps.setNull(2, java.sql.Types.BIGINT); else ps.setLong(2, parentId);
                    if (rootId > 0) ps.setLong(3, rootId); else ps.setNull(3, java.sql.Types.BIGINT);
                    ps.setInt(4, depth);
                    if (userId == null) ps.setNull(5, java.sql.Types.BIGINT); else ps.setLong(5, userId);
                    ps.setString(6, "游客");
                    ps.setString(7, guestHash);
                    ps.setString(8, text);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new CommunityException(500, "COMMENT_FAILED", "评论发表失败");
                        id = keys.getLong(1);
                    }
                }
                if (parentId == null) {
                    try (PreparedStatement ps = con.prepareStatement("UPDATE work_comment SET root_id=id WHERE id=?")) {
                        ps.setLong(1, id);
                        ps.executeUpdate();
                    }
                }
                long ownerId = owner(con, workId);
                Actor actor = actor(con, userId);
                Map<String, Object> result = commentById(con, id);
                con.commit();
                NotificationService.notify(ownerId, userId, actor.name(), actor.role(), "COMMENT", workId, id);
                if (parentId != null && parentUserId != null) {
                    NotificationService.notify(parentUserId, userId, actor.name(), actor.role(), "REPLY", workId, id);
                }
                return result;
            } catch (CommunityException | SQLException error) {
                con.rollback();
                throw error instanceof CommunityException ? (CommunityException) error
                    : new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "评论暂不可用");
            } finally {
                con.setAutoCommit(true);
            }
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "评论暂不可用");
        }
    }

    /**
     * Soft-deletes one comment owned by the current user or guest device. Only the comment's own
     * author may delete it; already deleted / foreign-work / missing comments are 404 COMMENT_NOT_FOUND.
     */
    public static Map<String, Object> deleteComment(Long userId, String guestHash, long workId, long commentId) throws CommunityException {
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                Long authorUserId = null;
                String authorGuestHash = null;
                try (PreparedStatement ps = con.prepareStatement("SELECT user_id,guest_hash,deleted_at FROM work_comment WHERE id=? AND work_id=? FOR UPDATE")) {
                    ps.setLong(1, commentId);
                    ps.setLong(2, workId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next() || rs.getTimestamp("deleted_at") != null) {
                            throw new CommunityException(404, "COMMENT_NOT_FOUND", "评论不存在或已删除");
                        }
                        long rawUserId = rs.getLong("user_id");
                        if (!rs.wasNull()) authorUserId = rawUserId;
                        authorGuestHash = rs.getString("guest_hash");
                    }
                }
                boolean allowed;
                if (userId != null) {
                    allowed = authorUserId != null && authorUserId.equals(userId);
                } else {
                    allowed = authorUserId == null && guestHash != null && !guestHash.isBlank()
                        && guestHash.equals(authorGuestHash);
                }
                if (!allowed) throw new CommunityException(403, "COMMENT_FORBIDDEN", "只能删除自己的评论");
                try (PreparedStatement ps = con.prepareStatement("UPDATE work_comment SET deleted_at=NOW(3) WHERE id=? AND work_id=? AND deleted_at IS NULL")) {
                    ps.setLong(1, commentId);
                    ps.setLong(2, workId);
                    if (ps.executeUpdate() != 1) throw new CommunityException(404, "COMMENT_NOT_FOUND", "评论不存在或已删除");
                }
                int count;
                try (PreparedStatement ps = con.prepareStatement("SELECT COUNT(*) FROM work_comment WHERE work_id=? AND deleted_at IS NULL")) {
                    ps.setLong(1, workId);
                    try (ResultSet rs = ps.executeQuery()) { rs.next(); count = rs.getInt(1); }
                }
                con.commit();
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("deleted", true);
                result.put("commentId", String.valueOf(commentId));
                result.put("commentCount", count);
                return result;
            } catch (CommunityException | SQLException error) {
                con.rollback();
                throw error instanceof CommunityException ? (CommunityException) error
                    : new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "删除评论失败");
            } finally {
                con.setAutoCommit(true);
            }
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "删除评论失败");
        }
    }

    /**
     * Comment list for the browser: live comments plus soft-deleted ancestors that still have a
     * live descendant (placeholders keep threads intact and never expose deleted text).
     * Returns {items, count} where count only counts live (non-deleted) comments.
     */
    public static Map<String, Object> comments(long workId, Long viewerUserId, String viewerGuestHash) throws CommunityException {
        String sql = "SELECT c.id,c.parent_id,c.root_id,c.depth,c.user_id,c.guest_hash,c.deleted_at,c.body,c.created_at,"
            + "COALESCE(u.display_name,c.guest_name,'游客') AS display_name,u.avatar_key,u.role AS author_role "
            + "FROM work_comment c LEFT JOIN app_user u ON u.id=c.user_id "
            + "WHERE c.work_id=? ORDER BY c.created_at ASC,c.id ASC LIMIT 500";
        String countSql = "SELECT COUNT(*) FROM work_comment WHERE work_id=? AND deleted_at IS NULL";
        try (Connection con = connection()) {
            requirePublic(con, workId);
            List<CommentRow> rows = new ArrayList<>();
            Map<Long, CommentRow> byId = new LinkedHashMap<>();
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setLong(1, workId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long id = rs.getLong("id");
                        long parentRaw = rs.getLong("parent_id");
                        Long parentId = rs.wasNull() ? null : parentRaw;
                        long userRaw = rs.getLong("user_id");
                        Long userId = rs.wasNull() ? null : userRaw;
                        CommentRow row = new CommentRow(id, parentId, rs.getLong("root_id"), rs.getInt("depth"), userId,
                            rs.getString("guest_hash"), rs.getTimestamp("deleted_at") != null,
                            rs.getString("body"), instant(rs.getTimestamp("created_at")),
                            rs.getString("display_name"), rs.getString("avatar_key") == null ? "" : rs.getString("avatar_key"),
                            rs.getString("author_role") == null ? "GUEST" : rs.getString("author_role"));
                        rows.add(row);
                        byId.put(id, row);
                    }
                }
            }
            Set<Long> keepDeleted = new LinkedHashSet<>();
            for (CommentRow row : rows) {
                if (row.deleted()) continue;
                Set<Long> seen = new HashSet<>();
                Long parent = row.parentId();
                while (parent != null && seen.add(parent)) {
                    CommentRow parentRow = byId.get(parent);
                    if (parentRow == null) break;
                    if (parentRow.deleted()) keepDeleted.add(parentRow.id());
                    parent = parentRow.parentId();
                }
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (CommentRow row : rows) {
                if (row.deleted() && !keepDeleted.contains(row.id())) continue;
                CommentRow parentRow = row.parentId() == null ? null : byId.get(row.parentId());
                String parentAuthor = "";
                String parentBody = "";
                if (row.parentId() != null) {
                    if (parentRow == null || parentRow.deleted()) {
                        parentAuthor = "已删除";
                        parentBody = "";
                    } else {
                        parentAuthor = parentRow.author();
                        parentBody = parentRow.body();
                    }
                }
                boolean placeholder = row.deleted();
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", String.valueOf(row.id()));
                item.put("body", placeholder ? "" : row.body());
                item.put("author", placeholder ? "已删除" : row.author());
                item.put("avatarKey", placeholder ? "" : row.avatarKey());
                item.put("authorRole", placeholder ? "" : row.authorRole());
                item.put("parentId", row.parentId() == null ? "" : String.valueOf(row.parentId()));
                item.put("parentBody", parentBody);
                item.put("rootId", String.valueOf(row.rootId()));
                item.put("depth", row.depth());
                item.put("parentAuthor", parentAuthor);
                item.put("createdAt", row.createdAt());
                item.put("deleted", placeholder);
                item.put("mine", !placeholder && isMine(row, viewerUserId, viewerGuestHash));
                items.add(item);
            }
            int count;
            try (PreparedStatement ps = con.prepareStatement(countSql)) {
                ps.setLong(1, workId);
                try (ResultSet rs = ps.executeQuery()) { rs.next(); count = rs.getInt(1); }
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("items", items);
            result.put("count", count);
            return result;
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "评论暂不可用");
        }
    }

    private record CommentRow(long id, Long parentId, long rootId, int depth, Long userId, String guestHash,
                              boolean deleted, String body, String createdAt, String author, String avatarKey,
                              String authorRole) { }

    private static boolean isMine(CommentRow row, Long viewerUserId, String viewerGuestHash) {
        if (row.userId() != null) return viewerUserId != null && row.userId().equals(viewerUserId);
        return viewerUserId == null && viewerGuestHash != null && !viewerGuestHash.isBlank()
            && viewerGuestHash.equals(row.guestHash());
    }
    /**
     * Read-only public gallery search for the internal AI tool. Only PUBLIC, published and
     * non-deleted works are visible; page uses the gallery's 12-per-page ordering.
     */
    public static Map<String, Object> agentSearchPublicWorks(String rawQuery, int limit) throws CommunityException {
        String query = rawQuery == null ? "" : rawQuery.strip();
        int safeLimit = Math.max(1, Math.min(8, limit));
        String sql = "SELECT w.id,w.title,w.description,w.published_at,u.display_name,u.role AS author_role,"
            + "(SELECT COUNT(*) FROM work_like l WHERE l.work_id=w.id) AS like_count,"
            + "(SELECT COUNT(*) FROM work_comment c WHERE c.work_id=w.id AND c.deleted_at IS NULL) AS comment_count,"
            + "(SELECT COUNT(*) FROM design_work w2 WHERE w2.visibility='PUBLIC' AND w2.published_at IS NOT NULL AND w2.deleted_at IS NULL "
            + "AND (w2.published_at>w.published_at OR (w2.published_at=w.published_at AND w2.id>w.id))) AS before_count "
            + "FROM design_work w JOIN app_user u ON u.id=w.owner_id "
            + "WHERE w.visibility='PUBLIC' AND w.published_at IS NOT NULL AND w.deleted_at IS NULL "
            + "AND (?='' OR w.title LIKE ? OR u.display_name LIKE ? OR w.description LIKE ?) "
            + "ORDER BY w.published_at DESC,w.id DESC LIMIT ?";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            String like = "%" + query + "%";
            ps.setString(1, query);
            ps.setString(2, like);
            ps.setString(3, like);
            ps.setString(4, like);
            ps.setInt(5, safeLimit);
            List<Map<String, Object>> items = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("workId", String.valueOf(rs.getLong("id")));
                    row.put("title", rs.getString("title"));
                    row.put("author", rs.getString("display_name"));
                    row.put("authorRole", rs.getString("author_role") == null ? "USER" : rs.getString("author_role"));
                    row.put("description", rs.getString("description") == null ? "" : rs.getString("description"));
                    row.put("publishedAt", instant(rs.getTimestamp("published_at")));
                    row.put("likeCount", rs.getInt("like_count"));
                    row.put("commentCount", rs.getInt("comment_count"));
                    row.put("page", rs.getInt("before_count") / 12 + 1);
                    items.add(row);
                }
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("query", query);
            result.put("items", items);
            return result;
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "共创展厅暂不可用");
        }
    }

    /**
     * Read-only public comment list for the internal AI tool (≤100, oldest first, live comments only).
     * Missing, private and deleted works are indistinguishable to avoid leaking private works.
     * Each item carries mine=true only for the logged-in viewer's own comments; guests get mine=false.
     */
    public static Map<String, Object> agentComments(long workId, Long viewerUserId) throws CommunityException {
        String workSql = "SELECT title FROM design_work WHERE id=? AND visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL LIMIT 1";
        String commentSql = "SELECT c.id,c.parent_id,c.user_id,c.body,c.created_at,COALESCE(u.display_name,c.guest_name,'游客') AS display_name,"
            + "CASE WHEN c.user_id IS NULL THEN 'GUEST' ELSE COALESCE(u.role,'USER') END AS author_role "
            + "FROM work_comment c LEFT JOIN app_user u ON u.id=c.user_id "
            + "WHERE c.work_id=? AND c.deleted_at IS NULL ORDER BY c.created_at ASC,c.id ASC LIMIT 100";
        try (Connection con = connection()) {
            String workTitle;
            try (PreparedStatement ps = con.prepareStatement(workSql)) {
                ps.setLong(1, workId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new CommunityException(404, "WORK_NOT_PUBLIC", "作品不存在或未发表");
                    workTitle = rs.getString("title");
                }
            }
            List<Map<String, Object>> items = new ArrayList<>();
            try (PreparedStatement ps = con.prepareStatement(commentSql)) {
                ps.setLong(1, workId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("commentId", String.valueOf(rs.getLong("id")));
                        long parentId = rs.getLong("parent_id");
                        if (rs.wasNull()) row.put("parentId", null); else row.put("parentId", String.valueOf(parentId));
                        row.put("author", rs.getString("display_name"));
                        row.put("authorRole", rs.getString("author_role") == null ? "GUEST" : rs.getString("author_role"));
                        row.put("body", rs.getString("body"));
                        row.put("createdAt", instant(rs.getTimestamp("created_at")));
                        long authorRaw = rs.getLong("user_id");
                        boolean authorMissing = rs.wasNull();
                        row.put("mine", viewerUserId != null && !authorMissing && viewerUserId.longValue() == authorRaw);
                        items.add(row);
                    }
                }
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("workId", String.valueOf(workId));
            result.put("workTitle", workTitle);
            result.put("count", items.size());
            result.put("items", items);
            return result;
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "共创展厅暂不可用");
        }
    }

    private static Map<String, Object> commentById(Connection con, long id) throws SQLException, CommunityException {
        String sql = "SELECT c.id,c.parent_id,c.root_id,c.depth,c.body,c.created_at,COALESCE(u.display_name,c.guest_name,'游客') AS display_name,u.avatar_key,u.role AS author_role,"
            + "pc.body AS parent_body,"
            + "CASE WHEN c.parent_id IS NULL THEN NULL ELSE COALESCE(pu.display_name,pc.guest_name,'游客') END AS parent_author "
            + "FROM work_comment c LEFT JOIN app_user u ON u.id=c.user_id "
            + "LEFT JOIN work_comment pc ON pc.id=c.parent_id LEFT JOIN app_user pu ON pu.id=pc.user_id WHERE c.id=?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new CommunityException(500, "COMMENT_FAILED", "评论发表失败");
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", String.valueOf(rs.getLong("id")));
                row.put("body", rs.getString("body"));
                row.put("author", rs.getString("display_name"));
                row.put("avatarKey", rs.getString("avatar_key") == null ? "" : rs.getString("avatar_key"));
                row.put("authorRole", rs.getString("author_role") == null ? "GUEST" : rs.getString("author_role"));
                long parentId = rs.getLong("parent_id");
                row.put("parentId", rs.wasNull() ? "" : String.valueOf(parentId));
                row.put("parentBody", rs.getString("parent_body") == null ? "" : rs.getString("parent_body"));
                row.put("rootId", String.valueOf(rs.getLong("root_id")));
                row.put("depth", rs.getInt("depth"));
                row.put("parentAuthor", rs.getString("parent_author") == null ? "" : rs.getString("parent_author"));
                row.put("createdAt", instant(rs.getTimestamp("created_at")));
                return row;
            }
        }
    }

    private record Actor(String name, String role) { }

    private static long owner(Connection con, long workId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("SELECT owner_id FROM design_work WHERE id=?")) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getLong(1) : 0; }
        }
    }

    private static Actor actor(Connection con, Long userId) throws SQLException {
        if (userId == null) return new Actor("游客", "GUEST");
        try (PreparedStatement ps = con.prepareStatement("SELECT display_name,role FROM app_user WHERE id=? LIMIT 1")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return new Actor(rs.getString("display_name"), rs.getString("role"));
            }
        }
        return new Actor("用户", "USER");
    }

    private static void requirePublic(Connection con, long workId) throws SQLException, CommunityException {
        try (PreparedStatement ps = con.prepareStatement(
            "SELECT 1 FROM design_work WHERE id=? AND visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL")) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new CommunityException(404, "WORK_NOT_PUBLIC", "作品不存在或未发表");
            }
        }
    }

    private static String instant(Timestamp timestamp) {
        return timestamp == null ? "" : Instant.ofEpochMilli(timestamp.getTime()).toString();
    }
}
