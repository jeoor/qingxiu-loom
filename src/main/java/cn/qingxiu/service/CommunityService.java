package cn.qingxiu.service;

import cn.qingxiu.repository.CommunityRepository;
import com.google.gson.JsonParser;

import java.sql.Connection;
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
        try (Connection con = connection()) {
            int total = CommunityRepository.countPublic(con);
            List<Map<String, Object>> items = new ArrayList<>();
            for (CommunityRepository.GalleryRow row : CommunityRepository.galleryItems(con, viewerId, guestHash, safeSize, offset)) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", String.valueOf(row.id()));
                item.put("title", row.title());
                item.put("description", row.description());
                item.put("design", JsonParser.parseString(row.designJson()));
                item.put("publishedAt", instant(row.publishedAt()));
                item.put("updatedAt", instant(row.updatedAt()));
                item.put("author", row.displayName());
                item.put("avatarKey", row.avatarKey());
                item.put("authorRole", row.authorRole());
                item.put("likeCount", row.likeCount());
                item.put("commentCount", row.commentCount());
                item.put("latestComment", row.latestComment());
                item.put("latestCommentAuthor", row.latestCommentAuthor());
                item.put("liked", row.liked());
                items.add(item);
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
            if (CommunityRepository.findPublishedAt(con, workId) == null) return 0;
            return CommunityRepository.countAfterPublished(con, workId) / safeSize + 1;
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "共创展厅暂不可用");
        }
    }

    public static Map<String, Object> toggleLike(Long userId, String guestHash, long workId) throws CommunityException {
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                if (!CommunityRepository.isPublic(con, workId)) {
                    throw new CommunityException(404, "WORK_NOT_PUBLIC", "作品不存在或未发表");
                }
                if (userId == null && (guestHash == null || guestHash.isBlank())) {
                    throw new CommunityException(400, "GUEST_ID_REQUIRED", "无法识别游客设备");
                }
                int deleted = CommunityRepository.unlike(con, workId, userId, guestHash);
                boolean liked;
                if (deleted == 0) {
                    try {
                        CommunityRepository.insertLike(con, workId, userId, guestHash);
                    } catch (SQLException duplicate) {
                        con.rollback();
                        throw new CommunityException(409, "ALREADY_LIKED", "已经点过赞");
                    }
                    liked = true;
                } else {
                    liked = false;
                }
                int count = CommunityRepository.likeCount(con, workId);
                con.commit();
                if (liked) {
                    long ownerId = CommunityRepository.ownerId(con, workId);
                    CommunityRepository.Actor actor = CommunityRepository.actor(con, userId);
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
                if (!CommunityRepository.isPublic(con, workId)) {
                    throw new CommunityException(404, "WORK_NOT_PUBLIC", "作品不存在或未发表");
                }
                long id;
                long rootId = 0;
                int depth = 0;
                Long parentUserId = null;
                if (parentId != null) {
                    CommunityRepository.Parent parent = CommunityRepository.findParent(con, parentId, workId);
                    if (parent == null) throw new CommunityException(400, "PARENT_NOT_FOUND", "回复的评论不存在");
                    parentUserId = parent.userId();
                    long parentRoot = parent.rootId();
                    rootId = parentRoot > 0 ? parentRoot : parentId;
                    depth = parent.depth() + 1;
                    if (depth > 12) throw new CommunityException(400, "THREAD_TOO_DEEP", "讨论层级过深，请直接回复主评论");
                }
                id = CommunityRepository.insertComment(con, workId, parentId, rootId, depth, userId, guestHash, text);
                if (id <= 0) throw new CommunityException(500, "COMMENT_FAILED", "评论发表失败");
                if (parentId == null) {
                    CommunityRepository.setRootId(con, id);
                }
                long ownerId = CommunityRepository.ownerId(con, workId);
                CommunityRepository.Actor actor = CommunityRepository.actor(con, userId);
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
                CommunityRepository.CommentOwnership ownership = CommunityRepository.lockComment(con, commentId, workId);
                if (ownership == null || ownership.deleted()) {
                    throw new CommunityException(404, "COMMENT_NOT_FOUND", "评论不存在或已删除");
                }
                Long authorUserId = ownership.userId();
                String authorGuestHash = ownership.guestHash();
                boolean allowed;
                if (userId != null) {
                    allowed = authorUserId != null && authorUserId.equals(userId);
                } else {
                    allowed = authorUserId == null && guestHash != null && !guestHash.isBlank()
                        && guestHash.equals(authorGuestHash);
                }
                if (!allowed) throw new CommunityException(403, "COMMENT_FORBIDDEN", "只能删除自己的评论");
                if (CommunityRepository.softDeleteComment(con, commentId, workId) != 1) {
                    throw new CommunityException(404, "COMMENT_NOT_FOUND", "评论不存在或已删除");
                }
                int count = CommunityRepository.commentCount(con, workId);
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
        try (Connection con = connection()) {
            if (!CommunityRepository.isPublic(con, workId)) {
                throw new CommunityException(404, "WORK_NOT_PUBLIC", "作品不存在或未发表");
            }
            List<CommunityRepository.CommentRow> rows = CommunityRepository.listComments(con, workId);
            Map<Long, CommunityRepository.CommentRow> byId = new LinkedHashMap<>();
            for (CommunityRepository.CommentRow row : rows) byId.put(row.id(), row);
            Set<Long> keepDeleted = new LinkedHashSet<>();
            for (CommunityRepository.CommentRow row : rows) {
                if (row.deleted()) continue;
                Set<Long> seen = new HashSet<>();
                Long parent = row.parentId();
                while (parent != null && seen.add(parent)) {
                    CommunityRepository.CommentRow parentRow = byId.get(parent);
                    if (parentRow == null) break;
                    if (parentRow.deleted()) keepDeleted.add(parentRow.id());
                    parent = parentRow.parentId();
                }
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (CommunityRepository.CommentRow row : rows) {
                if (row.deleted() && !keepDeleted.contains(row.id())) continue;
                CommunityRepository.CommentRow parentRow = row.parentId() == null ? null : byId.get(row.parentId());
                String parentAuthor = "";
                String parentBody = "";
                if (row.parentId() != null) {
                    if (parentRow == null || parentRow.deleted()) {
                        parentAuthor = "已删除";
                        parentBody = "";
                    } else {
                        parentAuthor = parentRow.displayName();
                        parentBody = parentRow.body();
                    }
                }
                boolean placeholder = row.deleted();
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", String.valueOf(row.id()));
                item.put("body", placeholder ? "" : row.body());
                item.put("author", placeholder ? "已删除" : row.displayName());
                item.put("avatarKey", placeholder ? "" : row.avatarKey());
                item.put("authorRole", placeholder ? "" : row.authorRole());
                item.put("parentId", row.parentId() == null ? "" : String.valueOf(row.parentId()));
                item.put("parentBody", parentBody);
                item.put("rootId", String.valueOf(row.rootId()));
                item.put("depth", row.depth());
                item.put("parentAuthor", parentAuthor);
                item.put("createdAt", instant(row.createdAt()));
                item.put("deleted", placeholder);
                item.put("mine", !placeholder && isMine(row, viewerUserId, viewerGuestHash));
                items.add(item);
            }
            int count = CommunityRepository.commentCount(con, workId);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("items", items);
            result.put("count", count);
            return result;
        } catch (SQLException error) {
            throw new CommunityException(503, "COMMUNITY_DB_UNAVAILABLE", "评论暂不可用");
        }
    }

    private static boolean isMine(CommunityRepository.CommentRow row, Long viewerUserId, String viewerGuestHash) {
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
        try (Connection con = connection()) {
            List<Map<String, Object>> items = new ArrayList<>();
            for (CommunityRepository.AgentSearchRow row : CommunityRepository.searchPublic(con, query, safeLimit)) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("workId", String.valueOf(row.id()));
                item.put("title", row.title());
                item.put("author", row.displayName());
                item.put("authorRole", row.authorRole());
                item.put("description", row.description());
                item.put("publishedAt", instant(row.publishedAt()));
                item.put("likeCount", row.likeCount());
                item.put("commentCount", row.commentCount());
                item.put("page", row.beforeCount() / 12 + 1);
                items.add(item);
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
        try (Connection con = connection()) {
            String workTitle = CommunityRepository.publicWorkTitle(con, workId);
            if (workTitle == null) throw new CommunityException(404, "WORK_NOT_PUBLIC", "作品不存在或未发表");
            List<Map<String, Object>> items = new ArrayList<>();
            for (CommunityRepository.AgentCommentRow comment : CommunityRepository.agentComments(con, workId)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("commentId", String.valueOf(comment.id()));
                row.put("parentId", comment.parentId() == null ? null : String.valueOf(comment.parentId()));
                row.put("author", comment.displayName());
                row.put("authorRole", comment.authorRole());
                row.put("body", comment.body());
                row.put("createdAt", instant(comment.createdAt()));
                row.put("mine", viewerUserId != null && comment.userId() != null
                    && viewerUserId.longValue() == comment.userId());
                items.add(row);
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
        CommunityRepository.CommentView view = CommunityRepository.commentById(con, id);
        if (view == null) throw new CommunityException(500, "COMMENT_FAILED", "评论发表失败");
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(view.id()));
        row.put("body", view.body());
        row.put("author", view.author());
        row.put("avatarKey", view.avatarKey());
        row.put("authorRole", view.authorRole());
        row.put("parentId", view.parentId() == null ? "" : String.valueOf(view.parentId()));
        row.put("parentBody", view.parentBody());
        row.put("rootId", String.valueOf(view.rootId()));
        row.put("depth", view.depth());
        row.put("parentAuthor", view.parentAuthor());
        row.put("createdAt", instant(view.createdAt()));
        return row;
    }

    private static String instant(Timestamp timestamp) {
        return timestamp == null ? "" : Instant.ofEpochMilli(timestamp.getTime()).toString();
    }
}
