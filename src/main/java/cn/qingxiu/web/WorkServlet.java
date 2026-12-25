package cn.qingxiu.web;

import cn.qingxiu.service.AccountStats;
import cn.qingxiu.service.CreationCalendar;
import cn.qingxiu.service.WorkService;
import com.google.gson.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

/** Owner-scoped work API. The browser never supplies SQL or owner IDs. */
public final class WorkServlet extends HttpServlet {
    private static final Gson GSON = new Gson();
    private static final int MAX_BODY = 512 * 1024;

    private void send(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.getWriter().write(GSON.toJson(body));
    }

    private Map<String,Object> error(String code, String message) {
        Map<String,Object> row = new LinkedHashMap<>();
        row.put("error", message);
        row.put("code", code);
        return row;
    }

    private Long user(HttpServletRequest req) {
        Object value = req.getSession().getAttribute("authUserId");
        return value instanceof Long id ? id : null;
    }

    private JsonObject body(HttpServletRequest req) throws IOException {
        byte[] bytes = req.getInputStream().readNBytes(MAX_BODY + 1);
        if (bytes.length > MAX_BODY) throw new IllegalArgumentException("body_too_large");
        String raw = new String(bytes, StandardCharsets.UTF_8);
        if (raw.isBlank()) return new JsonObject();
        JsonElement value = JsonParser.parseString(raw);
        return value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    private Set<String> assets() throws IOException {
        Set<String> ids = new LinkedHashSet<>();
        ApplicationData.catalog(getServletContext()).getAssets().forEach(entry -> ids.add(entry.getAsset()));
        ApplicationData.catalog(getServletContext()).getWorkbenchAssets().forEach(entry -> ids.add(entry.getAsset()));
        return ids;
    }

    private long id(String raw) {
        try {
            long value = Long.parseLong(raw);
            if (value <= 0) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    private void handle(WorkService.WorkException failure, HttpServletResponse res) throws IOException {
        send(res, failure.status(), error(failure.code(), failure.getMessage()));
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        if (userId == null) { send(res, 401, error("AUTH_REQUIRED", "请先登录后查看作品")); return; }
        String path = Objects.toString(req.getPathInfo(), "");
        try {
            if (path.isEmpty() || path.equals("/")) {
                send(res, 200, WorkService.list(userId));
                return;
            }
            if (path.equals("/calendar") || path.equals("/dashboard")) {
                @SuppressWarnings("unchecked")
                List<Map<String,Object>> items = (List<Map<String,Object>>) WorkService.list(userId).get("items");
                if (path.equals("/calendar")) {
                    send(res, 200, CreationCalendar.build(items, LocalDate.now()));
                    return;
                }
                Map<String,String> categoryByAsset = new LinkedHashMap<>();
                ApplicationData.catalog(getServletContext()).getAssets()
                    .forEach(entry -> categoryByAsset.put(entry.getAsset(), entry.getCategory()));
                Map<String,Object> dashboard = new LinkedHashMap<>();
                dashboard.put("stats", AccountStats.build(items, categoryByAsset, LocalDate.now()));
                dashboard.put("calendar", CreationCalendar.build(items, LocalDate.now()));
                send(res, 200, dashboard);
                return;
            }
            if (path.matches("/\\d{1,18}")) {
                send(res, 200, WorkService.get(userId, id(path.substring(1))));
                return;
            }
            send(res, 404, error("NOT_FOUND", "接口不存在"));
        } catch (WorkService.WorkException error) {
            handle(error, res);
        }
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        if (userId == null) { send(res, 401, error("AUTH_REQUIRED", "请先登录后保存作品")); return; }
        String path = Objects.toString(req.getPathInfo(), "");
        try {
            JsonObject input = body(req);
            if (path.isEmpty() || path.equals("/")) {
                JsonObject design = input.has("design") && input.get("design").isJsonObject() ? input.getAsJsonObject("design") : null;
                String title = input.has("title") ? input.get("title").getAsString() : "";
                send(res, 201, WorkService.create(userId, title, design, assets()));
                return;
            }
            var publish = path.matches("/\\d{1,18}/publish") ? path : "";
            if (!publish.isEmpty()) {
                long workId = id(path.substring(1, path.indexOf("/publish")));
                boolean published = input.has("published") && input.get("published").getAsBoolean();
                String description = input.has("description") && !input.get("description").isJsonNull() ? input.get("description").getAsString() : "";
                send(res, 200, WorkService.publish(userId, workId, published, description));
                return;
            }
            var restore = path.matches("/\\d{1,18}/restore") ? path : "";
            if (!restore.isEmpty()) {
                long workId = id(path.substring(1, path.indexOf("/restore")));
                long versionId = input.has("versionId") ? Long.parseLong(input.get("versionId").getAsString()) : -1;
                int expected = input.has("expectedRevision") ? input.get("expectedRevision").getAsInt() : -1;
                if (versionId <= 0 || expected < 1) { send(res, 400, error("BAD_INPUT", "版本或 revision 参数无效")); return; }
                send(res, 200, WorkService.restore(userId, workId, versionId, expected, assets()));
                return;
            }
            if (path.matches("/[A-Za-z0-9-]{8,80}/publish")) {
                send(res, 400, error("WORK_NOT_SYNCED", "这件作品还没有同步到账户，请先在工坊保存版本"));
                return;
            }
            send(res, 404, error("NOT_FOUND", "接口不存在"));
        } catch (WorkService.WorkException error) {
            handle(error, res);
        } catch (IllegalArgumentException | JsonParseException error) {
            send(res, 400, error("BAD_INPUT", "请求内容无效"));
        }
    }

    @Override protected void doPut(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        if (userId == null) { send(res, 401, error("AUTH_REQUIRED", "请先登录后保存作品")); return; }
        String path = Objects.toString(req.getPathInfo(), "");
        if (!path.matches("/\\d{1,18}")) { send(res, 404, error("NOT_FOUND", "接口不存在")); return; }
        try {
            JsonObject input = body(req);
            JsonObject design = input.has("design") && input.get("design").isJsonObject() ? input.getAsJsonObject("design") : null;
            String title = input.has("title") ? input.get("title").getAsString() : "";
            int expected = input.has("expectedRevision") ? input.get("expectedRevision").getAsInt() : -1;
            if (expected < 1) { send(res, 400, error("BAD_INPUT", "expectedRevision 缺失")); return; }
            send(res, 200, WorkService.update(userId, id(path.substring(1)), expected, title, design, assets()));
        } catch (WorkService.WorkException error) {
            handle(error, res);
        } catch (IllegalArgumentException | JsonParseException error) {
            send(res, 400, error("BAD_INPUT", "请求内容无效"));
        }
    }

    @Override protected void doDelete(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        if (userId == null) { send(res, 401, error("AUTH_REQUIRED", "请先登录后删除作品")); return; }
        String path = Objects.toString(req.getPathInfo(), "");
        if (!path.matches("/\\d{1,18}")) { send(res, 404, error("NOT_FOUND", "接口不存在")); return; }
        try {
            WorkService.delete(userId, id(path.substring(1)));
            send(res, 200, Map.of("deleted", true));
        } catch (WorkService.WorkException error) {
            handle(error, res);
        }
    }
}
