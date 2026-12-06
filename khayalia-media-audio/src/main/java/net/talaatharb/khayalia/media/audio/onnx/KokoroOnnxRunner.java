package net.talaatharb.khayalia.media.audio.onnx;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * In-process ONNX Runtime runner for Kokoro-82M (24 kHz English TTS) using the {@code stt-tts} cache layout
 * ({@code kokoro-82m/model_quantized.onnx}, {@code tokenizer.json}, {@code voices/*.bin}, and misaki dictionaries).
 */
public final class KokoroOnnxRunner implements AutoCloseable {

    public static final int SAMPLE_RATE = 24_000;
    public static final String DEFAULT_VOICE = "af_heart";
    static final int MAX_PHONEMES = 510;
    private static final int STYLE_DIM = 256;
    private static final String MODEL_SUBDIR = "kokoro-82m";
    private static final Logger LOG = LoggerFactory.getLogger(KokoroOnnxRunner.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<Path> cacheRoots;
    private final Map<String, float[]> voiceCache = new HashMap<>();
    private final Map<String, EnglishG2P> g2pCache = new HashMap<>();
    private Path loadedDirectory;
    private Map<Character, Long> vocab;
    private OrtSession session;

    public KokoroOnnxRunner(List<Path> cacheRoots) {
        this.cacheRoots = List.copyOf(Objects.requireNonNull(cacheRoots, "cacheRoots"));
    }

    public Optional<Path> resolveModelDirectory() {
        for (Path root : cacheRoots) {
            Path dir = root.resolve(MODEL_SUBDIR);
            if (Files.isRegularFile(dir.resolve("model_quantized.onnx"))
                    && Files.isRegularFile(dir.resolve("tokenizer.json"))
                    && findAnyVoiceFile(dir).isPresent()) {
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
            LOG.warn("Kokoro-82M ONNX inference failed ({}); falling back", e.getMessage());
            return Optional.empty();
        }
    }

    public synchronized AudioClip synthesize(String text, String voiceId, String language, float speed)
            throws IOException, OrtException {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Text must not be blank");
        }
        Path dir = resolveModelDirectory()
                .orElseThrow(() -> new IOException("Kokoro-82M ONNX model files are not installed"));
        ensureDirectory(dir);

        Path voicePath = resolveVoiceFile(dir, voiceId)
                .orElseThrow(() -> new IOException("No Kokoro-82M voice .bin files found in " + dir.resolve("voices")));
        String resolvedVoice = stripExtension(voicePath.getFileName().toString());
        boolean british = isBritish(language, resolvedVoice);
        float effectiveSpeed = speed <= 0f ? 1.0f : Math.max(0.5f, Math.min(2.0f, speed));

        OrtSession model = session(dir);
        EnglishG2P phonemizer = phonemizer(dir, british);
        float[] styles = loadVoice(resolvedVoice, voicePath);

        List<String> chunks = new ArrayList<>();
        for (String part : SupertonicText.chunk(text, 300)) {
            splitPhonemes(phonemizer.phonemize(part), chunks);
        }
        List<AudioClip> clips = new ArrayList<>();
        for (String chunk : chunks) {
            long[] ids = tokenize(dir, chunk);
            if (ids.length > 0) {
                clips.add(infer(model, ids, styles, effectiveSpeed));
            }
        }
        if (clips.isEmpty()) {
            throw new IllegalStateException("Kokoro-82M produced no pronounceable phoneme tokens");
        }
        return AudioClip.concat(SAMPLE_RATE, 0.15, clips);
    }

    private void ensureDirectory(Path dir) {
        if (!dir.equals(loadedDirectory)) {
            close();
            loadedDirectory = dir;
        }
    }

    private OrtSession session(Path dir) throws OrtException {
        if (session == null) {
            session = OnnxRuntimeSupport.openCpu(dir.resolve("model_quantized.onnx"));
        }
        return session;
    }

    private EnglishG2P phonemizer(Path dir, boolean british) throws IOException {
        String key = british ? "gb" : "us";
        EnglishG2P loaded = g2pCache.get(key);
        if (loaded == null) {
            Path gold = dir.resolve(key + "_gold.json");
            Path silver = dir.resolve(key + "_silver.json");
            if (!Files.isRegularFile(gold) && !Files.isRegularFile(silver) && british) {
                gold = dir.resolve("us_gold.json");
                silver = dir.resolve("us_silver.json");
            }
            loaded = EnglishG2P.load(gold, silver);
            g2pCache.put(key, loaded);
        }
        return loaded;
    }

    private Map<Character, Long> vocab(Path dir) throws IOException {
        if (vocab == null) {
            vocab = readVocab(dir.resolve("tokenizer.json"));
        }
        return vocab;
    }

    static Map<Character, Long> readVocab(Path tokenizer) throws IOException {
        JsonNode node = JSON.readTree(tokenizer.toFile()).path("model").path("vocab");
        Map<Character, Long> table = new HashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (entry.getKey().length() == 1) {
                table.put(entry.getKey().charAt(0), entry.getValue().asLong());
            }
        }
        table.remove('$');
        return table;
    }

    long[] tokenize(Path dir, String phonemes) throws IOException {
        Map<Character, Long> table = vocab(dir);
        long[] ids = new long[phonemes.length()];
        int count = 0;
        for (char c : phonemes.toCharArray()) {
            Long id = table.get(c);
            if (id != null) {
                ids[count++] = id;
            }
        }
        return Arrays.copyOf(ids, count);
    }

    private float[] loadVoice(String voiceKey, Path voicePath) throws IOException {
        float[] cached = voiceCache.get(voiceKey);
        if (cached == null) {
            byte[] bytes = Files.readAllBytes(voicePath);
            FloatBuffer floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
            cached = new float[floats.remaining()];
            floats.get(cached);
            if (cached.length < STYLE_DIM) {
                throw new IOException("Kokoro voice file is too small: " + voicePath.getFileName());
            }
            voiceCache.put(voiceKey, cached);
        }
        return cached;
    }

    private AudioClip infer(OrtSession model, long[] ids, float[] styles, float speed) throws OrtException {
        OrtEnvironment env = OnnxRuntimeSupport.env();
        long[] padded = new long[ids.length + 2];
        System.arraycopy(ids, 0, padded, 1, ids.length);
        int maxRow = Math.max(0, styles.length / STYLE_DIM - 1);
        int row = Math.min(ids.length, maxRow);
        float[] style = new float[STYLE_DIM];
        System.arraycopy(styles, row * STYLE_DIM, style, 0, STYLE_DIM);
        try (OnnxTensor input = OnnxTensor.createTensor(env, LongBuffer.wrap(padded), new long[] {1, padded.length});
                OnnxTensor styleTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(style),
                        new long[] {1, STYLE_DIM});
                OnnxTensor speedTensor = OnnxTensor.createTensor(env, new float[] {speed});
                OrtSession.Result result = model.run(
                        Map.of("input_ids", input, "style", styleTensor, "speed", speedTensor))) {
            FloatBuffer buffer = ((OnnxTensor) result.get(0)).getFloatBuffer();
            float[] audio = new float[buffer.remaining()];
            buffer.get(audio);
            return new AudioClip(audio, SAMPLE_RATE);
        }
    }

    static void splitPhonemes(String phonemes, List<String> out) {
        String rest = phonemes.trim();
        while (rest.length() > MAX_PHONEMES) {
            int cut = rest.lastIndexOf(' ', MAX_PHONEMES);
            if (cut <= 0) {
                cut = MAX_PHONEMES;
            }
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) {
            out.add(rest);
        }
    }

    private static boolean isBritish(String language, String voiceId) {
        if (language != null && !language.isBlank()) {
            String lower = language.trim().toLowerCase(Locale.ROOT);
            return "en-gb".equals(lower) || "en_gb".equals(lower) || "gb".equals(lower);
        }
        return voiceId != null && voiceId.toLowerCase(Locale.ROOT).startsWith("b");
    }

    private static Optional<Path> resolveVoiceFile(Path dir, String requestedVoice) {
        Path voicesDir = dir.resolve("voices");
        if (!Files.isDirectory(voicesDir)) {
            return Optional.empty();
        }
        if (requestedVoice != null && !requestedVoice.isBlank()) {
            String clean = requestedVoice.trim();
            if (!clean.contains("/") && !clean.contains("\\") && !clean.contains("..")) {
                Path requested = voicesDir.resolve(clean + ".bin");
                if (Files.isRegularFile(requested)) {
                    return Optional.of(requested);
                }
            }
        }
        Path defaultVoice = voicesDir.resolve(DEFAULT_VOICE + ".bin");
        if (Files.isRegularFile(defaultVoice)) {
            return Optional.of(defaultVoice);
        }
        return findAnyVoiceFile(dir);
    }

    private static Optional<Path> findAnyVoiceFile(Path dir) {
        Path voicesDir = dir.resolve("voices");
        if (!Files.isDirectory(voicesDir)) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.list(voicesDir)) {
            return files
                    .filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".bin"))
                    .sorted()
                    .findFirst();
        } catch (IOException ignored) {
            return Optional.empty();
        }
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    @Override
    public synchronized void close() {
        OnnxRuntimeSupport.closeQuietly(session);
        session = null;
        vocab = null;
        voiceCache.clear();
        g2pCache.clear();
        loadedDirectory = null;
    }
}
