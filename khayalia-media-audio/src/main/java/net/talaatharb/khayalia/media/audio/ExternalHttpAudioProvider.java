package net.talaatharb.khayalia.media.audio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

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

/**
 * External HTTP audio provider supporting OpenAI-compatible Audio APIs ({@code /v1/audio/speech},
 * {@code /v1/audio/transcriptions}) as well as ElevenLabs-compatible and custom endpoints for voice cloning,
 * music, and sound effects via {@code endpointUrl} and {@code apiKey} in {@code providerSettings}.
 */
public class ExternalHttpAudioProvider implements AudioProvider {

    public static final String PROVIDER_ID = "external-http-audio";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> OPENAI_VOICES = List.of(
            "alloy", "ash", "coral", "echo", "fable", "onyx", "nova", "sage", "shimmer");
    private static final List<String> MULTILINGUAL_LANGS = List.of(
            "en", "ar", "de", "es", "fr", "it", "ja", "ko", "pt", "ru", "zh");

    private final HttpClient httpClient;

    public ExternalHttpAudioProvider() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build());
    }

    public ExternalHttpAudioProvider(HttpClient httpClient) {
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public String displayName() {
        return "External HTTP Audio API (OpenAI / ElevenLabs-compatible)";
    }

    @Override
    public String locality() {
        return "EXTERNAL";
    }

    @Override
    public List<AudioModelInfo> listModels() {
        List<AudioModelInfo> models = List.of(
                new AudioModelInfo(
                        "gpt-4o-mini-tts", "OpenAI GPT-4o Mini TTS", PROVIDER_ID, "EXTERNAL", AudioTaskType.TTS,
                        OPENAI_VOICES, MULTILINGUAL_LANGS, false, "Commercial API",
                        "OpenAI-compatible /v1/audio/speech endpoint."),
                new AudioModelInfo(
                        "tts-1", "OpenAI TTS-1", PROVIDER_ID, "EXTERNAL", AudioTaskType.TTS,
                        OPENAI_VOICES, MULTILINGUAL_LANGS, false, "Commercial API",
                        "OpenAI-compatible fast /v1/audio/speech endpoint."),
                new AudioModelInfo(
                        "tts-1-hd", "OpenAI TTS-1 HD", PROVIDER_ID, "EXTERNAL", AudioTaskType.TTS,
                        OPENAI_VOICES, MULTILINGUAL_LANGS, false, "Commercial API",
                        "OpenAI-compatible high-definition /v1/audio/speech endpoint."),
                new AudioModelInfo(
                        "whisper-1", "OpenAI Whisper-1 STT", PROVIDER_ID, "EXTERNAL", AudioTaskType.STT,
                        List.of(), MULTILINGUAL_LANGS, false, "Commercial API",
                        "OpenAI-compatible /v1/audio/transcriptions multipart endpoint."),
                new AudioModelInfo(
                        "gpt-4o-mini-transcribe", "OpenAI GPT-4o Mini Transcribe", PROVIDER_ID, "EXTERNAL", AudioTaskType.STT,
                        List.of(), MULTILINGUAL_LANGS, false, "Commercial API",
                        "OpenAI-compatible /v1/audio/transcriptions endpoint."),
                new AudioModelInfo(
                        "external-voice-clone", "External HTTP Voice Clone", PROVIDER_ID, "EXTERNAL",
                        AudioTaskType.VOICE_CLONE, List.of("reference"), MULTILINGUAL_LANGS, false, "External / Custom API",
                        "Configurable external voice cloning endpoint via voiceCloneEndpointUrl or /v1/audio/voice-clone."),
                new AudioModelInfo(
                        "eleven_multilingual_v2", "ElevenLabs Multilingual v2 (Voice Clone / TTS)", PROVIDER_ID, "EXTERNAL",
                        AudioTaskType.VOICE_CLONE, List.of(), MULTILINGUAL_LANGS, false, "Commercial API",
                        "ElevenLabs-compatible or custom /v1/audio/voice-clone endpoint."),
                new AudioModelInfo(
                        "external-music-gen", "External HTTP Music Generator", PROVIDER_ID, "EXTERNAL", AudioTaskType.MUSIC,
                        List.of(), List.of("en"), false, "External / Custom API",
                        "Custom or ElevenLabs-compatible music generation endpoint."),
                new AudioModelInfo(
                        "external-sfx-gen", "External HTTP Sound Effects Generator", PROVIDER_ID, "EXTERNAL", AudioTaskType.SFX,
                        List.of(), List.of("en"), false, "External / Custom API",
                        "ElevenLabs /v1/sound-generation or custom /v1/audio/generations endpoint."));
        return Collections.unmodifiableList(models);
    }

    @Override
    public AudioOutput synthesizeSpeech(TtsRequest request, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        if (request.text() == null || request.text().isBlank()) {
            throw new IllegalArgumentException("TTS text must not be blank");
        }
        Map<String, String> settings = safeSettings(providerSettings);
        String directTtsUrl = settings.get("ttsEndpointUrl");
        String endpoint = (directTtsUrl != null && !directTtsUrl.isBlank()) ? directTtsUrl.trim() : requireEndpoint(settings);
        String apiKey = settings.get("apiKey");
        String modelId = defaultIfBlank(request.modelId(), "gpt-4o-mini-tts");
        String voice = defaultIfBlank(request.voiceId(), "alloy");
        double speed = request.speed() <= 0 ? 1.0 : Math.max(0.25, Math.min(4.0, request.speed()));
        long startNanos = System.nanoTime();

        boolean elevenLabs = isElevenLabsMode(endpoint, settings, modelId);
        URI uri;
        ObjectNode payload = JSON.createObjectNode();
        if (elevenLabs) {
            uri = (directTtsUrl != null && !directTtsUrl.isBlank())
                    ? URI.create(directTtsUrl.trim())
                    : resolveEndpointUri(endpoint, defaultIfBlank(settings.get("ttsPath"),
                            "/v1/text-to-speech/" + URLEncoder.encode(voice, StandardCharsets.UTF_8)));
            payload.put("text", request.text());
            payload.put("model_id", modelId);
        } else {
            uri = (directTtsUrl != null && !directTtsUrl.isBlank())
                    ? URI.create(directTtsUrl.trim())
                    : resolveEndpointUri(endpoint, defaultIfBlank(settings.get("ttsPath"), "/v1/audio/speech"));
            payload.put("model", modelId);
            payload.put("input", request.text());
            payload.put("voice", voice);
            payload.put("response_format", defaultIfBlank(settings.get("responseFormat"), "wav"));
            payload.put("speed", speed);
        }

        HttpResponse<byte[]> response = sendJsonForBytes(uri, payload, apiKey, elevenLabs, timeout(settings));
        return toAudioOutput(response, modelId, AudioTaskType.TTS, startNanos,
                "External HTTP TTS via " + uri);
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
        if (WavIO.isWav(referenceWavBytes)) {
            try {
                AudioClip ref = WavIO.readWavBytes(referenceWavBytes);
                if (ref.durationSeconds() < LocalAudioCatalogProvider.MIN_VOICE_CLONE_REFERENCE_SECONDS) {
                    throw new IllegalArgumentException(String.format(Locale.ROOT,
                            "Reference audio must be at least %.1f second long (was %.3f s)",
                            LocalAudioCatalogProvider.MIN_VOICE_CLONE_REFERENCE_SECONDS, ref.durationSeconds()));
                }
            } catch (IOException e) {
                throw new IllegalArgumentException("Invalid reference WAV audio: " + e.getMessage(), e);
            }
        }

        Map<String, String> settings = safeSettings(providerSettings);
        String directCloneUrl = settings.get("voiceCloneEndpointUrl");
        String endpoint = (directCloneUrl != null && !directCloneUrl.isBlank()) ? directCloneUrl.trim() : requireEndpoint(settings);
        String apiKey = settings.get("apiKey");
        String modelId = defaultIfBlank(request.modelId(), "external-voice-clone");
        boolean elevenLabs = isElevenLabsMode(endpoint, settings, modelId);
        long startNanos = System.nanoTime();

        if (elevenLabs && settings.get("voiceClonePath") == null && (directCloneUrl == null || directCloneUrl.isBlank())) {
            // Step 1: Register instant cloned voice via /v1/voices/add
            URI addVoiceUri = resolveEndpointUri(endpoint, "/v1/voices/add");
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("name", "khayalia-clone-" + UUID.randomUUID().toString().substring(0, 8));
            HttpResponse<byte[]> addResp = sendMultipartForBytes(
                    addVoiceUri, fields, "files", "reference.wav", "audio/wav", referenceWavBytes,
                    apiKey, true, timeout(settings));
            String voiceId;
            try {
                JsonNode node = JSON.readTree(addResp.body());
                voiceId = node.path("voice_id").asText();
                if (voiceId == null || voiceId.isBlank()) {
                    throw new IllegalStateException("ElevenLabs /v1/voices/add did not return voice_id");
                }
            } catch (IOException e) {
                throw new IllegalStateException("Failed to parse /v1/voices/add response: " + e.getMessage(), e);
            }

            // Step 2: Synthesize with the newly cloned voice_id
            URI ttsUri = resolveEndpointUri(endpoint,
                    "/v1/text-to-speech/" + URLEncoder.encode(voiceId, StandardCharsets.UTF_8));
            ObjectNode payload = JSON.createObjectNode();
            payload.put("text", request.text());
            payload.put("model_id", modelId);
            HttpResponse<byte[]> audioResp = sendJsonForBytes(ttsUri, payload, apiKey, true, timeout(settings));
            return toAudioOutput(audioResp, modelId, AudioTaskType.VOICE_CLONE, startNanos,
                    "External ElevenLabs voice clone via " + ttsUri);
        }

        URI uri = (directCloneUrl != null && !directCloneUrl.isBlank())
                ? URI.create(directCloneUrl.trim())
                : resolveEndpointUri(endpoint, defaultIfBlank(settings.get("voiceClonePath"), "/v1/audio/voice-clone"));
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("model", modelId);
        fields.put("text", request.text());
        fields.put("exaggeration", Double.toString(request.exaggeration() <= 0 ? 0.5 : request.exaggeration()));
        if (request.language() != null && !request.language().isBlank()) {
            fields.put("language", request.language());
        }
        HttpResponse<byte[]> response = sendMultipartForBytes(
                uri, fields, "reference_audio", "reference.wav", "audio/wav", referenceWavBytes,
                apiKey, elevenLabs, timeout(settings));
        return toAudioOutput(response, modelId, AudioTaskType.VOICE_CLONE, startNanos,
                "External HTTP voice clone via " + uri);
    }

    @Override
    public AudioOutput generateMusicOrSfx(MusicGenerateRequest request, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        if (request.prompt() == null || request.prompt().isBlank()) {
            throw new IllegalArgumentException("Audio generation prompt must not be blank");
        }
        Map<String, String> settings = safeSettings(providerSettings);
        AudioTaskType taskType = request.taskType() == AudioTaskType.SFX ? AudioTaskType.SFX : AudioTaskType.MUSIC;
        String directMusicUrl = taskType == AudioTaskType.SFX
                ? firstNonBlank(settings.get("sfxEndpointUrl"), settings.get("musicEndpointUrl"))
                : settings.get("musicEndpointUrl");
        String endpoint = (directMusicUrl != null && !directMusicUrl.isBlank()) ? directMusicUrl.trim() : requireEndpoint(settings);
        String apiKey = settings.get("apiKey");
        String defaultModel = taskType == AudioTaskType.SFX ? "external-sfx-gen" : "external-music-gen";
        String modelId = defaultIfBlank(request.modelId(), defaultModel);
        double duration = request.durationSeconds() <= 0 ? 5.0 : Math.max(0.5, Math.min(60.0, request.durationSeconds()));
        boolean elevenLabs = isElevenLabsMode(endpoint, settings, modelId);
        long startNanos = System.nanoTime();

        URI uri;
        ObjectNode payload = JSON.createObjectNode();
        if (elevenLabs) {
            uri = (directMusicUrl != null && !directMusicUrl.isBlank())
                    ? URI.create(directMusicUrl.trim())
                    : resolveEndpointUri(endpoint, defaultIfBlank(
                            taskType == AudioTaskType.SFX ? settings.get("sfxPath") : settings.get("musicPath"),
                            "/v1/sound-generation"));
            payload.put("text", request.prompt());
            payload.put("duration_seconds", duration);
        } else {
            uri = (directMusicUrl != null && !directMusicUrl.isBlank())
                    ? URI.create(directMusicUrl.trim())
                    : resolveEndpointUri(endpoint, defaultIfBlank(
                            taskType == AudioTaskType.SFX ? settings.get("sfxPath") : settings.get("musicPath"),
                            "/v1/audio/generations"));
            payload.put("model", modelId);
            payload.put("task_type", taskType.name());
            payload.put("prompt", request.prompt());
            payload.put("duration_seconds", duration);
            if (request.seed() != 0) {
                payload.put("seed", request.seed());
            }
        }

        HttpResponse<byte[]> response = sendJsonForBytes(uri, payload, apiKey, elevenLabs, timeout(settings));
        return toAudioOutput(response, modelId, taskType, startNanos,
                "External HTTP " + taskType + " via " + uri);
    }

    @Override
    public SttResultDto transcribe(SttRequest request, byte[] audioBytes, Map<String, String> providerSettings) {
        if (audioBytes == null || audioBytes.length == 0) {
            throw new IllegalArgumentException("Audio bytes are required for transcription");
        }
        Map<String, String> settings = safeSettings(providerSettings);
        String directSttUrl = settings.get("sttEndpointUrl");
        String endpoint = (directSttUrl != null && !directSttUrl.isBlank()) ? directSttUrl.trim() : requireEndpoint(settings);
        String apiKey = settings.get("apiKey");
        String modelId = request != null ? defaultIfBlank(request.modelId(), "whisper-1") : "whisper-1";
        boolean wordTimestamps = request != null && request.wordTimestamps();
        URI uri = (directSttUrl != null && !directSttUrl.isBlank())
                ? URI.create(directSttUrl.trim())
                : resolveEndpointUri(endpoint, defaultIfBlank(settings.get("sttPath"), "/v1/audio/transcriptions"));
        long startNanos = System.nanoTime();

        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("model", modelId);
        fields.put("response_format", wordTimestamps ? "verbose_json" : "json");
        if (wordTimestamps) {
            fields.put("timestamp_granularities[]", "word");
        }
        if (request != null && request.language() != null && !request.language().isBlank()
                && !"auto".equalsIgnoreCase(request.language())) {
            fields.put("language", request.language());
        }

        HttpResponse<byte[]> response = sendMultipartForBytes(
                uri, fields, "file", "audio.wav", "audio/wav", audioBytes,
                apiKey, false, timeout(settings));

        try {
            JsonNode root = JSON.readTree(response.body());
            String text = root.path("text").asText("");
            String detectedLang = root.path("language").asText(null);
            if (detectedLang == null || detectedLang.isBlank()) {
                detectedLang = (request != null && request.language() != null && !request.language().isBlank())
                        ? request.language() : "en";
            }
            List<SttWordTiming> words = new ArrayList<>();
            for (JsonNode w : root.path("words")) {
                words.add(new SttWordTiming(
                        w.path("word").asText(),
                        w.path("start").asDouble(),
                        w.path("end").asDouble(),
                        w.path("probability").asDouble(1.0)));
            }
            if (words.isEmpty()) {
                for (JsonNode seg : root.path("segments")) {
                    words.add(new SttWordTiming(
                            seg.path("text").asText("").trim(),
                            seg.path("start").asDouble(),
                            seg.path("end").asDouble(),
                            seg.path("probability").asDouble(1.0)));
                }
            }
            return new SttResultDto(
                    PROVIDER_ID,
                    modelId,
                    text.trim(),
                    detectedLang,
                    elapsedMillis(startNanos),
                    List.copyOf(words));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to parse STT JSON response from " + uri + ": " + e.getMessage(), e);
        }
    }

    // --- HTTP transport helpers ---

    private HttpResponse<byte[]> sendJsonForBytes(
            URI uri, ObjectNode payload, String apiKey, boolean elevenLabs, Duration timeout) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("Accept", "audio/wav, audio/mpeg, application/json, */*")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload), StandardCharsets.UTF_8));
            applyAuth(builder, apiKey, elevenLabs);
            HttpResponse<byte[]> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            ensureSuccess(uri, response);
            return response;
        } catch (IOException e) {
            throw new IllegalStateException("HTTP audio request failed for " + uri + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP audio request interrupted for " + uri, e);
        }
    }

    private HttpResponse<byte[]> sendMultipartForBytes(
            URI uri,
            Map<String, String> fields,
            String fileFieldName,
            String fileName,
            String fileMimeType,
            byte[] fileBytes,
            String apiKey,
            boolean elevenLabs,
            Duration timeout) {
        String boundary = "----KhayaliaAudio" + UUID.randomUUID().toString().replace("-", "");
        byte[] multipartBody = buildMultipartBody(boundary, fields, fileFieldName, fileName, fileMimeType, fileBytes);
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(timeout)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("Accept", "application/json, audio/wav, */*")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody));
            applyAuth(builder, apiKey, elevenLabs);
            HttpResponse<byte[]> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            ensureSuccess(uri, response);
            return response;
        } catch (IOException e) {
            throw new IllegalStateException("Multipart HTTP audio request failed for " + uri + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Multipart HTTP audio request interrupted for " + uri, e);
        }
    }

    private static byte[] buildMultipartBody(
            String boundary,
            Map<String, String> fields,
            String fileFieldName,
            String fileName,
            String fileMimeType,
            byte[] fileBytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(fileBytes.length + 1024);
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            writeAscii(out, "--" + boundary + "\r\n");
            writeAscii(out, "Content-Disposition: form-data; name=\"" + entry.getKey() + "\"\r\n\r\n");
            out.writeBytes(entry.getValue().getBytes(StandardCharsets.UTF_8));
            writeAscii(out, "\r\n");
        }
        writeAscii(out, "--" + boundary + "\r\n");
        writeAscii(out, "Content-Disposition: form-data; name=\"" + fileFieldName + "\"; filename=\"" + fileName + "\"\r\n");
        writeAscii(out, "Content-Type: " + fileMimeType + "\r\n\r\n");
        out.writeBytes(fileBytes);
        writeAscii(out, "\r\n--" + boundary + "--\r\n");
        return out.toByteArray();
    }

    private static void writeAscii(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void applyAuth(HttpRequest.Builder builder, String apiKey, boolean elevenLabs) {
        if (apiKey == null || apiKey.isBlank()) {
            return;
        }
        String trimmed = apiKey.trim();
        if (elevenLabs) {
            builder.header("xi-api-key", trimmed);
        } else {
            builder.header("Authorization", "Bearer " + trimmed);
        }
    }

    private static void ensureSuccess(URI uri, HttpResponse<byte[]> response) {
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            String snippet = response.body() == null ? ""
                    : new String(response.body(), 0, Math.min(response.body().length, 400), StandardCharsets.UTF_8);
            throw new IllegalStateException("External audio API returned HTTP " + status + " from " + uri
                    + (snippet.isBlank() ? "" : ": " + snippet.trim()));
        }
    }

    private AudioOutput toAudioOutput(
            HttpResponse<byte[]> response, String modelId, AudioTaskType taskType, long startNanos, String notes) {
        byte[] body = response.body();
        String contentType = response.headers().firstValue("Content-Type").orElse("audio/wav");
        String mimeType = contentType.split(";", 2)[0].trim();

        // Support custom JSON endpoints returning {"audio_base64": "...", "mime_type": "audio/wav"}.
        if (mimeType.equalsIgnoreCase("application/json") && body != null && body.length > 0) {
            try {
                JsonNode node = JSON.readTree(body);
                String b64 = node.path("audio_base64").asText(null);
                if (b64 != null && !b64.isBlank()) {
                    body = Base64.getDecoder().decode(stripDataUriPrefix(b64));
                    mimeType = node.path("mime_type").asText("audio/wav");
                }
            } catch (IOException e) {
                throw new IllegalStateException("Failed to decode JSON audio response: " + e.getMessage(), e);
            }
        }

        if (body == null || body.length == 0) {
            throw new IllegalStateException("External audio API returned empty audio payload");
        }

        int sampleRate = LocalAudioCatalogProvider.DEFAULT_SAMPLE_RATE;
        double duration = 0.0;
        if (WavIO.isWav(body)) {
            try {
                AudioClip clip = WavIO.readWavBytes(body);
                sampleRate = clip.sampleRate();
                duration = clip.durationSeconds();
                mimeType = "audio/wav";
            } catch (IOException ignored) {
                // Keep raw bytes even if WAV metadata parsing fails.
            }
        }
        return new AudioOutput(
                PROVIDER_ID,
                modelId,
                taskType,
                mimeType.isBlank() ? "audio/wav" : mimeType,
                sampleRate,
                duration,
                elapsedMillis(startNanos),
                body,
                notes);
    }

    static URI resolveEndpointUri(String baseEndpoint, String path) {
        String base = baseEndpoint.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String normalizedPath = path.startsWith("/") ? path : "/" + path;
        if (base.endsWith(normalizedPath)) {
            return URI.create(base);
        }
        if (base.endsWith("/v1") && normalizedPath.startsWith("/v1/")) {
            return URI.create(base + normalizedPath.substring(3));
        }
        return URI.create(base + normalizedPath);
    }

    private static String requireEndpoint(Map<String, String> settings) {
        String endpoint = settings.get("endpointUrl");
        if (endpoint == null || endpoint.isBlank()) {
            endpoint = settings.get("baseUrl");
        }
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("providerSettings must include 'endpointUrl' for " + PROVIDER_ID);
        }
        return endpoint.trim();
    }

    private static boolean isElevenLabsMode(String endpoint, Map<String, String> settings, String modelId) {
        String style = settings.get("apiStyle");
        if (style != null && style.equalsIgnoreCase("elevenlabs")) {
            return true;
        }
        if (style != null && (style.equalsIgnoreCase("openai") || style.equalsIgnoreCase("custom"))) {
            return false;
        }
        return endpoint.toLowerCase(Locale.ROOT).contains("elevenlabs")
                || (modelId != null && modelId.toLowerCase(Locale.ROOT).startsWith("eleven_"));
    }

    private static Duration timeout(Map<String, String> settings) {
        String raw = settings.get("timeoutSeconds");
        if (raw != null && !raw.isBlank()) {
            try {
                long secs = Long.parseLong(raw.trim());
                if (secs > 0) {
                    return Duration.ofSeconds(secs);
                }
            } catch (NumberFormatException ignored) {
                // Fall back to default timeout.
            }
        }
        return Duration.ofSeconds(60);
    }

    private static String stripDataUriPrefix(String b64) {
        int comma = b64.indexOf(',');
        if (b64.startsWith("data:") && comma > 0) {
            return b64.substring(comma + 1).trim();
        }
        return b64.trim();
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

    private static long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
