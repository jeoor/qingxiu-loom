package cn.qingxiu.web;

import cn.qingxiu.service.AdminService;
import com.google.gson.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Site-owner actions. Authorization is checked in the service for every operation. */
public final class AdminServlet extends HttpServlet {
    private static final Gson GSON = new Gson();

    private void send(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.getWriter().write(GSON.toJson(body));
    }

    private Long userId(HttpServletRequest req) {
        Object value = req.getSession().getAttribute("authUserId");
        return value instanceof Long id ? id : null;
    }

    private JsonObject body(HttpServletRequest req) throws IOException {
        byte[] bytes = req.getInputStream().readNBytes(4097);
        if (bytes.length > 4096) throw new IllegalArgumentException("body_too_large");
        String raw = new String(bytes, StandardCharsets.UTF_8);
        if (raw.isBlank()) return new JsonObject();
        JsonElement value = JsonParser.parseString(raw);
        return value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    private Map<String,Object> error(AdminService.AdminException failure) {
        Map<String,Object> row = new LinkedHashMap<>();
        row.put("code", failure.code());
        row.put("error", failure.getMessage());
        return row;
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long adminId = userId(req);
        if (adminId == null) { send(res, 401, Map.of("code", "AUTH_REQUIRED", "error", "请先登录")); return; }
        String path = Objects.toString(req.getPathInfo(), "");
        try {
            var comment = path.matches("/comments/\\d{1,18}/delete");
            if (comment) {
                long id = Long.parseLong(path.split("/")[2]);
                AdminService.deleteComment(adminId, id);
                send(res, 200, Map.of("ok", true));
                return;
            }
            var work = path.matches("/works/\\d{1,18}/unpublish");
            if (work) {
                long id = Long.parseLong(path.split("/")[2]);
                AdminService.unpublishWork(adminId, id);
                send(res, 200, Map.of("ok", true));
                return;
            }
            var user = path.matches("/users/\\d{1,18}/status");
            if (user) {
                long id = Long.parseLong(path.split("/")[2]);
                JsonObject input = body(req);
                String status = input.has("status") ? input.get("status").getAsString() : "";
                AdminService.setUserStatus(adminId, id, status);
                send(res, 200, Map.of("ok", true));
                return;
            }
            var role = path.matches("/users/\\d{1,18}/role");
            if (role) {
                long id = Long.parseLong(path.split("/")[2]);
                JsonObject input = body(req);
                JsonElement value = input.get("role");
                String nextRole = value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : "";
                AdminService.setUserRole(adminId, id, nextRole);
                send(res, 200, Map.of("ok", true, "role", nextRole));
                return;
            }
            send(res, 404, Map.of("code", "NOT_FOUND", "error", "接口不存在"));
        } catch (AdminService.AdminException failure) {
            send(res, failure.status(), error(failure));
        } catch (IllegalArgumentException | JsonParseException failure) {
            send(res, 400, Map.of("code", "BAD_INPUT", "error", "请求参数无效"));
        }
    }
}
