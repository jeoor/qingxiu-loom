package cn.qingxiu.service;

import cn.qingxiu.config.AppConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Real-MySQL regression for community, site-plan persistence and AI conversation repositories. */
public final class CommunitySiteAiDbTest {
    private static final String PASSWORD = "Passw0rd!23";
    private static final String ASSET = "minhe-layered-flower";

    public static void main(String[] args) throws Exception {
        String suffix = Long.toString(System.nanoTime());
        AuthService.User owner = AuthService.register("itest_comm_owner_" + suffix, "社区作者", PASSWORD);
        AuthService.User viewer = AuthService.register("itest_comm_viewer_" + suffix, "社区访客", PASSWORD);
        String title = "社区测试作品" + suffix;
        Map<String, Object> created = WorkService.create(owner.id(), title, design(title), Set.of(ASSET));
        long workId = Long.parseLong((String) created.get("id"));
        WorkService.publish(owner.id(), workId, true, "社区回归");

        int page = CommunityService.pageForWork(workId, 12);
        check("public work resolves to a gallery page", page >= 1);
        Map<String, Object> gallery = CommunityService.gallery(viewer.id(), null, page, 12);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> galleryItems = (List<Map<String, Object>>) gallery.get("items");
        check("gallery reads the published work through repository",
            galleryItems.stream().anyMatch(item -> String.valueOf(workId).equals(item.get("id"))));

        Map<String, Object> liked = CommunityService.toggleLike(viewer.id(), null, workId);
        check("like toggle inserts and counts through repository",
            Boolean.TRUE.equals(liked.get("liked")) && ((Number) liked.get("likeCount")).intValue() >= 1);
        Map<String, Object> unliked = CommunityService.toggleLike(viewer.id(), null, workId);
        check("like toggle removes through repository", Boolean.FALSE.equals(unliked.get("liked")));

        Map<String, Object> comment = CommunityService.addComment(viewer.id(), null, workId, null, "社区首条评论");
        long commentId = Long.parseLong((String) comment.get("id"));
        check("comment insert returns the canonical row", "社区首条评论".equals(comment.get("body"))
            && "社区访客".equals(comment.get("author")));
        Map<String, Object> reply = CommunityService.addComment(owner.id(), null, workId, commentId, "作者回复");
        long replyId = Long.parseLong((String) reply.get("id"));
        check("reply carries parent metadata", String.valueOf(commentId).equals(reply.get("parentId"))
            && "社区首条评论".equals(reply.get("parentBody")));
        Map<String, Object> comments = CommunityService.comments(workId, viewer.id(), null);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> commentItems = (List<Map<String, Object>>) comments.get("items");
        check("comment tree reads both rows through repository", commentItems.size() == 2
            && commentItems.stream().anyMatch(item -> Boolean.TRUE.equals(item.get("mine"))));

        Map<String, Object> deleted = CommunityService.deleteComment(viewer.id(), null, workId, commentId);
        check("delete comment soft-deletes through repository",
            Boolean.TRUE.equals(deleted.get("deleted")) && ((Number) deleted.get("commentCount")).intValue() == 1);
        Map<String, Object> agent = CommunityService.agentComments(workId, owner.id());
        check("agent comment list keeps only live replies", ((Number) agent.get("count")).intValue() == 1);
        Map<String, Object> search = CommunityService.agentSearchPublicWorks(title, 8);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> searchItems = (List<Map<String, Object>>) search.get("items");
        check("agent gallery search reads through repository",
            searchItems.stream().anyMatch(item -> String.valueOf(workId).equals(item.get("workId"))));

        CatalogService catalog = catalog();
        String sessionId = "itest-site-session-" + suffix;
        String runId = "itestrun" + suffix;
        JsonObject input = new JsonObject();
        JsonObject route = new JsonObject();
        route.addProperty("name", "community");
        route.add("params", new JsonObject());
        input.add("route", route);
        JsonArray actions = new JsonArray();
        JsonObject action = new JsonObject();
        action.addProperty("type", "community.set_like");
        action.addProperty("workId", String.valueOf(workId));
        action.addProperty("liked", true);
        actions.add(action);
        input.add("actions", actions);
        input.addProperty("reason", "验证站点计划持久化");
        JsonObject plan = SiteCommandService.createPlan(catalog, viewer.id(), sessionId, runId, input);
        String planId = plan.get("planId").getAsString();
        JsonObject claimed = SiteCommandService.claimPlan(planId, viewer.id(), sessionId);
        check("site plan insert/claim reads the canonical plan through repository",
            planId.equals(claimed.get("planId").getAsString()) && "community".equals(
                claimed.getAsJsonObject("route").get("name").getAsString()));
        SiteCommandService.reportResult(planId, viewer.id(), sessionId, "APPLIED", null);
        boolean secondClaim;
        try {
            SiteCommandService.claimPlan(planId, viewer.id(), sessionId);
            secondClaim = true;
        } catch (SiteCommandService.SiteCommandException expected) {
            secondClaim = false;
        }
        check("site plan remains single-use after repository result update", !secondClaim);

        AiConversationService.Conversation conversation = AiConversationService.create(viewer.id(), "回归对话");
        check("conversation create/list/owned use repository",
            AiConversationService.owned(viewer.id(), conversation.id()).title().equals("回归对话")
                && AiConversationService.list(viewer.id(), 10).stream()
                    .anyMatch(item -> item.id() == conversation.id()));
        if (!AppConfig.get("CHAT_ENCRYPTION_KEY", "").isBlank()) {
            AiConversationService.append(conversation.id(), "USER", "你好");
            AiConversationService.append(conversation.id(), "ASSISTANT", "你好，这是测试");
            AiConversationService.append(conversation.id(), "USER", "带图问题",
                "data:image/png;base64,iVBORw0KGgo=");
            List<AiConversationService.Message> messages = AiConversationService.messages(viewer.id(), conversation.id(), 20);
            check("encrypted messages and image load through repository",
                messages.size() == 3 && messages.get(2).image() != null);
            AiConversationService.Context context = AiConversationService.context(viewer.id(), conversation.id());
            check("context recent messages load through repository", context.recent().size() == 3);
        }

        System.out.println("community/site/AI repository DB test passed.");
        Db.close();
    }

    private static CatalogService catalog() throws Exception {
        Path web = Path.of("").toAbsolutePath().resolve("src/main/webapp");
        return new CatalogService(
            Files.newInputStream(web.resolve("assets/data/pattern-evidence.json")),
            Files.newInputStream(web.resolve("assets/data/media-manifest.json")),
            Files.newInputStream(web.resolve("assets/data/patterns.json")),
            Files.newInputStream(web.resolve("assets/data/source-plates.json")));
    }

    private static JsonObject design(String title) {
        JsonObject design = new JsonObject();
        design.addProperty("schemaVersion", 3);
        JsonObject canvas = new JsonObject();
        canvas.addProperty("width", 600);
        canvas.addProperty("height", 600);
        canvas.addProperty("background", "#F7F5EF");
        design.add("canvas", canvas);
        JsonArray objects = new JsonArray();
        JsonObject object = new JsonObject();
        object.addProperty("id", "object-" + ASSET);
        object.addProperty("asset", ASSET);
        object.addProperty("left", 300);
        object.addProperty("top", 300);
        object.addProperty("width", 200);
        objects.add(object);
        design.add("objects", objects);
        design.addProperty("title", title);
        return design;
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
