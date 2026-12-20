package cn.qingxiu.service;

import cn.qingxiu.config.AppConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Per-user conversation history and bounded context. No vector store or local model. */
public final class AiConversationService {
    private static final int RECENT_LIMIT = 6;
    private static final int CONTEXT_BUDGET = 3000;
    private static final int COMPRESS_AFTER = 10;
    private static final int KEEP_RECENT = 6;
    private static final String ENCRYPTION_PREFIX = "enc:v1:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Logger LOG = Logger.getLogger(AiConversationService.class.getName());
    private static volatile SecretKeySpec cachedKey;
    private static volatile String cachedKeyEncoded = "";
    private static final ExecutorService COMPRESSOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "ai-context-compressor");
        thread.setDaemon(true);
        return thread;
    });
    private static final Set<Long> COMPRESSING = ConcurrentHashMap.newKeySet();
    private static final Set<Long> TITLING = ConcurrentHashMap.newKeySet();
    private static final Set<String> DEFAULT_TITLES = Set.of("资料对话", "数字展厅", "图鉴识图", "工坊提案", "展厅赏析", "AI 档案", "AI 工作台");
    private static final ConcurrentHashMap<Long, Long> TITLE_ATTEMPTED = new ConcurrentHashMap<>();
    private static final ExecutorService TITLER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "ai-title-generator");
        thread.setDaemon(true);
        return thread;
    });
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    public static final class AiException extends Exception {
        private final int status;
        private final String code;
        public AiException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    public record Conversation(long id, long userId, String title, String summary,
                               long summarizedUntil, String createdAt, String updatedAt) { }

    public record Message(long id, String role, String content, String image, String createdAt) { }

    public record Context(String summary, List<Message> recent) { }

    private AiConversationService() { }

    private static Connection connection() throws SQLException { return Db.connection(); }

    public static Conversation create(long userId) throws AiException {
        return create(userId, "资料对话");
    }

    public static Conversation create(long userId, String title) throws AiException {
        String safeTitle = title == null || title.isBlank() ? "资料对话" : title.strip();
        if (safeTitle.length() > 60) safeTitle = safeTitle.substring(0, 60);
        String sql = "INSERT INTO ai_conversation(user_id,title) VALUES(?,?)";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setString(2, safeTitle);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw new AiException(500, "CONVERSATION_FAILED", "对话创建失败");
                return owned(userId, keys.getLong(1));
            }
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
    }

    public static List<Conversation> list(long userId, int limit) throws AiException {
        String sql = "SELECT id,user_id,title,COALESCE(rolling_summary,'') AS rolling_summary,summarized_until,created_at,updated_at "
            + "FROM ai_conversation WHERE user_id=? ORDER BY updated_at DESC,id DESC LIMIT ?";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setInt(2, Math.max(1, Math.min(30, limit)));
            List<Conversation> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) rows.add(conversation(rs));
            }
            for (Conversation row : rows) {
                if (DEFAULT_TITLES.contains(row.title())) maybeAutoTitle(userId, row.id());
            }
            return rows;
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
    }

    public static Conversation owned(long userId, long conversationId) throws AiException {
        String sql = "SELECT id,user_id,title,COALESCE(rolling_summary,'') AS rolling_summary,summarized_until,created_at,updated_at "
            + "FROM ai_conversation WHERE id=? AND user_id=?";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, conversationId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new AiException(404, "CONVERSATION_NOT_FOUND", "对话不存在");
                return conversation(rs);
            }
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
    }

    public static List<Message> messages(long userId, long conversationId, int limit) throws AiException {
        owned(userId, conversationId);
        String sql = "SELECT id,role,content,image,created_at FROM ai_message WHERE conversation_id=? ORDER BY id ASC LIMIT ?";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, conversationId);
            ps.setInt(2, Math.max(1, Math.min(200, limit)));
            List<Message> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) rows.add(message(rs));
            }
            return rows;
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
    }

    public static void append(long conversationId, String role, String rawContent) throws AiException {
        append(conversationId, role, rawContent, null);
    }

    public static void append(long conversationId, String role, String rawContent, String rawImage) throws AiException {
        String normalizedRole = "ASSISTANT".equals(role) ? "ASSISTANT" : "USER";
        String content = rawContent == null ? "" : rawContent.strip();
        if (content.isBlank()) return;
        if (content.length() > 12_000) content = content.substring(0, 12_000);
        String image = null;
        if (rawImage != null && !rawImage.isBlank()) {
            if (rawImage.length() > 160_000 || !rawImage.matches("^data:image/(jpeg|png|webp);base64,[A-Za-z0-9+/=\\r\\n]+$")) {
                throw new AiException(400, "BAD_IMAGE", "图片附件过大或格式不支持");
            }
            image = encrypt(rawImage);
        }
        String ciphertext = encrypt(content);
        String insert = "INSERT INTO ai_message(conversation_id,role,content,image) VALUES(?,?,?,?)";
        String touch = "UPDATE ai_conversation SET updated_at=CURRENT_TIMESTAMP(3) WHERE id=?";
        try (Connection con = connection()) {
            con.setAutoCommit(false);
            try (PreparedStatement ps = con.prepareStatement(insert)) {
                ps.setLong(1, conversationId);
                ps.setString(2, normalizedRole);
                ps.setString(3, ciphertext);
                if (image == null) ps.setNull(4, java.sql.Types.VARCHAR); else ps.setString(4, image);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = con.prepareStatement(touch)) {
                ps.setLong(1, conversationId);
                ps.executeUpdate();
            }
            con.commit();
            con.setAutoCommit(true);
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
    }

    /** Summary + last N messages, capped by characters so one request never blows up. */
    public static Context context(long userId, long conversationId) throws AiException {
        Conversation conversation = owned(userId, conversationId);
        String sql = "SELECT id,role,content,image,created_at FROM ai_message WHERE conversation_id=? AND id>? ORDER BY id DESC LIMIT ?";
        List<Message> recent = new ArrayList<>();
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, conversationId);
            ps.setLong(2, conversation.summarizedUntil());
            ps.setInt(3, RECENT_LIMIT);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) recent.add(message(rs));
            }
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
        Collections.reverse(recent);
        String summary = trim(conversation.summary(), 1200);
        int used = summary.length();
        List<Message> bounded = new ArrayList<>();
        for (int i = recent.size() - 1; i >= 0; i--) {
            Message message = recent.get(i);
            String content = trim(message.content(), 900);
            if (used + content.length() > CONTEXT_BUDGET && !bounded.isEmpty()) break;
            bounded.add(new Message(message.id(), message.role(), content, message.image(), message.createdAt()));
            used += content.length();
        }
        Collections.reverse(bounded);
        return new Context(summary, bounded);
    }

    private static List<Message> pendingMessages(long conversationId, long until, int limit) throws AiException {
        String sql = "SELECT id,role,content,image,created_at FROM ai_message WHERE conversation_id=? AND id>? ORDER BY id ASC LIMIT ?";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, conversationId);
            ps.setLong(2, until);
            ps.setInt(3, Math.max(1, Math.min(60, limit)));
            List<Message> rows = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) rows.add(message(rs));
            }
            return rows;
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
    }

    /** Fire-and-forget compression after the assistant answer is persisted. */
    public static void maybeCompress(long userId, long conversationId) {
        if (!COMPRESSING.add(conversationId)) return;
        COMPRESSOR.submit(() -> {
            try {
                compress(userId, conversationId);
            } catch (Exception ignored) {
            } finally {
                COMPRESSING.remove(conversationId);
            }
        });
    }

    /** Fire-and-forget AI title generation; existing custom titles are preserved. */
    public static void maybeAutoTitle(long userId, long conversationId) {
        if (!TITLING.add(conversationId)) return;
        TITLER.submit(() -> {
            try {
                autoTitle(userId, conversationId);
            } catch (Exception error) {
                LOG.log(Level.WARNING, "AI title task failed for conversation " + conversationId, error);
            } finally {
                TITLING.remove(conversationId);
            }
        });
    }

    public static boolean isDefaultTitle(String title) {
        return title != null && DEFAULT_TITLES.contains(title);
    }

    private static void autoTitle(long userId, long conversationId) throws AiException {
        Conversation conversation = owned(userId, conversationId);
        if (conversation.title() == null || !DEFAULT_TITLES.contains(conversation.title())) return;
        List<Message> messages = messages(userId, conversationId, 8);
        if (messages.size() < 2 || messages.stream().noneMatch(message -> "ASSISTANT".equals(message.role()))) return;
        long now = System.currentTimeMillis();
        Long previous = TITLE_ATTEMPTED.get(conversationId);
        if (previous != null && now - previous < 30_000) return;
        TITLE_ATTEMPTED.put(conversationId, now);
        String title = aiTitle(messages);
        if (title.isBlank()) {
            LOG.warning("AI title generation returned no title for conversation " + conversationId);
            return;
        }
        String sql = "UPDATE ai_conversation SET title=? WHERE id=? AND user_id=? AND title=?";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, title);
            ps.setLong(2, conversationId);
            ps.setLong(3, userId);
            ps.setString(4, conversation.title());
            int updated = ps.executeUpdate();
            if (updated > 0) LOG.info("AI title updated for conversation " + conversationId);
            else LOG.warning("AI title update skipped because the title changed for conversation " + conversationId);
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
    }

    private static String aiTitle(List<Message> messages) {
        String key = AppConfig.get("AGENT_INTERNAL_TOKEN", "");
        String service = AppConfig.get("PI_SERVICE_URL", "http://127.0.0.1:8787").replaceAll("/+$", "");
        if (key.isBlank() || service.isBlank() || messages.isEmpty()) return "";
        try {
            JsonObject body = new JsonObject();
            JsonArray rows = new JsonArray();
            for (Message message : messages) {
                JsonObject row = new JsonObject();
                row.addProperty("role", message.role());
                row.addProperty("content", trim(message.content(), 700));
                rows.add(row);
            }
            body.add("messages", rows);
            HttpRequest request = HttpRequest.newBuilder(URI.create(service + "/v1/title"))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("X-Agent-Token", key)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
            HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                LOG.warning("AI title service returned HTTP " + response.statusCode());
                return "";
            }
            JsonObject answer = JsonParser.parseString(response.body()).getAsJsonObject();
            String title = answer.has("title") && answer.get("title").isJsonPrimitive()
                ? sanitizeTitle(answer.get("title").getAsString()) : "";
            return DEFAULT_TITLES.contains(title) ? "" : title;
        } catch (Exception error) {
            LOG.warning("AI title request failed: " + error.getClass().getSimpleName() + ": " + error.getMessage());
            return "";
        }
    }

    private static String sanitizeTitle(String raw) {
        String title = raw == null ? "" : raw.strip()
            .replaceAll("^[\\s\"'“”‘’《》【】#*`]+|[\\s\"'“”‘’《》【】#*`]+$", "")
            .replaceAll("^(?:标题|题目)\\s*[:：]\\s*", "")
            .replaceAll("\\s+", " ")
            .replaceAll("[。.!！?？]+$", "")
            .strip();
        return trim(title, 30);
    }

    private static void compress(long userId, long conversationId) throws AiException {
        Conversation conversation = owned(userId, conversationId);
        List<Message> pending = pendingMessages(conversationId, conversation.summarizedUntil(), 40);
        if (pending.size() < COMPRESS_AFTER) return;
        int cut = pending.size() - KEEP_RECENT;
        if (cut <= 0) return;
        List<Message> older = new ArrayList<>(pending.subList(0, cut));
        long until = older.get(older.size() - 1).id();
        String summary = summarize(conversation.summary(), older);
        if (summary.isBlank()) return;
        String sql = "UPDATE ai_conversation SET rolling_summary=?,summarized_until=GREATEST(summarized_until,?) WHERE id=? AND user_id=?";
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, encrypt(trim(summary, 1800)));
            ps.setLong(2, until);
            ps.setLong(3, conversationId);
            ps.setLong(4, userId);
            ps.executeUpdate();
        } catch (SQLException error) {
            throw new AiException(503, "AI_DB_UNAVAILABLE", "对话数据库暂不可用");
        }
    }

    private static String summarize(String previousSummary, List<Message> messages) {
        String fallback = localSummary(previousSummary, messages);
        String key = AppConfig.get("AGENT_INTERNAL_TOKEN", "");
        String service = AppConfig.get("PI_SERVICE_URL", "http://127.0.0.1:8787").replaceAll("/+$", "");
        if (key.isBlank() || service.isBlank()) return fallback;
        try {
            JsonObject body = new JsonObject();
            body.addProperty("previousSummary", previousSummary == null ? "" : previousSummary);
            JsonArray rows = new JsonArray();
            for (Message message : messages) {
                JsonObject row = new JsonObject();
                row.addProperty("role", message.role());
                row.addProperty("content", trim(message.content(), 1200));
                rows.add(row);
            }
            body.add("messages", rows);
            HttpRequest request = HttpRequest.newBuilder(URI.create(service + "/v1/compress"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("X-Agent-Token", key)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
            HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 200) {
                String text = JsonParser.parseString(response.body()).getAsJsonObject().get("summary").getAsString().strip();
                if (!text.isBlank()) return trim(text, 1800);
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    /** Zero-model fallback: keeps concrete user intents and answer conclusions. */
    private static String localSummary(String previousSummary, List<Message> messages) {
        StringBuilder result = new StringBuilder();
        if (previousSummary != null && !previousSummary.isBlank()) result.append(trim(previousSummary, 400)).append(" ");
        for (Message message : messages) {
            if (message.role().equals("USER")) result.append("问：").append(trim(message.content(), 120)).append("；");
            else result.append("答：").append(trim(message.content(), 90)).append("；");
            if (result.length() >= 1400) break;
        }
        return trim(result.toString(), 1800);
    }

    private static Conversation conversation(ResultSet rs) throws SQLException, AiException {
        String summary = rs.getString("rolling_summary");
        return new Conversation(rs.getLong("id"), rs.getLong("user_id"), rs.getString("title"),
            summary == null || summary.isBlank() ? "" : decrypt(summary),
            rs.getLong("summarized_until"), instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("updated_at")));
    }

    private static Message message(ResultSet rs) throws SQLException, AiException {
        String image = rs.getString("image");
        return new Message(rs.getLong("id"), rs.getString("role"), decrypt(rs.getString("content")), image == null || image.isBlank() ? null : decrypt(image), instant(rs.getTimestamp("created_at")));
    }

    private static String instant(Timestamp timestamp) {
        return timestamp == null ? "" : Instant.ofEpochMilli(timestamp.getTime()).toString();
    }

    private static String encrypt(String plainText) throws AiException {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(), new GCMParameterSpec(128, iv));
            cipher.updateAAD("qingxiu-ai-v1".getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            return ENCRYPTION_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(iv) + ":"
                + Base64.getUrlEncoder().withoutPadding().encodeToString(encrypted);
        } catch (AiException error) {
            throw error;
        } catch (Exception error) {
            throw new AiException(500, "CHAT_ENCRYPTION_FAILED", "聊天加密失败，本次未保存");
        }
    }

    private static String decrypt(String stored) throws AiException {
        if (stored == null || stored.isBlank()) return "";
        if (!stored.startsWith(ENCRYPTION_PREFIX)) {
            throw new AiException(500, "CHAT_LEGACY_PLAINTEXT", "旧聊天记录未加密，已拒绝读取");
        }
        try {
            String payload = stored.substring(ENCRYPTION_PREFIX.length());
            int separator = payload.indexOf(':');
            if (separator <= 0) throw new IllegalArgumentException("missing iv");
            byte[] iv = Base64.getUrlDecoder().decode(payload.substring(0, separator));
            byte[] encrypted = Base64.getUrlDecoder().decode(payload.substring(separator + 1));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), new GCMParameterSpec(128, iv));
            cipher.updateAAD("qingxiu-ai-v1".getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception error) {
            throw new AiException(500, "CHAT_DECRYPTION_FAILED", "聊天记录无法解密");
        }
    }

    private static SecretKeySpec encryptionKey() throws AiException {
        String encoded = AppConfig.get("CHAT_ENCRYPTION_KEY", "").strip();
        if (encoded.isBlank()) throw new AiException(503, "CHAT_ENCRYPTION_UNAVAILABLE", "聊天加密尚未配置，未保存明文");
        SecretKeySpec cached = cachedKey;
        if (cached != null && encoded.equals(cachedKeyEncoded)) return cached;
        synchronized (AiConversationService.class) {
            if (cachedKey != null && encoded.equals(cachedKeyEncoded)) return cachedKey;
            try {
                byte[] key = Base64.getDecoder().decode(encoded);
                if (key.length != 32) throw new IllegalArgumentException("key length");
                SecretKeySpec result = new SecretKeySpec(key, "AES");
                cachedKeyEncoded = encoded;
                cachedKey = result;
                return result;
            } catch (IllegalArgumentException error) {
                throw new AiException(503, "CHAT_ENCRYPTION_INVALID", "聊天加密密钥无效，未保存明文");
            }
        }
    }

    private static String trim(String value, int max) {
        if (value == null) return "";
        String text = value.strip();
        return text.length() <= max ? text : text.substring(0, max);
    }
}
