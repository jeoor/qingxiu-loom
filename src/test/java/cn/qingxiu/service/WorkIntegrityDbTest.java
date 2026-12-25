package cn.qingxiu.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * F5/F8 integration test on real MySQL: restoring a historical version re-runs design/asset
 * validation, and account deletion removes RESTORE-referencing versions in FK-safe order.
 */
public final class WorkIntegrityDbTest {
    private static final String PASSWORD = "Passw0rd!23";
    private static final String ASSET = "minhe-layered-flower";

    public static void main(String[] args) throws Exception {
        String suffix = Long.toString(System.nanoTime());
        AuthService.User user = AuthService.register("itest_work_" + suffix, "作品测试", PASSWORD);
        long userId = user.id();

        Map<String, Object> created = WorkService.create(userId, "初始作品", design(ASSET), Set.of(ASSET));
        long workId = Long.parseLong((String) created.get("id"));
        check("work created at revision 1", ((Number) created.get("revision")).intValue() == 1);

        Map<String, Object> updated = WorkService.update(userId, workId, 1, "第二版", design(ASSET), Set.of(ASSET));
        check("work updated to revision 2", ((Number) updated.get("revision")).intValue() == 2);
        long versionOne = versionId(updated, 1);

        Map<String, Object> restored = WorkService.restore(userId, workId, versionOne, 2, Set.of(ASSET));
        check("valid historical version restores and appends a new revision",
            ((Number) restored.get("revision")).intValue() == 3 && ((Number) restored.get("versionCount")).intValue() == 3);
        long restoreOne = versionId(restored, 3);
        Map<String, Object> restoredAgain = WorkService.restore(userId, workId, restoreOne, 3, Set.of(ASSET));
        check("restoring a RESTORE version creates a supported chain",
            ((Number) restoredAgain.get("revision")).intValue() == 4
                && ((Number) restoredAgain.get("versionCount")).intValue() == 4);

        try {
            WorkService.restore(userId, workId, versionOne, 4, Set.of());
            throw new AssertionError("restore must reject an archived/disallowed asset");
        } catch (WorkService.WorkException expected) {
            check("restore rejects disallowed asset with 400 INVALID_ASSET",
                expected.status() == 400 && "INVALID_ASSET".equals(expected.code()));
        }
        check("rejected restore did not change the work",
            ((Number) WorkService.get(userId, workId).get("revision")).intValue() == 4);

        long oldSchemaVersion = insertVersion(workId, 50, 3, designWithSchema(2));
        expectRestoreRejected(userId, workId, oldSchemaVersion, 4, "INVALID_SCHEMA", "old JSON schemaVersion");
        long futureSchemaVersion = insertVersion(workId, 51, 4, design(ASSET).toString());
        expectRestoreRejected(userId, workId, futureSchemaVersion, 4, "INVALID_SCHEMA", "future schema_version column");
        long malformed = insertVersion(workId, 52, 3, "{\"schemaVersion\":3,\"canvas\":{\"width\":\"bad\"},\"objects\":[]}");
        try {
            WorkService.restore(userId, workId, malformed, 4, Set.of(ASSET));
            throw new AssertionError("malformed historical types must be rejected");
        } catch (WorkService.WorkException expected) {
            check("malformed historical JSON types return 400, not 500", expected.status() == 400);
        }

        int restoreRows = scalar("SELECT COUNT(*) FROM work_version WHERE work_id=? AND kind='RESTORE'", workId);
        check("RESTORE chain rows exist before account deletion", restoreRows >= 2);

        AccountDeletionService.delete(userId, PASSWORD, "注销");
        check("account deletion succeeds with RESTORE self-referencing versions",
            scalar("SELECT COUNT(*) FROM app_user WHERE id=?", userId) == 0);
        check("works and all versions are removed", scalar("SELECT COUNT(*) FROM design_work WHERE owner_id=?", userId) == 0
            && scalar("SELECT COUNT(*) FROM work_version WHERE work_id=?", workId) == 0);
        System.out.println("work integrity db test passed.");
        Db.close();
    }

    private static void expectRestoreRejected(long userId, long workId, long versionId, int revision, String code, String label) throws Exception {
        try {
            WorkService.restore(userId, workId, versionId, revision, Set.of(ASSET));
            throw new AssertionError(label + " must be rejected");
        } catch (WorkService.WorkException expected) {
            check("restore rejects " + label, expected.status() == 400 && code.equals(expected.code()));
        }
    }

    private static long versionId(Map<String, Object> work, int versionNo) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> versions = (List<Map<String, Object>>) work.get("versions");
        return versions.stream().filter(row -> ((Number) row.get("versionNo")).intValue() == versionNo)
            .map(row -> Long.parseLong((String) row.get("id"))).findFirst().orElseThrow();
    }

    private static JsonObject design(String asset) {
        JsonObject design = new JsonObject();
        design.addProperty("schemaVersion", 3);
        JsonObject canvas = new JsonObject();
        canvas.addProperty("width", 600);
        canvas.addProperty("height", 600);
        canvas.addProperty("background", "#F7F5EF");
        design.add("canvas", canvas);
        JsonArray objects = new JsonArray();
        JsonObject object = new JsonObject();
        object.addProperty("id", "object-" + asset);
        object.addProperty("asset", asset);
        object.addProperty("left", 300);
        object.addProperty("top", 300);
        object.addProperty("width", 200);
        object.addProperty("angle", 0);
        object.addProperty("flipX", false);
        object.addProperty("flipY", false);
        objects.add(object);
        design.add("objects", objects);
        design.addProperty("title", "测试作品");
        return design;
    }

    private static String designWithSchema(int schemaVersion) {
        JsonObject design = design(ASSET);
        design.addProperty("schemaVersion", schemaVersion);
        return design.toString();
    }

    private static long insertVersion(long workId, int versionNo, int schemaVersion, String designJson) throws Exception {
        String sql = "INSERT INTO work_version(work_id,version_no,design_json,schema_version,note,kind,restored_from_id) "
            + "VALUES(?,?,?,?,?,'SNAPSHOT',NULL)";
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql, PreparedStatement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, workId);
            ps.setInt(2, versionNo);
            ps.setString(3, designJson);
            ps.setInt(4, schemaVersion);
            ps.setString(5, "test");
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw new IllegalStateException("no generated version id");
                return keys.getLong(1);
            }
        }
    }

    private static int scalar(String sql, long id) throws Exception {
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
