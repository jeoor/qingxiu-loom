package cn.qingxiu.web;

import cn.qingxiu.service.ProfileService;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Public, immutable avatar variants served from the server. */
public final class AvatarServlet extends HttpServlet {
    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String path = req.getPathInfo();
        if (path == null || !path.matches("/[a-f0-9-]{36}")) { res.sendError(404); return; }
        String key = path.substring(1);
        boolean small = "64".equals(req.getParameter("size"));
        try {
            if (!ProfileService.avatarExists(key)) { res.sendError(404); return; }
            Path file = ProfileService.avatarFile(key, small);
            if (!Files.isRegularFile(file)) { res.sendError(404); return; }
            res.setHeader("Content-Type", "image/jpeg");
            res.setHeader("Content-Length", Long.toString(Files.size(file)));
            res.setHeader("Cache-Control", "public, max-age=31536000, immutable");
            res.setHeader("ETag", "\"" + key + (small ? "-64" : "-512") + "\"");
            res.setDateHeader("Last-Modified", Files.getLastModifiedTime(file).toMillis());
            Files.copy(file, res.getOutputStream());
        } catch (ProfileService.ProfileException error) {
            res.sendError(404);
        }
    }
}
