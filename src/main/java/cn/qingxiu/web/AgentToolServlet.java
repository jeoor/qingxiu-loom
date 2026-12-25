package cn.qingxiu.web;

import cn.qingxiu.domain.CatalogSource;

import cn.qingxiu.domain.CatalogEntry;

import cn.qingxiu.config.AppConfig;
import cn.qingxiu.service.CatalogService;
import cn.qingxiu.service.CommunityService;
import cn.qingxiu.service.SiteCommandService;
import cn.qingxiu.service.WorkService;
import com.google.gson.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

/** Loopback-only internal tool endpoints for the Pi agent service: read-only retrieval and validated site plans. */
public final class AgentToolServlet extends HttpServlet {
    private final Gson gson = new Gson();
    private static final Gson NULL_GSON = new GsonBuilder().serializeNulls().create();

    private void send(HttpServletResponse res, int status, JsonElement body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.getWriter().write(gson.toJson(body));
    }

    private JsonObject error(String code) {
        JsonObject row = new JsonObject();
        row.addProperty("error", code);
        return row;
    }

    private JsonObject error(String code, String message) {
        JsonObject row = new JsonObject();
        row.addProperty("error", code);
        row.addProperty("message", message);
        return row;
    }

    private void sendPlanError(HttpServletResponse res, int status, String code, String message) throws IOException {
        JsonObject row = new JsonObject();
        row.addProperty("accepted", false);
        row.addProperty("error", code);
        row.addProperty("message", message);
        send(res, status, row);
    }

    private JsonObject body(HttpServletRequest req) throws IOException {
        byte[] bytes = req.getInputStream().readNBytes(32769);
        if (bytes.length > 32768) throw new IllegalArgumentException("body_too_large");
        String raw = new String(bytes, StandardCharsets.UTF_8);
        JsonElement value = raw.isBlank() ? new JsonObject() : JsonParser.parseString(raw);
        return value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    private String string(JsonObject row, String key) {
        JsonElement value = row.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    private int integer(JsonObject row, String key, int fallback, int minimum, int maximum) {
        try {
            JsonElement value = row.get(key);
            int number = value == null || value.isJsonNull() ? fallback : value.getAsInt();
            return Math.max(minimum, Math.min(maximum, number));
        } catch (RuntimeException error) {
            return fallback;
        }
    }

    private boolean authorized(HttpServletRequest req) {
        String remote = Objects.toString(req.getRemoteAddr(), "");
        if (!(remote.equals("127.0.0.1") || remote.equals("::1") || remote.equals("0:0:0:0:0:0:0:1"))) return false;
        String token = AppConfig.get("AGENT_INTERNAL_TOKEN", "");
        if (token.isBlank()) return false;
        String run = req.getHeader("X-Agent-Run");
        String timestamp = req.getHeader("X-Agent-Timestamp");
        String signature = req.getHeader("X-Agent-Signature");
        if (run == null || timestamp == null || signature == null) return false;
        if (!run.matches("[A-Za-z0-9_-]{8,80}") || !timestamp.matches("\\d{10,16}")) return false;
        try {
            long sent = Long.parseLong(timestamp);
            if (Math.abs(System.currentTimeMillis() - sent) > 60_000) return false;
            var mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = HexFormat.of().formatHex(mac.doFinal((run + "." + timestamp).getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), signature.getBytes(StandardCharsets.US_ASCII));
        } catch (Exception error) {
            return false;
        }
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        send(res, 405, error("METHOD_NOT_ALLOWED"));
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        if (!authorized(req)) { send(res, 403, error("INTERNAL_AUTH_FAILED")); return; }
        String path = Objects.toString(req.getPathInfo(), "");
        if (path.equals("/site-capabilities")) { siteCapabilities(req, res); return; }
        if (path.equals("/site-plan")) { sitePlan(req, res); return; }
        if (path.equals("/my-works")) { myWorks(req, res); return; }
        if (path.equals("/community-works")) { communityWorks(req, res); return; }
        if (path.equals("/work-comments")) { workComments(req, res); return; }
        try {
            JsonObject input = body(req);
            JsonObject output;
            if (path.equals("/sources")) output = sources(input);
            else if (path.equals("/assets")) output = assets(input);
            else if (path.equals("/dna")) output = dna(input);
            else { send(res, 404, error("TOOL_NOT_FOUND")); return; }
            send(res, 200, output);
        } catch (IllegalArgumentException error) {
            send(res, 400, error("BAD_INPUT"));
        } catch (IllegalStateException error) {
            send(res, 503, error("AGENT_DB_UNAVAILABLE"));
        } catch (RuntimeException error) {
            send(res, 500, error("TOOL_FAILED"));
        }
    }

    /** Authoritative v1 route/action whitelist; only a currently active run may read it. */
    private void siteCapabilities(HttpServletRequest req, HttpServletResponse res) throws IOException {
        AgentServlet.RunOwner owner = AgentServlet.runOwner(Objects.toString(req.getHeader("X-Agent-Run"), ""));
        if (owner == null) {
            send(res, 403, error("RUN_NOT_ACTIVE", "当前运行已结束或不存在，不能读取站点能力清单"));
            return;
        }
        send(res, 200, SiteCommandService.capabilities());
    }

    /** Validate and persist a site plan for the active run's user/session, never for body-supplied identity. */
    private void sitePlan(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String runId = Objects.toString(req.getHeader("X-Agent-Run"), "");
        AgentServlet.RunOwner owner = AgentServlet.runOwner(runId);
        if (owner == null) {
            sendPlanError(res, 403, "RUN_NOT_ACTIVE", "当前运行已结束或不存在，不能创建站点计划");
            return;
        }
        JsonObject input;
        try {
            input = body(req);
        } catch (IllegalArgumentException error) {
            sendPlanError(res, 400, "BAD_INPUT", "请求内容过大，站点计划必须保持在 32KB 以内");
            return;
        } catch (JsonParseException error) {
            sendPlanError(res, 400, "BAD_INPUT", "请求体不是合法 JSON");
            return;
        }
        try {
            CatalogService catalog = ApplicationData.catalog(getServletContext());
            JsonObject plan = SiteCommandService.createPlan(catalog, owner.userId(), owner.sessionId(), runId, input);
            JsonObject output = new JsonObject();
            output.addProperty("accepted", true);
            output.add("plan", plan);
            send(res, 200, output);
        } catch (SiteCommandService.SiteCommandException error) {
            sendPlanError(res, error.status(), error.code(), error.getMessage());
        } catch (SQLException | IllegalStateException error) {
            sendPlanError(res, 503, "DB_UNAVAILABLE", "计划存储暂不可用，请稍后重试");
        } catch (IOException error) {
            sendPlanError(res, 500, "TOOL_FAILED", "站点能力资料暂不可用");
        } catch (RuntimeException error) {
            sendPlanError(res, 500, "TOOL_FAILED", "创建站点计划失败");
        }
    }
    private void sendNulls(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.getWriter().write(NULL_GSON.toJson(body));
    }

    /** Current user's works (≤100) for the agent; identity comes only from the active run owner. */
    private void myWorks(HttpServletRequest req, HttpServletResponse res) throws IOException {
        AgentServlet.RunOwner owner = AgentServlet.runOwner(Objects.toString(req.getHeader("X-Agent-Run"), ""));
        if (owner == null) {
            send(res, 403, error("RUN_NOT_ACTIVE", "当前运行已结束或不存在，不能读取我的作品"));
            return;
        }
        if (owner.userId() == null) {
            send(res, 403, error("AUTH_REQUIRED", "请先登录后查看我的作品"));
            return;
        }
        try {
            List<Map<String,Object>> items = WorkService.agentWorks(owner.userId());
            Map<String,Object> output = new LinkedHashMap<>();
            output.put("items", items);
            output.put("count", items.size());
            sendNulls(res, 200, output);
        } catch (WorkService.WorkException failure) {
            if (failure.status() >= 500) send(res, 503, error("AGENT_DB_UNAVAILABLE", failure.getMessage()));
            else send(res, failure.status(), error(failure.code(), failure.getMessage()));
        } catch (IllegalStateException failure) {
            send(res, 503, error("AGENT_DB_UNAVAILABLE", "作品数据暂不可用"));
        } catch (RuntimeException failure) {
            send(res, 500, error("TOOL_FAILED", "读取作品失败"));
        }
    }

    /** Public gallery search for the agent; guests are allowed and body identity fields are ignored. */
    private void communityWorks(HttpServletRequest req, HttpServletResponse res) throws IOException {
        AgentServlet.RunOwner owner = AgentServlet.runOwner(Objects.toString(req.getHeader("X-Agent-Run"), ""));
        if (owner == null) {
            send(res, 403, error("RUN_NOT_ACTIVE", "当前运行已结束或不存在，不能搜索共创展厅"));
            return;
        }
        JsonObject input;
        try {
            input = body(req);
        } catch (IllegalArgumentException failure) {
            send(res, 400, error("BAD_INPUT", "请求内容过大"));
            return;
        } catch (JsonParseException failure) {
            send(res, 400, error("BAD_INPUT", "请求体不是合法 JSON"));
            return;
        }
        String query = "";
        if (input.has("query") && !input.get("query").isJsonNull()) {
            JsonElement value = input.get("query");
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                send(res, 400, error("BAD_INPUT", "query 必须是字符串"));
                return;
            }
            query = value.getAsString().strip();
            if (query.length() > 80) {
                send(res, 400, error("BAD_INPUT", "query 不能超过 80 字"));
                return;
            }
        }
        int limit = 5;
        if (input.has("limit") && !input.get("limit").isJsonNull()) {
            Integer parsed = smallLimit(input.get("limit"));
            if (parsed == null) {
                send(res, 400, error("BAD_INPUT", "limit 必须是 1–8 的整数"));
                return;
            }
            limit = parsed;
        }
        try {
            Map<String,Object> result = CommunityService.agentSearchPublicWorks(query, limit);
            sendNulls(res, 200, result);
        } catch (CommunityService.CommunityException failure) {
            if (failure.status() >= 500) send(res, 503, error("AGENT_DB_UNAVAILABLE", failure.getMessage()));
            else send(res, failure.status(), error(failure.code(), failure.getMessage()));
        } catch (IllegalStateException failure) {
            send(res, 503, error("AGENT_DB_UNAVAILABLE", "共创展厅暂不可用"));
        } catch (RuntimeException failure) {
            send(res, 500, error("TOOL_FAILED", "搜索共创展厅失败"));
        }
    }

    /** Public comment list (≤100) for the agent; non-public works are reported as WORK_NOT_PUBLIC. */
    private void workComments(HttpServletRequest req, HttpServletResponse res) throws IOException {
        AgentServlet.RunOwner owner = AgentServlet.runOwner(Objects.toString(req.getHeader("X-Agent-Run"), ""));
        if (owner == null) {
            send(res, 403, error("RUN_NOT_ACTIVE", "当前运行已结束或不存在，不能读取作品评论"));
            return;
        }
        JsonObject input;
        try {
            input = body(req);
        } catch (IllegalArgumentException failure) {
            send(res, 400, error("BAD_INPUT", "请求内容过大"));
            return;
        } catch (JsonParseException failure) {
            send(res, 400, error("BAD_INPUT", "请求体不是合法 JSON"));
            return;
        }
        String workId = "";
        if (input.has("workId") && !input.get("workId").isJsonNull()) {
            JsonElement value = input.get("workId");
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                String text = value.getAsString().strip();
                if (text.matches("[1-9]\\d{0,17}")) workId = text;
            }
        }
        if (workId.isEmpty()) {
            send(res, 400, error("BAD_INPUT", "workId 必须是 1–18 位数字字符串"));
            return;
        }
        try {
            Map<String,Object> result = CommunityService.agentComments(Long.parseLong(workId), owner.userId());
            sendNulls(res, 200, result);
        } catch (CommunityService.CommunityException failure) {
            if (failure.status() >= 500) send(res, 503, error("AGENT_DB_UNAVAILABLE", failure.getMessage()));
            else send(res, failure.status(), error(failure.code(), failure.getMessage()));
        } catch (IllegalStateException failure) {
            send(res, 503, error("AGENT_DB_UNAVAILABLE", "作品评论暂不可用"));
        } catch (RuntimeException failure) {
            send(res, 500, error("TOOL_FAILED", "读取作品评论失败"));
        }
    }

    private Integer smallLimit(JsonElement value) {
        if (value == null || !value.isJsonPrimitive()) return null;
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (!primitive.isNumber() && !primitive.isString()) return null;
        String raw = primitive.getAsString().strip();
        if (!raw.matches("[1-8]")) return null;
        return Integer.valueOf(raw);
    }

    private JsonObject sources(JsonObject input) throws IOException {
        String query = string(input, "query").strip();
        int limit = integer(input, "limit", 3, 1, 5);
        if (query.isEmpty() || query.length() > 80) throw new IllegalArgumentException("query");
        CatalogService catalog = ApplicationData.catalog(getServletContext());
        JsonArray items = new JsonArray();
        Set<String> seen = new LinkedHashSet<>();
        List<CatalogEntry> matches = new ArrayList<>(catalog.search(query, false));
        if (matches.isEmpty()) {
            for (String token : query.split("\\s+")) {
                if (token.length() >= 2) matches.addAll(catalog.search(token, false));
            }
        }
        for (CatalogEntry entry : matches) {
            for (String sourceId : entry.getSourceIds()) {
                if (items.size() >= limit) break;
                var source = catalog.getSources().stream().filter(item -> item.getId().equals(sourceId)).findFirst();
                if (source.isEmpty() || !seen.add(sourceId)) continue;
                JsonObject item = new JsonObject();
                item.addProperty("sourceId", sourceId);
                item.addProperty("title", source.get().getTitle());
                item.addProperty("publisher", source.get().getPublisher());
                item.addProperty("url", source.get().getUrl());
                item.addProperty("locator", source.get().getLocator());
                item.addProperty("verifiedAt", source.get().getVerifiedAt());
                item.addProperty("license", source.get().getLicense());
                item.addProperty("recordId", entry.getId());
                item.addProperty("recordName", entry.getName());
                item.addProperty("description", entry.getDescription());
                items.add(item);
            }
        }
        for (CatalogSource source : catalog.getSources()) {
            if (items.size() >= limit) break;
            if (!seen.add(source.getId())) continue;
            if (!(source.getTitle().contains(query) || source.getPublisher().contains(query) || source.getLocator().contains(query) || query.toUpperCase().contains(source.getId()))) continue;
            JsonObject item = new JsonObject();
            item.addProperty("sourceId", source.getId());
            item.addProperty("title", source.getTitle());
            item.addProperty("publisher", source.getPublisher());
            item.addProperty("url", source.getUrl());
            item.addProperty("locator", source.getLocator());
            item.addProperty("verifiedAt", source.getVerifiedAt());
            item.addProperty("license", source.getLicense());
            items.add(item);
        }
        JsonObject output = new JsonObject();
        output.addProperty("query", query);
        output.add("items", items);
        return output;
    }

    private JsonObject assets(JsonObject input) throws IOException {
        CatalogService catalog = ApplicationData.catalog(getServletContext());
        String query = string(input, "query").strip();
        String category = string(input, "category").strip();
        int limit = integer(input, "limit", 5, 1, 8);
        if (query.length() > 80 || category.length() > 20) throw new IllegalArgumentException("query");
        String term = query.toLowerCase(java.util.Locale.ROOT);
        List<CatalogEntry> matches = catalog.getAssets().stream()
            .filter(entry -> category.isEmpty() || entry.getCategory().equals(category))
            .filter(entry -> query.isEmpty() || (entry.getName() + " " + entry.getDescription() + " " + entry.getCategory())
                .toLowerCase(java.util.Locale.ROOT).contains(term))
            .limit(limit)
            .toList();
        JsonArray items = new JsonArray();
        for (CatalogEntry entry : matches) items.add(catalogItem(catalog, entry));
        JsonObject output = new JsonObject();
        output.addProperty("query", query);
        output.addProperty("category", category);
        output.addProperty("catalogVersion", catalog.getVersion());
        output.add("items", items);
        return output;
    }

    private JsonObject dna(JsonObject input) throws IOException {
        CatalogService catalog = ApplicationData.catalog(getServletContext());
        String patternId = string(input, "patternId").strip();
        if (!patternId.matches("[A-Za-z0-9_-]{1,80}")) throw new IllegalArgumentException("patternId");
        Optional<CatalogEntry> entry = catalog.findIdOrAsset(patternId);
        if (entry.isEmpty()) return error("PATTERN_NOT_FOUND");
        JsonObject item = catalogItem(catalog, entry.get());
        item.addProperty("catalogVersion", catalog.getVersion());
        return item;
    }

    /** Same DTO fields for both Agent tools; provenance/license come from the catalog entry. */
    private JsonObject catalogItem(CatalogService catalog, CatalogEntry entry) {
        JsonObject item = new JsonObject();
        item.addProperty("patternId", entry.getId());
        item.addProperty("assetId", entry.getAsset());
        item.addProperty("name", entry.getName());
        item.addProperty("category", entry.getCategory());
        item.addProperty("project", entry.getProject());
        item.addProperty("description", entry.getDescription());
        item.addProperty("region", entry.getRegion());
        item.addProperty("sourceType", entry.getSourceType());
        item.addProperty("sampleType", entry.getSampleType());
        item.addProperty("license", entry.getLicense());
        item.add("sourceIds", entry.sourceIdArray());
        JsonArray sources = new JsonArray();
        for (CatalogSource source : catalog.sourcesFor(entry)) {
            JsonObject row = new JsonObject();
            row.addProperty("sourceId", source.getId());
            row.addProperty("title", source.getTitle());
            row.addProperty("publisher", source.getPublisher());
            row.addProperty("url", source.getUrl());
            row.addProperty("locator", source.getLocator());
            row.addProperty("verifiedAt", source.getVerifiedAt());
            row.addProperty("license", source.getLicense());
            sources.add(row);
        }
        item.add("sources", sources);
        if (!entry.getSourceIds().isEmpty()) {
            String primaryId = entry.getSourceIds().get(0);
            catalog.getSources().stream().filter(source -> source.getId().equals(primaryId)).findFirst().ifPresent(source -> {
                item.addProperty("sourceTitle", source.getTitle());
                item.addProperty("sourceUrl", source.getUrl());
                item.addProperty("sourceLocator", source.getLocator());
            });
        }
        item.add("dna", entry.getDna());
        return item;
    }
}
