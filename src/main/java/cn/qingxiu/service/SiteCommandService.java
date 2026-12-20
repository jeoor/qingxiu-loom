package cn.qingxiu.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The single server-side authority for v1 site command plans: route/action whitelist,
 * parameter and target validation, canonical path generation, single-use persistence,
 * claim and result reporting. The model never invents URLs, selectors or identities;
 * it only submits a structured route/action plan that this service validates and binds
 * to the browser session that started the run.
 */
public final class SiteCommandService {
    /** Plans expire ten minutes after creation; the browser must claim them within this window. */
    public static final long TTL_MILLIS = 10 * 60 * 1000L;
    public static final int MAX_ACTIONS = 8;
    public static final int MAX_REASON = 300;
    public static final int MAX_PROPOSAL_LENGTH = 8_000;

    private static final Pattern ASSET_ID = Pattern.compile("[A-Za-z0-9_-]{1,80}");
    private static final Pattern PLAN_ID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern RUN_ID = Pattern.compile("[A-Za-z0-9_-]{8,80}");
    private static final Pattern POSITIVE_INT = Pattern.compile("[1-9]\\d{0,9}");
    private static final Pattern NUMERIC_ID = Pattern.compile("[1-9]\\d{0,17}");

    private static final Set<String> CATALOG_TYPES = Set.of("assets", "plates", "documents");
    private static final Set<String> CATALOG_CONTEXTS = Set.of("all", "patterns", "ritual", "background");
    private static final List<String> COMMUNITY_FILTERS = List.of("all", "new", "hot", "talk");
    private static final List<String> CHART_IDS = List.of("registry-chart", "asset-category-chart", "dna-dimension-chart", "sample-chart", "color-chart", "category-dna-chart");
    private static final List<String> STUDIO_VIEWS = List.of("flat", "3d");
    private static final List<String> NOTIFICATION_TYPES = List.of("NEW_WORK", "COMMENT", "REPLY", "LIKE");
    private static final Set<String> RESULT_STATUSES = Set.of("APPLIED", "FAILED", "CANCELLED");
    private static final Set<String> SERVER_FIELDS = Set.of("planId", "userId", "ownerId", "sessionId", "sessionHash", "runId", "expiresAt", "status", "path", "requiresConfirmation", "createdAt", "claimedAt", "completedAt");
    private static final Set<String> DB_CHECKED_ACTIONS = Set.of("works.publish", "works.unpublish", "works.delete", "works.restore_version", "community.comment", "community.set_like", "community.delete_comment");

    private static final Set<String> DESIGN_ACTION_TYPES = Set.of("CLEAR_CANVAS", "ADD_MOTIF", "UPDATE_MOTIF", "REMOVE_MOTIF", "DUPLICATE_MOTIF", "REORDER_MOTIF", "SET_CANVAS", "SET_BACKGROUND");
    private static final Set<String> DESIGN_ACTION_FIELDS = Set.of("type", "objectId", "assetId", "x", "y", "width", "height", "rotation", "flipX", "flipY", "color", "background", "position");

    private static final String LOCK_SQL = "SELECT owner_id, session_hash, status, plan_json, UNIX_TIMESTAMP(expires_at) AS expires_epoch FROM ai_site_command_plan WHERE id=? FOR UPDATE";

    /** One validated route parameter definition; shared by capabilities output and whitelist checks. */
    private record ParamDef(String name, String type, List<String> values, boolean required, int maxLength, String note) { }

    private record RouteMeta(String name, String path, String description, List<ParamDef> params) { }

    private record ActionDef(String type, String route, boolean confirmation, boolean requiresAuth, String description, List<ParamDef> params) { }

    private record RouteValue(String name, JsonObject params, String path) { }

    private record PlanRow(Long ownerId, String sessionHash, String status, String planJson, long expiresAt) { }

    private static final Map<String, RouteMeta> ROUTES = buildRoutes();
    private static final Map<String, ActionDef> ACTIONS = buildActions();

    private SiteCommandService() { }

    /** A validation or state failure with an explicit HTTP status and stable error code. */
    public static final class SiteCommandException extends Exception {
        private final int status;
        private final String code;

        public SiteCommandException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        public int status() { return status; }

        public String code() { return code; }
    }

    private static ParamDef stringParam(String name, boolean required, int maxLength, String note) {
        return new ParamDef(name, "string", List.of(), required, maxLength, note);
    }

    private static ParamDef intParam(String name, String note) {
        return new ParamDef(name, "integer", List.of(), false, 0, note);
    }

    private static ParamDef enumParam(String name, boolean required, List<String> values, String note) {
        return new ParamDef(name, "enum", values, required, 0, note);
    }

    private static ParamDef boolParam(String name, boolean required, String note) {
        return new ParamDef(name, "boolean", List.of(), required, 0, note);
    }

    private static ParamDef idParam(String name, boolean required, String note) {
        return new ParamDef(name, "id", List.of(), required, 18, note);
    }

    private static ParamDef objectParam(String name, boolean required, String note) {
        return new ParamDef(name, "object", List.of(), required, 0, note);
    }

    private static Map<String, RouteMeta> buildRoutes() {
        Map<String, RouteMeta> rows = new LinkedHashMap<>();
        addRoute(rows, new RouteMeta("home", "/home", "数字展厅首页", List.of()));
        addRoute(rows, new RouteMeta("catalog", "/catalog", "纹样图鉴、原始图版与资料检索", List.of(
            enumParam("type", false, List.of("assets", "plates", "documents"), "资料类型，默认 assets"),
            stringParam("q", false, 100, "搜索词，最多 100 字"),
            enumParam("context", false, List.of("all", "patterns", "ritual", "background"), "仅 type=plates 可用；图版语境，默认 all"),
            intParam("p", "仅 type=plates 可用；正整数页码，默认 1")
        )));
        addRoute(rows, new RouteMeta("pattern", "/patterns/{assetId}", "单个纹样档案与来源对照", List.of(
            stringParam("assetId", true, 80, "现有图鉴纹样的 assetId（来自 search_motif_assets）")
        )));
        addRoute(rows, new RouteMeta("plate", "/plates/{plateId}", "原始图版详情", List.of(
            stringParam("plateId", true, 80, "现有原始图版 ID")
        )));
        addRoute(rows, new RouteMeta("studio", "/studio", "数字共创工坊", List.of(
            stringParam("motif", false, 80, "可选；现有工坊素材 assetId，给出时会自动加入画布")
        )));
        addRoute(rows, new RouteMeta("works", "/works", "我的作品与版本历史", List.of()));
        addRoute(rows, new RouteMeta("account", "/account", "个人中心", List.of()));
        addRoute(rows, new RouteMeta("community", "/community", "共创展厅", List.of(
            intParam("p", "正整数页码，默认 1"),
            stringParam("work", false, 18, "公开作品 ID（数字）")
        )));
        addRoute(rows, new RouteMeta("insights", "/insights", "数据洞察", List.of()));
        addRoute(rows, new RouteMeta("assistant", "/assistant", "AI 工作台", List.of()));
        return Collections.unmodifiableMap(rows);
    }

    private static void addRoute(Map<String, RouteMeta> rows, RouteMeta route) {
        rows.put(route.name(), route);
    }

    private static Map<String, ActionDef> buildActions() {
        Map<String, ActionDef> rows = new LinkedHashMap<>();
        addAction(rows, new ActionDef("catalog.open_quick_view", "catalog", false, false, "在当前图鉴页打开指定纹样的展签快看弹层", List.of(
            stringParam("assetId", true, 80, "现有图鉴纹样 assetId")
        )));
        addAction(rows, new ActionDef("pattern.open_reference", "pattern", false, false, "在当前纹样页打开来源/完整研究图对照", List.of()));
        addAction(rows, new ActionDef("community.set_filter", "community", false, false, "切换共创展厅筛选", List.of(
            enumParam("filter", true, COMMUNITY_FILTERS, "all=全部、new=最新、hot=最热、talk=有讨论")
        )));
        addAction(rows, new ActionDef("assistant.new_chat", "assistant", false, false, "在 AI 工作台开始新对话", List.of()));
        addAction(rows, new ActionDef("insights.focus_chart", "insights", false, false, "滚动到并高亮指定数据图表", List.of(
            enumParam("chartId", true, CHART_IDS, "图表容器 ID")
        )));
        addAction(rows, new ActionDef("studio.apply_proposal", "studio", true, false, "在工坊应用本轮设计提案（需确认后执行）", List.of(
            objectParam("proposal", true, "由 Agent 从 propose_design_edit 注入；含 summary（≤300 字）与 actions[1..6]")
        )));
        addAction(rows, new ActionDef("studio.switch_view", "studio", false, false, "切换工坊平面/3D 预览", List.of(
            enumParam("view", true, STUDIO_VIEWS, "flat=平面编辑、3d=3D 预览")
        )));
        addAction(rows, new ActionDef("studio.undo", "studio", false, false, "撤销上一步画布操作", List.of()));
        addAction(rows, new ActionDef("studio.redo", "studio", false, false, "重做画布操作", List.of()));
        addAction(rows, new ActionDef("studio.save_design", "studio", true, false, "保存当前作品或另存副本（需确认后执行）", List.of(
            boolParam("copy", false, "true=另存副本，默认 false")
        )));
        addAction(rows, new ActionDef("studio.export_png", "studio", false, false, "导出当前设计为 PNG", List.of()));
        addAction(rows, new ActionDef("studio.export_json", "studio", false, false, "导出当前设计参数与来源引用为 JSON 文件", List.of()));
        addAction(rows, new ActionDef("studio.print_papercraft", "studio", false, false, "按当前创作生成 3 页 A4 纸模并打开浏览器打印对话框（由用户在系统打印框中确认）", List.of()));
        addAction(rows, new ActionDef("studio.arrange", "studio", true, false, "对指定图案做环绕/行列排布（需确认；只复制所选图案，其余图层保留）", List.of(
            stringParam("objectId", true, 80, "当前画布图案 ID，必须来自 design.objects[].id"),
            enumParam("kind", true, List.of("ring", "grid"), "ring=环绕、grid=行列"),
            intParam("count", "环绕总枚数 2–12"),
            intParam("rows", "行列排布行数 1–4"),
            intParam("columns", "行列排布列数 1–4"),
            intParam("gap", "图案间距 8–80，默认 24")
        )));
        addAction(rows, new ActionDef("works.publish", "works", true, true, "发布作品到共创展厅（需确认；仅作品所有者）", List.of(
            idParam("workId", true, "1–18 位数字作品 ID（来自 list_my_works）"),
            stringParam("description", false, 800, "发布简介，可选，≤800 字；缺省时页面沿用现有简介")
        )));
        addAction(rows, new ActionDef("works.unpublish", "works", true, true, "撤回发表（需确认；作品保留，仅从展厅隐藏）", List.of(
            idParam("workId", true, "1–18 位数字作品 ID（来自 list_my_works）")
        )));
        addAction(rows, new ActionDef("works.delete", "works", true, true, "删除作品及其版本/评论/点赞/通知（需确认；不可恢复）", List.of(
            idParam("workId", true, "1–18 位数字作品 ID（来自 list_my_works）")
        )));
        addAction(rows, new ActionDef("works.restore_version", "works", true, true, "恢复历史版本为新的当前版本（需确认；原历史保留）", List.of(
            idParam("workId", true, "1–18 位数字作品 ID（来自 list_my_works）"),
            idParam("versionId", true, "1–18 位数字历史版本 ID（来自 list_my_works 的 versions）")
        )));
        addAction(rows, new ActionDef("community.comment", "community", true, false, "在公开作品下发表评论或回复（需确认；游客可用）", List.of(
            idParam("workId", true, "1–18 位数字公开作品 ID（来自 search_community_works）"),
            stringParam("body", true, 500, "评论正文，1–500 字纯文本"),
            idParam("parentId", false, "可选；回复目标评论 ID（来自 list_work_comments，须属于同一作品）")
        )));
        addAction(rows, new ActionDef("community.set_like", "community", false, false, "给公开作品点赞或取消点赞（游客可用）", List.of(
            idParam("workId", true, "1–18 位数字公开作品 ID（来自 search_community_works）"),
            boolParam("liked", true, "true=点赞，false=取消点赞")
        )));
        addAction(rows, new ActionDef("community.delete_comment", "community", true, true, "删除自己在公开作品下的评论（需确认；不可恢复；仅当前登录用户自己的未删除评论）", List.of(
            idParam("workId", true, "1–18 位数字公开作品 ID（来自 search_community_works）"),
            idParam("commentId", true, "1–18 位数字评论 ID（来自 list_work_comments，须为当前登录用户自己的评论）")
        )));
        addAction(rows, new ActionDef("account.open_settings", "account", false, true, "打开当前账户的消息提醒设置", List.of()));
        addAction(rows, new ActionDef("account.set_notification", "account", false, true, "开启或关闭当前账户的一类消息提醒", List.of(
            enumParam("notificationType", true, NOTIFICATION_TYPES, "NEW_WORK=展厅新作品提醒、COMMENT=评论提醒、REPLY=回复提醒、LIKE=点赞提醒"),
            boolParam("enabled", true, "true=开启，false=关闭")
        )));
        return Collections.unmodifiableMap(rows);
    }

    private static void addAction(Map<String, ActionDef> rows, ActionDef action) {
        rows.put(action.type(), action);
    }

    /** Versioned authoritative capability list for the agent and the browser. */
    public static JsonObject capabilities() {
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        JsonArray routes = new JsonArray();
        for (RouteMeta route : ROUTES.values()) {
            JsonObject row = new JsonObject();
            row.addProperty("name", route.name());
            row.addProperty("path", route.path());
            row.addProperty("description", route.description());
            row.add("params", paramsSchema(route.params()));
            routes.add(row);
        }
        root.add("routes", routes);
        JsonArray actions = new JsonArray();
        for (ActionDef action : ACTIONS.values()) {
            JsonObject row = new JsonObject();
            row.addProperty("type", action.type());
            row.addProperty("route", action.route());
            row.addProperty("requiresConfirmation", action.confirmation());
            row.addProperty("requiresAuth", action.requiresAuth());
            row.addProperty("description", action.description());
            row.add("params", paramsSchema(action.params()));
            actions.add(row);
        }
        root.add("actions", actions);
        JsonObject limits = new JsonObject();
        limits.addProperty("maxActions", MAX_ACTIONS);
        limits.addProperty("ttlSeconds", TTL_MILLIS / 1000);
        root.add("limits", limits);
        return root;
    }

    private static JsonObject paramsSchema(List<ParamDef> params) {
        JsonObject schema = new JsonObject();
        for (ParamDef param : params) {
            JsonObject row = new JsonObject();
            boolean numericId = "id".equals(param.type());
            row.addProperty("type", numericId ? "string" : param.type());
            if (numericId) row.addProperty("pattern", "^[1-9][0-9]{0,17}$");
            if (param.required()) row.addProperty("required", true);
            if (!param.values().isEmpty()) {
                JsonArray values = new JsonArray();
                for (String value : param.values()) values.add(value);
                row.add("values", values);
            }
            if (param.maxLength() > 0) row.addProperty("maxLength", param.maxLength());
            if (param.note() != null && !param.note().isBlank()) row.addProperty("description", param.note());
            schema.add(param.name(), row);
        }
        return schema;
    }

    /** SHA-256 hex of the server-side session id; raw session ids are never persisted. */
    public static String sessionHash(String sessionId) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.valueOf(sessionId).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    /**
     * Validate a submitted plan and persist it as PLANNED. The caller supplies the owner
     * and session taken from the active in-memory run, never from the request body.
     */
    public static JsonObject createPlan(CatalogService catalog, Long userId, String sessionId, String runId, JsonObject input) throws SiteCommandException, SQLException {
        if (catalog == null) throw new IllegalStateException("catalog unavailable");
        if (input == null) throw new SiteCommandException(400, "BAD_INPUT", "请求体必须是 JSON 对象");
        if (sessionId == null || sessionId.isBlank()) throw new SiteCommandException(503, "SESSION_UNAVAILABLE", "无法确定当前会话，不能创建站点计划");
        if (runId == null || !RUN_ID.matcher(runId).matches()) throw new SiteCommandException(400, "BAD_RUN", "运行标识不合法");
        for (String key : input.keySet()) {
            if (key.equals("route") || key.equals("actions") || key.equals("reason")) continue;
            if (SERVER_FIELDS.contains(key)) throw new SiteCommandException(400, "UNKNOWN_FIELD", "字段「" + key + "」由服务端生成，不能在站点计划中提交");
            throw new SiteCommandException(400, "UNKNOWN_FIELD", "站点计划不支持字段「" + key + "」；仅支持 route、actions、reason");
        }
        JsonElement routeValue = input.get("route");
        if (routeValue == null || !routeValue.isJsonObject()) throw new SiteCommandException(400, "BAD_ROUTE", "route 必须是包含 name、params 的对象");
        RouteValue route = validateRoute(routeValue.getAsJsonObject(), catalog);
        JsonArray actions = validateActions(input.get("actions"), route.name(), catalog);
        String reason = validateReason(input.get("reason"));
        validateActionTargets(actions, userId);

        boolean requiresConfirmation = false;
        for (JsonElement item : actions) {
            ActionDef def = ACTIONS.get(item.getAsJsonObject().get("type").getAsString());
            if (def != null && def.confirmation()) { requiresConfirmation = true; break; }
        }

        String planId = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        long expiresAt = now + TTL_MILLIS;
        JsonObject plan = new JsonObject();
        plan.addProperty("planId", planId);
        JsonObject routeOut = new JsonObject();
        routeOut.addProperty("name", route.name());
        routeOut.add("params", route.params());
        plan.add("route", routeOut);
        plan.addProperty("path", route.path());
        plan.add("actions", actions);
        plan.addProperty("reason", reason);
        plan.addProperty("requiresConfirmation", requiresConfirmation);
        plan.addProperty("expiresAt", expiresAt);

        String sql = "INSERT INTO ai_site_command_plan (id, owner_id, session_hash, run_id, route_name, target_path, plan_json, status, created_at, expires_at) "
            + "VALUES (?,?,?,?,?,?,?,'PLANNED',CURRENT_TIMESTAMP(3),FROM_UNIXTIME(? / 1000))";
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, planId);
            if (userId == null) ps.setNull(2, Types.BIGINT); else ps.setLong(2, userId);
            ps.setString(3, sessionHash(sessionId));
            ps.setString(4, runId);
            ps.setString(5, route.name());
            ps.setString(6, route.path());
            ps.setString(7, plan.toString());
            ps.setLong(8, expiresAt);
            ps.executeUpdate();
        }
        return plan;
    }

    /**
     * Atomically consume a PLANNED plan for the owning session. The returned canonical plan
     * is exactly what was persisted (plus the authoritative expiry).
     */
    public static JsonObject claimPlan(String planId, Long userId, String sessionId) throws SiteCommandException, SQLException {
        String id = normalizePlanId(planId);
        String hash = sessionHash(sessionId);
        try (Connection con = Db.connection()) {
            con.setAutoCommit(false);
            boolean committed = false;
            try {
                PlanRow row = lockRow(con, id);
                if (row == null) throw notFound();
                if (!owned(row, userId, hash)) throw forbidden();
                long now = System.currentTimeMillis();
                if ("PLANNED".equals(row.status())) {
                    if (row.expiresAt() <= now) {
                        markExpired(con, id, now);
                        con.commit();
                        committed = true;
                        throw new SiteCommandException(410, "PLAN_EXPIRED", "站点计划已过期，请重新向 AI 发起请求");
                    }
                    try (PreparedStatement ps = con.prepareStatement("UPDATE ai_site_command_plan SET status='CLAIMED', claimed_at=FROM_UNIXTIME(? / 1000) WHERE id=? AND status='PLANNED'")) {
                        ps.setLong(1, now);
                        ps.setString(2, id);
                        if (ps.executeUpdate() != 1) throw new SiteCommandException(409, "PLAN_ALREADY_CLAIMED", "站点计划已被领取，不能重复使用");
                    }
                    con.commit();
                    committed = true;
                    JsonObject plan = parsePlan(row.planJson(), id);
                    plan.addProperty("expiresAt", row.expiresAt());
                    return plan;
                }
                if ("EXPIRED".equals(row.status())) throw new SiteCommandException(410, "PLAN_EXPIRED", "站点计划已过期，请重新向 AI 发起请求");
                if ("CLAIMED".equals(row.status())) throw new SiteCommandException(409, "PLAN_ALREADY_CLAIMED", "站点计划已被领取，不能重复使用");
                throw new SiteCommandException(409, "PLAN_ALREADY_FINISHED", "站点计划已结束，不能再次领取");
            } finally {
                if (!committed) {
                    try { con.rollback(); } catch (SQLException ignored) { }
                }
            }
        }
    }

    /** Record the terminal status of a claimed plan: APPLIED, FAILED or CANCELLED. */
    public static void reportResult(String planId, Long userId, String sessionId, String status, String error) throws SiteCommandException, SQLException {
        if (status == null || !RESULT_STATUSES.contains(status)) throw new SiteCommandException(400, "BAD_STATUS", "status 只能是 APPLIED、FAILED 或 CANCELLED");
        String id = normalizePlanId(planId);
        String hash = sessionHash(sessionId);
        String normalizedError = "APPLIED".equals(status) ? null : normalizeError(error);
        try (Connection con = Db.connection()) {
            con.setAutoCommit(false);
            boolean committed = false;
            try {
                PlanRow row = lockRow(con, id);
                if (row == null) throw notFound();
                if (!owned(row, userId, hash)) throw forbidden();
                long now = System.currentTimeMillis();
                if ("CLAIMED".equals(row.status())) {
                    try (PreparedStatement ps = con.prepareStatement("UPDATE ai_site_command_plan SET status=?, completed_at=FROM_UNIXTIME(? / 1000), error=? WHERE id=? AND status='CLAIMED'")) {
                        ps.setString(1, status);
                        ps.setLong(2, now);
                        if (normalizedError == null) ps.setNull(3, Types.VARCHAR); else ps.setString(3, normalizedError);
                        ps.setString(4, id);
                        if (ps.executeUpdate() != 1) throw new SiteCommandException(409, "PLAN_ALREADY_FINISHED", "站点计划已结束，不能重复上报结果");
                    }
                    con.commit();
                    committed = true;
                    return;
                }
                if ("PLANNED".equals(row.status())) {
                    if (row.expiresAt() <= now) {
                        markExpired(con, id, now);
                        con.commit();
                        committed = true;
                        throw new SiteCommandException(410, "PLAN_EXPIRED", "站点计划已过期，请重新向 AI 发起请求");
                    }
                    throw new SiteCommandException(409, "PLAN_NOT_CLAIMED", "站点计划尚未领取，不能上报结果");
                }
                if ("EXPIRED".equals(row.status())) throw new SiteCommandException(410, "PLAN_EXPIRED", "站点计划已过期，请重新向 AI 发起请求");
                throw new SiteCommandException(409, "PLAN_ALREADY_FINISHED", "站点计划已结束，不能重复上报结果");
            } finally {
                if (!committed) {
                    try { con.rollback(); } catch (SQLException ignored) { }
                }
            }
        }
    }

    private static String normalizePlanId(String planId) throws SiteCommandException {
        if (planId != null && PLAN_ID.matcher(planId).matches()) return planId.toLowerCase(Locale.ROOT);
        throw notFound();
    }

    private static PlanRow lockRow(Connection con, String id) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(LOCK_SQL)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                long ownerRaw = rs.getLong("owner_id");
                Long ownerId = rs.wasNull() ? null : ownerRaw;
                BigDecimal expiresEpoch = rs.getBigDecimal("expires_epoch");
                long expiresAt = expiresEpoch == null ? 0L : expiresEpoch.movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValue();
                return new PlanRow(ownerId, rs.getString("session_hash"), rs.getString("status"), rs.getString("plan_json"), expiresAt);
            }
        }
    }

    private static boolean owned(PlanRow row, Long userId, String sessionHash) {
        if (!row.sessionHash().equals(sessionHash)) return false;
        if (row.ownerId() == null) return userId == null;
        return userId != null && row.ownerId().equals(userId);
    }

    private static void markExpired(Connection con, String id, long now) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("UPDATE ai_site_command_plan SET status='EXPIRED', completed_at=FROM_UNIXTIME(? / 1000) WHERE id=? AND status='PLANNED'")) {
            ps.setLong(1, now);
            ps.setString(2, id);
            ps.executeUpdate();
        }
    }

    private static JsonObject parsePlan(String json, String planId) throws SiteCommandException {
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (parsed.isJsonObject()) {
                JsonObject plan = parsed.getAsJsonObject();
                plan.addProperty("planId", planId);
                return plan;
            }
        } catch (RuntimeException ignored) { }
        throw new SiteCommandException(500, "PLAN_CORRUPT", "站点计划数据损坏，无法领取");
    }

    private static String normalizeError(String error) {
        if (error == null) return null;
        String text = error.strip().replaceAll("[\\p{Cntrl}]+", " ");
        if (text.isEmpty()) return null;
        return text.length() > 300 ? text.substring(0, 300) : text;
    }

    private static SiteCommandException notFound() {
        return new SiteCommandException(404, "PLAN_NOT_FOUND", "站点计划不存在或已被清理");
    }

    private static SiteCommandException forbidden() {
        return new SiteCommandException(403, "PLAN_FORBIDDEN", "该站点计划不属于当前会话，无法操作");
    }

    private static SiteCommandException invalid(String code, String message) {
        return new SiteCommandException(400, code, message);
    }

    private static String validateReason(JsonElement value) throws SiteCommandException {
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw invalid("BAD_REASON", "reason 必须是 1–300 字的说明文本");
        }
        String reason = value.getAsString().strip();
        if (reason.isEmpty() || reason.length() > MAX_REASON) throw invalid("BAD_REASON", "reason 必须是 1–300 字的说明文本");
        return reason;
    }

    private static RouteValue validateRoute(JsonObject route, CatalogService catalog) throws SiteCommandException {
        for (String key : route.keySet()) {
            if (!key.equals("name") && !key.equals("params")) throw invalid("UNKNOWN_FIELD", "route 不支持字段「" + key + "」；仅支持 name、params");
        }
        JsonElement nameValue = route.get("name");
        String name = nameValue != null && nameValue.isJsonPrimitive() && nameValue.getAsJsonPrimitive().isString() ? nameValue.getAsString().strip() : "";
        if (name.isEmpty()) throw invalid("BAD_ROUTE", "route.name 必须是非空字符串");
        RouteMeta meta = ROUTES.get(name);
        if (meta == null) throw invalid("UNKNOWN_ROUTE", "未知路由「" + name + "」；允许的路由：" + String.join("、", ROUTES.keySet()));
        JsonElement paramsValue = route.get("params");
        JsonObject params;
        if (paramsValue == null || paramsValue.isJsonNull()) params = new JsonObject();
        else if (paramsValue.isJsonObject()) params = paramsValue.getAsJsonObject();
        else throw invalid("BAD_PARAMS", "route.params 必须是对象");

        Set<String> allowed = new LinkedHashSet<>();
        for (ParamDef param : meta.params()) allowed.add(param.name());
        for (String key : params.keySet()) {
            if (!allowed.contains(key)) {
                throw invalid("UNKNOWN_PARAM", "路由 " + name + " 不支持参数「" + key + "」" + (allowed.isEmpty() ? "" : "；可用参数：" + String.join("、", allowed)));
            }
        }

        return switch (name) {
            case "home" -> new RouteValue(name, new JsonObject(), "/home");
            case "works" -> new RouteValue(name, new JsonObject(), "/works");
            case "account" -> new RouteValue(name, new JsonObject(), "/account");
            case "insights" -> new RouteValue(name, new JsonObject(), "/insights");
            case "assistant" -> new RouteValue(name, new JsonObject(), "/assistant");
            case "catalog" -> catalogRoute(params);
            case "pattern" -> patternRoute(params, catalog);
            case "plate" -> plateRoute(params, catalog);
            case "studio" -> studioRoute(params, catalog);
            case "community" -> communityRoute(params);
            default -> throw invalid("UNKNOWN_ROUTE", "未知路由「" + name + "」");
        };
    }

    private static RouteValue catalogRoute(JsonObject params) throws SiteCommandException {
        String type = null;
        if (present(params, "type")) {
            type = paramString(params.get("type"), "type").strip();
            if (!CATALOG_TYPES.contains(type)) throw invalid("BAD_PARAM", "参数 type 只能是 assets、plates、documents");
        }
        boolean plates = "plates".equals(type);
        String q = null;
        if (present(params, "q")) {
            q = paramString(params.get("q"), "q").strip();
            if (q.length() > 100) throw invalid("BAD_PARAM", "参数 q 不能超过 100 字");
            if (q.isEmpty()) q = null;
        }
        String context = null;
        if (present(params, "context")) {
            if (!plates) throw invalid("PARAM_NOT_ALLOWED", "参数 context 仅在 catalog 的 type=plates 时可用");
            context = paramString(params.get("context"), "context").strip();
            if (!CATALOG_CONTEXTS.contains(context)) throw invalid("BAD_PARAM", "参数 context 只能是 all、patterns、ritual、background");
        }
        Integer page = null;
        if (present(params, "p")) {
            if (!plates) throw invalid("PARAM_NOT_ALLOWED", "参数 p 仅在 catalog 的 type=plates 时可用");
            page = positiveInt(params.get("p"), "p");
        }
        JsonObject normalized = new JsonObject();
        List<String> query = new ArrayList<>();
        if (type != null) { normalized.addProperty("type", type); query.add("type=" + urlEncode(type)); }
        if (q != null) { normalized.addProperty("q", q); query.add("q=" + urlEncode(q)); }
        if (context != null) { normalized.addProperty("context", context); query.add("context=" + urlEncode(context)); }
        if (page != null) { normalized.addProperty("p", page); query.add("p=" + page); }
        return new RouteValue("catalog", normalized, "/catalog" + (query.isEmpty() ? "" : "?" + String.join("&", query)));
    }

    private static RouteValue patternRoute(JsonObject params, CatalogService catalog) throws SiteCommandException {
        String assetId = requiredParam(params, "pattern", "assetId");
        requireAssetId(assetId, "assetId");
        if (!assetExists(catalog, assetId)) throw invalid("ASSET_NOT_FOUND", "纹样素材「" + assetId + "」不存在或未通过核验");
        JsonObject normalized = new JsonObject();
        normalized.addProperty("assetId", assetId);
        return new RouteValue("pattern", normalized, "/patterns/" + encodePathSegment(assetId));
    }

    private static RouteValue plateRoute(JsonObject params, CatalogService catalog) throws SiteCommandException {
        String plateId = requiredParam(params, "plate", "plateId");
        if (!ASSET_ID.matcher(plateId).matches()) throw invalid("BAD_PARAM", "参数 plateId 格式不合法");
        if (catalog.findPlate(plateId).isEmpty()) throw invalid("PLATE_NOT_FOUND", "原始图版「" + plateId + "」不存在");
        JsonObject normalized = new JsonObject();
        normalized.addProperty("plateId", plateId);
        return new RouteValue("plate", normalized, "/plates/" + encodePathSegment(plateId));
    }

    private static RouteValue studioRoute(JsonObject params, CatalogService catalog) throws SiteCommandException {
        JsonObject normalized = new JsonObject();
        StringBuilder path = new StringBuilder("/studio");
        if (present(params, "motif")) {
            String motif = paramString(params.get("motif"), "motif").strip();
            if (!motif.isEmpty()) {
                requireAssetId(motif, "motif");
                if (!studioAssetExists(catalog, motif)) throw invalid("STUDIO_ASSET_NOT_FOUND", "工坊素材「" + motif + "」不存在或尚不可用于共创工坊");
                normalized.addProperty("motif", motif);
                path.append("?motif=").append(urlEncode(motif));
            }
        }
        return new RouteValue("studio", normalized, path.toString());
    }

    private static RouteValue communityRoute(JsonObject params) throws SiteCommandException {
        Integer page = null;
        String work = null;
        if (present(params, "p")) page = positiveInt(params.get("p"), "p");
        if (present(params, "work")) {
            JsonElement value = params.get("work");
            String raw = null;
            if (value.isJsonPrimitive() && (value.getAsJsonPrimitive().isNumber() || value.getAsJsonPrimitive().isString())) raw = value.getAsString().strip();
            if (raw == null || !NUMERIC_ID.matcher(raw).matches()) throw invalid("BAD_PARAM", "参数 work 必须是 1–18 位正整数作品 ID");
            work = raw;
        }
        JsonObject normalized = new JsonObject();
        List<String> query = new ArrayList<>();
        if (page != null) { normalized.addProperty("p", page); query.add("p=" + page); }
        if (work != null) { normalized.addProperty("work", work); query.add("work=" + urlEncode(work)); }
        return new RouteValue("community", normalized, "/community" + (query.isEmpty() ? "" : "?" + String.join("&", query)));
    }

    private static String requiredParam(JsonObject params, String route, String name) throws SiteCommandException {
        if (!present(params, name)) throw invalid("MISSING_PARAM", "路由 " + route + " 缺少必填参数 " + name);
        return paramString(params.get(name), name).strip();
    }

    private static boolean present(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull();
    }

    private static String paramString(JsonElement value, String label) throws SiteCommandException {
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw invalid("BAD_PARAM", "参数 " + label + " 必须是字符串");
        }
        return value.getAsString();
    }

    private static int positiveInt(JsonElement value, String label) throws SiteCommandException {
        String raw = null;
        if (value != null && value.isJsonPrimitive()) {
            JsonPrimitive primitive = value.getAsJsonPrimitive();
            if (primitive.isNumber() || primitive.isString()) raw = primitive.getAsString().strip();
        }
        if (raw == null || !POSITIVE_INT.matcher(raw).matches()) throw invalid("BAD_PARAM", "参数 " + label + " 必须是正整数");
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException error) {
            throw invalid("BAD_PARAM", "参数 " + label + " 必须是正整数");
        }
    }

    private static void requireAssetId(String value, String label) throws SiteCommandException {
        if (value == null || !ASSET_ID.matcher(value).matches()) throw invalid("BAD_PARAM", "参数 " + label + " 格式不合法");
    }

    private static boolean assetExists(CatalogService catalog, String assetId) {
        return catalog.getAssets().stream().anyMatch(entry -> assetId.equals(entry.getId()) || assetId.equals(entry.getAsset()));
    }

    private static boolean studioAssetExists(CatalogService catalog, String assetId) {
        return catalog.getWorkbenchAssets().stream().anyMatch(entry -> assetId.equals(entry.getId()) || assetId.equals(entry.getAsset()));
    }

    private static JsonArray validateActions(JsonElement rawActions, String routeName, CatalogService catalog) throws SiteCommandException {
        JsonArray normalized = new JsonArray();
        if (rawActions == null || rawActions.isJsonNull()) return normalized;
        if (!rawActions.isJsonArray()) throw invalid("BAD_ACTIONS", "actions 必须是数组");
        JsonArray actions = rawActions.getAsJsonArray();
        if (actions.size() > MAX_ACTIONS) throw invalid("TOO_MANY_ACTIONS", "actions 最多 " + MAX_ACTIONS + " 个");
        for (int index = 0; index < actions.size(); index++) {
            JsonElement element = actions.get(index);
            if (!element.isJsonObject()) throw invalid("BAD_ACTION", "第 " + (index + 1) + " 个动作必须是对象");
            JsonObject action = element.getAsJsonObject();
            JsonElement typeValue = action.get("type");
            String type = typeValue != null && typeValue.isJsonPrimitive() && typeValue.getAsJsonPrimitive().isString() ? typeValue.getAsString().strip() : "";
            if (type.isEmpty()) throw invalid("BAD_ACTION", "第 " + (index + 1) + " 个动作缺少 type");
            ActionDef def = ACTIONS.get(type);
            if (def == null) throw invalid("UNKNOWN_ACTION", "未知动作「" + type + "」；可用动作：" + String.join("、", ACTIONS.keySet()));
            if (!def.route().equals(routeName)) throw invalid("ACTION_ROUTE_MISMATCH", "动作「" + type + "」属于路由 " + def.route() + "，不能用于路由 " + routeName);
            Set<String> allowedParams = new LinkedHashSet<>();
            for (ParamDef param : def.params()) allowedParams.add(param.name());
            for (String key : action.keySet()) {
                if (key.equals("type") || allowedParams.contains(key)) continue;
                if (key.equals("proposal")) throw invalid("UNKNOWN_ACTION_FIELD", "proposal 只在 studio.apply_proposal 动作中允许");
                throw invalid("UNKNOWN_ACTION_FIELD", "动作「" + type + "」不支持字段「" + key + "」");
            }
            JsonObject normalizedAction = new JsonObject();
            normalizedAction.addProperty("type", type);
            for (ParamDef param : def.params()) {
                String name = param.name();
                JsonElement value = action.get(name);
                if (value == null || value.isJsonNull()) {
                    if (param.required()) throw invalid("MISSING_ACTION_PARAM", "动作「" + type + "」缺少必填字段「" + name + "」");
                    continue;
                }
                switch (param.type()) {
                    case "string" -> {
                        String text = actionString(value, type, name).strip();
                        if (text.isEmpty()) throw invalid("BAD_ACTION_PARAM", "动作「" + type + "」的字段「" + name + "」不能为空");
                        if (param.maxLength() > 0 && text.length() > param.maxLength()) throw invalid("BAD_ACTION_PARAM", "动作「" + type + "」的字段「" + name + "」超过长度上限");
                        normalizedAction.addProperty(name, text);
                    }
                    case "id" -> {
                        String text = actionString(value, type, name).strip();
                        if (!NUMERIC_ID.matcher(text).matches()) throw invalid("BAD_ACTION_PARAM", "动作「" + type + "」的字段「" + name + "」必须是 1–18 位数字字符串");
                        normalizedAction.addProperty(name, text);
                    }
                    case "enum" -> {
                        String text = actionString(value, type, name).strip();
                        if (!param.values().contains(text)) throw invalid("BAD_ACTION_PARAM", "动作「" + type + "」的字段「" + name + "」只能是 " + String.join("、", param.values()));
                        normalizedAction.addProperty(name, text);
                    }
                    case "boolean" -> {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw invalid("BAD_ACTION_PARAM", "动作「" + type + "」的字段「" + name + "」必须是布尔值");
                        normalizedAction.addProperty(name, value.getAsBoolean());
                    }
                    case "object" -> normalizedAction.add("proposal", validateProposal(value));
                    case "integer" -> {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw invalid("BAD_ACTION_PARAM", "动作「" + type + "」的字段「" + name + "」必须是整数");
                        double number = value.getAsDouble();
                        if (!Double.isFinite(number) || number != Math.rint(number) || Math.abs(number) > 1_000_000) throw invalid("BAD_ACTION_PARAM", "动作「" + type + "」的字段「" + name + "」必须是整数");
                        normalizedAction.addProperty(name, (int) number);
                    }
                    default -> throw invalid("BAD_ACTION", "动作定义不合法");
                }
            }
            if (type.equals("catalog.open_quick_view")) {
                String assetId = normalizedAction.get("assetId").getAsString();
                if (!assetExists(catalog, assetId)) throw invalid("ASSET_NOT_FOUND", "纹样素材「" + assetId + "」不存在或未通过核验");
            }
            if (type.equals("studio.arrange")) {
                String kind = normalizedAction.get("kind").getAsString();
                if (normalizedAction.has("gap")) {
                    int gap = normalizedAction.get("gap").getAsInt();
                    if (gap < 8 || gap > 80) throw invalid("BAD_ACTION_PARAM", "studio.arrange 的 gap 必须在 8–80 之间");
                }
                if (kind.equals("ring")) {
                    if (!normalizedAction.has("count")) throw invalid("BAD_ACTION_PARAM", "环绕排布需要 count（2–12）");
                    int count = normalizedAction.get("count").getAsInt();
                    if (count < 2 || count > 12) throw invalid("BAD_ACTION_PARAM", "环绕排布 count 必须在 2–12 之间");
                } else {
                    if (!normalizedAction.has("rows") || !normalizedAction.has("columns")) throw invalid("BAD_ACTION_PARAM", "行列排布需要 rows 与 columns（各 1–4）");
                    int rows = normalizedAction.get("rows").getAsInt();
                    int columns = normalizedAction.get("columns").getAsInt();
                    if (rows < 1 || rows > 4 || columns < 1 || columns > 4) throw invalid("BAD_ACTION_PARAM", "行列排布 rows/columns 必须在 1–4 之间");
                }
            }
            normalized.add(normalizedAction);
        }
        return normalized;
    }

    private static String actionString(JsonElement value, String type, String name) throws SiteCommandException {
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw invalid("BAD_ACTION_PARAM", "动作「" + type + "」的字段「" + name + "」必须是字符串");
        }
        return value.getAsString();
    }
    /**
     * Validates login requirements and live database targets for write actions during plan creation.
     * Guests, non-owners, non-public works, foreign versions and foreign/deleted parent comments are
     * rejected before a plan is persisted, so the browser never becomes the authorization authority.
     */
    private static void validateActionTargets(JsonArray actions, Long userId) throws SiteCommandException, SQLException {
        if (actions.isEmpty()) return;
        boolean needsDb = false;
        for (JsonElement item : actions) {
            String type = item.getAsJsonObject().get("type").getAsString();
            ActionDef def = ACTIONS.get(type);
            if (def != null && def.requiresAuth() && userId == null) {
                throw new SiteCommandException(403, "AUTH_REQUIRED", "请先登录后再执行作品或账户操作（" + type + "）");
            }
            if (DB_CHECKED_ACTIONS.contains(type)) needsDb = true;
        }
        if (!needsDb) return;
        try (Connection con = Db.connection()) {
            for (JsonElement item : actions) {
                JsonObject action = item.getAsJsonObject();
                String type = action.get("type").getAsString();
                long workId = action.has("workId") ? Long.parseLong(action.get("workId").getAsString()) : 0L;
                switch (type) {
                    case "works.publish", "works.unpublish", "works.delete" -> requireOwnedWork(con, userId, workId);
                    case "works.restore_version" -> {
                        requireOwnedWork(con, userId, workId);
                        requireVersion(con, workId, Long.parseLong(action.get("versionId").getAsString()));
                    }
                    case "community.comment" -> {
                        requirePublicWork(con, workId);
                        if (action.has("parentId")) requireParentComment(con, workId, Long.parseLong(action.get("parentId").getAsString()));
                    }
                    case "community.set_like" -> requirePublicWork(con, workId);
                    case "community.delete_comment" -> requireOwnedPublicComment(con, userId, workId, Long.parseLong(action.get("commentId").getAsString()));
                    default -> { }
                }
            }
        }
    }

    private static void requireOwnedWork(Connection con, Long userId, long workId) throws SQLException, SiteCommandException {
        try (PreparedStatement ps = con.prepareStatement("SELECT owner_id FROM design_work WHERE id=? AND deleted_at IS NULL LIMIT 1")) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new SiteCommandException(400, "WORK_NOT_FOUND", "作品不存在或已删除（workId=" + workId + "）");
                long ownerId = rs.getLong("owner_id");
                if (userId == null || ownerId != userId) throw new SiteCommandException(403, "WORK_FORBIDDEN", "只能操作自己的作品（workId=" + workId + "）");
            }
        }
    }

    private static void requirePublicWork(Connection con, long workId) throws SQLException, SiteCommandException {
        try (PreparedStatement ps = con.prepareStatement("SELECT 1 FROM design_work WHERE id=? AND visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL LIMIT 1")) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new SiteCommandException(403, "WORK_NOT_PUBLIC", "作品不存在或未发表，仅公开作品可评论或点赞（workId=" + workId + "）");
            }
        }
    }

    private static void requireVersion(Connection con, long workId, long versionId) throws SQLException, SiteCommandException {
        try (PreparedStatement ps = con.prepareStatement("SELECT 1 FROM work_version WHERE id=? AND work_id=? LIMIT 1")) {
            ps.setLong(1, versionId);
            ps.setLong(2, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new SiteCommandException(400, "VERSION_NOT_FOUND", "历史版本不存在或不属于该作品（versionId=" + versionId + "）");
            }
        }
    }

    private static void requireParentComment(Connection con, long workId, long parentId) throws SQLException, SiteCommandException {
        try (PreparedStatement ps = con.prepareStatement("SELECT 1 FROM work_comment WHERE id=? AND work_id=? AND deleted_at IS NULL LIMIT 1")) {
            ps.setLong(1, parentId);
            ps.setLong(2, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new SiteCommandException(400, "COMMENT_NOT_FOUND", "回复目标评论不存在或不属于该作品（parentId=" + parentId + "）");
            }
        }
    }

    /**
     * Target checks for community.delete_comment: the work must exist, be published and public;
     * the comment must be a live comment of that work authored by the current logged-in user.
     */
    private static void requireOwnedPublicComment(Connection con, Long userId, long workId, long commentId) throws SQLException, SiteCommandException {
        try (PreparedStatement ps = con.prepareStatement("SELECT visibility,published_at,deleted_at FROM design_work WHERE id=? LIMIT 1")) {
            ps.setLong(1, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getTimestamp("deleted_at") != null) {
                    throw new SiteCommandException(400, "WORK_NOT_FOUND", "作品不存在或已删除（workId=" + workId + "）");
                }
                if (!"PUBLIC".equals(rs.getString("visibility")) || rs.getTimestamp("published_at") == null) {
                    throw new SiteCommandException(403, "WORK_NOT_PUBLIC", "作品未公开发布，不能删除其中的评论（workId=" + workId + "）");
                }
            }
        }
        try (PreparedStatement ps = con.prepareStatement("SELECT user_id,deleted_at FROM work_comment WHERE id=? AND work_id=? LIMIT 1")) {
            ps.setLong(1, commentId);
            ps.setLong(2, workId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getTimestamp("deleted_at") != null) {
                    throw new SiteCommandException(400, "COMMENT_NOT_FOUND", "评论不存在、已删除或不属于该作品（commentId=" + commentId + "）");
                }
                long authorId = rs.getLong("user_id");
                boolean guestComment = rs.wasNull();
                if (guestComment || userId == null || authorId != userId) {
                    throw new SiteCommandException(403, "COMMENT_FORBIDDEN", "只能删除当前登录用户自己的评论（commentId=" + commentId + "）");
                }
            }
        }
    }

    /**
     * Structure-only validation for the design proposal injected by the agent. Semantic review
     * (safety margin, overlap, palette) remains in Node and the studio page; Java checks object
     * shape, action whitelist, counts, field types and total size.
     */
    private static JsonObject validateProposal(JsonElement raw) throws SiteCommandException {
        if (raw == null || !raw.isJsonObject()) throw invalid("INVALID_PROPOSAL", "studio.apply_proposal 的 proposal 必须是对象");
        JsonObject proposal = raw.getAsJsonObject();
        for (String key : proposal.keySet()) {
            if (!key.equals("summary") && !key.equals("actions")) throw invalid("INVALID_PROPOSAL", "proposal 不支持字段「" + key + "」；仅支持 summary、actions");
        }
        JsonElement summaryValue = proposal.get("summary");
        if (summaryValue == null || !summaryValue.isJsonPrimitive() || !summaryValue.getAsJsonPrimitive().isString()) {
            throw invalid("INVALID_PROPOSAL", "proposal.summary 必须是 1–300 字的文本");
        }
        String summary = summaryValue.getAsString();
        if (summary.strip().isEmpty() || summary.length() > 300) throw invalid("INVALID_PROPOSAL", "proposal.summary 必须是 1–300 字的文本");
        JsonElement actionsValue = proposal.get("actions");
        if (actionsValue == null || !actionsValue.isJsonArray()) throw invalid("INVALID_PROPOSAL", "proposal.actions 必须是 1–6 个设计动作的数组");
        JsonArray rawActions = actionsValue.getAsJsonArray();
        if (rawActions.size() < 1 || rawActions.size() > 6) throw invalid("INVALID_PROPOSAL", "proposal.actions 必须是 1–6 个设计动作");
        JsonArray actions = new JsonArray();
        for (int index = 0; index < rawActions.size(); index++) {
            JsonElement element = rawActions.get(index);
            if (!element.isJsonObject()) throw invalid("INVALID_PROPOSAL", "proposal 第 " + (index + 1) + " 个设计动作必须是对象");
            JsonObject action = element.getAsJsonObject();
            String prefix = "proposal 第 " + (index + 1) + " 个设计动作";
            for (String key : action.keySet()) {
                if (!DESIGN_ACTION_FIELDS.contains(key)) throw invalid("INVALID_PROPOSAL", prefix + "不支持字段「" + key + "」");
            }
            JsonElement typeValue = action.get("type");
            String type = typeValue != null && typeValue.isJsonPrimitive() && typeValue.getAsJsonPrimitive().isString() ? typeValue.getAsString() : "";
            if (!DESIGN_ACTION_TYPES.contains(type)) throw invalid("INVALID_PROPOSAL", prefix + "的 type 不在设计动作白名单内");
            for (String required : requiredDesignFields(type)) {
                if (action.get(required) == null || action.get(required).isJsonNull()) throw invalid("INVALID_PROPOSAL", prefix + "（" + type + "）缺少字段「" + required + "」");
            }
            for (Map.Entry<String, JsonElement> field : action.entrySet()) {
                String name = field.getKey();
                JsonElement value = field.getValue();
                switch (name) {
                    case "type" -> { }
                    case "objectId", "assetId" -> {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw invalid("INVALID_PROPOSAL", prefix + "的 " + name + " 必须是字符串");
                        String text = value.getAsString();
                        if (text.isBlank() || text.length() > 80) throw invalid("INVALID_PROPOSAL", prefix + "的 " + name + " 长度不合法");
                    }
                    case "x", "y", "width", "height", "rotation" -> {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw invalid("INVALID_PROPOSAL", prefix + "的 " + name + " 必须是数字");
                        double number = value.getAsDouble();
                        if (!Double.isFinite(number)) throw invalid("INVALID_PROPOSAL", prefix + "的 " + name + " 必须是有限数字");
                    }
                    case "flipX", "flipY" -> {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw invalid("INVALID_PROPOSAL", prefix + "的 " + name + " 必须是布尔值");
                    }
                    case "color", "background" -> {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw invalid("INVALID_PROPOSAL", prefix + "的 " + name + " 必须是字符串");
                        String text = value.getAsString().strip();
                        if (text.isEmpty() || text.length() > 16) throw invalid("INVALID_PROPOSAL", prefix + "的 " + name + " 长度不合法");
                    }
                    case "position" -> {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !(value.getAsString().equals("front") || value.getAsString().equals("back"))) {
                            throw invalid("INVALID_PROPOSAL", prefix + "的 position 只能是 front 或 back");
                        }
                    }
                    default -> throw invalid("INVALID_PROPOSAL", prefix + "不支持字段「" + name + "」");
                }
            }
            actions.add(action.deepCopy());
        }
        if (proposal.toString().length() > MAX_PROPOSAL_LENGTH) throw invalid("INVALID_PROPOSAL", "proposal 内容过大");
        JsonObject normalized = new JsonObject();
        normalized.addProperty("summary", summary);
        normalized.add("actions", actions);
        return normalized;
    }

    private static Set<String> requiredDesignFields(String type) {
        return switch (type) {
            case "ADD_MOTIF" -> Set.of("assetId");
            case "UPDATE_MOTIF", "REMOVE_MOTIF", "DUPLICATE_MOTIF" -> Set.of("objectId");
            case "REORDER_MOTIF" -> Set.of("objectId", "position");
            case "SET_CANVAS" -> Set.of("width", "height");
            case "SET_BACKGROUND" -> Set.of("color");
            default -> Set.of();
        };
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String encodePathSegment(String value) {
        return urlEncode(value);
    }
}
