package net.talaatharb.khayalia.media.audio.onnx;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import net.talaatharb.khayalia.media.audio.AudioClip;

/**
 * In-process ONNX Runtime runner for Supertone Supertonic-3 (multilingual 31-language TTS) using the
 * {@code stt-tts} cache layout ({@code supertonic-3/onnx/*.onnx}, {@code tts.json}, {@code unicode_indexer.json},
 * and {@code supertonic-3/voice_styles/*.json}).
 */
public final class SupertonicOnnxRunner implements AutoCloseable {

    private static final String MODEL_SUBDIR = "supertonic-3";
    private static final int DENOISING_STEPS = 8;
    private static final double CHUNK_SILENCE_SECONDS = 0.3;
    private static final String[] REQUIRED_ONNX_FILES = {
        "duration_predictor.onnx",
        "text_encoder.onnx",
        "vector_estimator.onnx",
        "vocoder.onnx",
        "tts.json",
        "unicode_indexer.json"
    };
    private static final Set<String> SUPPORTED_LANGUAGES = Set.of(
            "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr",
            "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi", "na");

    private static final Logger LOG = LoggerFactory.getLogger(SupertonicOnnxRunner.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<Path> cacheRoots;
    private final Random random = new Random();
    private final Map<String, Style> styles = new HashMap<>();
    private Path loadedDirectory;
    private Engine engine;

    public SupertonicOnnxRunner(List<Path> cacheRoots) {
        this.cacheRoots = List.copyOf(Objects.requireNonNull(cacheRoots, "cacheRoots"));
    }

    public Optional<Path> resolveModelDirectory() {
        for (Path root : cacheRoots) {
            Path dir = root.resolve(MODEL_SUBDIR);
            Path onnxDir = dir.resolve("onnx");
            if (allOnnxFilesPresent(onnxDir) && findAnyStyleFile(dir).isPresent()) {
                return Optional.of(dir);
            }
        }
        return Optional.empty();
    }

    public boolean isAvailable() {
        return resolveModelDirectory().isPresent();
    }

    public Optional<AudioClip> trySynthesize(String text, String voiceId, String language, float speed) {
        if (text == null || text.isBlank() || !isAvailable()) {
            return Optional.empty();
        }
        try {
            return Optional.of(synthesize(text, voiceId, language, speed));
        } catch (Exception e) {
            LOG.warn("Supertonic-3 ONNX inference failed ({}); falling back", e.getMessage());
            return Optional.empty();
        }
    }

    public synchronized AudioClip synthesize(String text, String voiceId, String language, float speed)
            throws IOException, OrtException {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Text must not be blank");
        }
        Path dir = resolveModelDirectory()
                .orElseThrow(() -> new IOException("Supertonic-3 ONNX model files are not installed"));
        ensureDirectory(dir);

        String lang = normalizeLanguage(language);
        float effectiveSpeed = speed <= 0f ? 1.0f : Math.max(0.5f, Math.min(2.0f, speed));
        Engine loaded = engine(dir);
        Path stylePath = resolveStyleFile(dir, voiceId)
                .orElseThrow(() -> new IOException("No Supertonic-3 voice style JSON files found"));
        String styleKey = stylePath.getFileName().toString();
        Style style = loadStyle(styleKey, stylePath);

        int maxLength = ("ko".equals(lang) || "ja".equals(lang)) ? 120 : 300;
        List<String> chunks = SupertonicText.chunk(text, maxLength);
        List<AudioClip> parts = new ArrayList<>();
        for (String chunk : chunks) {
            AudioClip part = loaded.infer(chunk, lang, style, effectiveSpeed);
            if (!part.isEmpty()) {
                parts.add(part);
            }
        }
        if (parts.isEmpty()) {
            throw new IllegalStateException("Supertonic-3 produced no audio samples");
        }
        return AudioClip.concat(loaded.sampleRate, CHUNK_SILENCE_SECONDS, parts);
    }

    private void ensureDirectory(Path dir) {
        if (!dir.equals(loadedDirectory)) {
            close();
            loadedDirectory = dir;
        }
    }

    private Engine engine(Path dir) throws IOException, OrtException {
        if (engine == null) {
            engine = new Engine(dir.resolve("onnx"));
        }
        return engine;
    }

    private Style loadStyle(String key, Path path) throws IOException, OrtException {
        Style cached = styles.get(key);
        if (cached != null) {
            return cached;
        }
        JsonNode root = JSON.readTree(path.toFile());
        Style style = new Style(tensor(root.get("style_ttl")), tensor(root.get("style_dp")));
        styles.put(key, style);
        return style;
    }

    private static OnnxTensor tensor(JsonNode node) throws OrtException {
        JsonNode dims = node.get("dims");
        long[] shape = new long[dims.size()];
        int size = 1;
        for (int i = 0; i < shape.length; i++) {
            shape[i] = dims.get(i).asLong();
            size *= (int) shape[i];
        }
        float[] flat = new float[size];
        int[] index = {0};
        flatten(node.get("data"), flat, index);
        return OnnxTensor.createTensor(OnnxRuntimeSupport.env(), FloatBuffer.wrap(flat), shape);
    }

    private static void flatten(JsonNode node, float[] out, int[] index) {
        if (node.isArray()) {
            for (JsonNode child : node) {
                flatten(child, out, index);
            }
        } else {
            out[index[0]++] = (float) node.asDouble();
        }
    }

    static String normalizeLanguage(String language) {
        if (language == null || language.isBlank() || "auto".equalsIgnoreCase(language.trim())) {
            return "en";
        }
        String lower = language.trim().toLowerCase(Locale.ROOT);
        if (SUPPORTED_LANGUAGES.contains(lower)) {
            return lower;
        }
        int sep = Math.max(lower.indexOf('-'), lower.indexOf('_'));
        if (sep > 0) {
            String base = lower.substring(0, sep);
            if (SUPPORTED_LANGUAGES.contains(base)) {
                return base;
            }
        }
        return "na";
    }

    private static boolean allOnnxFilesPresent(Path onnxDir) {
        for (String name : REQUIRED_ONNX_FILES) {
            if (!Files.isRegularFile(onnxDir.resolve(name))) {
                return false;
            }
        }
        return true;
    }

    private static Optional<Path> resolveStyleFile(Path dir, String voiceId) {
        Path stylesDir = dir.resolve("voice_styles");
        if (!Files.isDirectory(stylesDir)) {
            return Optional.empty();
        }
        if (voiceId != null && !voiceId.isBlank()) {
            String clean = voiceId.trim();
            if (!clean.contains("/") && !clean.contains("\\") && !clean.contains("..")) {
                Path exact = stylesDir.resolve(clean + ".json");
                if (Files.isRegularFile(exact)) {
                    return Optional.of(exact);
                }
                Path upper = stylesDir.resolve(clean.toUpperCase(Locale.ROOT) + ".json");
                if (Files.isRegularFile(upper)) {
                    return Optional.of(upper);
                }
            }
            String lower = clean.toLowerCase(Locale.ROOT);
            if ((lower.contains("male") && !lower.contains("female"))
                    || lower.startsWith("am_") || lower.startsWith("bm_")) {
                Path m1 = stylesDir.resolve("M1.json");
                if (Files.isRegularFile(m1)) {
                    return Optional.of(m1);
                }
            }
        }
        Path f1 = stylesDir.resolve("F1.json");
        if (Files.isRegularFile(f1)) {
            return Optional.of(f1);
        }
        return findAnyStyleFile(dir);
    }

    private static Optional<Path> findAnyStyleFile(Path dir) {
        Path stylesDir = dir.resolve("voice_styles");
        if (!Files.isDirectory(stylesDir)) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.list(stylesDir)) {
            return files
                    .filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .findFirst();
        } catch (IOException ignored) {
            return Optional.empty();
        }
    }

    @Override
    public synchronized void close() {
        styles.values().forEach(s -> OnnxRuntimeSupport.closeQuietly(s.ttl, s.dp));
        styles.clear();
        if (engine != null) {
            engine.close();
            engine = null;
        }
        loadedDirectory = null;
    }

    private record Style(OnnxTensor ttl, OnnxTensor dp) {
    }

    private final class Engine implements AutoCloseable {
        final int sampleRate;
        final int baseChunkSize;
        final int chunkCompress;
        final int latentDim;
        final long[] indexer;
        final OrtSession durationPredictor;
        final OrtSession textEncoder;
        final OrtSession vectorEstimator;
        final OrtSession vocoder;

        Engine(Path onnxDir) throws IOException, OrtException {
            JsonNode config = JSON.readTree(onnxDir.resolve("tts.json").toFile());
            sampleRate = config.get("ae").get("sample_rate").asInt();
            baseChunkSize = config.get("ae").get("base_chunk_size").asInt();
            chunkCompress = config.get("ttl").get("chunk_compress_factor").asInt();
            latentDim = config.get("ttl").get("latent_dim").asInt();
            JsonNode indexNode = JSON.readTree(onnxDir.resolve("unicode_indexer.json").toFile());
            indexer = new long[indexNode.size()];
            for (int i = 0; i < indexer.length; i++) {
                indexer[i] = indexNode.get(i).asLong();
            }
            OrtSession dp = null;
            OrtSession te = null;
            OrtSession ve = null;
            try {
                dp = OnnxRuntimeSupport.openCpu(onnxDir.resolve("duration_predictor.onnx"));
                te = OnnxRuntimeSupport.openCpu(onnxDir.resolve("text_encoder.onnx"));
                ve = OnnxRuntimeSupport.openCpu(onnxDir.resolve("vector_estimator.onnx"));
                vocoder = OnnxRuntimeSupport.openCpu(onnxDir.resolve("vocoder.onnx"));
            } catch (OrtException | RuntimeException e) {
                OnnxRuntimeSupport.closeQuietly(dp, te, ve);
                throw e;
            }
            durationPredictor = dp;
            textEncoder = te;
            vectorEstimator = ve;
        }

        long[] encode(String text) {
            int[] codePoints = text.codePoints().toArray();
            long[] ids = new long[codePoints.length];
            int count = 0;
            for (int cp : codePoints) {
                if (cp < indexer.length && indexer[cp] >= 0) {
                    ids[count++] = indexer[cp];
                }
            }
            return Arrays.copyOf(ids, count);
        }

        AudioClip infer(String text, String language, Style style, float speed) throws OrtException {
            OrtEnvironment env = OnnxRuntimeSupport.env();
            long[] ids = encode(SupertonicText.preprocess(text, language));
            if (ids.length == 0) {
                return new AudioClip(new float[0], sampleRate);
            }
            int length = ids.length;
            float[] textMask = new float[length];
            Arrays.fill(textMask, 1f);
            try (OnnxTensor idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), new long[] {1, length});
                    OnnxTensor maskTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(textMask),
                            new long[] {1, 1, length})) {
                float duration;
                try (OrtSession.Result result = durationPredictor.run(
                        Map.of("text_ids", idsTensor, "style_dp", style.dp(), "text_mask", maskTensor))) {
                    duration = ((OnnxTensor) result.get(0)).getFloatBuffer().get(0) / speed;
                }
                try (OrtSession.Result encoded = textEncoder.run(
                        Map.of("text_ids", idsTensor, "style_ttl", style.ttl(), "text_mask", maskTensor))) {
                    OnnxTensor textEmbedding = (OnnxTensor) encoded.get(0);
                    long wavLength = Math.max(1L, (long) (duration * sampleRate));
                    int chunkSize = baseChunkSize * chunkCompress;
                    int latentLength = (int) Math.max(1, (wavLength + chunkSize - 1) / chunkSize);
                    int channels = latentDim * chunkCompress;
                    float[] latent = new float[channels * latentLength];
                    for (int i = 0; i < latent.length; i++) {
                        latent[i] = (float) random.nextGaussian();
                    }
                    float[] latentMask = new float[latentLength];
                    Arrays.fill(latentMask, 1f);
                    long[] latentShape = {1, channels, latentLength};
                    try (OnnxTensor latentMaskTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(latentMask),
                            new long[] {1, 1, latentLength});
                            OnnxTensor totalSteps = OnnxTensor.createTensor(env, new float[] {DENOISING_STEPS})) {
                        for (int step = 0; step < DENOISING_STEPS; step++) {
                            Map<String, OnnxTensor> inputs = new HashMap<>();
                            try (OnnxTensor noisy = OnnxTensor.createTensor(env, FloatBuffer.wrap(latent), latentShape);
                                    OnnxTensor current = OnnxTensor.createTensor(env, new float[] {step})) {
                                inputs.put("noisy_latent", noisy);
                                inputs.put("text_emb", textEmbedding);
                                inputs.put("style_ttl", style.ttl());
                                inputs.put("latent_mask", latentMaskTensor);
                                inputs.put("text_mask", maskTensor);
                                inputs.put("current_step", current);
                                inputs.put("total_step", totalSteps);
                                try (OrtSession.Result denoised = vectorEstimator.run(inputs)) {
                                    FloatBuffer buffer = ((OnnxTensor) denoised.get(0)).getFloatBuffer();
                                    buffer.get(latent);
                                }
                            }
                        }
                    }
                    try (OnnxTensor finalLatent = OnnxTensor.createTensor(env, FloatBuffer.wrap(latent), latentShape);
                            OrtSession.Result wave = vocoder.run(Map.of("latent", finalLatent))) {
                        FloatBuffer buffer = ((OnnxTensor) wave.get(0)).getFloatBuffer();
                        int samples = (int) Math.min(buffer.remaining(), wavLength);
                        float[] audio = new float[samples];
                        buffer.get(audio);
                        return new AudioClip(audio, sampleRate);
                    }
                }
            }
        }

        @Override
        public void close() {
            OnnxRuntimeSupport.closeQuietly(durationPredictor, textEncoder, vectorEstimator, vocoder);
        }
    }
}
