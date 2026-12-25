package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Pure-Java inference for the tiny CNN trained by
 * training/recognition/train_tiny_cnn.py.
 *
 * The model is deliberately small (64x64 input, about 84k parameters), has no
 * runtime native dependency, and is used only when its confidence thresholds
 * pass. Missing or invalid model files keep the existing ORB/RANSAC path.
 */
public final class RecognitionCnn {
    private static final Logger LOG = Logger.getLogger(RecognitionCnn.class.getName());
    private static final int DEFAULT_INPUT = 64;
    private static volatile Model cache;
    private static volatile boolean loaded;
    private static volatile String state = "not-loaded";

    public record Prediction(CatalogEntry entry, double probability, double margin, boolean rejected) { }

    private record Layer(String type, String name, int in, int out, int kernel, int stride, int pad,
                         boolean pool, float[] weight, float[] bias) { }

    private record Model(String version, int input, float[] mean, float[] std, List<String> classes,
                         List<Layer> layers, double minProb, double minMargin, boolean enabled) { }

    private RecognitionCnn() { }

    public static String state() {
        return state;
    }

    static void resetForTests() {
        synchronized (RecognitionCnn.class) {
            cache = null;
            loaded = false;
            state = "not-loaded";
        }
    }

    /**
     * Returns null when no enabled model exists, the file is invalid, the image
     * cannot be prepared, or the prediction stays below the model's thresholds.
     */
    public static Prediction predict(List<CatalogEntry> assets, BufferedImage source,
                                     Function<String, InputStream> loader) {
        Model model = model(loader);
        if (model == null || source == null || assets == null) return null;
        Map<String, CatalogEntry> byId = new HashMap<>();
        for (CatalogEntry entry : assets) {
            if (entry != null && entry.getId() != null) byId.put(entry.getId(), entry);
        }
        float[] input = prepare(source, model);
        float[] logits = forward(input, model);
        if (logits.length == 0) return null;

        int best = -1, second = -1;
        for (int i = 0; i < logits.length; i++) {
            if (best < 0 || logits[i] > logits[best]) {
                second = best;
                best = i;
            } else if (second < 0 || logits[i] > logits[second]) {
                second = i;
            }
        }
        if (best < 0 || best >= model.classes.size()) return null;
        double probability = softmaxAt(logits, best);
        double secondProbability = second < 0 ? 0 : softmaxAt(logits, second);
        double margin = probability - secondProbability;
        CatalogEntry entry = byId.get(model.classes.get(best));
        if (entry == null) {
            // "__unknown__" (or an asset id that disappeared from the catalog)
            // is a deliberate rejection, not a reason to fall through to ORB.
            return new Prediction(null, probability, margin, true);
        }
        // A low-confidence known class still falls back to the existing ORB
        // chain; only the explicit unknown class is an authoritative reject.
        if (probability < model.minProb || margin < model.minMargin) return null;
        return new Prediction(entry, probability, margin, false);
    }

    private static Model model(Function<String, InputStream> loader) {
        if (loaded) return cache;
        synchronized (RecognitionCnn.class) {
            if (loaded) return cache;
            loaded = true;
            try (InputStream stream = loader == null ? null : loader.apply("assets/data/recognition-cnn.json")) {
                if (stream == null) {
                    state = "missing";
                    loaded = false;
                    return null;
                }
                JsonObject root = JsonParser.parseString(
                    new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                boolean enabled = !root.has("enabled") || root.get("enabled").getAsBoolean();
                if (!enabled) {
                    state = "disabled";
                    return null;
                }
                int input = root.has("input") ? root.get("input").getAsInt() : DEFAULT_INPUT;
                if (input < 16 || input > 256) throw new IllegalArgumentException("bad input size");
                float[] mean = floats(root.getAsJsonArray("mean"), 3);
                float[] std = floats(root.getAsJsonArray("std"), 3);
                List<String> classes = new ArrayList<>();
                for (JsonElement element : root.getAsJsonArray("classes")) classes.add(element.getAsString());
                if (classes.isEmpty()) throw new IllegalArgumentException("empty classes");

                List<Layer> layers = new ArrayList<>();
                for (JsonElement element : root.getAsJsonArray("layers")) {
                    JsonObject layer = element.getAsJsonObject();
                    String type = string(layer, "type");
                    String name = string(layer, "name");
                    int in = layer.has("in") ? layer.get("in").getAsInt() : 0;
                    int out = layer.has("out") ? layer.get("out").getAsInt() : 0;
                    int kernel = layer.has("kernel") ? layer.get("kernel").getAsInt() : 0;
                    int stride = layer.has("stride") ? layer.get("stride").getAsInt() : 1;
                    int pad = layer.has("pad") ? layer.get("pad").getAsInt() : 0;
                    boolean pool = layer.has("pool")
                        ? layer.get("pool").getAsBoolean()
                        : "conv".equals(type) && !"conv3".equals(name);
                    float[] weight = floats(layer.getAsJsonArray("weight"), 0);
                    float[] bias = floats(layer.getAsJsonArray("bias"), out);
                    if ("conv".equals(type)) {
                        if (in < 1 || out < 1 || kernel < 1 || stride < 1 || pad < 0
                            || weight.length != in * out * kernel * kernel || bias.length != out) {
                            throw new IllegalArgumentException("invalid conv layer");
                        }
                    } else if ("linear".equals(type)) {
                        if (in < 1 || out < 1 || weight.length != in * out || bias.length != out) {
                            throw new IllegalArgumentException("invalid linear layer");
                        }
                    } else {
                        throw new IllegalArgumentException("unsupported layer");
                    }
                    layers.add(new Layer(type, name, in, out, kernel, stride, pad, pool, weight, bias));
                }

                JsonObject thresholds = root.has("thresholds") && root.get("thresholds").isJsonObject()
                    ? root.getAsJsonObject("thresholds") : new JsonObject();
                double minProb = thresholds.has("minProb") ? thresholds.get("minProb").getAsDouble() : 0.0;
                double minMargin = thresholds.has("minMargin") ? thresholds.get("minMargin").getAsDouble() : 0.0;
                cache = new Model(string(root, "version"), input, mean, std, List.copyOf(classes),
                    List.copyOf(layers), minProb, minMargin, true);
                state = "loaded";
                return cache;
            } catch (Exception error) {
                cache = null;
                state = "invalid:" + error.getClass().getSimpleName();
                LOG.warning("Recognition CNN model skipped: " + error.getMessage());
                return null;
            }
        }
    }

    private static float[] prepare(BufferedImage source, Model model) {
        int size = model.input;
        BufferedImage canvas = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = canvas.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setColor(new Color(0xF7F5EF));
            graphics.fillRect(0, 0, size, size);
            double scale = Math.max(size / (double) source.getWidth(), size / (double) source.getHeight());
            int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
            graphics.drawImage(source, (size - width) / 2, (size - height) / 2, width, height, null);
        } finally {
            graphics.dispose();
        }
        float[] input = new float[3 * size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int rgb = canvas.getRGB(x, y);
                float r = ((rgb >> 16) & 255) / 255f;
                float g = ((rgb >> 8) & 255) / 255f;
                float b = (rgb & 255) / 255f;
                int offset = y * size + x;
                input[offset] = (r - model.mean[0]) / model.std[0];
                input[size * size + offset] = (g - model.mean[1]) / model.std[1];
                input[2 * size * size + offset] = (b - model.mean[2]) / model.std[2];
            }
        }
        return input;
    }

    private static float[] forward(float[] input, Model model) {
        float[] current = input;
        int channels = 3, height = model.input, width = model.input;
        for (Layer layer : model.layers) {
            if ("conv".equals(layer.type)) {
                int outHeight = (height + 2 * layer.pad - layer.kernel) / layer.stride + 1;
                int outWidth = (width + 2 * layer.pad - layer.kernel) / layer.stride + 1;
                if (outHeight < 1 || outWidth < 1) return new float[0];
                float[] output = new float[layer.out * outHeight * outWidth];
                for (int oc = 0; oc < layer.out; oc++) {
                    int weightBase = oc * layer.in * layer.kernel * layer.kernel;
                    for (int y = 0; y < outHeight; y++) {
                        for (int x = 0; x < outWidth; x++) {
                            float sum = layer.bias[oc];
                            for (int ic = 0; ic < layer.in; ic++) {
                                for (int ky = 0; ky < layer.kernel; ky++) {
                                    int iy = y * layer.stride + ky - layer.pad;
                                    if (iy < 0 || iy >= height) continue;
                                    for (int kx = 0; kx < layer.kernel; kx++) {
                                        int ix = x * layer.stride + kx - layer.pad;
                                        if (ix < 0 || ix >= width) continue;
                                        sum += current[(ic * height + iy) * width + ix]
                                            * layer.weight[weightBase + ((ic * layer.kernel + ky) * layer.kernel + kx)];
                                    }
                                }
                            }
                            output[(oc * outHeight + y) * outWidth + x] = Math.max(0f, sum);
                        }
                    }
                }
                current = output;
                channels = layer.out;
                height = outHeight;
                width = outWidth;
                if (layer.pool) {
                    int pooledHeight = height / 2, pooledWidth = width / 2;
                    if (pooledHeight < 1 || pooledWidth < 1) return new float[0];
                    float[] pooled = new float[channels * pooledHeight * pooledWidth];
                    for (int c = 0; c < channels; c++) {
                        for (int y = 0; y < pooledHeight; y++) {
                            for (int x = 0; x < pooledWidth; x++) {
                                float max = Float.NEGATIVE_INFINITY;
                                for (int dy = 0; dy < 2; dy++) {
                                    for (int dx = 0; dx < 2; dx++) {
                                        max = Math.max(max, current[(c * height + y * 2 + dy) * width + x * 2 + dx]);
                                    }
                                }
                                pooled[(c * pooledHeight + y) * pooledWidth + x] = max;
                            }
                        }
                    }
                    current = pooled;
                    height = pooledHeight;
                    width = pooledWidth;
                }
            } else {
                int features = channels * height * width;
                if (features != layer.in && channels == layer.in) {
                    // The exported tiny CNN uses global average pooling after
                    // the last convolution, exactly like x.mean(dim=(2,3)).
                    float[] pooled = new float[channels];
                    int area = height * width;
                    for (int c = 0; c < channels; c++) {
                        float sum = 0;
                        for (int i = 0; i < area; i++) sum += current[c * area + i];
                        pooled[c] = sum / area;
                    }
                    current = pooled;
                    height = 1;
                    width = 1;
                } else if (features != layer.in) {
                    return new float[0];
                }
                float[] output = new float[layer.out];
                for (int o = 0; o < layer.out; o++) {
                    float sum = layer.bias[o];
                    int base = o * layer.in;
                    for (int i = 0; i < layer.in; i++) sum += current[i] * layer.weight[base + i];
                    output[o] = sum;
                }
                return output;
            }
        }
        return new float[0];
    }

    private static double softmaxAt(float[] logits, int index) {
        double max = Double.NEGATIVE_INFINITY;
        for (float value : logits) max = Math.max(max, value);
        double sum = 0;
        for (float value : logits) sum += Math.exp(value - max);
        return sum <= 0 ? 0 : Math.exp(logits[index] - max) / sum;
    }

    private static float[] floats(JsonArray array, int expected) {
        if (array == null) throw new IllegalArgumentException("missing array");
        if (expected > 0 && array.size() != expected) throw new IllegalArgumentException("bad array length");
        float[] values = new float[array.size()];
        for (int i = 0; i < values.length; i++) values[i] = array.get(i).getAsFloat();
        return values;
    }

    private static String string(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }
}
