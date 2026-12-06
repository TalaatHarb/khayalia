package net.talaatharb.khayalia.media.audio;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import net.talaatharb.khayalia.dto.MediaDtos.AudioModelInfo;
import net.talaatharb.khayalia.dto.MediaDtos.AudioTaskType;
import net.talaatharb.khayalia.dto.MediaDtos.MusicGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttResultDto;
import net.talaatharb.khayalia.dto.MediaDtos.SttWordTiming;
import net.talaatharb.khayalia.dto.MediaDtos.TtsRequest;
import net.talaatharb.khayalia.dto.MediaDtos.VoiceCloneRequest;
import net.talaatharb.khayalia.media.audio.onnx.KokoroOnnxRunner;
import net.talaatharb.khayalia.media.audio.onnx.MusicGenOnnxRunner;
import net.talaatharb.khayalia.media.audio.onnx.SupertonicOnnxRunner;

/**
 * Local-first audio provider exposing the {@code stt-tts} model catalog (detecting cached weights under
 * {@code ~/.stt-tts/models} and {@code ~/.khayalia/models/audio}), optional {@code stt-tts} local MCP HTTP
 * delegation, optional Windows {@code System.Speech} TTS, local Whistle STT binary invocation when installed,
 * and an always-available pure-Java PCM synthesis / VAD fallback so playable 16-bit WAV audio works out of the box.
 */
public class LocalAudioCatalogProvider implements AudioProvider {

    public static final String PROVIDER_ID = "local-audio";
    public static final String LOCAL_SYNTH_MODEL_ID = "local-synth";
    public static final String MODEL_SYNTH_TTS = "local-synth-tts";
    public static final String MODEL_SYNTH_CLONE = "local-synth-clone";
    public static final String MODEL_SYNTH_MUSIC = "local-synth-music";
    public static final String MODEL_SYNTH_SFX = "local-synth-sfx";
    public static final String MODEL_ENERGY_STT = "local-energy-stt";
    public static final String MODEL_WHISPER_CPP = "whisper-cpp";
    public static final String MODEL_WHISTLE_STT = "whistle-stt";
    public static final int DEFAULT_SAMPLE_RATE = 24_000;
    public static final double MIN_VOICE_CLONE_REFERENCE_SECONDS = 1.0;
    private static final long WINDOWS_SPEECH_TIMEOUT_SECONDS = 8L;

    private static final Logger LOG = LoggerFactory.getLogger(LocalAudioCatalogProvider.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final List<String> KOKORO_VOICES = List.of(
            "af_heart", "af_bella", "af_nicole", "af_sarah", "af_sky", "af_nova", "af_alloy", "af_aoede",
            "af_jessica", "af_kore", "af_river", "am_adam", "am_michael", "am_echo", "am_eric", "am_fenrir",
            "am_liam", "am_onyx", "am_puck", "bf_emma", "bf_alice", "bf_isabella", "bf_lily", "bm_george",
            "bm_daniel", "bm_fable", "bm_lewis");

    private static final List<String> SUPERTONIC_VOICES = List.of(
            "F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5");

    private static final List<String> SUPERTONIC_LANGUAGES = List.of(
            "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr",
            "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi");

    private static final List<String> POCKET_VOICES = List.of(
            "alba", "anna", "azelma", "bill_boerst", "caro_davy", "charles", "cosette", "daan", "eponine",
            "estelle", "eve", "fantine", "george", "giovanni", "jane", "javert", "jean", "juergen", "lola",
            "marius", "mary", "michael", "paul", "peter_yearsley", "rafael", "stuart_bell", "vera");

    private static final List<String> POCKET_LANGUAGES = List.of("en", "de", "es", "it", "pt", "fr");

    private static final List<String> PIPER_VOICES = List.of(
            "en_US-lessac-medium", "en_US-amy-medium", "en_US-kristin-medium", "en_US-hfc_female-medium",
            "en_US-bryce-medium", "en_US-joe-medium", "en_US-john-medium", "en_US-kusal-medium",
            "en_US-hfc_male-medium", "en_GB-alba-medium", "en_GB-cori-medium", "en_GB-jenny_dioco-medium",
            "en_GB-alan-medium", "en_GB-northern_english_male-medium");

    private static final List<String> WHISTLE_LANGUAGES = List.of(
            "auto", "en", "de", "fr", "es", "it", "nl", "pl");

    private final List<Path> modelCacheRoots;
    private final HttpClient httpClient;
    private final KokoroOnnxRunner kokoroRunner;
    private final SupertonicOnnxRunner supertonicRunner;
    private final MusicGenOnnxRunner musicGenRunner;

    public LocalAudioCatalogProvider() {
        this(defaultCacheRoots(), defaultHttpClient());
    }

    public LocalAudioCatalogProvider(List<Path> modelCacheRoots) {
        this(modelCacheRoots, defaultHttpClient());
    }

    public LocalAudioCatalogProvider(List<Path> modelCacheRoots, HttpClient httpClient) {
        this.modelCacheRoots = List.copyOf(Objects.requireNonNull(modelCacheRoots, "modelCacheRoots"));
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.kokoroRunner = new KokoroOnnxRunner(this.modelCacheRoots);
        this.supertonicRunner = new SupertonicOnnxRunner(this.modelCacheRoots);
        this.musicGenRunner = new MusicGenOnnxRunner(this.modelCacheRoots);
    }

    public static List<Path> defaultCacheRoots() {
        List<Path> roots = new ArrayList<>();
        String sttTtsOverride = System.getProperty("stttts.models");
        if (sttTtsOverride != null && !sttTtsOverride.isBlank()) {
            roots.add(Paths.get(sttTtsOverride));
        } else {
            roots.add(Paths.get(System.getProperty("user.home", "."), ".stt-tts", "models"));
        }
        String khayaliaOverride = System.getProperty("khayalia.audio.models");
        if (khayaliaOverride != null && !khayaliaOverride.isBlank()) {
            roots.add(Paths.get(khayaliaOverride));
        } else {
            roots.add(Paths.get(System.getProperty("user.home", "."), ".khayalia", "models", "audio"));
        }
        return List.copyOf(roots);
    }

    private static HttpClient defaultHttpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public String displayName() {
        return "Local Audio Suite (stt-tts / Built-in Synth)";
    }

    @Override
    public String locality() {
        return "LOCAL";
    }

    @Override
    public List<AudioModelInfo> listModels() {
        List<AudioModelInfo> models = new ArrayList<>(17);
        models.add(new AudioModelInfo(
                MODEL_SYNTH_TTS, "Built-in Local Speech Synth (TTS)", PROVIDER_ID, "LOCAL", AudioTaskType.TTS,
                List.of("synth-female", "synth-male", "synth-narrator", "system-default"),
                List.of("en", "ar", "de", "es", "fr", "it", "pt", "ja", "ko"),
                true,
                "Apache-2.0",
                "Always-installed local TTS using Windows System.Speech when enabled with pure-Java formant fallback."));
        models.add(new AudioModelInfo(
                MODEL_SYNTH_CLONE, "Built-in Local Voice Cloner", PROVIDER_ID, "LOCAL", AudioTaskType.VOICE_CLONE,
                List.of("reference"),
                List.of("en", "ar", "de", "es", "fr", "it", "pt", "ja", "ko"),
                true,
                "Apache-2.0",
                "Always-installed pitch- and RMS-matched local voice cloning (requires >= 1.0 s reference WAV)."));
        models.add(new AudioModelInfo(
                MODEL_SYNTH_MUSIC, "Built-in Local Music Synth", PROVIDER_ID, "LOCAL", AudioTaskType.MUSIC,
                List.of(), List.of("en"),
                true,
                "Apache-2.0",
                "Always-installed deterministic seeded 24 kHz ambient chord progression generator."));
        models.add(new AudioModelInfo(
                MODEL_SYNTH_SFX, "Built-in Local SFX Synth", PROVIDER_ID, "LOCAL", AudioTaskType.SFX,
                List.of(), List.of("en"),
                true,
                "Apache-2.0",
                "Always-installed deterministic seeded 24 kHz procedural SFX generator (whoosh, impact, chime, drone)."));
        models.add(new AudioModelInfo(
                MODEL_ENERGY_STT, "Built-in Local Energy STT", PROVIDER_ID, "LOCAL", AudioTaskType.STT,
                List.of(), WHISTLE_LANGUAGES,
                true,
                "Apache-2.0",
                "Always-installed local energy/VAD speech segmentation with timed word/segment markers."));
        models.add(new AudioModelInfo(
                "kokoro-82m", "Kokoro-82M (English)", PROVIDER_ID, "LOCAL", AudioTaskType.TTS,
                KOKORO_VOICES, List.of("en-us", "en-gb"),
                isModelFilePresent("kokoro-82m", "model_quantized.onnx"),
                "Apache-2.0",
                "Hexgrad 82M English ONNX int8 (~100 MB). Falls back to built-in local synth when not downloaded."));
        models.add(new AudioModelInfo(
                "supertonic-3", "Supertonic 3 (Multilingual)", PROVIDER_ID, "LOCAL", AudioTaskType.TTS,
                SUPERTONIC_VOICES, SUPERTONIC_LANGUAGES,
                isModelFilePresent("supertonic-3", "onnx/vocoder.onnx"),
                "OpenRAIL-M",
                "Supertone ~99M 31-language ONNX TTS (~400 MB). Falls back to built-in local synth when not downloaded."));
        models.add(new AudioModelInfo(
                "pocket-tts", "Pocket TTS (Kyutai)", PROVIDER_ID, "LOCAL", AudioTaskType.TTS,
                POCKET_VOICES, POCKET_LANGUAGES,
                hasMatchingFileInSubdirs("pocket-tts", "mimi_decoder_int8.onnx"),
                "CC-BY-4.0",
                "Kyutai ~100M CPU streaming TTS with 27 stock voices (~120 MB/language)."));
        models.add(new AudioModelInfo(
                "piper-en", "Piper VITS (English)", PROVIDER_ID, "LOCAL", AudioTaskType.TTS,
                PIPER_VOICES, List.of("en-us", "en-gb"),
                hasExtensionInDir("piper", ".onnx"),
                "MIT (voice dataset licenses vary)",
                "Rhasspy fast VITS English voices (~63 MB/voice)."));
        models.add(new AudioModelInfo(
                "tiny-voca-ar", "Tiny-Voca Arabic (MSA & Code-Switching)", PROVIDER_ID, "LOCAL", AudioTaskType.TTS,
                List.of("default", "female", "male"), List.of("ar", "en"),
                hasExtensionInDir("tiny-voca-arabic", ".onnx")
                        || hasExtensionInDir("tiny-voca-arabic-code-switching", ".onnx"),
                "Apache-2.0",
                "Compact 24 kHz Modern Standard Arabic & AR/EN code-switching ONNX TTS (~22 MB + CATT diacritizer)."));
        models.add(new AudioModelInfo(
                "pocket-clone", "Pocket TTS Voice Cloning", PROVIDER_ID, "LOCAL", AudioTaskType.VOICE_CLONE,
                List.of(), POCKET_LANGUAGES,
                hasMatchingFileInSubdirs("pocket-tts", "mimi_encoder.onnx"),
                "CC-BY-4.0",
                "Zero-shot multilingual voice cloning on CPU (min 1.0 s reference WAV, recommended 10 s)."));
        models.add(new AudioModelInfo(
                "chatterbox-clone", "Chatterbox Voice Cloning (English)", PROVIDER_ID, "LOCAL", AudioTaskType.VOICE_CLONE,
                List.of(), List.of("en"),
                hasExtensionInDir("chatterbox", ".onnx"),
                "MIT",
                "Resemble AI 0.5B zero-shot English voice cloning with emotion exaggeration control (~1.5 GB)."));
        models.add(new AudioModelInfo(
                "musicgen-small", "MusicGen Small", PROVIDER_ID, "LOCAL", AudioTaskType.MUSIC,
                List.of(), List.of("en"),
                isModelFilePresent("musicgen-small", "onnx/encodec_decode.onnx"),
                "CC-BY-NC-4.0",
                "Meta MusicGen Small text-to-music ONNX (~660 MB, 32 kHz, non-commercial)."));
        models.add(new AudioModelInfo(
                "stable-audio-music", "Stable Audio 3 Small Music", PROVIDER_ID, "LOCAL", AudioTaskType.MUSIC,
                List.of(), List.of("en"),
                isModelFilePresent("stable-audio-3", "music-dit.onnx"),
                "Stability AI Community License + Gemma Terms of Use",
                "Stability AI text-to-music diffusion ONNX (~1.7 GB, 44.1 kHz, 1-10 s)."));
        models.add(new AudioModelInfo(
                "stable-audio-sfx", "Stable Audio 3 Small SFX", PROVIDER_ID, "LOCAL", AudioTaskType.SFX,
                List.of(), List.of("en"),
                isModelFilePresent("stable-audio-3", "sfx-dit.onnx"),
                "Stability AI Community License + Gemma Terms of Use",
                "Stability AI text-to-sound-effects diffusion ONNX (~1.7 GB, 44.1 kHz, 1-10 s)."));
        models.add(new AudioModelInfo(
                MODEL_WHISPER_CPP, "Whisper (whisper.cpp CLI)", PROVIDER_ID, "LOCAL", AudioTaskType.STT,
                List.of(), List.of("auto", "en", "ar", "de", "fr", "es", "it", "nl", "pl", "pt", "ja", "ko", "zh"),
                findWhisperModel(Map.of()).isPresent(),
                "MIT",
                "Local whisper.cpp dictation/transcription (configure whisperCliPath & whisperModelPath in AI & Settings)."));
        models.add(new AudioModelInfo(
                MODEL_WHISTLE_STT, "Whistle (Cactus Compute)", PROVIDER_ID, "LOCAL", AudioTaskType.STT,
                List.of(), WHISTLE_LANGUAGES,
                findWhistleInstallation(Map.of()).isPresent(),
                "Apache-2.0",
                "Cactus Compute 16.9 MB on-device speech recognition for 7 languages (16 kHz, stt-tts compatible)."));
        models.add(new AudioModelInfo(
                LOCAL_SYNTH_MODEL_ID, "Khayalia Built-in Local Synth", PROVIDER_ID, "LOCAL", AudioTaskType.TTS,
                List.of("synth-female", "synth-male", "synth-narrator", "system-default"),
                List.of("en", "ar", "de", "es", "fr", "it", "pt", "ja", "ko"),
                true,
                "Apache-2.0",
                "Always-available pure-Java 24 kHz PCM formant prosody synth (plus optional Windows SAPI when useSystemTts=true)."));
        return Collections.unmodifiableList(models);
    }

    @Override
    public AudioOutput synthesizeSpeech(TtsRequest request, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        if (request.text() == null || request.text().isBlank()) {
            throw new IllegalArgumentException("TTS text must not be blank");
        }
        Map<String, String> settings = safeSettings(providerSettings);
        String rawModelId = request.modelId();
        boolean modelWasBlank = rawModelId == null || rawModelId.isBlank();
        String modelId = defaultIfBlank(rawModelId, MODEL_SYNTH_TTS);
        boolean explicitLocalSynth = !modelWasBlank && modelId.toLowerCase(Locale.ROOT).startsWith("local-synth");
        String voiceId = defaultIfBlank(request.voiceId(), defaultVoiceForModel(modelId));
        double speed = request.speed() <= 0 ? 1.0 : clamp(request.speed(), 0.5, 2.0);
        long startNanos = System.nanoTime();

        Optional<AudioOutput> bridged = tryMcpBridgeTts(request, modelId, voiceId, speed, settings, startNanos);
        if (bridged.isPresent()) {
            return bridged.get();
        }

        boolean useKokoro = "kokoro-82m".equalsIgnoreCase(modelId)
                || "kokoro".equalsIgnoreCase(modelId)
                || (modelWasBlank && !explicitLocalSynth && kokoroRunner.isAvailable());
        if (useKokoro) {
            String kokoroVoice = (request.voiceId() == null || request.voiceId().isBlank())
                    ? KokoroOnnxRunner.DEFAULT_VOICE
                    : voiceId;
            Optional<AudioClip> kokoroClip = kokoroRunner.trySynthesize(
                    request.text(), kokoroVoice, request.language(), (float) speed);
            if (kokoroClip.isPresent()) {
                AudioClip clip = kokoroClip.get();
                byte[] wav = WavIO.writeWavBytes(clip);
                return new AudioOutput(
                        PROVIDER_ID, "kokoro-82m", AudioTaskType.TTS, "audio/wav",
                        clip.sampleRate(), clip.durationSeconds(), elapsedMillis(startNanos), wav,
                        "Synthesized locally via Kokoro-82M ONNX (voice=" + kokoroVoice
                                + ", speed=" + String.format(Locale.ROOT, "%.2f", speed) + ")");
            }
        } else if ("supertonic-3".equalsIgnoreCase(modelId) || "supertonic".equalsIgnoreCase(modelId)) {
            Optional<AudioClip> supertonicClip = supertonicRunner.trySynthesize(
                    request.text(), voiceId, request.language(), (float) speed);
            if (supertonicClip.isPresent()) {
                AudioClip clip = supertonicClip.get();
                byte[] wav = WavIO.writeWavBytes(clip);
                return new AudioOutput(
                        PROVIDER_ID, "supertonic-3", AudioTaskType.TTS, "audio/wav",
                        clip.sampleRate(), clip.durationSeconds(), elapsedMillis(startNanos), wav,
                        "Synthesized locally via Supertonic-3 ONNX (voice=" + voiceId
                                + ", lang=" + defaultLanguage(request.language())
                                + ", speed=" + String.format(Locale.ROOT, "%.2f", speed) + ")");
            }
        }

        boolean useWindowsSpeech = isTrue(settings.getOrDefault("useWindowsSpeech", "true"));
        boolean explicitSystemTts = isTrue(settings.get("useSystemTts"));
        boolean trySapi = explicitSystemTts || (useWindowsSpeech && MODEL_SYNTH_TTS.equals(modelId));
        if (trySapi && isWindows()) {
            Optional<AudioClip> sapiClip = tryWindowsSystemSpeech(request.text(), voiceId, speed);
            if (sapiClip.isPresent()) {
                AudioClip clip = sapiClip.get();
                byte[] wav = WavIO.writeWavBytes(clip);
                return new AudioOutput(
                        PROVIDER_ID, modelId, AudioTaskType.TTS, "audio/wav",
                        clip.sampleRate(), clip.durationSeconds(), elapsedMillis(startNanos), wav,
                        "Synthesized locally via Windows System.Speech SAPI (voice=" + voiceId + ", speed=" + speed + ")");
            }
        }

        double basePitch = basePitchForVoice(voiceId);
        AudioClip clip = synthesizeFormantSpeech(request.text(), basePitch, 1.0, 0.5, speed, DEFAULT_SAMPLE_RATE);
        byte[] wav = WavIO.writeWavBytes(clip);
        String note = "Synthesized via built-in local formant-prosody PCM engine (requested model="
                + modelId + ", voice=" + voiceId + ", speed=" + String.format(Locale.ROOT, "%.2f", speed) + ")";
        return new AudioOutput(
                PROVIDER_ID, modelId, AudioTaskType.TTS, "audio/wav",
                clip.sampleRate(), clip.durationSeconds(), elapsedMillis(startNanos), wav, note);
    }

    @Override
    public AudioOutput cloneVoice(VoiceCloneRequest request, byte[] referenceWavBytes, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        if (request.text() == null || request.text().isBlank()) {
            throw new IllegalArgumentException("Voice clone text must not be blank");
        }
        if (referenceWavBytes == null || referenceWavBytes.length == 0) {
            throw new IllegalArgumentException("Reference WAV bytes are required for voice cloning");
        }
        long startNanos = System.nanoTime();
        String modelId = defaultIfBlank(request.modelId(), MODEL_SYNTH_CLONE);

        AudioClip reference;
        try {
            reference = WavIO.readWavBytes(referenceWavBytes);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid reference WAV audio: " + e.getMessage(), e);
        }
        if (reference.durationSeconds() < MIN_VOICE_CLONE_REFERENCE_SECONDS) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Reference audio must be at least %.1f second long (was %.3f s)",
                    MIN_VOICE_CLONE_REFERENCE_SECONDS, reference.durationSeconds()));
        }

        VoiceProfile profile = analyzeReferenceVoice(reference);
        double exaggeration = request.exaggeration() <= 0 ? 0.5 : clamp(request.exaggeration(), 0.0, 1.0);
        AudioClip cloned = synthesizeFormantSpeech(
                request.text(), profile.fundamentalHz(), profile.formantScale(), exaggeration, 1.0, DEFAULT_SAMPLE_RATE);
        cloned = matchRmsEnvelope(cloned, profile.rms());
        byte[] wav = WavIO.writeWavBytes(cloned);
        String notes = String.format(Locale.ROOT,
                "Voice-cloned via local spectral-envelope matcher (model=%s, refDuration=%.2fs, refF0=%.1fHz, refRms=%.3f, brightness=%.2f, exaggeration=%.2f)",
                modelId, reference.durationSeconds(), profile.fundamentalHz(), profile.rms(), profile.formantScale(), exaggeration);
        return new AudioOutput(
                PROVIDER_ID, modelId, AudioTaskType.VOICE_CLONE, "audio/wav",
                cloned.sampleRate(), cloned.durationSeconds(), elapsedMillis(startNanos), wav, notes);
    }

    @Override
    public AudioOutput generateMusicOrSfx(MusicGenerateRequest request, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        if (request.prompt() == null || request.prompt().isBlank()) {
            throw new IllegalArgumentException("Audio generation prompt must not be blank");
        }
        Map<String, String> settings = safeSettings(providerSettings);
        AudioTaskType taskType = request.taskType() == AudioTaskType.SFX ? AudioTaskType.SFX : AudioTaskType.MUSIC;
        String defaultModel = taskType == AudioTaskType.SFX ? MODEL_SYNTH_SFX : MODEL_SYNTH_MUSIC;
        String modelId = defaultIfBlank(request.modelId(), defaultModel);
        double duration = request.durationSeconds() <= 0 ? 5.0 : clamp(request.durationSeconds(), 0.5, 30.0);
        long effectiveSeed = request.seed() != 0
                ? request.seed()
                : ((long) request.prompt().hashCode() << 32) ^ (taskType.ordinal() * 0x9E3779B9L);
        long startNanos = System.nanoTime();

        Optional<AudioOutput> bridged = tryMcpBridgeMusicOrSfx(
                request, taskType, modelId, duration, effectiveSeed, settings, startNanos);
        if (bridged.isPresent()) {
            return bridged.get();
        }

        if ("musicgen-small".equalsIgnoreCase(modelId)) {
            Optional<AudioClip> musicGenClip = musicGenRunner.tryGenerate(request.prompt(), duration, effectiveSeed);
            if (musicGenClip.isPresent()) {
                AudioClip clip = musicGenClip.get();
                byte[] wav = WavIO.writeWavBytes(clip);
                String notes = String.format(Locale.ROOT,
                        "Generated locally via MusicGen-Small ONNX (seed=%d, duration=%.2fs)",
                        effectiveSeed, clip.durationSeconds());
                return new AudioOutput(
                        PROVIDER_ID, modelId, taskType, "audio/wav",
                        clip.sampleRate(), clip.durationSeconds(), elapsedMillis(startNanos), wav, notes);
            }
        }

        AudioClip clip = taskType == AudioTaskType.SFX
                ? synthesizeSfx(request.prompt(), duration, effectiveSeed, DEFAULT_SAMPLE_RATE)
                : synthesizeMusic(request.prompt(), duration, effectiveSeed, DEFAULT_SAMPLE_RATE);
        byte[] wav = WavIO.writeWavBytes(clip);
        String notes = String.format(Locale.ROOT,
                "Generated %s via built-in local deterministic PCM synthesizer (model=%s, seed=%d)",
                taskType, modelId, effectiveSeed);
        return new AudioOutput(
                PROVIDER_ID, modelId, taskType, "audio/wav",
                clip.sampleRate(), clip.durationSeconds(), elapsedMillis(startNanos), wav, notes);
    }

    @Override
    public SttResultDto transcribe(SttRequest request, byte[] audioBytes, Map<String, String> providerSettings) {
        if (audioBytes == null || audioBytes.length == 0) {
            throw new IllegalArgumentException("Audio bytes are required for transcription");
        }
        Map<String, String> settings = safeSettings(providerSettings);
        String rawModelId = request != null ? request.modelId() : null;
        String trimmedModelId = rawModelId == null ? "" : rawModelId.trim();
        boolean isBlankOrAuto = trimmedModelId.isEmpty() || "auto".equalsIgnoreCase(trimmedModelId);
        boolean preferWhistle = isBlankOrAuto
                || MODEL_WHISTLE_STT.equalsIgnoreCase(trimmedModelId)
                || "whistle".equalsIgnoreCase(trimmedModelId);
        boolean preferWhisper = !preferWhistle && (MODEL_WHISPER_CPP.equalsIgnoreCase(trimmedModelId)
                || trimmedModelId.toLowerCase(Locale.ROOT).startsWith("whisper"));
        String modelId = isBlankOrAuto ? MODEL_ENERGY_STT : trimmedModelId;
        String requestedLang = request != null ? request.language() : null;
        boolean wordTimestamps = request == null || request.wordTimestamps();
        long startNanos = System.nanoTime();

        AudioClip clip;
        try {
            clip = WavIO.readWavBytes(audioBytes);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid audio payload for STT: " + e.getMessage(), e);
        }
        if (clip.isEmpty()) {
            throw new IllegalArgumentException("Audio recording is empty");
        }

        Optional<SttResultDto> bridged = tryMcpBridgeStt(audioBytes, modelId, requestedLang, wordTimestamps, settings, startNanos);
        if (bridged.isPresent()) {
            return bridged.get();
        }

        if (preferWhisper) {
            Optional<SttResultDto> whisperRes = tryRunWhisper(clip, modelId, requestedLang, settings, startNanos);
            if (whisperRes.isPresent()) {
                return whisperRes.get();
            }
            Optional<WhistleInstallation> whistle = findWhistleInstallation(settings);
            if (whistle.isPresent()) {
                Optional<SttResultDto> result = tryRunWhistle(
                        whistle.get(), clip, modelId, requestedLang, wordTimestamps, startNanos);
                if (result.isPresent()) {
                    return result.get();
                }
            }
        } else if (!MODEL_ENERGY_STT.equalsIgnoreCase(trimmedModelId)) {
            Optional<WhistleInstallation> whistle = findWhistleInstallation(settings);
            if (whistle.isPresent()) {
                String whistleModelId = isBlankOrAuto ? MODEL_WHISTLE_STT : modelId;
                Optional<SttResultDto> result = tryRunWhistle(
                        whistle.get(), clip, whistleModelId, requestedLang, wordTimestamps, startNanos);
                if (result.isPresent()) {
                    return result.get();
                }
            }
            String whisperModelId = isBlankOrAuto ? MODEL_WHISPER_CPP : modelId;
            Optional<SttResultDto> whisperRes = tryRunWhisper(clip, whisperModelId, requestedLang, settings, startNanos);
            if (whisperRes.isPresent()) {
                return whisperRes.get();
            }
        }

        return analyzeSpeechFallback(clip, modelId, requestedLang, wordTimestamps, startNanos);
    }

    // --- Cache detection ---

    private boolean isModelFilePresent(String subdir, String relativeFile) {
        for (Path root : modelCacheRoots) {
            Path candidate = root.resolve(subdir).resolve(relativeFile);
            if (Files.isRegularFile(candidate)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasMatchingFileInSubdirs(String subdir, String fileName) {
        for (Path root : modelCacheRoots) {
            Path dir = root.resolve(subdir);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir, 3)) {
                if (walk.anyMatch(p -> Files.isRegularFile(p) && fileName.equals(p.getFileName().toString()))) {
                    return true;
                }
            } catch (IOException ignored) {
                // Ignore unreadable cache dirs.
            }
        }
        return false;
    }

    private boolean hasExtensionInDir(String subdir, String suffix) {
        for (Path root : modelCacheRoots) {
            Path dir = root.resolve(subdir);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir, 3)) {
                if (walk.anyMatch(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(suffix))) {
                    return true;
                }
            } catch (IOException ignored) {
                // Ignore unreadable cache dirs.
            }
        }
        return false;
    }

    private record WhistleInstallation(Path directory, Path modelFile, Path engineFile) {}

    private Optional<WhistleInstallation> findWhistleInstallation(Map<String, String> settings) {
        String customEngine = settings != null ? firstNonBlank(settings.get("whistleEnginePath"), null) : null;
        String customModel = settings != null ? firstNonBlank(settings.get("whistleModelPath"), null) : null;
        if (customEngine != null && customModel != null) {
            Path eng = Path.of(customEngine);
            Path mod = Path.of(customModel);
            if (Files.isRegularFile(eng) && Files.isRegularFile(mod)) {
                return Optional.of(new WhistleInstallation(mod.getParent() != null ? mod.getParent() : eng.getParent(), mod, eng));
            }
        }
        String exeName = isWindows() ? "cactus.exe" : "cactus";
        for (Path root : modelCacheRoots) {
            Path dir = root.resolve("whistle");
            Path model = dir.resolve("whistle.cact");
            if (!Files.isRegularFile(model)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir, 4)) {
                Optional<Path> engine = walk
                        .filter(p -> Files.isRegularFile(p) && exeName.equals(p.getFileName().toString()))
                        .sorted(Collections.reverseOrder())
                        .findFirst();
                if (engine.isPresent()) {
                    return Optional.of(new WhistleInstallation(dir, model, engine.get()));
                }
            } catch (IOException ignored) {
                // Ignore unreadable cache dirs.
            }
        }
        return Optional.empty();
    }

    private Optional<Path> findWhisperModel(Map<String, String> settings) {
        String configured = settings != null ? firstNonBlank(settings.get("whisperModelPath"), settings.get("modelPath")) : null;
        if (configured != null) {
            Path p = Path.of(configured);
            if (Files.isRegularFile(p)) {
                return Optional.of(p);
            }
        }
        for (Path root : modelCacheRoots) {
            Path dir = root.resolve("whisper");
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir, 3)) {
                Optional<Path> found = walk
                        .filter(Files::isRegularFile)
                        .filter(p -> {
                            String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                            return name.endsWith(".bin") && name.contains("ggml");
                        })
                        .findFirst();
                if (found.isPresent()) {
                    return found;
                }
            } catch (IOException ignored) {
                // Ignore unreadable cache dirs.
            }
        }
        return Optional.empty();
    }

    private Optional<SttResultDto> tryRunWhisper(
            AudioClip clip, String modelId, String requestedLang,
            Map<String, String> settings, long startNanos) {
        Optional<Path> modelPathOpt = findWhisperModel(settings);
        if (modelPathOpt.isEmpty()) {
            return Optional.empty();
        }
        String cli = firstNonBlank(settings.get("whisperCliPath"), isWindows() ? "whisper-cli.exe" : "whisper-cli");
        Path scratchWav = null;
        try {
            scratchWav = Files.createTempFile("khayalia-whisper-", ".wav");
            WavIO.write(clip.atSampleRate(16_000), scratchWav);
            List<String> command = new ArrayList<>(List.of(
                    cli,
                    "-m", modelPathOpt.get().toAbsolutePath().toString(),
                    "-f", scratchWav.toAbsolutePath().toString(),
                    "-nt",
                    "--no-prints"));
            if (requestedLang != null && !requestedLang.isBlank() && !"auto".equalsIgnoreCase(requestedLang)) {
                command.add("-l");
                command.add(requestedLang.trim());
            }
            Process process = new ProcessBuilder(command).start();
            CompletableFuture<String> stdout = readStreamAsync(process.getInputStream());
            CompletableFuture<String> stderr = readStreamAsync(process.getErrorStream());
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                LOG.warn("whisper.cpp STT timed out; falling back");
                return Optional.empty();
            }
            if (process.exitValue() != 0) {
                LOG.warn("whisper.cpp exited {}: {}", process.exitValue(), stderr.join().trim());
                return Optional.empty();
            }
            String transcript = stdout.join().replaceAll("\\s+", " ").trim();
            if (!transcript.isBlank()) {
                return Optional.of(new SttResultDto(
                        PROVIDER_ID,
                        modelId,
                        transcript,
                        defaultLanguage(requestedLang),
                        elapsedMillis(startNanos),
                        List.of()));
            }
        } catch (Exception e) {
            LOG.warn("whisper.cpp STT execution failed ({}); falling back", e.getMessage());
        } finally {
            if (scratchWav != null) {
                try {
                    Files.deleteIfExists(scratchWav);
                } catch (IOException ignored) {
                }
            }
        }
        return Optional.empty();
    }

    // --- Optional stt-tts local HTTP MCP bridge ---

    private Optional<AudioOutput> tryMcpBridgeTts(
            TtsRequest request, String modelId, String voiceId, double speed,
            Map<String, String> settings, long startNanos) {
        String mcpUrl = firstNonBlank(settings.get("sttTtsMcpUrl"), settings.get("mcpUrl"));
        if (mcpUrl == null) {
            return Optional.empty();
        }
        try {
            ObjectNode args = JSON.createObjectNode();
            args.put("text", request.text());
            args.put("model", mapToSttTtsModelId(modelId));
            if (voiceId != null && !voiceId.isBlank()) {
                args.put("voice", voiceId);
            }
            if (request.language() != null && !request.language().isBlank()) {
                args.put("language", request.language());
            }
            args.put("speed", speed);
            JsonNode result = callMcpTool(mcpUrl, firstNonBlank(settings.get("mcpToken"), settings.get("apiKey")),
                    "synthesize", args);
            byte[] wav = extractMcpAudioBytes(result);
            if (wav != null && wav.length > 0) {
                AudioClip clip = WavIO.readWavBytes(wav);
                return Optional.of(new AudioOutput(
                        PROVIDER_ID, modelId, AudioTaskType.TTS, "audio/wav",
                        clip.sampleRate(), clip.durationSeconds(), elapsedMillis(startNanos), wav,
                        "Synthesized via local stt-tts MCP bridge (" + mcpUrl + ")"));
            }
        } catch (Exception e) {
            LOG.warn("stt-tts MCP bridge TTS failed ({}); falling back to built-in synth", e.getMessage());
        }
        return Optional.empty();
    }

    private Optional<AudioOutput> tryMcpBridgeMusicOrSfx(
            MusicGenerateRequest request, AudioTaskType taskType, String modelId,
            double duration, long seed, Map<String, String> settings, long startNanos) {
        String mcpUrl = firstNonBlank(settings.get("sttTtsMcpUrl"), settings.get("mcpUrl"));
        if (mcpUrl == null) {
            return Optional.empty();
        }
        try {
            ObjectNode args = JSON.createObjectNode();
            args.put("prompt", request.prompt());
            args.put("model", mapToSttTtsModelId(modelId));
            args.put("duration_seconds", clamp(duration, 1.0, 10.0));
            args.put("seed", seed);
            args.put("accept_license", isTrue(settings.get("acceptLicense")));
            String toolName = taskType == AudioTaskType.SFX ? "generate_sound_effects" : "generate_music";
            JsonNode result = callMcpTool(mcpUrl, firstNonBlank(settings.get("mcpToken"), settings.get("apiKey")),
                    toolName, args);
            byte[] wav = extractMcpAudioBytes(result);
            if (wav != null && wav.length > 0) {
                AudioClip clip = WavIO.readWavBytes(wav);
                return Optional.of(new AudioOutput(
                        PROVIDER_ID, modelId, taskType, "audio/wav",
                        clip.sampleRate(), clip.durationSeconds(), elapsedMillis(startNanos), wav,
                        "Generated via local stt-tts MCP bridge (" + mcpUrl + ")"));
            }
        } catch (Exception e) {
            LOG.warn("stt-tts MCP bridge {} failed ({}); falling back to built-in synth", taskType, e.getMessage());
        }
        return Optional.empty();
    }

    private Optional<SttResultDto> tryMcpBridgeStt(
            byte[] audioBytes, String modelId, String language, boolean wordTimestamps,
            Map<String, String> settings, long startNanos) {
        String mcpUrl = firstNonBlank(settings.get("sttTtsMcpUrl"), settings.get("mcpUrl"));
        if (mcpUrl == null) {
            return Optional.empty();
        }
        try {
            ObjectNode args = JSON.createObjectNode();
            args.put("audio_base64", Base64.getEncoder().encodeToString(audioBytes));
            args.put("model", mapToSttTtsModelId(modelId));
            if (language != null && !language.isBlank()) {
                args.put("language", language);
            }
            args.put("word_timestamps", wordTimestamps);
            JsonNode result = callMcpTool(mcpUrl, firstNonBlank(settings.get("mcpToken"), settings.get("apiKey")),
                    "transcribe", args);
            if (result != null && !result.path("isError").asBoolean(false)) {
                for (JsonNode item : result.path("content")) {
                    if ("text".equals(item.path("type").asText())) {
                        String contentText = item.path("text").asText();
                        try {
                            JsonNode parsed = JSON.readTree(contentText);
                            if (parsed.has("text")) {
                                return Optional.of(parseSttJson(parsed, modelId, language, startNanos));
                            }
                        } catch (IOException ignored) {
                            return Optional.of(new SttResultDto(
                                    PROVIDER_ID, modelId, contentText.trim(),
                                    defaultLanguage(language), elapsedMillis(startNanos), List.of()));
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOG.warn("stt-tts MCP bridge STT failed ({}); falling back to local analyzer", e.getMessage());
        }
        return Optional.empty();
    }

    private JsonNode callMcpTool(String mcpUrl, String token, String toolName, ObjectNode arguments)
            throws IOException, InterruptedException {
        ObjectNode rpc = JSON.createObjectNode();
        rpc.put("jsonrpc", "2.0");
        rpc.put("id", UUID.randomUUID().toString());
        rpc.put("method", "tools/call");
        ObjectNode params = rpc.putObject("params");
        params.put("name", toolName);
        params.set("arguments", arguments);

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(mcpUrl))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(rpc), StandardCharsets.UTF_8));
        if (token != null && !token.isBlank()) {
            builder.header("Authorization", "Bearer " + token);
        }
        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("MCP HTTP " + response.statusCode());
        }
        JsonNode root = JSON.readTree(response.body());
        if (root.has("error")) {
            throw new IOException("MCP error: " + root.path("error").path("message").asText("unknown"));
        }
        return root.path("result");
    }

    private static byte[] extractMcpAudioBytes(JsonNode result) {
        if (result == null || result.path("isError").asBoolean(false)) {
            return null;
        }
        for (JsonNode item : result.path("content")) {
            if ("audio".equals(item.path("type").asText()) && item.has("data")) {
                return Base64.getDecoder().decode(item.get("data").asText());
            }
        }
        return null;
    }

    private static String mapToSttTtsModelId(String modelId) {
        return switch (modelId) {
            case "kokoro-82m" -> "kokoro";
            case "supertonic-3" -> "supertonic";
            case "pocket-tts", "pocket-clone" -> "pocket";
            case "piper-en" -> "piper";
            case "tiny-voca-ar" -> "tiny-voca-arabic";
            case "chatterbox-clone" -> "chatterbox";
            case "stable-audio-music" -> "stable-audio-3-music";
            case "stable-audio-sfx" -> "stable-audio-3-sfx";
            case "whistle-stt" -> "whistle";
            default -> modelId;
        };
    }

    // --- Optional Windows System.Speech SAPI synthesis ---

    private Optional<AudioClip> tryWindowsSystemSpeech(String text, String voiceId, double speed) {
        // Map speed in [0.5, 2.0] to System.Speech Rate in [-6, 6]
        int sapiRate = (int) Math.round((speed - 1.0) * 6.0);
        sapiRate = Math.max(-10, Math.min(10, sapiRate));

        Path tempWav = null;
        try {
            tempWav = Files.createTempFile("khayalia-sapi-", ".wav");
            String psScript = String.join("; ",
                    "Add-Type -AssemblyName System.Speech",
                    "$synth = New-Object System.Speech.Synthesis.SpeechSynthesizer",
                    "$synth.Rate = [int]$env:KHAYALIA_TTS_RATE",
                    "if ($env:KHAYALIA_TTS_VOICE) { "
                            + "$match = $synth.GetInstalledVoices() | Where-Object { $_.VoiceInfo.Name -like ('*' + $env:KHAYALIA_TTS_VOICE + '*') } | Select-Object -First 1; "
                            + "if ($match) { $synth.SelectVoice($match.VoiceInfo.Name) } }",
                    "$synth.SetOutputToWaveFile($env:KHAYALIA_TTS_OUT)",
                    "$synth.Speak($env:KHAYALIA_TTS_TEXT)",
                    "$synth.Dispose()");

            ProcessBuilder pb = new ProcessBuilder(
                    "powershell.exe", "-NoProfile", "-NonInteractive", "-Command", psScript);
            Map<String, String> env = pb.environment();
            env.put("KHAYALIA_TTS_TEXT", text);
            env.put("KHAYALIA_TTS_RATE", Integer.toString(sapiRate));
            env.put("KHAYALIA_TTS_VOICE", voiceId != null && !voiceId.startsWith("synth-") && !"system-default".equals(voiceId) ? voiceId : "");
            env.put("KHAYALIA_TTS_OUT", tempWav.toAbsolutePath().toString());

            Process process = pb.start();
            CompletableFuture<String> stderr = readStreamAsync(process.getErrorStream());
            boolean finished = process.waitFor(WINDOWS_SPEECH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                LOG.warn("Windows System.Speech timed out after {}s; falling back to built-in synth",
                        WINDOWS_SPEECH_TIMEOUT_SECONDS);
                return Optional.empty();
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(tempWav) || Files.size(tempWav) < 44) {
                LOG.debug("Windows System.Speech failed (code {}): {}", process.exitValue(), stderr.join().trim());
                return Optional.empty();
            }
            byte[] wavBytes = Files.readAllBytes(tempWav);
            AudioClip clip = WavIO.readWavBytes(wavBytes);
            return clip.isEmpty() ? Optional.empty() : Optional.of(clip);
        } catch (Exception e) {
            LOG.debug("Windows System.Speech unavailable ({}); using built-in synth", e.getMessage());
            return Optional.empty();
        } finally {
            if (tempWav != null) {
                try {
                    Files.deleteIfExists(tempWav);
                } catch (IOException ignored) {
                    // Best-effort cleanup.
                }
            }
        }
    }

    // --- Local Whistle STT invocation ---

    private Optional<SttResultDto> tryRunWhistle(
            WhistleInstallation whistle, AudioClip clip, String modelId,
            String requestedLang, boolean wordTimestamps, long startNanos) {
        Path scratchWav = null;
        try {
            if (!isWindows() && !whistle.engineFile().toFile().canExecute()) {
                whistle.engineFile().toFile().setExecutable(true);
            }
            scratchWav = Files.createTempFile("khayalia-whistle-", ".wav");
            WavIO.write(clip.atSampleRate(16_000), scratchWav);
            List<String> command = new ArrayList<>(List.of(
                    whistle.engineFile().toAbsolutePath().toString(),
                    "--model", whistle.modelFile().toAbsolutePath().toString(),
                    "--audio", scratchWav.toAbsolutePath().toString()));
            String whistleLang = normalizeWhistleLanguage(requestedLang);
            if (whistleLang != null) {
                command.add("--audio-language");
                command.add(whistleLang);
            }
            if (wordTimestamps) {
                command.add("--audio-word-timestamps");
            }
            Process process = new ProcessBuilder(command).directory(whistle.directory().toFile()).start();
            CompletableFuture<String> stdout = readStreamAsync(process.getInputStream());
            CompletableFuture<String> stderr = readStreamAsync(process.getErrorStream());
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                LOG.warn("Whistle STT timed out; falling back to local energy analyzer");
                return Optional.empty();
            }
            if (process.exitValue() != 0) {
                LOG.warn("Whistle STT exited {}: {}", process.exitValue(), stderr.join().trim());
                return Optional.empty();
            }
            JsonNode root = parseWhistleOutputJson(stdout.join());
            if (root != null && root.has("text")) {
                return Optional.of(parseSttJson(root, modelId, requestedLang, startNanos));
            }
            LOG.warn("Whistle STT returned unexpected output without JSON text field");
        } catch (Exception e) {
            LOG.warn("Whistle STT execution failed ({}); falling back to local energy analyzer", e.getMessage());
        } finally {
            if (scratchWav != null) {
                try {
                    Files.deleteIfExists(scratchWav);
                } catch (IOException ignored) {
                    // Best-effort cleanup.
                }
            }
        }
        return Optional.empty();
    }

    static JsonNode parseWhistleOutputJson(String output) {
        if (output == null || output.isBlank()) {
            return null;
        }
        String trimmed = output.trim();
        int start = trimmed.lastIndexOf("\n{");
        String candidate = start >= 0 ? trimmed.substring(start + 1).trim() : trimmed;
        JsonNode direct = tryParseJsonObjectWithText(candidate);
        if (direct != null) {
            return direct;
        }
        String[] lines = trimmed.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            int open = line.indexOf('{');
            int close = line.lastIndexOf('}');
            if (open >= 0 && close > open) {
                JsonNode parsed = tryParseJsonObjectWithText(line.substring(open, close + 1));
                if (parsed != null) {
                    return parsed;
                }
            }
        }
        int firstBrace = trimmed.indexOf('{');
        int lastBrace = trimmed.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return tryParseJsonObjectWithText(trimmed.substring(firstBrace, lastBrace + 1));
        }
        return null;
    }

    private static JsonNode tryParseJsonObjectWithText(String raw) {
        try {
            JsonNode node = JSON.readTree(raw);
            if (node != null && node.isObject() && node.has("text")) {
                return node;
            }
        } catch (IOException ignored) {
            // Try fallback extraction.
        }
        return null;
    }

    private static String normalizeWhistleLanguage(String requestedLang) {
        if (requestedLang == null || requestedLang.isBlank() || "auto".equalsIgnoreCase(requestedLang.trim())) {
            return null;
        }
        String lower = requestedLang.trim().toLowerCase(Locale.ROOT);
        if (WHISTLE_LANGUAGES.contains(lower) && !"auto".equals(lower)) {
            return lower;
        }
        int sep = Math.max(lower.indexOf('-'), lower.indexOf('_'));
        if (sep > 0) {
            String base = lower.substring(0, sep);
            if (WHISTLE_LANGUAGES.contains(base) && !"auto".equals(base)) {
                return base;
            }
        }
        return null;
    }

    private SttResultDto parseSttJson(JsonNode root, String modelId, String requestedLang, long startNanos) {
        List<SttWordTiming> words = new ArrayList<>();
        for (JsonNode word : root.path("words")) {
            words.add(new SttWordTiming(
                    word.path("word").asText(),
                    word.path("start").asDouble(),
                    word.path("end").asDouble(),
                    word.path("probability").asDouble(0.95)));
        }
        String detected = root.path("language").asText(null);
        if (detected == null || detected.isBlank()) {
            detected = defaultLanguage(requestedLang);
        }
        return new SttResultDto(
                PROVIDER_ID,
                modelId,
                root.path("text").asText("").trim(),
                detected,
                elapsedMillis(startNanos),
                List.copyOf(words));
    }

    // --- Pure-Java Formant-Modulated Prosody Synth (TTS & Voice Clone) ---

    private static AudioClip synthesizeFormantSpeech(
            String text, double baseF0Hz, double formantScale, double exaggeration, double speed, int sampleRate) {
        String normalized = text.trim();
        double speedFactor = clamp(speed, 0.5, 2.0);
        boolean question = normalized.endsWith("?");

        // Build phonetic timing plan: list of segments (characters & punctuation pauses).
        List<SpeechSegment> segments = new ArrayList<>();
        double totalSeconds = 0.0;
        double charDuration = 0.062 / speedFactor;
        for (int i = 0; i < normalized.length(); i++) {
            char ch = normalized.charAt(i);
            if (Character.isWhitespace(ch)) {
                double pause = 0.055 / speedFactor;
                segments.add(new SpeechSegment(' ', false, pause, 0, 0, 0));
                totalSeconds += pause;
            } else if (ch == ',' || ch == ';' || ch == ':') {
                double pause = 0.16 / speedFactor;
                segments.add(new SpeechSegment(ch, false, pause, 0, 0, 0));
                totalSeconds += pause;
            } else if (ch == '.' || ch == '!' || ch == '?' || ch == '\u061F') {
                double pause = 0.26 / speedFactor;
                segments.add(new SpeechSegment(ch, false, pause, 0, 0, 0));
                totalSeconds += pause;
            } else {
                double[] formants = formantsForChar(ch, formantScale);
                boolean voiced = isVoicedChar(ch);
                double segDur = charDuration * (isVowel(ch) ? 1.25 : 0.85);
                segments.add(new SpeechSegment(ch, voiced, segDur, formants[0], formants[1], formants[2]));
                totalSeconds += segDur;
            }
            if (totalSeconds >= 60.0) {
                break;
            }
        }
        if (totalSeconds < 0.35) {
            totalSeconds = 0.35;
        }

        int totalSamples = Math.max(1, (int) Math.round(totalSeconds * sampleRate));
        float[] out = new float[totalSamples];
        Random rng = new Random(normalized.hashCode() * 31L + Math.round(baseF0Hz * 100));

        double pitchModDepth = 0.08 + 0.18 * clamp(exaggeration, 0.0, 1.0);
        double phase = 0.0;
        double f1Phase = 0.0;
        double f2Phase = 0.0;
        double f3Phase = 0.0;
        int cursor = 0;

        for (int sIdx = 0; sIdx < segments.size() && cursor < totalSamples; sIdx++) {
            SpeechSegment seg = segments.get(sIdx);
            int segSamples = Math.min(totalSamples - cursor, Math.max(1, (int) Math.round(seg.durationSec * sampleRate)));
            if (seg.f1 <= 0) {
                cursor += segSamples;
                continue;
            }

            for (int i = 0; i < segSamples; i++) {
                double localPos = (double) i / segSamples;
                double globalPos = (double) (cursor + i) / totalSamples;

                // Smooth raised-cosine syllable envelope prevents clicks.
                double env = Math.sin(Math.PI * localPos);
                env = Math.pow(env, 0.65);

                // Natural phrase intonation contour + subtle vibrato.
                double declination = question
                        ? (globalPos > 0.75 ? (globalPos - 0.75) * 0.65 : -0.05 * globalPos)
                        : (-0.14 * globalPos);
                double syllableStress = Math.sin(Math.PI * localPos) * pitchModDepth;
                double vibrato = 0.008 * Math.sin(2.0 * Math.PI * 5.2 * (cursor + i) / sampleRate);
                double f0 = clamp(baseF0Hz * (1.0 + declination + syllableStress + vibrato), 65.0, 420.0);

                phase += 2.0 * Math.PI * f0 / sampleRate;
                f1Phase += 2.0 * Math.PI * seg.f1 / sampleRate;
                f2Phase += 2.0 * Math.PI * seg.f2 / sampleRate;
                f3Phase += 2.0 * Math.PI * seg.f3 / sampleRate;

                double sample;
                if (seg.voiced) {
                    // Glottal-like carrier modulated by 3 vowel formant resonators.
                    double glottal = 0.55 * Math.sin(phase)
                            + 0.28 * Math.sin(2.0 * phase)
                            + 0.14 * Math.sin(3.0 * phase);
                    double formantBody = 0.52 * Math.sin(f1Phase)
                            + 0.30 * Math.sin(f2Phase)
                            + 0.12 * Math.sin(f3Phase);
                    double pulseGate = 0.55 + 0.45 * Math.sin(phase);
                    sample = (0.45 * glottal + 0.55 * formantBody * pulseGate) * env * 0.42;
                } else {
                    // Unvoiced consonant aspiration / fricative burst.
                    double noise = rng.nextDouble() * 2.0 - 1.0;
                    double carrier = Math.sin(f2Phase) * 0.5 + Math.sin(f3Phase) * 0.5;
                    sample = (0.65 * noise * carrier + 0.35 * noise) * env * 0.16;
                }
                out[cursor + i] = (float) sample;
            }
            cursor += segSamples;
        }

        applyFade(out, sampleRate, 0.015, 0.025);
        normalizePeak(out, 0.85f);
        return new AudioClip(out, sampleRate);
    }

    private record SpeechSegment(char ch, boolean voiced, double durationSec, double f1, double f2, double f3) {}

    private static boolean isVowel(char ch) {
        char lower = Character.toLowerCase(ch);
        return lower == 'a' || lower == 'e' || lower == 'i' || lower == 'o' || lower == 'u' || lower == 'y'
                || lower == '\u0627' || lower == '\u0648' || lower == '\u064A';
    }

    private static boolean isVoicedChar(char ch) {
        char lower = Character.toLowerCase(ch);
        return !(lower == 's' || lower == 'f' || lower == 'h' || lower == 'k'
                || lower == 'p' || lower == 't' || lower == 'x' || lower == 'c');
    }

    private static double[] formantsForChar(char ch, double scale) {
        char lower = Character.toLowerCase(ch);
        double[] base = switch (lower) {
            case 'a', '\u0627' -> new double[]{730, 1090, 2440};
            case 'e' -> new double[]{530, 1840, 2480};
            case 'i', 'y', '\u064A' -> new double[]{270, 2290, 3010};
            case 'o', '\u0648' -> new double[]{570, 840, 2410};
            case 'u' -> new double[]{300, 870, 2240};
            default -> {
                int h = Math.abs(Character.hashCode(lower));
                yield new double[]{
                        350 + (h % 350),
                        1050 + ((h / 7) % 1100),
                        2350 + ((h / 13) % 650)
                };
            }
        };
        double s = clamp(scale, 0.75, 1.35);
        return new double[]{base[0] * s, base[1] * s, base[2] * s};
    }

    private static double basePitchForVoice(String voiceId) {
        if (voiceId == null || voiceId.isBlank()) {
            return 190.0;
        }
        String lower = voiceId.toLowerCase(Locale.ROOT);
        if (lower.startsWith("am_") || lower.startsWith("bm_") || lower.startsWith("m")
                || lower.contains("male") && !lower.contains("female")
                || lower.contains("adam") || lower.contains("george") || lower.contains("bryce")
                || lower.contains("joe") || lower.contains("john") || lower.contains("alan")) {
            return 118.0 + (Math.abs(lower.hashCode()) % 24);
        }
        if (lower.startsWith("af_") || lower.startsWith("bf_") || lower.startsWith("f")
                || lower.contains("female") || lower.contains("alba") || lower.contains("amy")
                || lower.contains("sarah") || lower.contains("bella") || lower.contains("heart")) {
            return 192.0 + (Math.abs(lower.hashCode()) % 28);
        }
        return 145.0 + (Math.abs(lower.hashCode()) % 55);
    }

    // --- Reference voice feature extraction (Voice Cloning) ---

    private record VoiceProfile(double fundamentalHz, double formantScale, double rms) {}

    private static VoiceProfile analyzeReferenceVoice(AudioClip reference) {
        AudioClip mono = reference.atSampleRate(16_000);
        float[] samples = mono.samples();
        int sr = mono.sampleRate();

        // Analyze up to the first 3 seconds for fast autocorrelation pitch estimation.
        int len = Math.min(samples.length, sr * 3);
        int minLag = sr / 340; // 340 Hz
        int maxLag = Math.min(sr / 75, len / 2); // 75 Hz

        int bestLag = sr / 160;
        double bestCorr = -1.0;
        if (maxLag > minLag) {
            for (int lag = minLag; lag <= maxLag; lag++) {
                double corr = 0.0;
                double normA = 0.0;
                double normB = 0.0;
                int limit = len - lag;
                for (int i = 0; i < limit; i += 2) {
                    double a = samples[i];
                    double b = samples[i + lag];
                    corr += a * b;
                    normA += a * a;
                    normB += b * b;
                }
                double denom = Math.sqrt(normA * normB);
                double normalized = denom > 1e-9 ? corr / denom : 0.0;
                if (normalized > bestCorr) {
                    bestCorr = normalized;
                    bestLag = lag;
                }
            }
        }
        // Estimate spectral brightness and zero-crossing rate.
        int zeroCrossings = 0;
        for (int i = 1; i < len; i++) {
            if ((samples[i - 1] >= 0f && samples[i] < 0f) || (samples[i - 1] < 0f && samples[i] >= 0f)) {
                zeroCrossings++;
            }
        }
        double zcrPerSec = zeroCrossings / (len / (double) sr);
        double f0;
        if (bestCorr > 0.15) {
            f0 = (double) sr / bestLag;
        } else {
            double zcrPitch = zcrPerSec / 2.0;
            f0 = (zcrPitch >= 80.0 && zcrPitch <= 320.0) ? zcrPitch : 165.0;
        }
        f0 = clamp(f0, 80.0, 320.0);
        double formantScale = clamp(0.85 + (zcrPerSec / 4000.0) * 0.45, 0.80, 1.30);
        return new VoiceProfile(f0, formantScale, mono.rms());
    }

    private static AudioClip matchRmsEnvelope(AudioClip clip, double targetRefRms) {
        double currentRms = clip.rms();
        float peak = clip.peakAmplitude();
        if (currentRms <= 1e-6 || peak <= 1e-6f || targetRefRms <= 0.01) {
            return clip;
        }
        double desiredRms = clamp(targetRefRms, 0.10, 0.38);
        double gain = desiredRms / currentRms;
        if (peak * gain > 0.90f) {
            gain = 0.90f / peak;
        }
        float[] src = clip.samples();
        float[] scaled = new float[src.length];
        for (int i = 0; i < src.length; i++) {
            scaled[i] = (float) clamp(src[i] * gain, -1.0, 1.0);
        }
        return new AudioClip(scaled, clip.sampleRate());
    }

    // --- Pure-Java Music & SFX Synthesis ---

    private static AudioClip synthesizeMusic(String prompt, double durationSeconds, long seed, int sampleRate) {
        int totalSamples = Math.max(1, (int) Math.round(durationSeconds * sampleRate));
        float[] out = new float[totalSamples];
        Random rng = new Random(seed);
        String lower = prompt.toLowerCase(Locale.ROOT);

        boolean dark = lower.contains("dark") || lower.contains("tense") || lower.contains("sad")
                || lower.contains("horror") || lower.contains("noir") || lower.contains("minor");
        boolean bright = lower.contains("happy") || lower.contains("uplift") || lower.contains("bright")
                || lower.contains("joy") || lower.contains("major");

        // Choose musical root frequency (C3..G3) and 4-chord progression in semitones.
        int[] rootOffsets = {0, 2, 3, 5, 7, 9, 10};
        int rootMidi = 48 + rootOffsets[Math.abs(rng.nextInt()) % rootOffsets.length];
        int[][] progression = dark
                ? new int[][]{{0, 3, 7, 12}, {-4, 0, 3, 8}, {3, 7, 10, 15}, {-2, 2, 5, 10}}
                : bright
                        ? new int[][]{{0, 4, 7, 12}, {7, 11, 14, 19}, {9, 12, 16, 21}, {5, 9, 12, 17}}
                        : new int[][]{{0, 3, 7, 10}, {5, 8, 12, 15}, {-2, 2, 5, 10}, {7, 10, 14, 17}};

        double chordDuration = Math.max(1.0, durationSeconds / progression.length);
        double arpStepSeconds = 0.25;
        double lfoRate = 0.35 + rng.nextDouble() * 0.4;

        for (int i = 0; i < totalSamples; i++) {
            double t = (double) i / sampleRate;
            int chordIdx = Math.min(progression.length - 1, (int) (t / chordDuration));
            double chordLocalT = t - chordIdx * chordDuration;
            double chordEnv = Math.min(1.0, chordLocalT / 0.18)
                    * Math.min(1.0, Math.max(0.0, (chordDuration - chordLocalT) / 0.18));
            int[] chord = progression[chordIdx];

            double pad = 0.0;
            double shimmer = 1.0 + 0.0025 * Math.sin(2.0 * Math.PI * lfoRate * t);
            for (int n = 0; n < chord.length; n++) {
                double freq = midiToHz(rootMidi + chord[n]);
                pad += 0.22 * Math.sin(2.0 * Math.PI * freq * t);
                pad += 0.10 * Math.sin(2.0 * Math.PI * freq * shimmer * t);
                pad += 0.05 * Math.sin(2.0 * Math.PI * freq * 2.0 * t);
            }

            // Warm sub-bass pulse on the chord root.
            double bassFreq = midiToHz(rootMidi + chord[0] - 12);
            double bassPulse = 0.55 + 0.45 * Math.sin(2.0 * Math.PI * (t / 0.5));
            double bass = 0.24 * Math.sin(2.0 * Math.PI * bassFreq * t) * bassPulse;

            // Gentle plucked arpeggio note from the active chord.
            int arpStep = (int) (t / arpStepSeconds);
            double arpLocal = (t - arpStep * arpStepSeconds) / arpStepSeconds;
            double arpFreq = midiToHz(rootMidi + 12 + chord[arpStep % chord.length]);
            double arpEnv = Math.exp(-5.0 * arpLocal) * Math.min(1.0, arpLocal * 25.0);
            double arp = 0.16 * (Math.sin(2.0 * Math.PI * arpFreq * t)
                    + 0.35 * Math.sin(2.0 * Math.PI * arpFreq * 2.0 * t)) * arpEnv;

            out[i] = (float) ((pad * (0.45 + 0.55 * chordEnv) + bass + arp) * 0.55);
        }

        applyFade(out, sampleRate, Math.min(0.25, durationSeconds * 0.15), Math.min(0.45, durationSeconds * 0.2));
        normalizePeak(out, 0.85f);
        return new AudioClip(out, sampleRate);
    }

    private static AudioClip synthesizeSfx(String prompt, double durationSeconds, long seed, int sampleRate) {
        int totalSamples = Math.max(1, (int) Math.round(durationSeconds * sampleRate));
        float[] out = new float[totalSamples];
        Random rng = new Random(seed);
        String lower = prompt.toLowerCase(Locale.ROOT);

        boolean impact = lower.contains("boom") || lower.contains("explos") || lower.contains("impact")
                || lower.contains("thunder") || lower.contains("hit") || lower.contains("slam")
                || lower.contains("crash") || lower.contains("thud");
        boolean whoosh = lower.contains("whoosh") || lower.contains("wind") || lower.contains("swoosh")
                || lower.contains("sweep") || lower.contains("air") || lower.contains("gust");
        boolean chime = lower.contains("chime") || lower.contains("bell") || lower.contains("ding")
                || lower.contains("crystal") || lower.contains("sparkle") || lower.contains("ping");
        boolean drone = lower.contains("drone") || lower.contains("hum") || lower.contains("rumble")
                || lower.contains("engine") || lower.contains("ambien") || lower.contains("hover");
        boolean scifi = lower.contains("laser") || lower.contains("zap") || lower.contains("sci-fi")
                || lower.contains("beep");

        double lpState = 0.0;
        double phase = 0.0;
        double chimeBase = 523.25 * (0.9 + 0.3 * rng.nextDouble());
        double droneBase = 65.0 + rng.nextDouble() * 45.0;
        for (int i = 0; i < totalSamples; i++) {
            double t = (double) i / sampleRate;
            double norm = t / durationSeconds;
            double white = rng.nextDouble() * 2.0 - 1.0;

            double sample;
            if (impact) {
                double env = Math.exp(-4.2 * norm);
                double freq = 140.0 * Math.exp(-3.5 * norm) + 32.0;
                phase += 2.0 * Math.PI * freq / sampleRate;
                lpState = lpState * 0.92 + white * 0.08;
                sample = (0.65 * Math.sin(phase) + 0.55 * lpState) * env;
            } else if (whoosh) {
                double env = Math.sin(Math.PI * norm);
                env = env * env;
                double cutoff = 0.03 + 0.28 * Math.sin(Math.PI * norm);
                lpState = lpState + cutoff * (white - lpState);
                double tone = Math.sin(2.0 * Math.PI * (180.0 + 420.0 * norm) * t) * 0.15;
                sample = (lpState * 1.6 + tone) * env;
            } else if (chime) {
                double env = Math.min(1.0, norm * 60.0);
                sample = (0.48 * Math.exp(-2.2 * t) * Math.sin(2.0 * Math.PI * chimeBase * t)
                        + 0.26 * Math.exp(-3.1 * t) * Math.sin(2.0 * Math.PI * chimeBase * 2.0 * t)
                        + 0.16 * Math.exp(-4.2 * t) * Math.sin(2.0 * Math.PI * chimeBase * 2.756 * t)
                        + 0.10 * Math.exp(-5.4 * t) * Math.sin(2.0 * Math.PI * chimeBase * 4.07 * t)) * env;
            } else if (drone) {
                double mod = 1.0 + 0.015 * Math.sin(2.0 * Math.PI * 0.7 * t);
                double env = Math.sin(Math.PI * Math.min(1.0, norm * 2.0) * 0.5);
                lpState = lpState * 0.94 + white * 0.06;
                double tone = 0.45 * Math.sin(2.0 * Math.PI * droneBase * t)
                        + 0.30 * Math.sin(2.0 * Math.PI * droneBase * 1.503 * t)
                        + 0.20 * Math.sin(2.0 * Math.PI * droneBase * 2.0 * mod * t);
                sample = (tone + 0.35 * lpState) * env;
            } else if (scifi) {
                double env = Math.exp(-3.0 * norm) * Math.min(1.0, norm * 40.0);
                double freq = 1400.0 * Math.exp(-2.8 * norm) + 220.0;
                double fm = 160.0 * Math.sin(2.0 * Math.PI * 38.0 * t);
                phase += 2.0 * Math.PI * (freq + fm) / sampleRate;
                sample = (0.75 * Math.sin(phase) + 0.25 * Math.sin(2.0 * phase)) * env;
            } else {
                // Versatile textured acoustic / Foley event.
                double env = Math.sin(Math.PI * Math.pow(norm, 0.7)) * Math.exp(-1.5 * norm);
                double baseFreq = 220.0 + (Math.abs(seed) % 300);
                phase += 2.0 * Math.PI * (baseFreq * (1.0 - 0.3 * norm)) / sampleRate;
                lpState = lpState * 0.85 + white * 0.15;
                sample = (0.50 * Math.sin(phase) + 0.20 * Math.sin(2.7 * phase) + 0.45 * lpState) * env;
            }
            out[i] = (float) sample;
        }

        applyFade(out, sampleRate, 0.01, Math.min(0.12, durationSeconds * 0.2));
        normalizePeak(out, 0.88f);
        return new AudioClip(out, sampleRate);
    }

    // --- Pure-Java Energy / VAD STT Analyzer Fallback ---

    private SttResultDto analyzeSpeechFallback(
            AudioClip clip, String modelId, String requestedLang, boolean wordTimestamps, long startNanos) {
        AudioClip mono = clip.atSampleRate(16_000);
        float[] samples = mono.samples();
        int sr = mono.sampleRate();
        int frameSize = Math.max(1, (int) Math.round(sr * 0.025)); // 25 ms
        int hopSize = Math.max(1, (int) Math.round(sr * 0.010));   // 10 ms

        int numFrames = Math.max(1, (samples.length - frameSize) / hopSize + 1);
        double[] frameRms = new double[numFrames];
        double maxRms = 0.0;
        double sumRms = 0.0;
        for (int f = 0; f < numFrames; f++) {
            int offset = f * hopSize;
            int end = Math.min(samples.length, offset + frameSize);
            double sq = 0.0;
            for (int i = offset; i < end; i++) {
                sq += (double) samples[i] * samples[i];
            }
            double rms = Math.sqrt(sq / Math.max(1, end - offset));
            frameRms[f] = rms;
            sumRms += rms;
            if (rms > maxRms) {
                maxRms = rms;
            }
        }
        double meanRms = sumRms / numFrames;
        double threshold = Math.max(0.012, Math.min(maxRms * 0.25, meanRms * 0.85));

        List<double[]> rawSegments = new ArrayList<>();
        boolean inSpeech = false;
        int segStart = 0;
        for (int f = 0; f < numFrames; f++) {
            boolean active = frameRms[f] >= threshold;
            if (active && !inSpeech) {
                inSpeech = true;
                segStart = f;
            } else if (!active && inSpeech) {
                inSpeech = false;
                double s = segStart * (hopSize / (double) sr);
                double e = Math.min(clip.durationSeconds(), (f * hopSize + frameSize) / (double) sr);
                if (e - s >= 0.04) {
                    rawSegments.add(new double[]{s, e});
                }
            }
        }
        if (inSpeech) {
            double s = segStart * (hopSize / (double) sr);
            double e = clip.durationSeconds();
            if (e - s >= 0.04) {
                rawSegments.add(new double[]{s, e});
            }
        }

        // Merge short pauses < 120 ms.
        List<double[]> merged = new ArrayList<>();
        for (double[] seg : rawSegments) {
            if (!merged.isEmpty() && seg[0] - merged.get(merged.size() - 1)[1] < 0.12) {
                merged.get(merged.size() - 1)[1] = seg[1];
            } else {
                merged.add(new double[]{seg[0], seg[1]});
            }
        }

        List<SttWordTiming> timings = new ArrayList<>();
        StringBuilder transcript = new StringBuilder();
        for (int i = 0; i < merged.size(); i++) {
            double startSec = merged.get(i)[0];
            double endSec = merged.get(i)[1];
            String token = "speech_" + (i + 1);
            if (i > 0) {
                transcript.append(' ');
            }
            transcript.append(token);
            if (wordTimestamps) {
                double segRms = segmentRms(samples, sr, startSec, endSec);
                double prob = clamp(0.60 + 0.38 * (segRms / Math.max(maxRms, 1e-6)), 0.55, 0.99);
                timings.add(new SttWordTiming(token, round3(startSec), round3(endSec), round3(prob)));
            }
        }

        String text = merged.isEmpty()
                ? String.format(Locale.ROOT, "[silence %.2fs, rms=%.4f]", clip.durationSeconds(), clip.rms())
                : String.format(Locale.ROOT, "[local-vad %d segment(s), %.2fs, rms=%.4f] %s",
                        merged.size(), clip.durationSeconds(), clip.rms(), transcript);

        return new SttResultDto(
                PROVIDER_ID,
                modelId,
                text,
                defaultLanguage(requestedLang),
                elapsedMillis(startNanos),
                List.copyOf(timings));
    }

    private static double segmentRms(float[] samples, int sr, double startSec, double endSec) {
        int s = Math.max(0, Math.min(samples.length - 1, (int) Math.round(startSec * sr)));
        int e = Math.max(s + 1, Math.min(samples.length, (int) Math.round(endSec * sr)));
        double sq = 0.0;
        for (int i = s; i < e; i++) {
            sq += (double) samples[i] * samples[i];
        }
        return Math.sqrt(sq / (e - s));
    }

    // --- Shared DSP / utility helpers ---

    private static void applyFade(float[] samples, int sampleRate, double fadeInSec, double fadeOutSec) {
        int fadeIn = Math.min(samples.length / 2, (int) Math.round(fadeInSec * sampleRate));
        int fadeOut = Math.min(samples.length / 2, (int) Math.round(fadeOutSec * sampleRate));
        for (int i = 0; i < fadeIn; i++) {
            samples[i] *= (float) ((double) i / Math.max(1, fadeIn));
        }
        for (int i = 0; i < fadeOut; i++) {
            int idx = samples.length - 1 - i;
            samples[idx] *= (float) ((double) i / Math.max(1, fadeOut));
        }
    }

    private static void normalizePeak(float[] samples, float targetPeak) {
        float peak = 0f;
        for (float s : samples) {
            float abs = Math.abs(s);
            if (abs > peak) {
                peak = abs;
            }
        }
        if (peak > 1e-6f) {
            float gain = targetPeak / peak;
            for (int i = 0; i < samples.length; i++) {
                samples[i] *= gain;
            }
        }
    }

    private static double midiToHz(int midiNote) {
        return 440.0 * Math.pow(2.0, (midiNote - 69) / 12.0);
    }

    private static CompletableFuture<String> readStreamAsync(InputStream stream) {
        return CompletableFuture.supplyAsync(() -> {
            try (InputStream in = stream) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        });
    }

    private static String defaultVoiceForModel(String modelId) {
        return switch (modelId) {
            case "kokoro-82m" -> "af_heart";
            case "supertonic-3" -> "F1";
            case "pocket-tts" -> "alba";
            case "piper-en" -> "en_US-lessac-medium";
            case "tiny-voca-ar" -> "default";
            default -> "synth-female";
        };
    }

    private static String defaultLanguage(String requestedLang) {
        return (requestedLang == null || requestedLang.isBlank() || "auto".equalsIgnoreCase(requestedLang))
                ? "en"
                : requestedLang;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean isTrue(String value) {
        return value != null && ("true".equalsIgnoreCase(value.trim()) || "1".equals(value.trim()));
    }

    private static Map<String, String> safeSettings(Map<String, String> settings) {
        return settings == null ? Map.of() : settings;
    }

    private static String defaultIfBlank(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        return (b != null && !b.isBlank()) ? b.trim() : null;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
