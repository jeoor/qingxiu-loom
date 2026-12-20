package cn.qingxiu.service;

import cn.qingxiu.config.AppConfig;

import javax.imageio.*;
import javax.imageio.stream.ImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.List;

/** Server-side profile and avatar processing. Avatars stay on this server, never in the browser storage. */
public final class ProfileService {
    public static final int AVATAR_MAX_BYTES = 5 * 1024 * 1024;
    public static final int AVATAR_LARGE = 512;
    public static final int AVATAR_SMALL = 64;

    public record Profile(String displayName, String avatarKey) { }

    public static final class ProfileException extends Exception {
        private final int status;
        private final String code;
        public ProfileException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    public static Profile get(long userId) throws ProfileException {
        String sql = "SELECT display_name,avatar_key FROM app_user WHERE id=? AND deleted_at IS NULL LIMIT 1";
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new ProfileException(404, "PROFILE_NOT_FOUND", "账户不存在");
                return new Profile(rs.getString("display_name"), rs.getString("avatar_key"));
            }
        } catch (SQLException error) {
            throw new ProfileException(503, "PROFILE_UNAVAILABLE", "账户资料暂不可用");
        }
    }

    public static Profile updateDisplayName(long userId, String rawName) throws ProfileException {
        String name = rawName == null ? "" : rawName.strip();
        if (name.isBlank() || name.length() > 30) throw new ProfileException(400, "INVALID_DISPLAY_NAME", "昵称需为 1–30 个字符");
        String sql = "UPDATE app_user SET display_name=? WHERE id=? AND deleted_at IS NULL";
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setLong(2, userId);
            if (ps.executeUpdate() != 1) throw new ProfileException(404, "PROFILE_NOT_FOUND", "账户不存在");
            return get(userId);
        } catch (SQLException error) {
            throw new ProfileException(503, "PROFILE_UNAVAILABLE", "账户资料暂不可用");
        }
    }

    public static Profile saveAvatar(long userId, InputStream input, long declaredSize) throws ProfileException {
        if (declaredSize <= 0 || declaredSize > AVATAR_MAX_BYTES) throw new ProfileException(413, "AVATAR_TOO_LARGE", "头像不能超过 5 MB");
        byte[] bytes;
        try {
            bytes = input.readNBytes(AVATAR_MAX_BYTES + 1);
        } catch (IOException error) {
            throw new ProfileException(400, "AVATAR_UNREADABLE", "头像读取失败");
        }
        if (bytes.length == 0 || bytes.length > AVATAR_MAX_BYTES) throw new ProfileException(413, "AVATAR_TOO_LARGE", "头像不能超过 5 MB");
        BufferedImage source;
        try {
            source = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException error) {
            throw new ProfileException(400, "INVALID_AVATAR", "头像不是有效图片");
        }
        if (source == null || source.getWidth() < 32 || source.getHeight() < 32
            || source.getWidth() > 4096 || source.getHeight() > 4096) {
            throw new ProfileException(400, "INVALID_AVATAR", "头像尺寸需在 32–4096 px");
        }

        String oldKey = null;
        Profile current = get(userId);
        oldKey = current.avatarKey();
        String key = UUID.randomUUID().toString();
        Path dir = avatarDir();
        Path large = dir.resolve(key + ".jpg");
        Path small = dir.resolve(key + "-64.jpg");
        try {
            Files.createDirectories(dir);
            writeJpeg(square(source, AVATAR_LARGE), large);
            writeJpeg(square(source, AVATAR_SMALL), small);
            try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
                "UPDATE app_user SET avatar_key=?,avatar_updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND deleted_at IS NULL")) {
                ps.setString(1, key);
                ps.setLong(2, userId);
                if (ps.executeUpdate() != 1) throw new SQLException("profile missing");
            }
        } catch (IOException | SQLException error) {
            try { Files.deleteIfExists(large); Files.deleteIfExists(small); } catch (IOException ignored) { }
            throw new ProfileException(503, "AVATAR_SAVE_FAILED", "头像保存失败");
        }
        if (oldKey != null && !oldKey.isBlank() && !oldKey.equals(key)) {
            try { Files.deleteIfExists(dir.resolve(oldKey + ".jpg")); Files.deleteIfExists(dir.resolve(oldKey + "-64.jpg")); }
            catch (IOException ignored) { }
        }
        return new Profile(current.displayName(), key);
    }

    public static boolean avatarExists(String key) {
        if (key == null || !key.matches("[a-f0-9-]{36}")) return false;
        try (Connection con = Db.connection(); PreparedStatement ps = con.prepareStatement(
            "SELECT 1 FROM app_user WHERE avatar_key=? AND deleted_at IS NULL LIMIT 1")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        } catch (SQLException error) {
            return false;
        }
    }

    public static Path avatarFile(String key, boolean small) throws ProfileException {
        if (key == null || !key.matches("[a-f0-9-]{36}")) throw new ProfileException(404, "AVATAR_NOT_FOUND", "头像不存在");
        return avatarDir().resolve(key + (small ? "-64" : "") + ".jpg");
    }

    private static Path avatarDir() {
        return Path.of(AppConfig.get("AVATAR_DIR", "avatars")).toAbsolutePath().normalize();
    }

    private static BufferedImage square(BufferedImage source, int size) {
        int edge = Math.min(source.getWidth(), source.getHeight());
        int x = (source.getWidth() - edge) / 2;
        int y = (source.getHeight() - edge) / 2;
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setColor(new Color(247, 245, 239));
            g.fillRect(0, 0, size, size);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(source, 0, 0, size, size, x, y, x + edge, y + edge, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static void writeJpeg(BufferedImage image, Path target) throws IOException {
        ImageWriter writer = null;
        try (ImageOutputStream output = ImageIO.createImageOutputStream(target.toFile())) {
            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
            if (!writers.hasNext()) throw new IOException("jpeg writer unavailable");
            writer = writers.next();
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(0.84f);
            }
            writer.setOutput(output);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            if (writer != null) writer.dispose();
        }
    }
}
