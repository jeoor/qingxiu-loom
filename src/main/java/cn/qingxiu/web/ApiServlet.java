package cn.qingxiu.web;

import cn.qingxiu.domain.CatalogEntry;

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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;

/** Initial demo endpoints. Full transactional work APIs are specified in docs/api.md. */
public final class ApiServlet extends HttpServlet {
    private final Gson gson = new Gson();
    private volatile String imageHostOrigin;
    private volatile Map<String, String> imageHostMap;
    private static final int MAX_IMAGE_EDGE = 2048;
    private static final long MAX_IMAGE_PIXELS = 4_194_304L;
    private static final Semaphore RECOGNITION_SLOTS = new Semaphore(4, true);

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

    private String rewriteImageHost(String html, String base) {
        if (imageHostOrigin == null) {
            synchronized (this) {
                if (imageHostOrigin == null) {
                    String origin = AppConfig.get("ASSET_CDN_ORIGIN", "").strip();
                    if (!origin.matches("https://[A-Za-z0-9.-]+(?::\\d{1,5})?")) origin = "";
                    Map<String, String> map = new LinkedHashMap<>();
                    if (!origin.isEmpty()) {
                        try (InputStream input = getServletContext().getResourceAsStream("/assets/data/imagebed-map.json")) {
                            if (input != null) {
                                JsonObject root = JsonParser.parseReader(new java.io.InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
                                for (Map.Entry<String, JsonElement> item : root.entrySet()) {
                                    JsonElement value = item.getValue();
                                    if (!value.isJsonObject() || !value.getAsJsonObject().has("url")) continue;
                                    String url = value.getAsJsonObject().get("url").getAsString();
                                    if (url.startsWith(origin + "/")) map.put(item.getKey(), url);
                                }
                            }
                        } catch (RuntimeException | IOException ignored) {
                            map.clear();
                        }
                    }
                    imageHostMap = Map.copyOf(map);
                    imageHostOrigin = origin;
                }
            }
        }
        if (imageHostOrigin.isEmpty() || imageHostMap.isEmpty()) return html;
        String result = html;
        for (Map.Entry<String, String> item : imageHostMap.entrySet()) {
            result = result.replace(base + item.getKey(), item.getValue());
        }
        return result;
    }

    private void send(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status); res.setContentType("application/json;charset=UTF-8");
        res.getWriter().write(gson.toJson(body));
    }

    /** Read image dimensions from the header before allocating pixels; rejects bombs and malformed data. */
    private static BufferedImage readBoundedImage(byte[] imageBytes) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(imageBytes))) {
            if (input == null) throw new IllegalArgumentException("image stream unavailable");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("unsupported image format");
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 8 || height < 8 || width > MAX_IMAGE_EDGE || height > MAX_IMAGE_EDGE
                    || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw new IllegalArgumentException("image dimensions out of range");
                }
                BufferedImage image = reader.read(0);
                if (image == null) throw new IllegalArgumentException("image decode failed");
                return image;
            } finally {
                reader.dispose();
            }
        } catch (java.io.IOException error) {
            throw new IllegalArgumentException("image decode failed", error);
        }
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String path = Objects.toString(req.getPathInfo(), "");
        if (path.equals("/health") || path.equals("/session")) {
            boolean dbReady = false;
            if (AppConfig.databaseEnabled()) {
                try (var connection = connection()) { dbReady = connection.isValid(3); }
                catch (SQLException e) { getServletContext().log("Database health check failed; SQLState=" + e.getSQLState()); }
            }
            Map<String, Object> health = new LinkedHashMap<>();
            health.put("app", "青绣知作");
            health.put("stage", "INTERACTIVE_DEMO");
            health.put("csrfToken", req.getSession().getAttribute("csrf"));
            health.put("storage", AppConfig.databaseEnabled() ? (dbReady ? "MYSQL" : "MYSQL_UNAVAILABLE") : "DEMO");
            health.put("deepseekConfigured", !AppConfig.get("DEEPSEEK_API_KEY", "").isBlank());
            health.put("agentEnabled", AppConfig.get("AGENT_ENABLED", "false").equalsIgnoreCase("true")
                && !AppConfig.get("AGENT_INTERNAL_TOKEN", "").isBlank()
                && !AppConfig.get("PI_SERVICE_URL", "").isBlank());
            health.put("agentModel", AppConfig.get("DEEPSEEK_MODEL", "deepseek-flash"));
            health.put("authenticated", req.getSession().getAttribute("authUserId") != null);
            health.put("workStorage", req.getSession().getAttribute("authUserId") != null ? "MYSQL" : "BROWSER_LOCAL");
            health.put("instanceId", System.getProperty("qingxiu.instance", "foreground"));
            health.put("recognition", PatternRecognitionService.diagnosticsPayload());
            health.put("agentQueue", AgentServlet.queueStats());
            send(res, 200, health);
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
            for (CatalogEntry entry : ApplicationData.catalog(getServletContext()).getWorkbenchAssets()) {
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
            // One active catalog for JSP, REST and Agent: the curated verified snapshot.
            // The MySQL pattern table is an admin projection without full provenance/DTO fields.
            send(res, 200, ApplicationData.catalog(getServletContext()).catalogPayload());
            return;
        }
        send(res,404,Map.of("error","接口不存在"));
    }

    private void recognize(HttpServletRequest req, HttpServletResponse res) throws IOException {
        boolean acquired;
        try {
            acquired = RECOGNITION_SLOTS.tryAcquire(500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            send(res, 503, Map.of("error", "图案识别暂不可用", "code", "RECOGNIZE_UNAVAILABLE"));
            return;
        }
        if (!acquired) {
            res.setHeader("Retry-After", "1");
            send(res, 429, Map.of("error", "识别请求较多，请稍后重试。", "code", "RECOGNIZE_BUSY"));
            return;
        }
        try {
            recognizeInternal(req, res);
        } finally {
            RECOGNITION_SLOTS.release();
        }
    }

    private void recognizeInternal(HttpServletRequest req, HttpServletResponse res) throws IOException {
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
        String mode = "auto";
        if (input.has("mode")) {
            if (!input.get("mode").isJsonPrimitive()) {
                send(res, 400, Map.of("error", "识别模式无效", "code", "BAD_MODE"));
                return;
            }
            mode = input.get("mode").getAsString();
            if (!Set.of("auto", "icon", "photo").contains(mode)) {
                send(res, 400, Map.of("error", "识别模式无效", "code", "BAD_MODE"));
                return;
            }
        }
        if (!thumb.isBlank()) {
            try {
                String encoded = thumb.startsWith("data:") && thumb.contains(",") ? thumb.substring(thumb.indexOf(',') + 1) : thumb;
                byte[] imageBytes = Base64.getDecoder().decode(encoded);
                if (imageBytes.length > 180 * 1024) { send(res, 413, Map.of("error", "识别缩略图过大", "code", "IMAGE_TOO_LARGE")); return; }
                BufferedImage image = readBoundedImage(imageBytes);
                var catalog = ApplicationData.catalog(getServletContext());
                var assets = catalog.getAssets();
                Function<String, InputStream> loader = path -> getServletContext().getResourceAsStream("/" + path);
                PatternRecognitionService.Result fast = "photo".equals(mode) ? null
                    : PatternRecognitionService.fastRecognize(assets, image, loader);
                PatternRecognitionService.CnnDecision cnn = fast == null
                    ? PatternRecognitionService.cnnRecognize(assets, image, loader) : null;
                boolean cnnRejected = cnn != null && cnn.rejected();
                // A known CNN label is only a candidate: run the geometric chain as well
                // and prefer it when it finds a match. CNN remains the fallback for
                // photos the ORB index cannot retrieve.
                List<PatternRecognitionService.Result> geometry = fast == null
                    && cnn != null && cnn.result() != null && !"icon".equals(mode)
                    ? PatternRecognitionService.recognize(assets, image, loader) : null;
                var results = fast != null ? List.of(fast)
                    : cnnRejected ? List.<PatternRecognitionService.Result>of()
                    : geometry != null && !geometry.isEmpty() ? geometry
                    : cnn != null && cnn.result() != null ? List.of(cnn.result())
                    : geometry != null ? geometry
                    : PatternRecognitionService.recognize(assets, image, loader);
                boolean fastPath = fast != null;
                boolean cnnPath = fast == null && !cnnRejected
                    && cnn != null && cnn.result() != null
                    && (geometry == null || geometry.isEmpty());
                Map<String, Object> recognition = PatternRecognitionService.diagnosticsPayload();
                if (results.isEmpty()) {
                    Map<String, Object> empty = new LinkedHashMap<>();
                    empty.put("matches", List.of());
                    empty.put("relation", "UNKNOWN");
                    empty.put("engine", cnnRejected ? "tiny-cnn-v2" : recognition.get("engine"));
                    empty.put("cnnRejected", cnnRejected);
                    empty.put("recognitionDegraded", recognition.get("degraded"));
                    empty.put("recognition", recognition);
                    empty.put("message", "图鉴中没有足够接近的记录");
                    send(res, 200, empty);
                    return;
                }
                var top = results.get(0);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("matches", results.stream().map(PatternRecognitionService::payload).toList());
                body.put("relation", top.relation());
                body.put("engine", fastPath ? "icon-fast-v1"
                    : cnnPath ? "tiny-cnn-v2" : recognition.get("engine"));
                body.put("fastPath", fastPath);
                body.put("cnnPath", cnnPath);
                body.put("cnnRejected", cnnRejected);
                body.put("recognitionDegraded", recognition.get("degraded"));
                body.put("recognition", recognition);
                String cardHtml = RecognitionCardRenderer.render(top.entry(), top.relation(),
                    Math.max(0, Math.min(100, (int) Math.round(top.score() * 100))), results, req.getContextPath() + "/",
                    top.evidence());
                body.put("cardHtml", rewriteImageHost(cardHtml, req.getContextPath() + "/"));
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
            Map<String, Object> recognition = PatternRecognitionService.diagnosticsPayload();
            if (matches.isEmpty()) {
                Map<String, Object> empty = new LinkedHashMap<>();
                empty.put("matches", List.of());
                empty.put("relation", "UNKNOWN");
                empty.put("engine", "legacy-dhash");
                empty.put("recognitionDegraded", recognition.get("degraded"));
                empty.put("recognition", recognition);
                empty.put("message", "图鉴中没有足够接近的记录");
                send(res, 200, empty);
                return;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("matches", matches);
            body.put("engine", "legacy-dhash");
            body.put("recognitionDegraded", recognition.get("degraded"));
            body.put("recognition", recognition);
            send(res, 200, body);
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
        if ("/ai/explain".equals(req.getPathInfo())) {
            // The old direct-to-DeepSeek endpoint bypassed the Agent service, guest quota,
            // model routing and audit. It is removed; keep an explicit 410 so stale callers
            // see a clear migration answer instead of a generic 404 or a silent model call.
            send(res, 410, Map.of("error", "该接口已下线，请改用统一 Agent 接口 /api/agent/runs。", "code", "AI_LEGACY_REMOVED"));
            return;
        }
        send(res, 404, Map.of("error", "接口不存在"));
    }
}
