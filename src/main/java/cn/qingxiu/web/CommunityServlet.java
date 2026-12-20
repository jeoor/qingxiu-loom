package cn.qingxiu.web;

import cn.qingxiu.service.CommunityService;
import com.google.gson.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Public gallery interactions: likes and flat comments. */
public final class CommunityServlet extends HttpServlet {
    private static final Gson GSON = new Gson();
    private static final int MAX_BODY = 8_192;
    private static final Pattern WORK_COMMENTS = Pattern.compile("/works/(\\d{1,18})/comments");
    private static final Pattern WORK_LIKE = Pattern.compile("/works/(\\d{1,18})/like");
    private static final Pattern WORK_COMMENT_DELETE = Pattern.compile("/works/(\\d{1,18})/comments/(\\d{1,18})");

    private void send(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.getWriter().write(GSON.toJson(body));
    }

    private Map<String,Object> error(String code, String message) {
        Map<String,Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("error", message);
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

    private long id(String raw) {
        try {
            long value = Long.parseLong(raw);
            return value > 0 ? value : -1;
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    private void handle(CommunityService.CommunityException failure, HttpServletResponse res) throws IOException {
        send(res, failure.status(), error(failure.code(), failure.getMessage()));
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        String guestHash = userId == null ? cn.qingxiu.service.GuestIdentityService.deviceHash(req) : null;
        String path = Objects.toString(req.getPathInfo(), "");
        var comments = Pattern.compile("/works/(\\d{1,18})/comments").matcher(path);
        try {
            if (comments.matches()) {
                long workId = id(comments.group(1));
                send(res, 200, CommunityService.comments(workId, userId, guestHash));
                return;
            }
            send(res, 404, error("NOT_FOUND", "接口不存在"));
        } catch (CommunityService.CommunityException failure) {
            handle(failure, res);
        }
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        String guestHash = userId == null ? cn.qingxiu.service.GuestIdentityService.deviceHash(req) : null;
        String path = Objects.toString(req.getPathInfo(), "");
        try {
            JsonObject input = body(req);
            var like = Pattern.compile("/works/(\\d{1,18})/like").matcher(path);
            if (like.matches()) {
                send(res, 200, CommunityService.toggleLike(userId, guestHash, id(like.group(1))));
                return;
            }
            var comments = Pattern.compile("/works/(\\d{1,18})/comments").matcher(path);
            if (comments.matches()) {
                String body = input.has("body") && !input.get("body").isJsonNull() ? input.get("body").getAsString() : "";
                Long parentId = null;
                if (input.has("parentId") && !input.get("parentId").isJsonNull() && !input.get("parentId").getAsString().isBlank()) {
                    try { parentId = Long.parseLong(input.get("parentId").getAsString()); }
                    catch (NumberFormatException failure) { send(res, 400, error("BAD_INPUT", "回复目标无效")); return; }
                }
                send(res, 201, CommunityService.addComment(userId, guestHash, id(comments.group(1)), parentId, body));
                return;
            }
            send(res, 404, error("NOT_FOUND", "接口不存在"));
        } catch (CommunityService.CommunityException failure) {
            handle(failure, res);
        } catch (IllegalArgumentException | JsonParseException failure) {
            send(res, 400, error("BAD_INPUT", "请求内容无效"));
        }
    }
    @Override protected void doDelete(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String path = Objects.toString(req.getPathInfo(), "");
        var match = WORK_COMMENT_DELETE.matcher(path);
        if (!match.matches()) {
            send(res, 404, error("NOT_FOUND", "接口不存在"));
            return;
        }
        long workId = id(match.group(1));
        long commentId = id(match.group(2));
        Long userId = user(req);
        String guestHash = userId == null ? cn.qingxiu.service.GuestIdentityService.deviceHash(req) : null;
        try {
            send(res, 200, CommunityService.deleteComment(userId, guestHash, workId, commentId));
        } catch (CommunityService.CommunityException failure) {
            handle(failure, res);
        }
    }
}
