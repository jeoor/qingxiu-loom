package cn.qingxiu.web;

import cn.qingxiu.service.NotificationService;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * In-app notification API. All reads and writes are scoped to the session user; the request body
 * can never name another user. CSRF is enforced for POST by SecurityFilter.
 *
 * GET  /api/notifications                 -> {items, unread}
 * GET  /api/notifications/preferences     -> {types, preferences, defaults}
 * POST /api/notifications/read            -> {ok}
 * POST /api/notifications/preferences     -> {ok, types, preferences, defaults}
 *   Body: {"preferences":{"NEW_WORK":true,"COMMENT":true,"REPLY":true,"LIKE":true}}
 *   A flat body with any subset of the four type keys is also accepted; every value must be a
 *   JSON boolean and unknown keys are rejected with 400.
 */
public final class NotificationServlet extends HttpServlet {
    private static final Gson GSON = new Gson();
    private static final int MAX_BODY = 16 * 1024;

    private Long user(HttpServletRequest req) {
        Object value = req.getSession().getAttribute("authUserId");
        return value instanceof Long id ? id : null;
    }

    private void send(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.getWriter().write(GSON.toJson(body));
    }

    private Map<String, Object> error(String code, String message) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("error", message);
        row.put("code", code);
        return row;
    }

    private JsonObject body(HttpServletRequest req) throws IOException {
        byte[] bytes = req.getInputStream().readNBytes(MAX_BODY + 1);
        if (bytes.length > MAX_BODY) throw new IllegalArgumentException("body_too_large");
        String raw = new String(bytes, StandardCharsets.UTF_8);
        if (raw.isBlank()) return new JsonObject();
        JsonElement value = JsonParser.parseString(raw);
        if (!value.isJsonObject()) throw new IllegalArgumentException("body_not_object");
        return value.getAsJsonObject();
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        if (userId == null) { send(res, 401, error("AUTH_REQUIRED", "请先登录")); return; }
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        try {
            if (path.isEmpty() || "/".equals(path)) {
                send(res, 200, NotificationService.list(userId, 100));
                return;
            }
            if ("/preferences".equals(path)) {
                send(res, 200, NotificationService.preferences(userId));
                return;
            }
            send(res, 404, error("NOT_FOUND", "接口不存在"));
        } catch (Exception failure) {
            send(res, 503, error("NOTIFICATION_UNAVAILABLE", "通知暂不可用"));
        }
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        if (userId == null) { send(res, 401, error("AUTH_REQUIRED", "请先登录")); return; }
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        if ("/read".equals(path)) {
            try {
                NotificationService.markAllRead(userId);
                send(res, 200, Map.of("ok", true));
            } catch (Exception failure) {
                send(res, 503, error("NOTIFICATION_UNAVAILABLE", "通知暂不可用"));
            }
            return;
        }
        if ("/preferences".equals(path)) {
            savePreferences(req, res, userId);
            return;
        }
        send(res, 404, error("NOT_FOUND", "接口不存在"));
    }

    private void savePreferences(HttpServletRequest req, HttpServletResponse res, long userId) throws IOException {
        Map<String, Boolean> changes = new LinkedHashMap<>();
        try {
            JsonObject input = body(req);
            JsonObject preferences = input;
            if (input.has("preferences")) {
                if (input.size() != 1 || !input.get("preferences").isJsonObject()) {
                    send(res, 400, error("BAD_INPUT", "请求内容无效"));
                    return;
                }
                preferences = input.getAsJsonObject("preferences");
            }
            if (preferences.size() == 0) {
                send(res, 400, error("PREFERENCES_REQUIRED", "请至少提交一项提醒设置"));
                return;
            }
            for (Map.Entry<String, JsonElement> entry : preferences.entrySet()) {
                String type = entry.getKey();
                if (!NotificationService.knownType(type)) {
                    String label = type.length() > 40 ? type.substring(0, 40) + "…" : type;
                    send(res, 400, error("UNKNOWN_PREFERENCE_TYPE", "未知的提醒类型：" + label));
                    return;
                }
                JsonElement value = entry.getValue();
                if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
                    send(res, 400, error("INVALID_PREFERENCE_VALUE", "提醒设置必须为布尔值"));
                    return;
                }
                changes.put(type, value.getAsBoolean());
            }
        } catch (JsonParseException | IllegalStateException | IllegalArgumentException invalid) {
            send(res, 400, error("BAD_INPUT", "请求内容无效"));
            return;
        }
        try {
            Map<String, Object> state = NotificationService.savePreferences(userId, changes);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", true);
            result.putAll(state);
            send(res, 200, result);
        } catch (IllegalArgumentException invalid) {
            send(res, 400, error("BAD_INPUT", "提醒设置无效"));
        } catch (Exception failure) {
            send(res, 503, error("NOTIFICATION_UNAVAILABLE", "通知偏好暂不可用"));
        }
    }
}
