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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import net.talaatharb.khayalia.media.audio.AudioClip;

/**
 * In-process ONNX Runtime runner for MusicGen Small (32 kHz text-to-music) using the {@code stt-tts} cache layout
 * ({@code musicgen-small/config.json}, {@code spiece.model}, {@code onnx/text_encoder_quantized.onnx},
 * {@code onnx/decoder_model_merged_quantized.onnx}, {@code onnx/encodec_decode.onnx}).
 */
public final class MusicGenOnnxRunner implements AutoCloseable {

    public static final int SAMPLE_RATE = MusicGenSampling.AUDIO_SAMPLE_RATE;
    public static final double MIN_DURATION_SECONDS = 1.0;
    public static final double MAX_DURATION_SECONDS = 15.0;
    static final int MAX_TEXT_TOKENS = 512;
    static final int DECODER_PAD_ID = 2048;
    static final int TEXT_EOS_ID = 1;
    static final int TEXT_PAD_ID = 0;

    private static final String MODEL_SUBDIR = "musicgen-small";
    private static final String[] REQUIRED_FILES = {
        "config.json",
        "spiece.model",
        "onnx/text_encoder_quantized.onnx",
        "onnx/decoder_model_merged_quantized.onnx",
        "onnx/encodec_decode.onnx"
    };
    private static final Logger LOG = LoggerFactory.getLogger(MusicGenOnnxRunner.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<Path> cacheRoots;
    private Path loadedDirectory;
    private Engine engine;

    public MusicGenOnnxRunner(List<Path> cacheRoots) {
        this.cacheRoots = List.copyOf(Objects.requireNonNull(cacheRoots, "cacheRoots"));
    }

    public Optional<Path> resolveModelDirectory() {
        for (Path root : cacheRoots) {
            Path dir = root.resolve(MODEL_SUBDIR);
            if (allFilesPresent(dir)) {
                return Optional.of(dir);
            }
        }
        return Optional.empty();
    }

    public boolean isAvailable() {
        return resolveModelDirectory().isPresent();
    }

    public Optional<AudioClip> tryGenerate(String prompt, double durationSeconds, long seed) {
        if (prompt == null || prompt.isBlank() || !isAvailable()) {
            return Optional.empty();
        }
        try {
            return Optional.of(generate(prompt, durationSeconds, seed));
        } catch (Exception e) {
            LOG.warn("MusicGen-Small ONNX inference failed ({}); falling back", e.getMessage());
            return Optional.empty();
        }
    }

    public synchronized AudioClip generate(String prompt, double durationSeconds, long seed)
            throws IOException, OrtException {
        if (prompt == null || prompt.isBlank()) {
            throw new IllegalArgumentException("MusicGen prompt must not be blank");
        }
        Path dir = resolveModelDirectory()
                .orElseThrow(() -> new IOException("MusicGen-Small ONNX model files are not installed"));
        ensureDirectory(dir);

        double clampedDuration = Math.max(MIN_DURATION_SECONDS, Math.min(MAX_DURATION_SECONDS, durationSeconds));
        long effectiveSeed = normalizeSeed(prompt, seed);
        Engine loaded = engine(dir);
        return loaded.generate(prompt, clampedDuration, effectiveSeed);
    }

    private static long normalizeSeed(String prompt, long seed) {
        if (seed > 0) {
            return seed;
        }
        if (seed == Long.MIN_VALUE) {
            return 1L;
        }
        if (seed < 0) {
            return -seed;
        }
        long derived = Math.abs((long) prompt.hashCode());
        return derived == 0 ? 42L : derived;
    }

    private void ensureDirectory(Path dir) {
        if (!dir.equals(loadedDirectory)) {
            close();
            loadedDirectory = dir;
        }
    }

    private Engine engine(Path dir) throws IOException, OrtException {
        if (engine == null) {
            engine = new Engine(dir);
        }
        return engine;
    }

    private static boolean allFilesPresent(Path dir) {
        for (String rel : REQUIRED_FILES) {
            if (!Files.isRegularFile(dir.resolve(rel))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public synchronized void close() {
        if (engine != null) {
            engine.close();
            engine = null;
        }
        loadedDirectory = null;
    }

    private static final class Engine implements AutoCloseable {
        private final SentencePieceTokenizer tokenizer;
        private final int codebooks;
        private final int decoderVocabulary;
        private final int textVocabulary;
        private final int textHeads;
        private final int sampleRate;
        private final OrtSession textEncoder;
        private final OrtSession decoder;
        private final OrtSession audioDecoder;

        Engine(Path modelDirectory) throws IOException, OrtException {
            JsonNode config = JSON.readTree(modelDirectory.resolve("config.json").toFile());
            codebooks = config.path("decoder").path("num_codebooks").asInt(MusicGenSampling.CODEBOOKS);
            decoderVocabulary = config.path("decoder").path("vocab_size").asInt(2048);
            textVocabulary = config.path("text_encoder").path("vocab_size").asInt(32128);
            textHeads = config.path("decoder").path("num_attention_heads").asInt(16);
            sampleRate = config.path("audio_encoder").path("sampling_rate")
                    .asInt(MusicGenSampling.AUDIO_SAMPLE_RATE);
            if (codebooks != MusicGenSampling.CODEBOOKS
                    || sampleRate != MusicGenSampling.AUDIO_SAMPLE_RATE
                    || decoderVocabulary <= 0 || textVocabulary <= TEXT_EOS_ID) {
                throw new IOException("Unexpected MusicGen Small config values");
            }
            tokenizer = SentencePieceTokenizer.load(modelDirectory.resolve("spiece.model"));
            if (tokenizer.vocabularySize() < 32_000) {
                throw new IOException("MusicGen tokenizer vocabulary is incomplete");
            }
            OrtSession text = null;
            OrtSession decode = null;
            OrtSession codec = null;
            try {
                text = OnnxRuntimeSupport.openCpu(modelDirectory.resolve("onnx/text_encoder_quantized.onnx"));
                decode = OnnxRuntimeSupport.openCpu(modelDirectory.resolve("onnx/decoder_model_merged_quantized.onnx"));
                codec = OnnxRuntimeSupport.openCpu(modelDirectory.resolve("onnx/encodec_decode.onnx"));
            } catch (OrtException | RuntimeException e) {
                OnnxRuntimeSupport.closeQuietly(text, decode, codec);
                throw e;
            }
            textEncoder = text;
            decoder = decode;
            audioDecoder = codec;
        }

        AudioClip generate(String prompt, double durationSeconds, long seed) throws OrtException {
            TextInputs text = tokenize(prompt);
            int frames = MusicGenSampling.frameCount(durationSeconds);
            int generatedCount = MusicGenSampling.generatedTokenCount(frames);
            int[][] generated = new int[generatedCount][MusicGenSampling.CODEBOOKS];
            Random random = new Random(seed);
            try (TextInputs input = text;
                    OrtSession.Result encoded = textEncoder.run(encoderFeeds(input))) {
                OnnxTensor embeddings = firstTensor(encoded);
                float[] hidden = floats(embeddings);
                long[] hiddenShape = embeddings.getInfo().getShape();
                if (hiddenShape.length != 3 || hiddenShape[0] != 1) {
                    throw new IllegalStateException("Unexpected MusicGen text-encoder output shape");
                }
                int textLength = (int) hiddenShape[1];
                int hiddenSize = (int) hiddenShape[2];
                float[] cfgHidden = new float[hidden.length * 2];
                System.arraycopy(hidden, 0, cfgHidden, 0, hidden.length);
                long[] cfgHiddenShape = {2, textLength, hiddenSize};
                long[] cfgMask = new long[2 * textLength];
                System.arraycopy(input.mask, 0, cfgMask, 0, textLength);
                try (OnnxTensor encoderHidden = OnnxTensor.createTensor(OnnxRuntimeSupport.env(),
                        FloatBuffer.wrap(cfgHidden), cfgHiddenShape);
                        OnnxTensor encoderMask = OnnxTensor.createTensor(OnnxRuntimeSupport.env(),
                                LongBuffer.wrap(cfgMask), new long[] {2, textLength});
                        DecoderCache cache = new DecoderCache()) {
                    for (int step = 0; step < generatedCount; step++) {
                        int sequenceLength = step + 1;
                        long[] inputIds = delayedInput(generated, sequenceLength);
                        try (OnnxTensor ids = OnnxTensor.createTensor(OnnxRuntimeSupport.env(),
                                LongBuffer.wrap(inputIds), new long[] {2 * MusicGenSampling.CODEBOOKS, 1});
                                OnnxTensor cacheBranch = boolTensor(cache.hasCache())) {
                            OrtSession.Result result = decoder.run(decoderFeeds(ids, encoderHidden, encoderMask,
                                    cacheBranch, cache));
                            try {
                                float[] logits = floats(resultTensor(result, "logits", 0));
                                int expected = 2 * MusicGenSampling.CODEBOOKS * decoderVocabulary;
                                if (logits.length < expected) {
                                    throw new IllegalStateException("MusicGen decoder returned too few logits");
                                }
                                float[][] guided = MusicGenSampling.guidedLogits(
                                        lastLogits(logits, expected), decoderVocabulary,
                                        MusicGenSampling.GUIDANCE_SCALE);
                                for (int codebook = 0; codebook < MusicGenSampling.CODEBOOKS; codebook++) {
                                    generated[step][codebook] = MusicGenSampling.sampleTopK(guided[codebook],
                                            MusicGenSampling.TOP_K, MusicGenSampling.TEMPERATURE, random);
                                }
                                cache.replace(result, decoder);
                                result = null;
                            } finally {
                                if (result != null) {
                                    result.close();
                                }
                            }
                        }
                    }
                    long[] codes = MusicGenSampling.delayedCodes(generated, frames);
                    try (OnnxTensor codeTensor = OnnxTensor.createTensor(OnnxRuntimeSupport.env(),
                            LongBuffer.wrap(codes), new long[] {1, 1, MusicGenSampling.CODEBOOKS, frames});
                            OrtSession.Result decoded = audioDecoder.run(Map.of("audio_codes", codeTensor))) {
                        OnnxTensor values = resultTensor(decoded, "audio_values", 0);
                        return normalizedAudio(floats(values), sampleRate,
                                (int) Math.round(durationSeconds * sampleRate));
                    }
                }
            }
        }

        private TextInputs tokenize(String prompt) {
            int[] pieces = tokenizer.encode(prompt);
            int length = Math.min(MAX_TEXT_TOKENS - 1, pieces.length);
            long[] ids = new long[length + 1];
            for (int i = 0; i < length; i++) {
                int id = pieces[i];
                if (id < 0 || id >= textVocabulary) {
                    id = TEXT_PAD_ID;
                }
                ids[i] = id;
            }
            ids[length] = TEXT_EOS_ID;
            long[] mask = new long[ids.length];
            Arrays.fill(mask, 1);
            return new TextInputs(ids, mask);
        }

        private Map<String, OnnxTensor> encoderFeeds(TextInputs inputs) throws OrtException {
            OrtEnvironment env = OnnxRuntimeSupport.env();
            OnnxTensor ids = OnnxTensor.createTensor(env, LongBuffer.wrap(inputs.ids),
                    new long[] {1, inputs.ids.length});
            OnnxTensor mask = OnnxTensor.createTensor(env, LongBuffer.wrap(inputs.mask),
                    new long[] {1, inputs.mask.length});
            inputs.owned.add(ids);
            inputs.owned.add(mask);
            Map<String, OnnxTensor> feeds = new HashMap<>();
            putIfInput(feeds, textEncoder, "input_ids", ids);
            putIfInput(feeds, textEncoder, "attention_mask", mask);
            return feeds;
        }

        private Map<String, OnnxTensor> decoderFeeds(OnnxTensor ids, OnnxTensor encoderHidden,
                OnnxTensor encoderMask, OnnxTensor cacheBranch, DecoderCache cache)
                throws OrtException {
            Map<String, OnnxTensor> feeds = new HashMap<>();
            putIfInput(feeds, decoder, "input_ids", ids);
            putIfInput(feeds, decoder, "encoder_hidden_states", encoderHidden);
            putIfInput(feeds, decoder, "encoder_attention_mask", encoderMask);
            putIfInput(feeds, decoder, "use_cache_branch", cacheBranch);
            for (String name : decoder.getInputInfo().keySet()) {
                if (name.startsWith("past_key_values")) {
                    OnnxTensor tensor = cache.tensors.get(name);
                    if (tensor == null) {
                        tensor = cache.initial(name, decoder);
                    }
                    feeds.put(name, tensor);
                }
            }
            return feeds;
        }

        private final class DecoderCache implements AutoCloseable {
            private OrtSession.Result result;
            private OrtSession.Result encoderCacheResult;
            private Map<String, OnnxTensor> tensors = Map.of();
            private final List<OnnxTensor> initialTensors = new ArrayList<>();

            boolean hasCache() {
                return result != null;
            }

            void replace(OrtSession.Result next, OrtSession session) throws OrtException {
                Map<String, OnnxTensor> updated = new HashMap<>();
                for (Map.Entry<String, NodeInfo> output : session.getOutputInfo().entrySet()) {
                    String name = output.getKey();
                    if (name.startsWith("present")) {
                        String inputName = name.replaceFirst("^present", "past_key_values");
                        // The merged decoder emits placeholder encoder caches after its first cached pass.
                        OnnxTensor tensor = hasCache() && inputName.contains(".encoder.")
                                ? tensors.get(inputName) : null;
                        if (tensor == null) {
                            tensor = (OnnxTensor) next.get(name).orElseThrow(
                                    () -> new IllegalStateException("Missing decoder cache output " + name));
                        }
                        updated.put(inputName, tensor);
                    }
                }
                OrtSession.Result previous = result;
                result = next;
                if (encoderCacheResult == null) {
                    encoderCacheResult = next;
                }
                tensors = updated;
                OnnxRuntimeSupport.closeQuietly(initialTensors.toArray(AutoCloseable[]::new));
                initialTensors.clear();
                if (previous != null && previous != encoderCacheResult) {
                    previous.close();
                }
            }

            OnnxTensor initial(String name, OrtSession session) throws OrtException {
                NodeInfo info = session.getInputInfo().get(name);
                if (!(info.getInfo() instanceof TensorInfo tensorInfo)) {
                    throw new IllegalStateException("Unexpected cache input " + name);
                }
                long[] shape = tensorInfo.getShape().clone();
                if (shape.length < 3) {
                    throw new IllegalStateException("Unsupported MusicGen cache shape: " + name);
                }
                if (shape[0] < 0) {
                    shape[0] = shape.length == 3 ? (long) 2 * MusicGenSampling.CODEBOOKS * textHeads
                            : 2L * MusicGenSampling.CODEBOOKS;
                }
                if (shape.length == 4 && shape[1] < 0) {
                    shape[1] = textHeads;
                }
                int sequenceAxis = shape.length - 2;
                if (shape[sequenceAxis] < 0) {
                    shape[sequenceAxis] = 0;
                }
                for (int i = 0; i < shape.length; i++) {
                    if (shape[i] < 0) {
                        shape[i] = 0;
                    }
                }
                if (tensorInfo.type != OnnxJavaType.FLOAT) {
                    throw new IllegalStateException("Unsupported cache type " + tensorInfo.type + " for " + name);
                }
                OnnxTensor empty = OnnxTensor.createTensor(OnnxRuntimeSupport.env(), FloatBuffer.allocate(0), shape);
                Map<String, OnnxTensor> copy = new HashMap<>(tensors);
                copy.put(name, empty);
                tensors = copy;
                initialTensors.add(empty);
                return empty;
            }

            @Override
            public void close() {
                if (result != null) {
                    result.close();
                }
                if (encoderCacheResult != null && encoderCacheResult != result) {
                    encoderCacheResult.close();
                }
                OnnxRuntimeSupport.closeQuietly(initialTensors.toArray(AutoCloseable[]::new));
            }
        }

        private void putIfInput(Map<String, OnnxTensor> feeds, OrtSession session, String name, OnnxTensor tensor)
                throws OrtException {
            if (session.getInputInfo().containsKey(name)) {
                feeds.put(name, tensor);
            }
        }

        private OnnxTensor boolTensor(boolean value) throws OrtException {
            ByteBuffer data = ByteBuffer.allocateDirect(1).order(ByteOrder.nativeOrder());
            data.put((byte) (value ? 1 : 0));
            data.flip();
            return OnnxTensor.createTensor(OnnxRuntimeSupport.env(), data, new long[] {1}, OnnxJavaType.BOOL);
        }

        private float[] lastLogits(float[] logits, int elementsPerStep) {
            if (logits.length == elementsPerStep) {
                return logits;
            }
            int offset = logits.length - elementsPerStep;
            return Arrays.copyOfRange(logits, offset, logits.length);
        }

        private OnnxTensor firstTensor(OrtSession.Result result) {
            return (OnnxTensor) result.get(0);
        }

        private OnnxTensor resultTensor(OrtSession.Result result, String name, int fallbackIndex) {
            return (OnnxTensor) result.get(name).orElseGet(() -> result.get(fallbackIndex));
        }

        private float[] floats(OnnxTensor tensor) {
            FloatBuffer source = tensor.getFloatBuffer();
            float[] values = new float[source.remaining()];
            source.get(values);
            return values;
        }

        private long[] delayedInput(int[][] generated, int sequenceLength) {
            int rows = 2 * MusicGenSampling.CODEBOOKS;
            long[] ids = new long[rows];
            int position = sequenceLength - 1;
            for (int row = 0; row < rows; row++) {
                int codebook = row % MusicGenSampling.CODEBOOKS;
                ids[row] = position == 0 || codebook >= position
                        ? DECODER_PAD_ID : generated[position - 1][codebook];
            }
            return ids;
        }

        private AudioClip normalizedAudio(float[] source, int outputRate, int requestedSamples) {
            if (source.length == 0) {
                throw new IllegalStateException("MusicGen decoder returned no audio");
            }
            float[] audio = new float[requestedSamples];
            int copied = Math.min(requestedSamples, source.length);
            double peak = 0;
            double energy = 0;
            for (int i = 0; i < copied; i++) {
                float sample = source[i];
                if (!Float.isFinite(sample)) {
                    throw new IllegalStateException("MusicGen returned non-finite audio");
                }
                peak = Math.max(peak, Math.abs(sample));
                energy += sample * (double) sample;
                audio[i] = sample;
            }
            if (copied == 0 || energy / copied < 1e-12 || peak < 1e-6) {
                throw new IllegalStateException("MusicGen returned silent audio");
            }
            float gain = (float) (0.95 / peak);
            for (int i = 0; i < audio.length; i++) {
                audio[i] = Math.max(-1f, Math.min(1f, audio[i] * gain));
            }
            return new AudioClip(audio, outputRate);
        }

        @Override
        public void close() {
            OnnxRuntimeSupport.closeQuietly(textEncoder, decoder, audioDecoder);
        }
    }

    private static final class TextInputs implements AutoCloseable {
        final long[] ids;
        final long[] mask;
        final List<AutoCloseable> owned = new ArrayList<>();

        TextInputs(long[] ids, long[] mask) {
            this.ids = ids;
            this.mask = mask;
        }

        @Override
        public void close() {
            OnnxRuntimeSupport.closeQuietly(owned.toArray(AutoCloseable[]::new));
        }
    }
}
