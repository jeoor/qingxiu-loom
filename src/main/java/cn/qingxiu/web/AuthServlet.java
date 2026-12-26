package cn.qingxiu.web;

import cn.qingxiu.service.AuthService;
import cn.qingxiu.service.LoginAttemptGuard;
import cn.qingxiu.service.RememberService;
import cn.qingxiu.service.ProfileService;
import com.google.gson.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Real account endpoints backed by MySQL app_user. */
public final class AuthServlet extends HttpServlet {
    private static final Gson GSON = new Gson();
    private static final int MAX_BODY = 16_384;
    private static final LoginAttemptGuard LOGIN_ATTEMPTS = new LoginAttemptGuard();

    private void send(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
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
        return value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    private String string(JsonObject row, String key) {
        JsonElement value = row.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    private Map<String, Object> user(AuthService.User user) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", user.publicId());
        row.put("username", user.username());
        row.put("displayName", user.displayName());
        return row;
    }

    private void establish(HttpServletRequest req, HttpServletResponse res, AuthService.User user) {
        HttpSession session = req.getSession(true);
        req.changeSessionId();
        session.setAttribute("authUserId", user.id());
        session.setAttribute("authPublicId", user.publicId());
        session.setAttribute("authUsername", user.username());
        session.setAttribute("authDisplayName", user.displayName());
        try { session.setAttribute("authRole", AuthService.isAdmin(user.id()) ? "ADMIN" : "USER"); }
        catch (AuthService.AuthException ignored) { session.setAttribute("authRole", "USER"); }
        try {
            ProfileService.Profile profile = ProfileService.get(user.id());
            session.setAttribute("authDisplayName", profile.displayName());
            if (profile.avatarKey() != null && !profile.avatarKey().isBlank()) session.setAttribute("authAvatarKey", profile.avatarKey());
        } catch (ProfileService.ProfileException ignored) {
            session.removeAttribute("authAvatarKey");
        }
        RememberService.issue(user.id()).ifPresent(raw -> RememberSession.writeCookie(req, res, raw));
    }

    private void clear(HttpServletRequest req) {
        HttpSession session = req.getSession(false);
        if (session != null) {
            session.removeAttribute("authUserId");
            session.removeAttribute("authPublicId");
            session.removeAttribute("authUsername");
            session.removeAttribute("authDisplayName");
            session.removeAttribute("authAvatarKey");
        }
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String path = Objects.toString(req.getPathInfo(), "");
        if (!path.equals("/me")) { send(res, 404, error("NOT_FOUND", "接口不存在")); return; }
        Long id = (Long) req.getSession().getAttribute("authUserId");
        if (id == null) {
            send(res, 200, Map.of("authenticated", false));
            return;
        }
        try {
            AuthService.User user = AuthService.find(id);
            if (user == null) {
                clear(req);
                send(res, 200, Map.of("authenticated", false));
                return;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("authenticated", true);
            row.put("user", user(user));
            send(res, 200, row);
        } catch (AuthService.AuthException failure) {
            send(res, failure.status(), error(failure.code(), failure.getMessage()));
        }
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String path = Objects.toString(req.getPathInfo(), "");
        try {
            JsonObject input = body(req);
            if (path.equals("/register")) { register(req, res, input); return; }
            if (path.equals("/login")) { login(req, res, input); return; }
            if (path.equals("/logout")) {
                RememberService.revoke(RememberSession.read(req));
                req.getSession().invalidate();
                RememberSession.clearCookie(req, res);
                send(res, 200, Map.of("ok", true));
                return;
            }
            send(res, 404, error("NOT_FOUND", "接口不存在"));
        } catch (IllegalArgumentException error) {
            send(res, 400, error("INVALID_INPUT", "请求内容无效"));
        } catch (JsonParseException error) {
            send(res, 400, error("INVALID_JSON", "请求内容无效"));
        }
    }

    private void register(HttpServletRequest req, HttpServletResponse res, JsonObject input) throws IOException {
        try {
            String password = string(input, "password");
            if (!password.equals(string(input, "confirmPassword"))) {
                send(res, 400, error("PASSWORD_MISMATCH", "两次输入的密码不一致"));
                return;
            }
            AuthService.User user = AuthService.register(
                string(input, "username"), string(input, "displayName"), password);
            establish(req, res, user);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("authenticated", true);
            row.put("user", user(user));
            send(res, 201, row);
        } catch (AuthService.AuthException failure) {
            send(res, failure.status(), error(failure.code(), failure.getMessage()));
        }
    }

    private void login(HttpServletRequest req, HttpServletResponse res, JsonObject input) throws IOException {
        String username = string(input, "username").strip().toLowerCase(Locale.ROOT);
        String ip = RequestIdentity.clientIp(req);
        if (LOGIN_ATTEMPTS.blocked(ip, username)) {
            send(res, 429, error("RATE_LIMITED", "尝试次数过多，请 10 分钟后再试"));
            return;
        }
        try {
            AuthService.User user = AuthService.login(username, string(input, "password"));
            LOGIN_ATTEMPTS.succeeded(ip, username);
            establish(req, res, user);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("authenticated", true);
            row.put("user", user(user));
            send(res, 200, row);
        } catch (AuthService.AuthException failure) {
            if (failure.status() == 401) LOGIN_ATTEMPTS.failed(ip, username);
            send(res, failure.status(), error(failure.code(), failure.getMessage()));
        }
    }
}
