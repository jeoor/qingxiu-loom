package cn.qingxiu;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Independent read-back of the extraction manifest: every source photograph hash must match
 * the curated manifest, outputs with a recorded outputSha256 must match it, and every
 * non-transparent output pixel must equal the corresponding source pixel in the declared
 * region. The old private receipt file was removed from the public repository, so expected
 * source hashes now come from media-manifest.json (all 23 items carry one).
 */
public final class AssetProvenanceCheck {
    public static void main(String[] args) throws Exception {
        JsonObject spec = JsonParser.parseString(Files.readString(Path.of("data/curation/ahp36-extraction.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        JsonArray manifest = JsonParser.parseString(Files.readString(Path.of("src/main/webapp/assets/data/media-manifest.json"), StandardCharsets.UTF_8))
            .getAsJsonObject().getAsJsonArray("assets");
        Map<String, JsonObject> assets = new HashMap<>();
        for (JsonElement element : manifest) {
            JsonObject row = element.getAsJsonObject();
            assets.put(row.get("id").getAsString(), row);
        }
        int items = 0, pixels = 0, outputHashes = 0;
        for (JsonElement value : spec.getAsJsonArray("items")) {
            JsonObject item = value.getAsJsonObject();
            String id = item.get("id").getAsString();
            JsonObject asset = assets.get(id);
            require(asset != null, "Missing manifest asset for " + id);
            JsonObject proof = asset.getAsJsonObject("originEvidence");
            require(proof != null, "Missing originEvidence for " + id);
            Path source = Path.of(item.get("source").getAsString());
            Path output = Path.of(item.get("output").getAsString());
            require(Files.isRegularFile(source), "Missing source image for " + id);
            require(Files.isRegularFile(output), "Missing output image for " + id);
            require(hash(source).equals(proof.get("sourceSha256").getAsString()), "Original photograph hash changed: " + id);
            if (proof.has("outputSha256")) {
                require(hash(output).equals(proof.get("outputSha256").getAsString()), "Output cutout hash changed: " + id);
                outputHashes++;
            }
            BufferedImage original = ImageIO.read(source.toFile());
            BufferedImage cutout = ImageIO.read(output.toFile());
            require(original != null && cutout != null, "Undecodable image for " + id);
            JsonArray region = item.getAsJsonArray("region");
            int x = region.get(0).getAsInt(), y = region.get(1).getAsInt();
            int width = region.get(2).getAsInt(), height = region.get(3).getAsInt();
            require(cutout.getWidth() == width && cutout.getHeight() == height, "Region size changed: " + id);
            for (int row = 0; row < height; row++) {
                for (int column = 0; column < width; column++) {
                    int pixel = cutout.getRGB(column, row);
                    if ((pixel >>> 24) == 0) continue;
                    require((pixel & 0xffffff) == (original.getRGB(x + column, y + row) & 0xffffff),
                        "A retained source pixel was redrawn or recolored: " + id);
                    pixels++;
                }
            }
            items++;
        }
        System.out.println("PASS: " + items + " photographic extractions; " + pixels
            + " retained pixels exactly match their source; " + outputHashes + " recorded output hashes verified.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static String hash(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
}
