package cn.qingxiu.service;

import cn.qingxiu.config.AppConfig;
import cn.qingxiu.repository.WorkRepository;
import com.google.gson.*;

import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Transactional owner-scoped work and immutable version store. */
public final class WorkService {
    private static final Gson GSON = new Gson();

    public static final class WorkException extends Exception {
        private final int status;
        private final String code;
        public WorkException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    private static Connection connection() throws SQLException {
        return Db.connection();
    }

    public static Map<String,Object> list(long userId) throws WorkException {
        try (Connection con = connection()) {
            WorkRepository.WorkListData data = WorkRepository.list(con, userId, 100);
            List<Map<String,Object>> items = new ArrayList<>();
            for (WorkRepository.WorkRow row : data.works()) {
                List<WorkRepository.VersionRow> versions = data.versions().getOrDefault(row.id(), List.of());
                items.add(workRow(row, versions,
                    data.likeCounts().getOrDefault(row.id(), 0),
                    data.commentCounts().getOrDefault(row.id(), 0),
                    data.likedBy().getOrDefault(row.id(), List.of())));
            }
            return Map.of("items", items);
        } catch (SQLException error) {
            throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
        }
    }

    public static Map<String,Object> get(long userId, long workId) throws WorkException {
        try (Connection con = connection()) {
            Map<String,Object> work = findWork(con, userId, workId, false);
            if (work == null) throw new WorkException(404, "WORK_NOT_FOUND", "作品不存在");
            work.put("versions", versions(con, workId));
            return work;
        } catch (SQLException error) {
            throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
        }
    }

    public static Map<String,Object> create(long userId, String title, JsonObject design, Set<String> allowedAssets) throws WorkException {
        JsonObject clean = sanitizeDesign(design, allowedAssets);
        String sql = "INSERT INTO design_work(owner_id,pattern_id,title,design_json,schema_version,revision,last_version_no,visibility,review_status,source_type) "
            + "VALUES(?,NULL,?,?, ?,1,1,'PRIVATE','DRAFT','REAL')";
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                long id;
                try (PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setLong(1, userId);
                    ps.setString(2, sanitizeTitle(title, clean));
                    ps.setString(3, "{}");
                    ps.setInt(4, 3);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new WorkException(500, "WORK_CREATE_FAILED", "作品创建失败");
                        id = keys.getLong(1);
                    }
                }
                clean.addProperty("workId", String.valueOf(id));
                clean.addProperty("revision", 1);
                String json = GSON.toJson(clean);
                try (PreparedStatement ps = con.prepareStatement("UPDATE design_work SET design_json=? WHERE id=?")) {
                    ps.setString(1, json);
                    ps.setLong(2, id);
                    ps.executeUpdate();
                }
                insertVersion(con, id, 1, json, "创建版本", "SNAPSHOT", null);
                con.commit();
                return get(userId, id);
            } catch (WorkException error) {
                con.rollback();
                throw error;
            } catch (SQLException error) {
                con.rollback();
                throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
            } finally {
                con.setAutoCommit(true);
            }
        } catch (SQLException error) {
            throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
        }
    }

    public static Map<String,Object> update(long userId, long workId, int expectedRevision, String title, JsonObject design, Set<String> allowedAssets) throws WorkException {
        JsonObject clean = sanitizeDesign(design, allowedAssets);
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                Map<String,Object> current = findWork(con, userId, workId, true);
                if (current == null) throw new WorkException(404, "WORK_NOT_FOUND", "作品不存在");
                int revision = (Integer) current.get("revision");
                if (revision != expectedRevision) throw conflict(revision);
                int nextRevision = revision + 1;
                int nextVersion = (Integer) current.get("versionCount") + 1;
                clean.addProperty("workId", String.valueOf(workId));
                clean.addProperty("revision", nextRevision);
                String json = GSON.toJson(clean);
                String titleValue = sanitizeTitle(title, clean);
                try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE design_work SET title=?,design_json=?,schema_version=?,revision=?,last_version_no=?,updated_at=CURRENT_TIMESTAMP(3) "
                        + "WHERE id=? AND owner_id=? AND revision=?")) {
                    ps.setString(1, titleValue);
                    ps.setString(2, json);
                    ps.setInt(3, 3);
                    ps.setInt(4, nextRevision);
                    ps.setInt(5, nextVersion);
                    ps.setLong(6, workId);
                    ps.setLong(7, userId);
                    ps.setInt(8, revision);
                    if (ps.executeUpdate() != 1) throw conflict(revision);
                }
                insertVersion(con, workId, nextVersion, json, "保存版本", "SNAPSHOT", null);
                con.commit();
                return get(userId, workId);
            } catch (WorkException error) {
                con.rollback();
                throw error;
            } catch (SQLException error) {
                con.rollback();
                throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
            } finally {
                con.setAutoCommit(true);
            }
        } catch (SQLException error) {
            throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
        }
    }

    public static Map<String,Object> restore(long userId, long workId, long versionId, int expectedRevision, Set<String> allowedAssets) throws WorkException {
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                Map<String,Object> current = findWork(con, userId, workId, true);
                if (current == null) throw new WorkException(404, "WORK_NOT_FOUND", "作品不存在");
                int revision = (Integer) current.get("revision");
                if (revision != expectedRevision) throw conflict(revision);
                String sql = "SELECT design_json,schema_version FROM work_version WHERE work_id=? AND id=?";
                String versionJson;
                int versionSchema;
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    ps.setLong(1, workId);
                    ps.setLong(2, versionId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new WorkException(404, "VERSION_NOT_FOUND", "历史版本不存在");
                        versionJson = rs.getString(1);
                        versionSchema = rs.getInt(2);
                    }
                }
                if (versionSchema > 3) {
                    throw new WorkException(400, "INVALID_SCHEMA", "历史版本使用了较新的设计格式，无法恢复");
                }
                JsonObject snapshot;
                try {
                    JsonElement parsed = JsonParser.parseString(versionJson);
                    if (!parsed.isJsonObject()) throw new IllegalArgumentException("not an object");
                    snapshot = parsed.getAsJsonObject();
                } catch (RuntimeException error) {
                    throw new WorkException(400, "INVALID_SCHEMA", "历史版本设计参数无法读取");
                }
                // Restoring must pass the same schema/canvas/asset admission as create/update.
                // Archived or newly unverified assets can never be reactivated by an old snapshot.
                JsonObject design;
                try {
                    design = sanitizeDesign(snapshot, allowedAssets);
                } catch (WorkException error) {
                    if ("INVALID_ASSET".equals(error.code())) {
                        throw new WorkException(400, "INVALID_ASSET", "历史版本包含已移出当前目录的素材，无法恢复");
                    }
                    throw error;
                }
                int nextRevision = revision + 1;
                int nextVersion = (Integer) current.get("versionCount") + 1;
                design.addProperty("workId", String.valueOf(workId));
                design.addProperty("revision", nextRevision);
                String json = GSON.toJson(design);
                String title = design.get("title").getAsString();
                title = title == null || title.isBlank() ? "我的青绣创作" : title.substring(0, Math.min(60, title.length()));
                try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE design_work SET title=?,design_json=?,schema_version=?,revision=?,last_version_no=?,updated_at=CURRENT_TIMESTAMP(3) "
                        + "WHERE id=? AND owner_id=? AND revision=?")) {
                    ps.setString(1, title);
                    ps.setString(2, json);
                    ps.setInt(3, 3);
                    ps.setInt(4, nextRevision);
                    ps.setInt(5, nextVersion);
                    ps.setLong(6, workId);
                    ps.setLong(7, userId);
                    ps.setInt(8, revision);
                    if (ps.executeUpdate() != 1) throw conflict(revision);
                }
                insertVersion(con, workId, nextVersion, json, "恢复版本", "RESTORE", versionId);
                con.commit();
                return get(userId, workId);
            } catch (WorkException error) {
                con.rollback();
                throw error;
            } catch (SQLException error) {
                con.rollback();
                throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
            } finally {
                con.setAutoCommit(true);
            }
        } catch (SQLException error) {
            throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
        }
    }

    public static Map<String,Object> publish(long userId, long workId, boolean published, String rawDescription) throws WorkException {
        String description = rawDescription == null ? "" : rawDescription.strip();
        if (description.length() > 800) throw new WorkException(400, "DESCRIPTION_TOO_LONG", "作品文案最多 800 字");
        boolean becamePublic = false;
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                // Lock the work row so concurrent publish calls cannot both observe a non-public
                // work; only the request that performs PRIVATE -> PUBLIC announces the new work.
                try (PreparedStatement check = con.prepareStatement(
                    "SELECT visibility FROM design_work WHERE id=? AND owner_id=? AND deleted_at IS NULL FOR UPDATE")) {
                    check.setLong(1, workId);
                    check.setLong(2, userId);
                    try (ResultSet rs = check.executeQuery()) {
                        if (!rs.next()) throw new WorkException(404, "WORK_NOT_FOUND", "作品不存在");
                        becamePublic = published && !"PUBLIC".equals(rs.getString("visibility"));
                    }
                }
                try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE design_work SET visibility=?,description=?,published_at=? WHERE id=? AND owner_id=? AND deleted_at IS NULL")) {
                    ps.setString(1, published ? "PUBLIC" : "PRIVATE");
                    ps.setString(2, description);
                    ps.setTimestamp(3, published ? Timestamp.from(Instant.now()) : null);
                    ps.setLong(4, workId);
                    ps.setLong(5, userId);
                    if (ps.executeUpdate() != 1) throw new WorkException(404, "WORK_NOT_FOUND", "作品不存在");
                }
                con.commit();
            } catch (WorkException error) {
                con.rollback();
                throw error;
            } catch (SQLException error) {
                con.rollback();
                throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
            } finally {
                try { con.setAutoCommit(true); } catch (SQLException ignored) { }
            }
        } catch (SQLException error) {
            throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
        }
        if (becamePublic) {
            try {
                NotificationService.notifyNewWork(workId, userId);
            } catch (RuntimeException ignored) {
                // A gallery alert must never turn a committed publication into a failed response.
            }
        }
        return get(userId, workId);
    }

    public static void delete(long userId, long workId) throws WorkException {
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement check = con.prepareStatement(
                    "SELECT 1 FROM design_work WHERE id=? AND owner_id=? AND deleted_at IS NULL FOR UPDATE")) {
                    check.setLong(1, workId);
                    check.setLong(2, userId);
                    try (ResultSet rs = check.executeQuery()) {
                        if (!rs.next()) throw new WorkException(404, "WORK_NOT_FOUND", "作品不存在");
                    }
                }
                // Remove dependent rows in FK-safe order. Versions with RESTORE kind
                // reference older snapshots; delete those references first.
                WorkRepository.deleteWorkDependents(con, workId);
                try (PreparedStatement ps = con.prepareStatement("DELETE FROM design_work WHERE id=? AND owner_id=?")) {
                    ps.setLong(1, workId); ps.setLong(2, userId);
                    if (ps.executeUpdate() != 1) throw new WorkException(404, "WORK_NOT_FOUND", "作品不存在");
                }
                con.commit();
            } catch (WorkException error) {
                con.rollback();
                throw error;
            } catch (SQLException error) {
                con.rollback();
                throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
            } finally {
                con.setAutoCommit(true);
            }
        } catch (SQLException error) {
            throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
        }
    }
    /**
     * Read-only projection for the internal AI tool: the current user's works (≤100) with
     * versions and counters, never design_json or private tokens.
     */
    public static List<Map<String,Object>> agentWorks(long userId) throws WorkException {
        try (Connection con = connection()) {
            // Reuse the same batched query shape as the public list (no per-work N+1).
            WorkRepository.WorkListData data = WorkRepository.list(con, userId, 100);
            List<Map<String,Object>> items = new ArrayList<>();
            for (WorkRepository.WorkRow work : data.works()) {
                Map<String,Object> row = new LinkedHashMap<>();
                row.put("workId", String.valueOf(work.id()));
                row.put("title", work.title());
                row.put("description", work.description());
                row.put("visibility", work.visibility());
                row.put("isPublic", "PUBLIC".equals(work.visibility()));
                row.put("revision", work.revision());
                row.put("versionCount", work.lastVersionNo());
                row.put("likeCount", data.likeCounts().getOrDefault(work.id(), 0));
                row.put("commentCount", data.commentCounts().getOrDefault(work.id(), 0));
                row.put("updatedAt", instant(work.updatedAt()));
                List<Map<String,Object>> versions = new ArrayList<>();
                for (WorkRepository.VersionRow version : data.versions().getOrDefault(work.id(), List.of())) {
                    Map<String,Object> versionRow = new LinkedHashMap<>();
                    versionRow.put("versionId", String.valueOf(version.id()));
                    versionRow.put("versionNo", version.versionNo());
                    versionRow.put("kind", version.kind());
                    versionRow.put("note", version.note() == null ? "" : version.note());
                    versionRow.put("date", instant(version.createdAt()));
                    versions.add(versionRow);
                }
                row.put("versions", versions);
                items.add(row);
            }
            return items;
        } catch (SQLException error) {
            throw new WorkException(503, "WORK_DB_UNAVAILABLE", "作品数据库暂不可用");
        }
    }

    private static Map<String,Object> findWork(Connection con, long userId, long workId, boolean lock) throws SQLException {
        String sql = "SELECT id,title,description,visibility,published_at,revision,last_version_no,design_json,created_at,updated_at FROM design_work "
            + "WHERE id=? AND owner_id=? AND deleted_at IS NULL" + (lock ? " FOR UPDATE" : "");
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? workRow(con, rs, false) : null;
            }
        }
    }

    private static Map<String,Object> workRow(Connection con, ResultSet rs, boolean includeVersions) throws SQLException {
        Map<String,Object> row = new LinkedHashMap<>();
        long id = rs.getLong("id");
        row.put("id", String.valueOf(id));
        row.put("title", rs.getString("title"));
        row.put("description", rs.getString("description") == null ? "" : rs.getString("description"));
        row.put("visibility", rs.getString("visibility"));
        row.put("publishedAt", instant(rs.getTimestamp("published_at")));
        row.put("revision", rs.getInt("revision"));
        row.put("versionCount", rs.getInt("last_version_no"));
        row.put("schemaVersion", 3);
        row.put("updatedAt", instant(rs.getTimestamp("updated_at")));
        row.put("createdAt", instant(rs.getTimestamp("created_at")));
        row.put("design", JsonParser.parseString(rs.getString("design_json")));
        if (includeVersions) row.put("versions", versions(con, id));
        row.put("likeCount", scalar(con, "SELECT COUNT(*) FROM work_like WHERE work_id=?", id));
        row.put("commentCount", scalar(con, "SELECT COUNT(*) FROM work_comment WHERE work_id=? AND deleted_at IS NULL", id));
        row.put("likedBy", likedBy(con, id));
        return row;
    }

    private static Map<String,Object> workRow(WorkRepository.WorkRow row, List<WorkRepository.VersionRow> versions,
                                              int likeCount, int commentCount, List<String> likedBy) {
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("id", String.valueOf(row.id()));
        out.put("title", row.title());
        out.put("description", row.description());
        out.put("visibility", row.visibility());
        out.put("publishedAt", instant(row.publishedAt()));
        out.put("revision", row.revision());
        out.put("versionCount", row.lastVersionNo());
        out.put("schemaVersion", 3);
        out.put("updatedAt", instant(row.updatedAt()));
        out.put("createdAt", instant(row.createdAt()));
        out.put("design", JsonParser.parseString(row.designJson()));
        out.put("versions", versionPayloads(versions));
        out.put("likeCount", likeCount);
        out.put("commentCount", commentCount);
        out.put("likedBy", likedBy);
        return out;
    }

    private static List<Map<String,Object>> versionPayloads(List<WorkRepository.VersionRow> versions) {
        List<Map<String,Object>> rows = new ArrayList<>();
        for (WorkRepository.VersionRow version : versions) {
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("id", String.valueOf(version.id()));
            row.put("versionNo", version.versionNo());
            row.put("kind", version.kind());
            row.put("note", version.note());
            row.put("date", instant(version.createdAt()));
            rows.add(row);
        }
        return rows;
    }

    private static int scalar(Connection con, String sql, long workId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    private static List<String> likedBy(Connection con, long workId) throws SQLException {
        String sql = "SELECT COALESCE(u.display_name,'游客') AS name FROM work_like l "
            + "LEFT JOIN app_user u ON u.id=l.user_id WHERE l.work_id=? ORDER BY l.id DESC LIMIT 8";
        List<String> names = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) names.add(rs.getString("name")); }
        }
        return names;
    }

    private static List<Map<String,Object>> versions(Connection con, long workId) throws SQLException {
        String sql = "SELECT id,version_no,kind,note,created_at FROM work_version WHERE work_id=? ORDER BY version_no DESC LIMIT 100";
        List<Map<String,Object>> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String,Object> row = new LinkedHashMap<>();
                    row.put("id", String.valueOf(rs.getLong("id")));
                    row.put("versionNo", rs.getInt("version_no"));
                    row.put("kind", rs.getString("kind"));
                    row.put("note", rs.getString("note"));
                    row.put("date", instant(rs.getTimestamp("created_at")));
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    private static void insertVersion(Connection con, long workId, int versionNo, String json, String note, String kind, Long restoredFrom) throws SQLException {
        String sql = "INSERT INTO work_version(work_id,version_no,design_json,schema_version,note,kind,restored_from_id) VALUES(?,?,?,?,?,?,?)";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            ps.setInt(2, versionNo);
            ps.setString(3, json);
            ps.setInt(4, 3);
            ps.setString(5, note);
            ps.setString(6, kind);
            if (restoredFrom == null) ps.setNull(7, Types.BIGINT); else ps.setLong(7, restoredFrom);
            ps.executeUpdate();
        }
    }

    private static WorkException conflict(int revision) {
        return new WorkException(409, "REVISION_CONFLICT", "作品已在其他地方更新，当前 revision=" + revision);
    }

    private static String instant(Timestamp timestamp) {
        return timestamp == null ? Instant.now().toString() : timestamp.toInstant().toString();
    }

    private static String sanitizeTitle(String title, JsonObject design) {
        String value = title;
        if ((value == null || value.isBlank()) && design.has("title") && !design.get("title").isJsonNull()) value = design.get("title").getAsString();
        value = value == null ? "" : value.strip();
        if (value.isBlank()) value = "我的青绣创作";
        return value.substring(0, Math.min(60, value.length()));
    }

    public static JsonObject sanitizeDesign(JsonObject input, Set<String> allowedAssets) throws WorkException {
        try {
            return sanitizeDesignInternal(input, allowedAssets);
        } catch (WorkException error) {
            throw error;
        } catch (RuntimeException error) {
            // Malformed historical/client JSON (wrong value types, nulls) must be a 400,
            // never an uncaught 500 from getAsInt()/getAsString().
            throw new WorkException(400, "INVALID_DESIGN", "设计参数无效");
        }
    }

    private static JsonObject sanitizeDesignInternal(JsonObject input, Set<String> allowedAssets) throws WorkException {
        if (input == null) throw new WorkException(400, "INVALID_DESIGN", "设计参数缺失");
        if (!input.has("schemaVersion") || input.get("schemaVersion").getAsInt() != 3) {
            throw new WorkException(400, "INVALID_SCHEMA", "只接受 schemaVersion 3");
        }
        JsonObject canvas = input.has("canvas") && input.get("canvas").isJsonObject() ? input.getAsJsonObject("canvas") : null;
        if (canvas == null) throw new WorkException(400, "INVALID_CANVAS", "画布参数缺失");
        int width = canvas.has("width") ? canvas.get("width").getAsInt() : 0;
        int height = canvas.has("height") ? canvas.get("height").getAsInt() : 0;
        if (width < 300 || width > 1200 || height < 300 || height > 1200) throw new WorkException(400, "INVALID_CANVAS", "画布尺寸需在 300–1200");
        if (width != height) throw new WorkException(400, "INVALID_CANVAS", "画布必须为正方形");
        String background = canvas.has("background") ? canvas.get("background").getAsString().toUpperCase() : "";
        if (!background.matches("^#[0-9A-F]{6}$")) throw new WorkException(400, "INVALID_CANVAS", "画布底色无效");
        if (!Set.of("#182E43", "#F7F5EF", "#244C49").contains(background)) throw new WorkException(400, "INVALID_CANVAS", "画布底色不在允许色板中");
        JsonArray objects = input.has("objects") && input.get("objects").isJsonArray() ? input.getAsJsonArray("objects") : new JsonArray();
        if (objects.size() > 24) throw new WorkException(400, "TOO_MANY_OBJECTS", "单幅作品最多 24 个图案");
        JsonArray cleanObjects = new JsonArray();
        Set<String> objectIds = new HashSet<>();
        for (JsonElement value : objects) {
            if (!value.isJsonObject()) throw new WorkException(400, "INVALID_OBJECT", "图案参数无效");
            JsonObject item = value.getAsJsonObject();
            String asset = item.has("asset") ? item.get("asset").getAsString() : "";
            if (!allowedAssets.contains(asset)) throw new WorkException(400, "INVALID_ASSET", "包含未核验素材");
            JsonObject row = new JsonObject();
            String id = item.has("id") ? item.get("id").getAsString() : UUID.randomUUID().toString();
            if (!id.matches("[A-Za-z0-9_-]{1,80}")) id = UUID.randomUUID().toString();
            if (!objectIds.add(id)) throw new WorkException(400, "DUPLICATE_OBJECT", "图案 ID 重复");
            row.addProperty("id", id);
            row.addProperty("asset", asset);
            row.addProperty("left", number(item, "left", -2400, 2400));
            row.addProperty("top", number(item, "top", -2400, 2400));
            row.addProperty("width", number(item, "width", 20, 1200));
            row.addProperty("angle", number(item, "angle", -3600, 3600));
            row.addProperty("flipX", item.has("flipX") && item.get("flipX").getAsBoolean());
            row.addProperty("flipY", item.has("flipY") && item.get("flipY").getAsBoolean());
            String groupId = item.has("groupId") && !item.get("groupId").isJsonNull() ? item.get("groupId").getAsString() : "";
            if (groupId.matches("[A-Za-z0-9_-]{1,80}")) row.addProperty("groupId", groupId);
            cleanObjects.add(row);
        }
        JsonObject clean = new JsonObject();
        clean.addProperty("schemaVersion", 3);
        JsonObject cleanCanvas = new JsonObject();
        cleanCanvas.addProperty("width", width);
        cleanCanvas.addProperty("height", height);
        cleanCanvas.addProperty("background", background);
        clean.add("canvas", cleanCanvas);
        clean.add("objects", cleanObjects);
        String title = input.has("title") && !input.get("title").isJsonNull() ? input.get("title").getAsString().strip() : "我的青绣创作";
        if (title.isBlank()) title = "我的青绣创作";
        clean.addProperty("title", title.length() > 60 ? title.substring(0, 60) : title);
        if (input.has("sourceReferences") && input.get("sourceReferences").isJsonArray()) {
            JsonArray refs = new JsonArray();
            Set<String> sourceAssets = new HashSet<>();
            for (JsonElement value : input.getAsJsonArray("sourceReferences")) {
                if (refs.size() >= 24 || !value.isJsonObject()) break;
                JsonObject source = value.getAsJsonObject();
                if (!source.has("assetId") || !allowedAssets.contains(source.get("assetId").getAsString())) continue;
                if (!sourceAssets.add(source.get("assetId").getAsString())) continue;
                if (source.toString().length() > 2000) throw new WorkException(400, "SOURCE_REFERENCE_TOO_LARGE", "署名来源字段过长");
                refs.add(source.deepCopy());
            }
            clean.add("sourceReferences", refs);
        }
        return clean;
    }

    private static double number(JsonObject row, String key, double min, double max) throws WorkException {
        try {
            double value = row.has(key) ? row.get(key).getAsDouble() : 0;
            if (!Double.isFinite(value) || value < min || value > max) throw new WorkException(400, "INVALID_OBJECT", "图案参数越界");
            return Math.round(value * 100.0) / 100.0;
        } catch (RuntimeException error) {
            throw new WorkException(400, "INVALID_OBJECT", "图案参数无效");
        }
    }
}
