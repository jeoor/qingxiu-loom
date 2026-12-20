package cn.qingxiu.web;

import cn.qingxiu.service.SiteCommandService;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Gson;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Public single-use plan API: POST /api/agent/plans/{planId}/claim and
 * POST /api/agent/plans/{planId}/result. Ownership comes only from the servlet session;
 * CSRF is enforced by SecurityFilter for every /api/* write.
 */
public final class SiteCommandPlanServlet extends HttpServlet {
    private static final Gson GSON = new Gson();
    private static final Pattern PATH = Pattern.compile("^/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/(claim|result)$");
    private static final Set<String> RESULT_STATUSES = Set.of("APPLIED", "FAILED", "CANCELLED");

    private void send(HttpServletResponse res, int status, JsonElement body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.getWriter().write(GSON.toJson(body));
    }

    private JsonObject error(String code, String message) {
        JsonObject row = new JsonObject();
        row.addProperty("error", code);
        row.addProperty("message", message);
        return row;
    }

    private JsonObject body(HttpServletRequest req) throws IOException {
        byte[] bytes = req.getInputStream().readNBytes(16385);
        if (bytes.length > 16384) throw new IllegalArgumentException("body_too_large");
        String raw = new String(bytes, StandardCharsets.UTF_8);
        JsonElement value = raw.isBlank() ? new JsonObject() : JsonParser.parseString(raw);
        return value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        res.setHeader("Allow", "POST");
        send(res, 405, error("METHOD_NOT_ALLOWED", "请使用 POST 请求"));
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String path = Objects.toString(req.getPathInfo(), "");
        Matcher matcher = PATH.matcher(path);
        if (!matcher.matches()) {
            send(res, 404, error("NOT_FOUND", "接口不存在"));
            return;
        }
        String planId = matcher.group(1).toLowerCase(Locale.ROOT);
        String operation = matcher.group(2);
        HttpSession session = req.getSession(true);
        Long authId = null;
        Object rawAuth = session.getAttribute("authUserId");
        if (rawAuth instanceof Long id) authId = id;
        String sessionId = session.getId();
        try {
            if (operation.equals("claim")) {
                JsonObject plan = SiteCommandService.claimPlan(planId, authId, sessionId);
                JsonObject output = new JsonObject();
                output.add("plan", plan);
                send(res, 200, output);
                return;
            }
            JsonObject input = body(req);
            String status = resultStatus(input);
            String failure = resultError(input);
            SiteCommandService.reportResult(planId, authId, sessionId, status, failure);
            JsonObject output = new JsonObject();
            output.addProperty("ok", true);
            send(res, 200, output);
        } catch (SiteCommandService.SiteCommandException failure) {
            send(res, failure.status(), error(failure.code(), failure.getMessage()));
        } catch (SQLException | IllegalStateException failure) {
            send(res, 503, error("DB_UNAVAILABLE", "站点计划服务暂不可用，请稍后重试"));
        } catch (IllegalArgumentException failure) {
            send(res, 400, error("BAD_INPUT", "请求内容不合法或过大"));
        } catch (JsonParseException failure) {
            send(res, 400, error("BAD_INPUT", "请求体不是合法 JSON"));
        } catch (RuntimeException failure) {
            send(res, 500, error("PLAN_FAILED", "站点计划服务暂时不可用"));
        }
    }

    private String resultStatus(JsonObject input) throws SiteCommandService.SiteCommandException {
        JsonElement value = input.get("status");
        String status = value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString().strip() : "";
        if (!RESULT_STATUSES.contains(status)) {
            throw new SiteCommandService.SiteCommandException(400, "BAD_STATUS", "status 只能是 APPLIED、FAILED 或 CANCELLED");
        }
        return status;
    }

    private String resultError(JsonObject input) throws SiteCommandService.SiteCommandException {
        JsonElement value = input.get("error");
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new SiteCommandService.SiteCommandException(400, "BAD_INPUT", "error 必须是字符串");
        }
        return value.getAsString();
    }
}
