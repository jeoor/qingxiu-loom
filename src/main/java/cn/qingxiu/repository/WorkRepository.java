package cn.qingxiu.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JDBC persistence for owner-scoped works and their immutable versions. List reads use a
 * fixed number of aggregate/batch queries instead of 1 + 4×N per-work lookups.
 */
public final class WorkRepository {
    private WorkRepository() { }

    public record WorkRow(long id, String title, String description, String visibility,
                          Timestamp publishedAt, int revision, int lastVersionNo,
                          String designJson, Timestamp createdAt, Timestamp updatedAt) { }

    public record VersionRow(long id, long workId, int versionNo, String kind, String note,
                             Timestamp createdAt) { }

    public record WorkListData(List<WorkRow> works,
                               Map<Long, List<VersionRow>> versions,
                               Map<Long, Integer> likeCounts,
                               Map<Long, Integer> commentCounts,
                               Map<Long, List<String>> likedBy) { }

    public static WorkListData list(Connection con, long userId, int limit) throws SQLException {
        List<WorkRow> works = listWorks(con, userId, limit);
        List<Long> ids = works.stream().map(WorkRow::id).toList();
        return new WorkListData(
            works,
            versionsByWork(con, ids),
            counts(con, "SELECT work_id,COUNT(*) FROM work_like WHERE work_id IN (%s) GROUP BY work_id", ids),
            counts(con, "SELECT work_id,COUNT(*) FROM work_comment WHERE deleted_at IS NULL AND work_id IN (%s) GROUP BY work_id", ids),
            likedBy(con, ids));
    }

    public static List<WorkRow> listWorks(Connection con, long userId, int limit) throws SQLException {
        String sql = "SELECT id,title,description,visibility,published_at,revision,last_version_no,design_json,created_at,updated_at "
            + "FROM design_work WHERE owner_id=? AND deleted_at IS NULL ORDER BY updated_at DESC,id DESC LIMIT ?";
        List<WorkRow> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setInt(2, Math.max(1, Math.min(100, limit)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new WorkRow(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getString("description") == null ? "" : rs.getString("description"),
                        rs.getString("visibility"),
                        rs.getTimestamp("published_at"),
                        rs.getInt("revision"),
                        rs.getInt("last_version_no"),
                        rs.getString("design_json"),
                        rs.getTimestamp("created_at"),
                        rs.getTimestamp("updated_at")));
                }
            }
        }
        return rows;
    }

    public static Map<Long, List<VersionRow>> versionsByWork(Connection con, Collection<Long> workIds) throws SQLException {
        Map<Long, List<VersionRow>> result = new LinkedHashMap<>();
        if (workIds.isEmpty()) return result;
        String sql = "SELECT work_id,id,version_no,kind,note,created_at FROM ("
            + "SELECT work_id,id,version_no,kind,note,created_at,"
            + "ROW_NUMBER() OVER (PARTITION BY work_id ORDER BY version_no DESC,id DESC) rn "
            + "FROM work_version WHERE work_id IN (" + placeholders(workIds.size()) + ")"
            + ") t WHERE rn <= 100 ORDER BY work_id,version_no DESC,id DESC";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            bindIds(ps, workIds);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.computeIfAbsent(rs.getLong("work_id"), ignored -> new ArrayList<>())
                        .add(new VersionRow(rs.getLong("id"), rs.getLong("work_id"), rs.getInt("version_no"),
                            rs.getString("kind"), rs.getString("note"), rs.getTimestamp("created_at")));
                }
            }
        }
        return result;
    }

    private static Map<Long, Integer> counts(Connection con, String template, Collection<Long> workIds) throws SQLException {
        Map<Long, Integer> result = new LinkedHashMap<>();
        if (workIds.isEmpty()) return result;
        String sql = String.format(template, placeholders(workIds.size()));
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            bindIds(ps, workIds);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.put(rs.getLong(1), rs.getInt(2));
            }
        }
        return result;
    }

    private static Map<Long, List<String>> likedBy(Connection con, Collection<Long> workIds) throws SQLException {
        Map<Long, List<String>> result = new LinkedHashMap<>();
        if (workIds.isEmpty()) return result;
        String sql = "SELECT work_id,name FROM ("
            + "SELECT l.work_id,COALESCE(u.display_name,'游客') name,"
            + "ROW_NUMBER() OVER (PARTITION BY l.work_id ORDER BY l.id DESC) rn "
            + "FROM work_like l LEFT JOIN app_user u ON u.id=l.user_id "
            + "WHERE l.work_id IN (" + placeholders(workIds.size()) + ")"
            + ") t WHERE rn <= 8 ORDER BY work_id,rn";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            bindIds(ps, workIds);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.computeIfAbsent(rs.getLong("work_id"), ignored -> new ArrayList<>()).add(rs.getString("name"));
                }
            }
        }
        return result;
    }

    /**
     * Remove every dependent row of one work in FK-safe order. work_version has a
     * self-referencing (work_id, restored_from_id) foreign key: RESTORE rows point at older
     * snapshots, so they must be deleted before the snapshots they reference. Both
     * WorkService.delete and AccountDeletionService use this single implementation.
     */
    public static void deleteWorkDependents(Connection con, long workId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("DELETE FROM notification WHERE work_id=?")) {
            ps.setLong(1, workId); ps.executeUpdate();
        }
        try (PreparedStatement ps = con.prepareStatement("DELETE FROM work_comment WHERE work_id=?")) {
            ps.setLong(1, workId); ps.executeUpdate();
        }
        try (PreparedStatement ps = con.prepareStatement("DELETE FROM work_like WHERE work_id=?")) {
            ps.setLong(1, workId); ps.executeUpdate();
        }
        // RESTORE rows can form chains (restore a restored version): V3 -> V2 -> V1.
        // MySQL checks the self-referencing FK row by row, so a single bulk DELETE of all
        // RESTORE rows can still fail. Delete only leaf RESTORE rows (not referenced by
        // another version) repeatedly until none remain, then delete the snapshots.
        for (int depth = 0; depth < 1000; depth++) {
            int deleted;
            try (PreparedStatement ps = con.prepareStatement(
                "DELETE v FROM work_version v LEFT JOIN work_version r "
                    + "ON r.work_id=v.work_id AND r.restored_from_id=v.id "
                    + "WHERE v.work_id=? AND v.kind='RESTORE' AND r.id IS NULL")) {
                ps.setLong(1, workId);
                deleted = ps.executeUpdate();
            }
            if (deleted == 0) break;
        }
        try (PreparedStatement remaining = con.prepareStatement(
            "SELECT 1 FROM work_version WHERE work_id=? AND kind='RESTORE' LIMIT 1")) {
            remaining.setLong(1, workId);
            try (ResultSet rs = remaining.executeQuery()) {
                if (rs.next()) throw new SQLException("RESTORE version chain is too deep");
            }
        }
        try (PreparedStatement ps = con.prepareStatement("DELETE FROM work_version WHERE work_id=?")) {
            ps.setLong(1, workId); ps.executeUpdate();
        }
    }

    private static String placeholders(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    private static void bindIds(PreparedStatement ps, Collection<Long> ids) throws SQLException {
        int index = 1;
        for (Long id : ids) ps.setLong(index++, id);
    }
}
