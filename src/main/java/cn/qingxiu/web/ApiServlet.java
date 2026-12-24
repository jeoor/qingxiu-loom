package cn.qingxiu.web;

import cn.qingxiu.config.AppConfig;
import cn.qingxiu.service.CatalogService;
import cn.qingxiu.service.Db;
import cn.qingxiu.service.PatternRecognitionService;
import cn.qingxiu.service.PresenceService;
import cn.qingxiu.service.RecognitionCardRenderer;
import com.google.gson.*;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

/** Initial demo endpoints. Full transactional work APIs are specified in docs/api.md. */
public final class ApiServlet extends HttpServlet {
    private final Gson gson = new Gson();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Semaphore aiSlots = new Semaphore(2);

    @Override public void init() throws ServletException {
        Thread warmup = new Thread(() -> {
            try {
                PatternRecognitionService.warm(ApplicationData.catalog(getServletContext()).getAssets(), path -> getServletContext().getResourceAsStream("/" + path));
            } catch (Exception error) {
                getServletContext().log("Pattern recognition warmup failed", error);
            }
        }, "recognition-warmup");
        warmup.setDaemon(true);
        warmup.start();
    }

    private Connection connection() throws SQLException {
        return Db.connection();
    }

    private void send(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status); res.setContentType("application/json;charset=UTF-8");
        res.getWriter().write(gson.toJson(body));
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String path = Objects.toString(req.getPathInfo(), "");
        if (path.equals("/health") || path.equals("/session")) {
            boolean dbReady = false;
            if (AppConfig.databaseEnabled()) {
                try (var connection = connection()) { dbReady = connection.isValid(3); }
                catch (SQLException e) { getServletContext().log("Database health check failed; SQLState=" + e.getSQLState()); }
            }
            send(res, 200, Map.of("app", "青绣知作", "stage", "INTERACTIVE_DEMO", "csrfToken", req.getSession().getAttribute("csrf"),
                "storage", AppConfig.databaseEnabled() ? (dbReady ? "MYSQL" : "MYSQL_UNAVAILABLE") : "DEMO",
                "deepseekConfigured", !AppConfig.get("DEEPSEEK_API_KEY", "").isBlank(), "agentEnabled", AppConfig.get("AGENT_ENABLED", "false").equalsIgnoreCase("true") && !AppConfig.get("AGENT_INTERNAL_TOKEN", "").isBlank() && !AppConfig.get("PI_SERVICE_URL", "").isBlank(), "agentModel", AppConfig.get("DEEPSEEK_MODEL", "deepseek-flash"), "authenticated", req.getSession().getAttribute("authUserId") != null, "workStorage", req.getSession().getAttribute("authUserId") != null ? "MYSQL" : "BROWSER_LOCAL", "instanceId", System.getProperty("qingxiu.instance", "foreground")));
            return;
        }
        if (path.equals("/presence")) {
            send(res, 200, Map.of("active", PresenceService.activeCount()));
            return;
        }
        if (path.equals("/evidence") || path.equals("/analytics")) {
            var catalog=ApplicationData.catalog(getServletContext());
            if(path.equals("/analytics")){send(res,200,catalog.analytics());return;}
            String query=Objects.toString(req.getParameter("q"),"").strip();
            if(query.length()>100){send(res,400,Map.of("error","搜索内容请控制在 100 字以内"));return;}
            send(res,200,Map.of("source","CURATED_LOCAL","items",catalog.search(query,false)));return;
        }
        if (path.equals("/workbench")) {
            var items = new ArrayList<Map<String,Object>>();
            for (CatalogService.Entry entry : ApplicationData.catalog(getServletContext()).getWorkbenchAssets()) {
                var row = new LinkedHashMap<String,Object>();
                row.put("id", entry.getId());
                row.put("asset", entry.getAsset());
                row.put("name", entry.getName());
                row.put("category", entry.getCategory());
                row.put("project", entry.getProject());
                row.put("description", entry.getDescription());
                row.put("region", entry.getRegion());
                row.put("dna", entry.getDna());
                items.add(row);
            }
            send(res,200,Map.of("items",items,"count",items.size()));
            return;
        }
        if (path.equals("/catalog")) {
            if (!AppConfig.databaseEnabled()) {
                send(res,200,ApplicationData.catalog(getServletContext()).catalogPayload());
            } else {
                var rows = new ArrayList<Map<String,Object>>();
                String sql = "SELECT p.id,p.name,p.category,p.asset_key,p.description,p.source_type,r.name AS region,d.dna_json "
                    + "FROM pattern p JOIN heritage_project h ON h.id=p.project_id JOIN region r ON r.id=h.region_id "
                    + "LEFT JOIN pattern_dna d ON d.id=p.current_dna_id WHERE p.deleted_at IS NULL AND p.review_status='APPROVED' "
                    + "AND h.deleted_at IS NULL AND h.review_status='APPROVED' ORDER BY p.id LIMIT 50";
                try (var con = connection(); var statement = con.prepareStatement(sql); var rs = statement.executeQuery()) {
                    while (rs.next()) {
                        var row = new LinkedHashMap<String,Object>();
                        row.put("id",rs.getString("id")); row.put("name",rs.getString("name")); row.put("category",rs.getString("category"));
                        row.put("asset",rs.getString("asset_key")); row.put("description",rs.getString("description")); row.put("region",rs.getString("region"));
                        row.put("sourceType",rs.getString("source_type"));
                        String dna = rs.getString("dna_json"); row.put("dna",dna == null ? null : JsonParser.parseString(dna)); rows.add(row);
                    }
                    send(res,200,Map.of("source","MYSQL","items",rows,"documentCount",ApplicationData.catalog(getServletContext()).getDocumentCount()));
                } catch (SQLException e) { send(res,503,Map.of("error","MySQL 暂不可用，请检查连接及建表。没有切换到演示存储。")); }
            }
            return;
        }
        send(res,404,Map.of("error","接口不存在"));
    }

    private void recognize(HttpServletRequest req, HttpServletResponse res) throws IOException {
        byte[] bytes = req.getInputStream().readNBytes(220 * 1024 + 1);
        if (bytes.length > 220 * 1024) { send(res, 413, Map.of("error", "请求过大")); return; }
        JsonObject input;
        try {
            input = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException error) {
            send(res, 400, Map.of("error", "图片指纹无效", "code", "BAD_HASH"));
            return;
        }
        String thumb = input.has("thumb") && input.get("thumb").isJsonPrimitive() ? input.get("thumb").getAsString() : "";
        if (!thumb.isBlank()) {
            try {
                String encoded = thumb.startsWith("data:") && thumb.contains(",") ? thumb.substring(thumb.indexOf(',') + 1) : thumb;
                byte[] imageBytes = Base64.getDecoder().decode(encoded);
                if (imageBytes.length > 180 * 1024) { send(res, 413, Map.of("error", "识别缩略图过大", "code", "IMAGE_TOO_LARGE")); return; }
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageBytes));
                if (image == null || image.getWidth() < 8 || image.getHeight() < 8 || image.getWidth() > 2048 || image.getHeight() > 2048) {
                    send(res, 400, Map.of("error", "识别缩略图无法读取", "code", "BAD_IMAGE"));
                    return;
                }
                var catalog = ApplicationData.catalog(getServletContext());
                var assets = catalog.getAssets();
                var results = PatternRecognitionService.recognize(assets, image, path -> getServletContext().getResourceAsStream("/" + path));
                if (results.isEmpty()) {
                    send(res, 200, Map.of("matches", List.of(), "relation", "UNKNOWN", "engine", "local+global+orb-lite+fusion-v1", "message", "图鉴中没有足够接近的记录"));
                    return;
                }
                var top = results.get(0);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("matches", results.stream().map(PatternRecognitionService::payload).toList());
                body.put("relation", top.relation());
                body.put("engine", "local+global+orb-lite+fusion-v1");
                body.put("cardHtml", RecognitionCardRenderer.render(top.entry(), top.relation(),
                    Math.max(0, Math.min(100, (int) Math.round(top.score() * 100))), results, req.getContextPath() + "/",
                    top.evidence()));
                send(res, 200, body);
                return;
            } catch (RuntimeException error) {
                if (error instanceof IllegalArgumentException) {
                    send(res, 400, Map.of("error", "识别缩略图无效", "code", "BAD_IMAGE"));
                    return;
                }
                getServletContext().log("Pattern recognition (thumb) failed", error);
                send(res, 503, Map.of("error", "图案识别暂不可用", "code", "RECOGNIZE_UNAVAILABLE"));
                return;
            }
        }
        String hash;
        try {
            hash = input.get("hash").getAsString();
        } catch (RuntimeException error) {
            send(res, 400, Map.of("error", "图片指纹无效", "code", "BAD_HASH"));
            return;
        }
        if (!hash.matches("[0-9a-f]{16}")) { send(res, 400, Map.of("error", "图片指纹无效", "code", "BAD_HASH")); return; }
        try {
            long value = Long.parseUnsignedLong(hash, 16);
            var matches = PatternRecognitionService.match(ApplicationData.catalog(getServletContext()).getAssets(), value, path -> getServletContext().getResourceAsStream("/" + path)).stream()
                .map(match -> PatternRecognitionService.payload(match.entry(), match.distance())).toList();
            if (matches.isEmpty()) {
                send(res, 200, Map.of("matches", List.of(), "relation", "UNKNOWN", "engine", "legacy-dhash", "message", "图鉴中没有足够接近的记录"));
                return;
            }
            send(res, 200, Map.of("matches", matches, "engine", "legacy-dhash"));
        } catch (RuntimeException error) {
            getServletContext().log("Pattern recognition failed", error);
            send(res, 503, Map.of("error", "图案识别暂不可用", "code", "RECOGNIZE_UNAVAILABLE"));
        }
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        if ("/recognize".equals(req.getPathInfo())) {
            recognize(req, res);
            return;
        }
        if (!"/ai/explain".equals(req.getPathInfo())) { send(res,404,Map.of("error","接口不存在")); return; }
        String key = AppConfig.get("DEEPSEEK_API_KEY", "");
        if (key.isBlank()) { send(res,503,Map.of("error","尚未配置 DeepSeek 密钥，可使用本地样例说明。","code","AI_NOT_CONFIGURED")); return; }
        byte[] bytes = req.getInputStream().readNBytes(16385);
        if (bytes.length > 16384) { send(res,413,Map.of("error","请求过大")); return; }
        String prompt;
        try {
            var input = JsonParser.parseString(new String(bytes,StandardCharsets.UTF_8)).getAsJsonObject();
            prompt = input.get("prompt").getAsString();
            if (prompt.isBlank() || prompt.length() > 4000) throw new IllegalArgumentException();
        } catch (Exception e) { send(res,400,Map.of("error","请输入 1–4000 字的纹样问题")); return; }
        synchronized (req.getSession()) {
            Long last = (Long) req.getSession().getAttribute("lastAi");
            if (last != null && System.currentTimeMillis()-last < 5000) { send(res,429,Map.of("error","请稍候再提交")); return; }
            req.getSession().setAttribute("lastAi",System.currentTimeMillis());
        }
        if (!aiSlots.tryAcquire()) { send(res,429,Map.of("error","AI 正忙，请稍后重试")); return; }
        try {
            var messages = List.of(Map.of("role","system","content","你是青绣纹样数字创作助手。仅依据用户提供的文字讨论构图与配色；你没有看过图片。区分可观察特征、创作联想与文化事实。地域、民族、寓意无可靠来源时明确不确定。用中文纯文本，200字以内。"),Map.of("role","user","content",prompt));
            String body = gson.toJson(Map.of("model",AppConfig.get("DEEPSEEK_MODEL","deepseek-flash"),"messages",messages,"max_tokens",700,"stream",false));
            var request = HttpRequest.newBuilder(URI.create(AppConfig.get("DEEPSEEK_BASE_URL","https://api.deepseek.com").replaceAll("/+$", "")+"/chat/completions"))
                .timeout(Duration.ofSeconds(45)).header("Authorization","Bearer "+key).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var result = client.send(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (result.statusCode() != 200) { send(res,502,Map.of("error","DeepSeek 服务返回异常，请检查模型配置、额度后重试。")); return; }
            String content = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message").get("content").getAsString();
            send(res,200,Map.of("text",content,"sourceType","AI_GENERATED","provider","DeepSeek"));
        } catch (HttpTimeoutException e) { send(res,504,Map.of("error","DeepSeek 响应超时，当前设计已保留。")); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); send(res,503,Map.of("error","请求已中止")); }
        catch (Exception e) { send(res,502,Map.of("error","AI 请求失败，请稍后重试。")); }
        finally { aiSlots.release(); }
    }
}
