package cn.qingxiu.service;

import cn.qingxiu.repository.WorkRepository;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * F9 integration test: listing 12 works with versions/likes/comments uses a fixed number of
 * batch queries and still returns correct counts and ordering.
 */
public final class WorkListQueryCountTest {
    private static final String PASSWORD = "Passw0rd!23";
    private static final String ASSET = "minhe-layered-flower";

    public static void main(String[] args) throws Exception {
        String suffix = Long.toString(System.nanoTime());
        AuthService.User owner = AuthService.register("itest_list_" + suffix, "列表用户", PASSWORD);
        AuthService.User liker = AuthService.register("itest_liker_" + suffix, "点赞用户", PASSWORD);
        long userId = owner.id();
        int works = 12;
        long firstWork = 0;
        for (int i = 0; i < works; i++) {
            Map<String, Object> created = WorkService.create(userId, "作品" + i, design(), Set.of(ASSET));
            long workId = Long.parseLong((String) created.get("id"));
            if (i == 0) firstWork = workId;
            WorkService.update(userId, workId, 1, "作品" + i + "b", design(), Set.of(ASSET));
        }
        insertLike(firstWork, liker.id());
        insertLike(firstWork, userId);
        insertComment(firstWork, liker.id(), "第一条评论");
        insertComment(firstWork, liker.id(), "第二条评论");
        insertComment(firstWork, liker.id(), "已删除评论", true);

        try (Connection raw = Db.connection()) {
            CountingConnection counting = new CountingConnection(raw);
            Connection proxy = counting.proxy();
            WorkRepository.WorkListData data = WorkRepository.list(proxy, userId, 100);
            check("batch list returns all works", data.works().size() == works);
            check("list query count is fixed and independent of work count", counting.statements.get() <= 6);
            long first = firstWork;
            check("version rows are batched per work",
                data.versions().values().stream().allMatch(rows -> rows.size() == 2)
                    && data.versions().get(first) != null);
            check("like count uses one grouped query", data.likeCounts().getOrDefault(first, 0) == 2);
            check("comment count excludes soft-deleted rows", data.commentCounts().getOrDefault(first, 0) == 2);
            check("likedBy names are batched with a per-work limit",
                data.likedBy().getOrDefault(first, List.of()).size() == 2);
        }

        Map<String, Object> listed = WorkService.list(userId);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) listed.get("items");
        check("WorkService.list keeps the API shape", items.size() == works
            && items.get(0).containsKey("versions") && items.get(0).containsKey("likeCount")
            && items.get(0).containsKey("commentCount") && items.get(0).containsKey("likedBy"));
        final long firstWorkId = firstWork;
        Map<String, Object> firstItem = items.stream().filter(item -> Long.parseLong((String) item.get("id")) == firstWorkId)
            .findFirst().orElseThrow();
        check("WorkService.list reports the seeded counts",
            ((Number) firstItem.get("likeCount")).intValue() == 2
                && ((Number) firstItem.get("commentCount")).intValue() == 2
                && ((Number) firstItem.get("versionCount")).intValue() == 2);
        List<Map<String, Object>> agentItems = WorkService.agentWorks(userId);
        check("Agent work list reuses the batch path with the same counts", agentItems.size() == works
            && agentItems.stream().anyMatch(item -> Long.parseLong((String) item.get("workId")) == firstWorkId
                && ((Number) item.get("likeCount")).intValue() == 2
                && ((Number) item.get("commentCount")).intValue() == 2
                && ((List<?>) item.get("versions")).size() == 2));
        System.out.println("work list query count test passed.");
        Db.close();
    }

    private static void insertLike(long workId, long userId) throws Exception {
        try (Connection con = Db.connection();
             PreparedStatement ps = con.prepareStatement("INSERT INTO work_like(work_id,user_id) VALUES(?,?)")) {
            ps.setLong(1, workId);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    private static void insertComment(long workId, long userId, String body, boolean deleted) throws Exception {
        String sql = "INSERT INTO work_comment(work_id,user_id,body,deleted_at) VALUES(?,?,?,"
            + (deleted ? "CURRENT_TIMESTAMP(3)" : "NULL") + ")";
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, workId);
            ps.setLong(2, userId);
            ps.setString(3, body);
            ps.executeUpdate();
        }
    }

    private static void insertComment(long workId, long userId, String body) throws Exception {
        insertComment(workId, userId, body, false);
    }

    private static JsonObject design() {
        JsonObject design = new JsonObject();
        design.addProperty("schemaVersion", 3);
        JsonObject canvas = new JsonObject();
        canvas.addProperty("width", 600);
        canvas.addProperty("height", 600);
        canvas.addProperty("background", "#F7F5EF");
        design.add("canvas", canvas);
        JsonArray objects = new JsonArray();
        JsonObject object = new JsonObject();
        object.addProperty("id", "object-" + ASSET);
        object.addProperty("asset", ASSET);
        object.addProperty("left", 300);
        object.addProperty("top", 300);
        object.addProperty("width", 200);
        objects.add(object);
        design.add("objects", objects);
        design.addProperty("title", "列表作品");
        return design;
    }

    /** Minimal Connection proxy that counts prepareStatement calls from the repository. */
    private static final class CountingConnection {
        final Connection delegate;
        final AtomicInteger statements = new AtomicInteger();

        CountingConnection(Connection delegate) { this.delegate = delegate; }

        Connection proxy() {
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().startsWith("prepareStatement")) statements.incrementAndGet();
                    try {
                        return method.invoke(delegate, args);
                    } catch (InvocationTargetException error) {
                        throw error.getTargetException();
                    }
                });
        }
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
