package cn.qingxiu.web;

import cn.qingxiu.config.AppConfig;
import cn.qingxiu.service.AiConversationService;
import cn.qingxiu.service.BoundedExecutor;
import cn.qingxiu.service.GuestTrialService;
import com.google.gson.*;
import jakarta.servlet.http.*;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Public run/poll/cancel endpoints. The Pi service remains the only model caller. */
public final class AgentServlet extends HttpServlet {
    private static final Gson GSON = new Gson();
    private static final Map<String, Run> RUNS = new ConcurrentHashMap<>();
    private static final int RUN_QUEUE_CAPACITY = 64;
    private static final BoundedExecutor RUN_EXECUTOR = new BoundedExecutor(2, RUN_QUEUE_CAPACITY, "agent-run-");
    private static final BoundedExecutor CANCEL_EXECUTOR = new BoundedExecutor(1, 32, "agent-cancel-");
    private static final java.util.concurrent.atomic.AtomicInteger CANCEL_SYNC_FALLBACKS =
        new java.util.concurrent.atomic.AtomicInteger();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static final class Run {
        String id, sessionId, question, error, image;
        volatile String status = "QUEUED";
        Long userId, conversationId;
        boolean assistantSaved;
        JsonObject context;
        JsonObject history;
        JsonElement result;
        JsonArray toolTrace = new JsonArray();
        final List<JsonObject> events = new CopyOnWriteArrayList<>();
        final List<SseClient> clients = new CopyOnWriteArrayList<>();
        int seq;
        volatile boolean finished;
        volatile Future<?> future;
        long createdAt = System.currentTimeMillis(), updatedAt = createdAt;
        volatile boolean cancelRequested;

        JsonObject view() {
            JsonObject row = new JsonObject();
            row.addProperty("runId", id);
            row.addProperty("status", status);
            row.addProperty("createdAt", createdAt);
            row.addProperty("updatedAt", updatedAt);
            row.addProperty("question", question);
            if (conversationId != null) row.addProperty("conversationId", String.valueOf(conversationId));
            if (result != null) row.add("result", result);
            if (error != null) row.addProperty("error", error);
            row.add("toolTrace", toolTrace);
            return row;
        }
    }

    private static final class SseClient {
        final AsyncContext async;
        final PrintWriter writer;
        boolean closed;

        SseClient(AsyncContext async, PrintWriter writer) {
            this.async = async;
            this.writer = writer;
        }

        synchronized boolean send(JsonObject event) {
            if (closed) return false;
            try {
                writer.write("id: " + event.get("seq").getAsLong() + "\n");
                writer.write("data: " + GSON.toJson(event) + "\n\n");
                writer.flush();
                return true;
            } catch (Exception error) {
                closed = true;
                try { async.complete(); } catch (Exception ignored) { }
                return false;
            }
        }

        synchronized void close() {
            if (closed) return;
            closed = true;
            try { writer.close(); } catch (Exception ignored) { }
            try { async.complete(); } catch (Exception ignored) { }
        }
    }

    private void send(HttpServletResponse res, int status, JsonElement body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.getWriter().write(GSON.toJson(body));
    }

    private JsonObject error(String code) {
        JsonObject row = new JsonObject();
        row.addProperty("error", code);
        return row;
    }

    private JsonObject body(HttpServletRequest req) throws IOException {
        byte[] bytes = req.getInputStream().readNBytes(300_001);
        if (bytes.length > 300_000) throw new IllegalArgumentException("body_too_large");
        String raw = new String(bytes, StandardCharsets.UTF_8);
        JsonElement value = raw.isBlank() ? new JsonObject() : JsonParser.parseString(raw);
        return value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    private boolean enabled() {
        return AppConfig.get("AGENT_ENABLED", "false").equalsIgnoreCase("true")
            && !AppConfig.get("AGENT_INTERNAL_TOKEN", "").isBlank()
            && !AppConfig.get("PI_SERVICE_URL", "").isBlank();
    }

    private String token() {
        return AppConfig.get("AGENT_INTERNAL_TOKEN", "");
    }

    private String service() {
        return AppConfig.get("PI_SERVICE_URL", "http://127.0.0.1:8787").replaceAll("/+$", "");
    }

    private Long userId(HttpServletRequest req) {
        Object value = req.getSession().getAttribute("authUserId");
        return value instanceof Long id ? id : null;
    }

    private JsonObject conversationView(AiConversationService.Conversation conversation) {
        JsonObject row = new JsonObject();
        row.addProperty("id", String.valueOf(conversation.id()));
        row.addProperty("title", conversation.title());
        row.addProperty("summary", conversation.summary());
        row.addProperty("createdAt", conversation.createdAt());
        row.addProperty("updatedAt", conversation.updatedAt());
        return row;
    }

    private JsonObject messageView(AiConversationService.Message message) {
        JsonObject row = new JsonObject();
        row.addProperty("id", String.valueOf(message.id()));
        row.addProperty("role", message.role());
        row.addProperty("content", message.content());
        if (message.image() != null && !message.image().isBlank()) row.addProperty("image", message.image());
        row.addProperty("createdAt", message.createdAt());
        return row;
    }

    private void sendAiError(HttpServletResponse res, AiConversationService.AiException error) throws IOException {
        JsonObject row = error(error.code());
        row.addProperty("message", error.getMessage());
        send(res, error.status(), row);
    }

    private void prune() {
        long cutoff = System.currentTimeMillis() - 10 * 60 * 1000;
        List<Run> ordered = RUNS.values().stream()
            .sorted(java.util.Comparator.comparingLong(run -> run.updatedAt))
            .toList();
        int excess = Math.max(0, ordered.size() - 100);
        for (int i = 0; i < ordered.size(); i++) {
            Run run = ordered.get(i);
            boolean expired = run.updatedAt < cutoff;
            boolean overCapacity = i < excess;
            if (!expired && !overCapacity) continue;
            // Removing a map entry is not cancellation: queued/running tasks must also be
            // cancelled and told to the Node service so a freshly cleaned map cannot keep
            // spending model budget in the background.
            if (!run.finished) cancelInternal(run, expired ? "AGENT_EXPIRED" : "AGENT_QUEUE_EVICTED", true);
            RUNS.remove(run.id, run);
        }
    }

    /** Queue/run metrics for /api/health; contains no user content. */
    public static Map<String, Object> queueStats() {
        Map<String, Object> row = new LinkedHashMap<>(RUN_EXECUTOR.stats());
        row.put("runs", RUNS.size());
        row.put("maxRuns", 100);
        row.put("cancelSyncFallbacks", CANCEL_SYNC_FALLBACKS.get());
        return row;
    }

    private Run owned(HttpServletRequest req, String id) {
        Run run = RUNS.get(id);
        if (run == null || !run.sessionId.equals(req.getSession().getId())) return null;
        return run;
    }

    /** Owner/session binding of an active run, resolved from memory only by internal tools. */
    public record RunOwner(Long userId, String sessionId) { }

    /**
     * Resolve the user and session that started a run while that run is still active in memory.
     * Unknown, finished, cancelled or not-yet-started runs return null; nothing is read from
     * the request body, so a tool call can never choose another session's identity.
     */
    public static RunOwner runOwner(String runId) {
        if (runId == null || !runId.matches("[A-Za-z0-9_-]{8,80}")) return null;
        Run run = RUNS.get(runId);
        if (run == null || run.finished || run.cancelRequested) return null;
        String current = run.status;
        if (!("QUEUED".equals(current) || "RUNNING".equals(current))) return null;
        return new RunOwner(run.userId, run.sessionId);
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        prune();
        String path = Objects.toString(req.getPathInfo(), "");
        Long authId = userId(req);
        if (path.equals("/conversations")) {
            if (authId == null) { send(res, 401, error("AUTH_REQUIRED")); return; }
            try {
                JsonArray items = new JsonArray();
                for (AiConversationService.Conversation conversation : AiConversationService.list(authId, 30)) items.add(conversationView(conversation));
                JsonObject out = new JsonObject();
                out.add("items", items);
                send(res, 200, out);
            } catch (AiConversationService.AiException failure) { sendAiError(res, failure); }
            return;
        }
        if (path.matches("/conversations/\\d{1,18}")) {
            if (authId == null) { send(res, 401, error("AUTH_REQUIRED")); return; }
            try {
                long conversationId = Long.parseLong(path.substring("/conversations/".length()));
                var conversation = AiConversationService.owned(authId, conversationId);
                JsonObject out = new JsonObject();
                out.add("conversation", conversationView(conversation));
                JsonArray messages = new JsonArray();
                for (AiConversationService.Message message : AiConversationService.messages(authId, conversationId, 200)) messages.add(messageView(message));
                out.add("messages", messages);
                if (AiConversationService.isDefaultTitle(conversation.title())) {
                    AiConversationService.maybeAutoTitle(authId, conversationId);
                }
                send(res, 200, out);
            } catch (NumberFormatException failure) { send(res, 400, error("BAD_ID")); }
            catch (AiConversationService.AiException failure) { sendAiError(res, failure); }
            return;
        }
        if (path.equals("/trial")) {
            JsonObject row = new JsonObject();
            row.addProperty("authenticated", authId != null);
            row.addProperty("available", authId != null || GuestTrialService.available(RequestIdentity.guestDeviceHash(req)));
            send(res, 200, row);
            return;
        }
        if (path.equals("/config")) {
            JsonObject row = new JsonObject();
            row.addProperty("enabled", enabled());
            row.addProperty("model", AppConfig.get("DEEPSEEK_MODEL", "deepseek-flash"));
            send(res, 200, row);
            return;
        }
        if (path.matches("/runs/[A-Za-z0-9-]{20,80}/stream")) {
            String id = path.substring("/runs/".length(), path.length() - "/stream".length());
            Run run = owned(req, id);
            if (run == null) { send(res, 404, error("RUN_NOT_FOUND")); return; }
            stream(req, res, run);
            return;
        }
        if (path.matches("/runs/[A-Za-z0-9-]{20,80}")) {
            String id = path.substring("/runs/".length());
            Run run = owned(req, id);
            if (run == null) { send(res, 404, error("RUN_NOT_FOUND")); return; }
            send(res, 200, run.view());
            return;
        }
        send(res, 404, error("NOT_FOUND"));
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        prune();
        String path = Objects.toString(req.getPathInfo(), "");
        Long authId = userId(req);
        if (path.equals("/conversations")) {
            if (authId == null) { send(res, 401, error("AUTH_REQUIRED")); return; }
            try { send(res, 201, conversationView(AiConversationService.create(authId))); }
            catch (AiConversationService.AiException failure) { sendAiError(res, failure); }
            return;
        }
        if (!enabled()) { send(res, 503, error("AGENT_NOT_CONFIGURED")); return; }
        if (path.equals("/runs")) { create(req, res); return; }
        if (path.matches("/runs/[A-Za-z0-9-]{20,80}/cancel")) {
            String id = path.substring("/runs/".length(), path.length() - "/cancel".length());
            cancel(req, res, id);
            return;
        }
        send(res, 404, error("NOT_FOUND"));
    }

    private void create(HttpServletRequest req, HttpServletResponse res) throws IOException {
        JsonObject input;
        try { input = body(req); } catch (IllegalArgumentException error) { send(res, 400, error("BAD_INPUT")); return; }
        String question = Objects.toString(input.has("question") && !input.get("question").isJsonNull() ? input.get("question").getAsString() : "", "").strip();
        if (question.isEmpty() || question.length() > 600) { send(res, 400, error("BAD_QUESTION")); return; }
        String image = null;
        if (input.has("image") && !input.get("image").isJsonNull()) {
            if (!input.get("image").isJsonPrimitive() || !input.get("image").getAsJsonPrimitive().isString()) { send(res, 400, error("BAD_IMAGE")); return; }
            String rawImage = input.get("image").getAsString();
            if (rawImage.length() > 160_000 || !rawImage.matches("^data:image/(jpeg|png|webp);base64,[A-Za-z0-9+/=\\r\\n]+$")) { send(res, 400, error("BAD_IMAGE")); return; }
            image = rawImage;
        }
        JsonObject context = new JsonObject();
        if (input.has("patternId") && !input.get("patternId").isJsonNull()) {
            String patternId = input.get("patternId").getAsString();
            if (!patternId.matches("[A-Za-z0-9_-]{1,80}")) { send(res, 400, error("BAD_CONTEXT")); return; }
            context.addProperty("patternId", patternId);
        }
        if (input.has("assetIds") && input.get("assetIds").isJsonArray()) {
            JsonArray assets = new JsonArray();
            for (JsonElement value : input.getAsJsonArray("assetIds")) {
                if (assets.size() >= 8 || value.isJsonNull()) break;
                String id = value.getAsString();
                if (!id.matches("[A-Za-z0-9_-]{1,80}")) { send(res, 400, error("BAD_CONTEXT")); return; }
                assets.add(id);
            }
            if (!assets.isEmpty()) context.add("assetIds", assets);
        }
        if (input.has("design") && input.get("design").isJsonObject()) {
            JsonObject design = input.getAsJsonObject("design");
            if (design.toString().length() > 12_000) { send(res, 400, error("BAD_CONTEXT")); return; }
            context.add("design", design);
        }
        if (input.has("page") && input.get("page").isJsonPrimitive()) {
            String page = input.get("page").getAsString();
            if (!page.matches("[A-Za-z0-9_-]{1,40}")) { send(res, 400, error("BAD_CONTEXT")); return; }
            context.addProperty("page", page);
        }
        if (input.has("pageLabel") && input.get("pageLabel").isJsonPrimitive()) {
            context.addProperty("pageLabel", input.get("pageLabel").getAsString().substring(0, Math.min(80, input.get("pageLabel").getAsString().length())));
        }
        String conversationTitle = "资料对话";
        if (context.has("page")) {
            conversationTitle = switch (context.get("page").getAsString()) {
                case "home" -> "数字展厅";
                case "catalog", "pattern", "plate" -> "图鉴识图";
                case "studio" -> "工坊提案";
                case "community" -> "展厅赏析";
                case "assistant" -> "AI 档案";
                case "recognize" -> "纹样识图";
                default -> "资料对话";
            };
        }
        Long authId = userId(req);
        Long conversationId = null;
        JsonObject history = null;
        if (input.has("conversationId") && !input.get("conversationId").isJsonNull()) {
            if (authId == null) { send(res, 401, error("AUTH_REQUIRED")); return; }
            try {
                conversationId = Long.parseLong(input.get("conversationId").getAsString());
                AiConversationService.Context historyContext = AiConversationService.context(authId, conversationId);
                history = new JsonObject();
                history.addProperty("summary", historyContext.summary());
                JsonArray rows = new JsonArray();
                for (AiConversationService.Message message : historyContext.recent()) {
                    JsonObject row = new JsonObject();
                    row.addProperty("role", message.role());
                    row.addProperty("content", message.content());
                    rows.add(row);
                }
                history.add("messages", rows);
            } catch (NumberFormatException failure) { send(res, 400, error("BAD_CONVERSATION")); return; }
            catch (AiConversationService.AiException failure) { sendAiError(res, failure); return; }
        } else if (authId != null) {
            history = new JsonObject();
            history.addProperty("summary", "");
            history.add("messages", new JsonArray());
        }
        String sessionId = req.getSession().getId();
        long active = RUNS.values().stream().filter(run -> run.sessionId.equals(sessionId) && (run.status.equals("QUEUED") || run.status.equals("RUNNING"))).count();
        if (active >= 1) { send(res, 429, error("AGENT_BUSY")); return; }
        boolean guest = authId == null;
        String guestHash = guest ? RequestIdentity.guestDeviceHash(req) : null;
        if (guest && !GuestTrialService.reserve(guestHash, RequestIdentity.clientIp(req))) {
            JsonObject denied = error("AI_TRIAL_USED");
            denied.addProperty("message", "本设备的一次 AI 试用已用完，登录后可以继续。");
            send(res, 429, denied);
            return;
        }
        Run run = new Run();
        run.id = UUID.randomUUID().toString();
        run.sessionId = sessionId;
        run.question = question;
        run.image = image;
        run.context = context;
        run.userId = authId;
        run.conversationId = conversationId;
        run.history = history;
        RUNS.put(run.id, run);
        // Assign the cancellable handle before the task can start so a concurrent cancel
        // cannot miss it and leave a model call running.
        CountDownLatch gate = new CountDownLatch(1);
        FutureTask<Void> task = new FutureTask<>(() -> {
            try { gate.await(); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); return null; }
            execute(run);
            return null;
        });
        synchronized (run) {
            if (run.finished || run.cancelRequested) {
                RUNS.remove(run.id, run);
                if (guest) GuestTrialService.release(guestHash);
                send(res, 429, error("AGENT_BUSY"));
                return;
            }
            run.future = task;
        }
        if (!RUN_EXECUTOR.execute(task)) {
            run.future = null;
            RUNS.remove(run.id, run);
            if (guest) GuestTrialService.release(guestHash);
            send(res, 429, error("AGENT_BUSY"));
            return;
        }
        // Do not mutate conversations before the run is actually admitted to the bounded
        // queue. A 429 must not leave an orphan USER message (or a new empty conversation).
        try {
            synchronized (run) {
                if (!run.finished && !run.cancelRequested && authId != null) {
                    if (run.conversationId == null) {
                        run.conversationId = AiConversationService.create(authId, conversationTitle).id();
                    }
                    AiConversationService.append(run.conversationId, "USER", question, image);
                }
            }
        } catch (AiConversationService.AiException failure) {
            synchronized (run) {
                run.cancelRequested = true;
                run.finished = true;
                run.status = "FAILED";
                run.error = "AGENT_FAILED";
            }
            RUN_EXECUTOR.cancel(task, true);
            RUNS.remove(run.id, run);
            if (guest) GuestTrialService.release(guestHash);
            gate.countDown();
            sendAiError(res, failure);
            return;
        }
        gate.countDown();
        if (task.isCancelled()) RUN_EXECUTOR.remove(task);
        JsonObject view = new JsonObject();
        view.addProperty("runId", run.id);
        view.addProperty("status", "QUEUED");
        if (run.conversationId != null) view.addProperty("conversationId", String.valueOf(run.conversationId));
        send(res, 202, view);
    }

    private void cancel(HttpServletRequest req, HttpServletResponse res, String id) throws IOException {
        Run run = owned(req, id);
        if (run == null) { send(res, 404, error("RUN_NOT_FOUND")); return; }
        if (run.status.equals("SUCCEEDED") || run.status.equals("FAILED") || run.status.equals("CANCELLED")) {
            send(res, 409, error("RUN_ALREADY_FINISHED")); return;
        }
        cancelInternal(run, "AGENT_CANCELLED", true);
        JsonObject view = new JsonObject();
        view.addProperty("runId", id);
        view.addProperty("status", "CANCELLED");
        send(res, 202, view);
    }

    private void cancelInternal(Run run, String errorCode, boolean notifyNode) {
        Future<?> future;
        synchronized (run) {
            if (run.finished) return;
            run.cancelRequested = true;
            run.status = "CANCELLED";
            run.error = errorCode;
            run.updatedAt = System.currentTimeMillis();
            future = run.future;
        }
        if (future != null) RUN_EXECUTOR.cancel(future, true);
        if (notifyNode) notifyNodeCancel(run.id);
        JsonObject done = new JsonObject();
        done.addProperty("type", "done");
        done.addProperty("status", "CANCELLED");
        done.addProperty("error", errorCode);
        done.add("toolTrace", run.toolTrace);
        finish(run, done);
    }

    private void notifyNodeCancel(String runId) {
        Runnable notify = () -> {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(service() + "/v1/runs/" + runId + "/cancel"))
                    .timeout(Duration.ofSeconds(8))
                    .header("X-Agent-Token", token())
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
                CLIENT.send(request, HttpResponse.BodyHandlers.discarding());
            } catch (Exception ignored) { }
        };
        // The dedicated cancel executor keeps cancellation off the request/run pool. If it
        // is momentarily saturated, take the bounded synchronous fallback so the Node side
        // is still told to stop spending model budget (rare, 8s worst case).
        if (CANCEL_EXECUTOR.submit(notify) == null) {
            CANCEL_SYNC_FALLBACKS.incrementAndGet();
            notify.run();
        }
    }

    private void stream(HttpServletRequest req, HttpServletResponse res, Run run) throws IOException {
        res.setStatus(200);
        res.setContentType("text/event-stream;charset=UTF-8");
        res.setHeader("Cache-Control", "no-cache, no-transform");
        res.setHeader("Connection", "keep-alive");
        res.setHeader("X-Accel-Buffering", "no");
        AsyncContext async = req.startAsync();
        async.setTimeout(0);
        PrintWriter writer = res.getWriter();
        synchronized (run) {
            for (JsonObject event : run.events) writeEvent(writer, event);
            if (run.finished) {
                writer.flush();
                async.complete();
                return;
            }
            SseClient client = new SseClient(async, writer);
            run.clients.add(client);
            async.addListener(new AsyncListener() {
                @Override public void onComplete(AsyncEvent event) { run.clients.remove(client); }
                @Override public void onTimeout(AsyncEvent event) { run.clients.remove(client); try { async.complete(); } catch (Exception ignored) { } }
                @Override public void onError(AsyncEvent event) { run.clients.remove(client); try { async.complete(); } catch (Exception ignored) { } }
                @Override public void onStartAsync(AsyncEvent event) { }
            });
        }
    }

    private void writeEvent(PrintWriter writer, JsonObject event) {
        writer.write("id: " + event.get("seq").getAsLong() + "\n");
        writer.write("data: " + GSON.toJson(event) + "\n\n");
        writer.flush();
    }

    private void execute(Run run) {
        synchronized (run) {
            if (run.finished || run.cancelRequested) return;
            run.status = "RUNNING";
            run.updatedAt = System.currentTimeMillis();
        }
        try {
            JsonObject payload = new JsonObject();
            payload.addProperty("runId", run.id);
        payload.addProperty("question", run.question);
        if (run.image != null) payload.addProperty("image", run.image);
            payload.add("context", run.context);
            if (run.history != null) payload.add("history", run.history);
            HttpRequest request = HttpRequest.newBuilder(URI.create(service() + "/v1/runs"))
                .timeout(Duration.ofSeconds(75))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("X-Agent-Token", token())
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(payload), StandardCharsets.UTF_8))
                .build();
            // A cancel can arrive between the RUNNING transition and the HTTP call.
            if (run.finished || run.cancelRequested) return;
            HttpResponse<InputStream> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() == 503) { fail(run, "AGENT_NOT_CONFIGURED"); return; }
            if (response.statusCode() == 429) { fail(run, "AGENT_BUSY"); return; }
            if (response.statusCode() != 200) { fail(run, "AGENT_FAILED"); return; }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                StringBuilder data = new StringBuilder();
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (data.length() > 0) {
                            try { handleEvent(run, JsonParser.parseString(data.toString()).getAsJsonObject()); }
                            catch (RuntimeException ignored) { }
                            data.setLength(0);
                        }
                    } else if (line.startsWith("data:")) {
                        data.append(line.substring(5).trim());
                    }
                }
            }
            if (!run.finished) fail(run, "AGENT_FAILED");
        } catch (HttpTimeoutException error) {
            fail(run, "AGENT_TIMEOUT");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            fail(run, "AGENT_INTERRUPTED");
        } catch (Exception error) {
            fail(run, "AGENT_FAILED");
        } finally {
            run.updatedAt = System.currentTimeMillis();
        }
    }

    private void handleEvent(Run run, JsonObject event) {
        if (run.finished) return;
        String type = event.has("type") ? event.get("type").getAsString() : "";
        if (!"done".equals(type)) { publish(run, event); return; }
        if (event.has("result")) run.result = event.get("result");
        if (event.has("proposal") && event.get("proposal").isJsonObject()) {
            if (run.result == null || !run.result.isJsonObject()) run.result = new JsonObject();
            run.result.getAsJsonObject().add("proposal", event.get("proposal"));
        }
        if (event.has("toolTrace") && event.get("toolTrace").isJsonArray()) run.toolTrace = event.getAsJsonArray("toolTrace");
        String status = event.has("status") ? event.get("status").getAsString() : "FAILED";
        run.status = run.cancelRequested ? "CANCELLED" : status;
        if (event.has("error")) run.error = event.get("error").getAsString();
        if (run.cancelRequested) run.error = "AGENT_CANCELLED";
        if ("SUCCEEDED".equals(run.status)) persistAssistant(run);
        finish(run, event);
    }

    private void persistAssistant(Run run) {
        if (run.conversationId == null || run.assistantSaved || run.result == null || !run.result.isJsonObject()) return;
        JsonElement answer = run.result.getAsJsonObject().get("answer");
        if (answer == null || answer.isJsonNull()) return;
        try {
            AiConversationService.append(run.conversationId, "ASSISTANT", answer.getAsString());
            run.assistantSaved = true;
            if (run.userId != null) {
                AiConversationService.maybeCompress(run.userId, run.conversationId);
                AiConversationService.maybeAutoTitle(run.userId, run.conversationId);
            }
        } catch (AiConversationService.AiException ignored) {
        }
    }

    private void publish(Run run, JsonObject event) {
        if (run.finished) return;
        synchronized (run) {
            if (run.finished) return;
            event.addProperty("seq", ++run.seq);
            run.events.add(event);
            run.updatedAt = System.currentTimeMillis();
        }
        for (SseClient client : run.clients) {
            if (!client.send(event)) run.clients.remove(client);
        }
    }

    private void finish(Run run, JsonObject done) {
        synchronized (run) {
            if (run.finished) return;
            run.finished = true;
            done.addProperty("seq", ++run.seq);
            run.events.add(done);
            run.updatedAt = System.currentTimeMillis();
        }
        for (SseClient client : run.clients) client.send(done);
        for (SseClient client : run.clients) client.close();
        run.clients.clear();
    }

    private void fail(Run run, String code) {
        if (run.finished) return;
        run.status = run.cancelRequested ? "CANCELLED" : "FAILED";
        run.error = run.cancelRequested ? "AGENT_CANCELLED" : code;
        JsonObject done = new JsonObject();
        done.addProperty("type", "done");
        done.addProperty("status", run.status);
        done.addProperty("error", run.error);
        done.add("toolTrace", run.toolTrace);
        finish(run, done);
    }
}
