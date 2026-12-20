package cn.qingxiu.web;

import cn.qingxiu.service.AccountSecurityService;
import cn.qingxiu.service.AccountDeletionService;
import cn.qingxiu.service.RememberService;
import cn.qingxiu.service.ProfileService;
import com.google.gson.*;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

@MultipartConfig(maxFileSize = ProfileService.AVATAR_MAX_BYTES, maxRequestSize = ProfileService.AVATAR_MAX_BYTES + 1024 * 1024L)
public final class ProfileServlet extends HttpServlet {
    private static final Gson GSON = new Gson();
    private static final int MAX_BODY = 16_384;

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

    private Map<String,Object> payload(HttpServletRequest req, ProfileService.Profile profile) {
        Map<String,Object> row = new LinkedHashMap<>();
        row.put("displayName", profile.displayName());
        row.put("avatarKey", profile.avatarKey() == null ? "" : profile.avatarKey());
        String key = profile.avatarKey();
        if (key != null && !key.isBlank()) {
            String prefix = req.getContextPath();
            row.put("avatarUrl", prefix + "/avatar/" + key);
            row.put("avatarSmallUrl", prefix + "/avatar/" + key + "?size=64");
        } else {
            row.put("avatarUrl", "");
            row.put("avatarSmallUrl", "");
        }
        return row;
    }

    private void handle(ProfileService.ProfileException failure, HttpServletResponse res) throws IOException {
        send(res, failure.status(), error(failure.code(), failure.getMessage()));
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        if (userId == null) { send(res, 401, error("AUTH_REQUIRED", "请先登录")); return; }
        try {
            send(res, 200, payload(req, ProfileService.get(userId)));
        } catch (ProfileService.ProfileException error) {
            handle(error, res);
        }
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Long userId = user(req);
        if (userId == null) { send(res, 401, error("AUTH_REQUIRED", "请先登录")); return; }
        String path = Objects.toString(req.getPathInfo(), "");
        try {
            if (path.equals("/name")) {
                JsonObject input = body(req);
                String displayName = input.has("displayName") ? input.get("displayName").getAsString() : "";
                ProfileService.Profile profile = ProfileService.updateDisplayName(userId, displayName);
                req.getSession().setAttribute("authDisplayName", profile.displayName());
                send(res, 200, payload(req, profile));
                return;
            }
            if (path.equals("/delete-account")) {
                JsonObject input = body(req);
                String password = input.has("password") && !input.get("password").isJsonNull() ? input.get("password").getAsString() : "";
                String confirmation = input.has("confirmation") && !input.get("confirmation").isJsonNull() ? input.get("confirmation").getAsString() : "";
                try {
                    AccountDeletionService.delete(userId, password, confirmation);
                    req.getSession().invalidate();
                    RememberService.clearCookie(req, res);
                    send(res, 200, Map.of("ok", true));
                } catch (AccountDeletionService.DeleteException failure) {
                    send(res, failure.status(), error(failure.code(), failure.getMessage()));
                }
                return;
            }
            if (path.equals("/password")) {
                JsonObject input = body(req);
                String current = input.has("currentPassword") && !input.get("currentPassword").isJsonNull() ? input.get("currentPassword").getAsString() : "";
                String next = input.has("newPassword") && !input.get("newPassword").isJsonNull() ? input.get("newPassword").getAsString() : "";
                try {
                    AccountSecurityService.changePassword(userId, current, next);
                    send(res, 200, Map.of("ok", true));
                } catch (AccountSecurityService.SecurityException failure) {
                    send(res, failure.status(), error(failure.code(), failure.getMessage()));
                }
                return;
            }
            if (!path.equals("/avatar")) { send(res, 404, error("NOT_FOUND", "接口不存在")); return; }
            Part part = req.getPart("avatar");
            if (part == null || part.getSize() <= 0) { send(res, 400, error("AVATAR_MISSING", "请选择头像图片")); return; }
            String type = Objects.toString(part.getContentType(), "");
            if (!(type.equals("image/jpeg") || type.equals("image/png"))) {
                send(res, 415, error("AVATAR_TYPE", "头像只支持 JPG 或 PNG"));
                return;
            }
            ProfileService.Profile profile = ProfileService.saveAvatar(userId, part.getInputStream(), part.getSize());
            req.getSession().setAttribute("authDisplayName", profile.displayName());
            req.getSession().setAttribute("authAvatarKey", profile.avatarKey());
            send(res, 200, payload(req, profile));
        } catch (IllegalStateException error) {
            send(res, 413, error("AVATAR_TOO_LARGE", "头像不能超过 5 MB"));
        } catch (ServletException error) {
            send(res, 400, error("AVATAR_INVALID", "头像上传失败，请选择有效图片"));
        } catch (ProfileService.ProfileException error) {
            handle(error, res);
        } catch (IllegalArgumentException | JsonParseException error) {
            send(res, 400, error("BAD_INPUT", "昵称参数无效"));
        }
    }
}
