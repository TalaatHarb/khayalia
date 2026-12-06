package net.talaatharb.khayalia.media.audio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import net.talaatharb.khayalia.dto.MediaDtos.AudioModelInfo;
import net.talaatharb.khayalia.dto.MediaDtos.AudioTaskType;
import net.talaatharb.khayalia.dto.MediaDtos.MusicGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttResultDto;
import net.talaatharb.khayalia.dto.MediaDtos.TtsRequest;
import net.talaatharb.khayalia.dto.MediaDtos.VoiceCloneRequest;
import net.talaatharb.khayalia.media.audio.onnx.KokoroOnnxRunner;
import net.talaatharb.khayalia.media.audio.onnx.MusicGenOnnxRunner;
import net.talaatharb.khayalia.media.audio.onnx.SupertonicOnnxRunner;

class AudioMediaFacadeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void wavIoRoundTripResamplingAndMultichannelDecode() throws IOException {
        int sampleRate = 24_000;
        double durationSec = 1.5;
        int totalSamples = (int) Math.round(sampleRate * durationSec);
        float[] samples = new float[totalSamples];
        for (int i = 0; i < totalSamples; i++) {
            samples[i] = (float) (0.5 * Math.sin(2.0 * Math.PI * 440.0 * i / sampleRate));
        }
        AudioClip original = new AudioClip(samples, sampleRate);

        byte[] wavBytes = WavIO.writeWavBytes(original);
        assertTrue(WavIO.isWav(wavBytes));
        assertEquals(44 + totalSamples * 2, wavBytes.length);

        AudioClip decoded = WavIO.readWavBytes(wavBytes);
        assertEquals(sampleRate, decoded.sampleRate());
        assertEquals(totalSamples, decoded.samples().length);
        assertEquals(durationSec, decoded.durationSeconds(), 1e-4);
        assertEquals(original.rms(), decoded.rms(), 1e-3);

        // Linear resampling down to 16 kHz and up to 48 kHz preserves duration and energy.
        AudioClip down = WavIO.resampleLinear(decoded, 16_000);
        assertEquals(16_000, down.sampleRate());
        assertEquals(durationSec, down.durationSeconds(), 1e-3);
        assertEquals(original.rms(), down.rms(), 2e-2);

        AudioClip up = WavIO.resampleLinear(down, 48_000);
        assertEquals(48_000, up.sampleRate());
        assertEquals(durationSec, up.durationSeconds(), 1e-3);

        // Stereo 32-bit IEEE float WAV downmixes cleanly to mono.
        byte[] stereoFloatWav = buildStereoFloat32Wav(8_000, 800, 0.4f, -0.2f);
        AudioClip downmixed = WavIO.readWavBytes(stereoFloatWav);
        assertEquals(8_000, downmixed.sampleRate());
        assertEquals(800, downmixed.samples().length);
        assertEquals(0.1f, downmixed.samples()[100], 1e-4f);
    }

    @Test
    void catalogExposesSttTtsModelsAndDetectsLocalCache(@TempDir Path tempCache) throws IOException {
        Path kokoroFile = tempCache.resolve("kokoro-82m").resolve("model_quantized.onnx");
        Files.createDirectories(kokoroFile.getParent());
        Files.writeString(kokoroFile, "stub-onnx-weights");

        LocalAudioCatalogProvider local = new LocalAudioCatalogProvider(List.of(tempCache));
        AudioMediaFacade facade = new AudioMediaFacade(List.of(local, new ExternalHttpAudioProvider()));

        List<AudioModelInfo> models = facade.listModels();
        Set<String> ids = models.stream().map(AudioModelInfo::id).collect(Collectors.toSet());

        assertTrue(ids.containsAll(List.of(
                LocalAudioCatalogProvider.MODEL_SYNTH_TTS,
                LocalAudioCatalogProvider.MODEL_SYNTH_CLONE,
                LocalAudioCatalogProvider.MODEL_SYNTH_MUSIC,
                LocalAudioCatalogProvider.MODEL_SYNTH_SFX,
                LocalAudioCatalogProvider.MODEL_ENERGY_STT,
                "kokoro-82m", "supertonic-3", "pocket-tts", "piper-en", "tiny-voca-ar",
                "pocket-clone", "chatterbox-clone", "musicgen-small",
                "stable-audio-music", "stable-audio-sfx",
                LocalAudioCatalogProvider.MODEL_WHISPER_CPP, "whistle-stt",
                LocalAudioCatalogProvider.LOCAL_SYNTH_MODEL_ID,
                "gpt-4o-mini-tts", "whisper-1", "external-voice-clone", "external-music-gen")));

        for (String builtinId : List.of(
                LocalAudioCatalogProvider.MODEL_SYNTH_TTS,
                LocalAudioCatalogProvider.MODEL_SYNTH_CLONE,
                LocalAudioCatalogProvider.MODEL_SYNTH_MUSIC,
                LocalAudioCatalogProvider.MODEL_SYNTH_SFX,
                LocalAudioCatalogProvider.MODEL_ENERGY_STT)) {
            AudioModelInfo info = models.stream().filter(m -> builtinId.equals(m.id())).findFirst().orElseThrow();
            assertTrue(info.installed(), builtinId + " must always be reported as installed");
            assertEquals("LOCAL", info.locality());
        }

        AudioModelInfo kokoro = models.stream().filter(m -> "kokoro-82m".equals(m.id())).findFirst().orElseThrow();
        assertTrue(kokoro.installed(), "kokoro-82m should be detected as installed in cache dir");
        assertFalse(kokoro.voices().isEmpty());

        AudioModelInfo musicGen = models.stream().filter(m -> "musicgen-small".equals(m.id())).findFirst().orElseThrow();
        assertFalse(musicGen.installed());
        assertEquals("CC-BY-NC-4.0", musicGen.license());
    }

    @Test
    void localTtsGeneratesPlayableWavScaledBySpeed() throws IOException {
        AudioMediaFacade facade = new AudioMediaFacade();

        TtsRequest normalReq = new TtsRequest(
                null, "local-audio", LocalAudioCatalogProvider.MODEL_SYNTH_TTS,
                "Welcome to Khayalia Studio, where stories come alive.",
                "af_heart", "en-us", 1.0, false, null);
        TtsRequest fastReq = new TtsRequest(
                null, "local-audio", LocalAudioCatalogProvider.MODEL_SYNTH_TTS,
                "Welcome to Khayalia Studio, where stories come alive.",
                "af_heart", "en-us", 1.8, false, null);

        Map<String, String> fastSettings = Map.of("useWindowsSpeech", "false");
        AudioOutput normal = facade.synthesizeSpeech(normalReq, fastSettings);
        AudioOutput fast = facade.synthesizeSpeech(fastReq, fastSettings);

        assertEquals("local-audio", normal.providerId());
        assertEquals(LocalAudioCatalogProvider.MODEL_SYNTH_TTS, normal.modelId());
        assertEquals(AudioTaskType.TTS, normal.taskType());
        assertEquals("audio/wav", normal.mimeType());
        assertTrue(WavIO.isWav(normal.wavBytes()));

        AudioClip normalClip = WavIO.readWavBytes(normal.wavBytes());
        AudioClip fastClip = WavIO.readWavBytes(fast.wavBytes());
        assertTrue(normalClip.durationSeconds() > 1.0);
        assertTrue(normalClip.rms() > 0.05);
        assertTrue(fastClip.durationSeconds() < normalClip.durationSeconds(),
                "Faster speed should produce shorter audio");
    }

    @Test
    void localVoiceCloneRejectsShortReferenceAndClonesValidReference() throws IOException {
        AudioMediaFacade facade = new AudioMediaFacade();

        // Reference shorter than 1.0 second must be rejected.
        byte[] shortRef = WavIO.writeWavBytes(sineClip(16_000, 0.5, 160.0));
        VoiceCloneRequest shortReq = new VoiceCloneRequest(
                null, "local-audio", "pocket-clone", "Testing short reference rejection.",
                null, null, 0.5, "en", false, null);
        IllegalArgumentException err = assertThrows(
                IllegalArgumentException.class,
                () -> facade.cloneVoice(shortReq, shortRef));
        assertTrue(err.getMessage().contains("1.0"), "Error should mention 1.0 second minimum");

        // Reference >= 1.0 second succeeds and produces playable WAV.
        byte[] validRef = WavIO.writeWavBytes(sineClip(24_000, 1.5, 140.0));
        VoiceCloneRequest validReq = new VoiceCloneRequest(
                null, "local-audio", "chatterbox-clone", "Action! Roll camera one.",
                null, null, 0.7, "en", false, null);
        AudioOutput out = facade.cloneVoice(validReq, validRef);

        assertEquals(AudioTaskType.VOICE_CLONE, out.taskType());
        assertEquals("audio/wav", out.mimeType());
        assertTrue(WavIO.isWav(out.wavBytes()));
        AudioClip clip = WavIO.readWavBytes(out.wavBytes());
        assertTrue(clip.durationSeconds() > 0.5);
        assertTrue(clip.rms() > 0.05);
        assertNotNull(out.notes());
        assertTrue(out.notes().contains("refF0="));
    }

    @Test
    void localMusicAndSfxGenerateDeterministicPlayableWavs(@TempDir Path emptyCache) throws IOException {
        // Use empty cache so test deterministically exercises built-in 24 kHz music/SFX synthesizer.
        AudioMediaFacade facade = new AudioMediaFacade(List.of(new LocalAudioCatalogProvider(List.of(emptyCache))));

        MusicGenerateRequest musicReq = new MusicGenerateRequest(
                null, "local-audio", "musicgen-small", AudioTaskType.MUSIC,
                "dark cinematic orchestral tension pad", 3.0, 42L, false, null);
        AudioOutput music1 = facade.generateMusicOrSfx(musicReq);
        AudioOutput music2 = facade.generateMusicOrSfx(musicReq);

        assertEquals(AudioTaskType.MUSIC, music1.taskType());
        assertEquals(24_000, music1.sampleRate());
        assertEquals(3.0, music1.durationSeconds(), 0.02);
        assertArrayEquals(music1.wavBytes(), music2.wavBytes(), "Same seed must produce deterministic music");
        assertTrue(WavIO.readWavBytes(music1.wavBytes()).rms() > 0.05);

        for (String prompt : List.of(
                "thunderous explosion impact",
                "swift wind whoosh sweep",
                "magical crystal bell chime",
                "deep spaceship engine drone")) {
            MusicGenerateRequest sfxReq = new MusicGenerateRequest(
                    null, "local-audio", LocalAudioCatalogProvider.MODEL_SYNTH_SFX, AudioTaskType.SFX,
                    prompt, 1.5, 99L, false, null);
            AudioOutput sfx = facade.generateMusicOrSfx(sfxReq);

            assertEquals(AudioTaskType.SFX, sfx.taskType());
            assertEquals(1.5, sfx.durationSeconds(), 0.02);
            assertTrue(WavIO.isWav(sfx.wavBytes()));
            assertTrue(WavIO.readWavBytes(sfx.wavBytes()).rms() > 0.02, "SFX should have non-zero energy for: " + prompt);
        }
    }

    @Test
    void localSttAnalyzesSpeechSegmentsWithWordTimings(@TempDir Path emptyCache) {
        // Use empty cache so test deterministically exercises built-in VAD/energy analyzer.
        AudioMediaFacade facade = new AudioMediaFacade(List.of(new LocalAudioCatalogProvider(List.of(emptyCache))));

        // Build two voiced bursts separated by 0.4s of silence.
        AudioClip burst1 = sineClip(16_000, 0.5, 220.0);
        AudioClip burst2 = sineClip(16_000, 0.6, 180.0);
        AudioClip combined = AudioClip.concat(16_000, 0.4, List.of(burst1, burst2));
        byte[] wavBytes = WavIO.writeWavBytes(combined);

        SttRequest sttReq = new SttRequest(null, "local-audio", "whistle-stt", null, null, "en", true);
        SttResultDto result = facade.transcribe(sttReq, wavBytes);

        assertEquals("local-audio", result.providerId());
        assertEquals("whistle-stt", result.modelId());
        assertEquals("en", result.detectedLanguage());
        assertNotNull(result.text());
        assertFalse(result.text().isBlank());
        assertEquals(2, result.words().size(), "Should detect two distinct speech segments");
        assertTrue(result.words().get(0).endSeconds() > result.words().get(0).startSeconds());
        assertTrue(result.words().get(1).startSeconds() > result.words().get(0).endSeconds());
    }

    @Test
    void onnxRunnersFallBackGracefullyWhenCacheIsEmptyOrCorrupt(@TempDir Path emptyCache, @TempDir Path corruptCache)
            throws IOException {
        try (KokoroOnnxRunner kokoro = new KokoroOnnxRunner(List.of(emptyCache));
                SupertonicOnnxRunner supertonic = new SupertonicOnnxRunner(List.of(emptyCache));
                MusicGenOnnxRunner musicGen = new MusicGenOnnxRunner(List.of(emptyCache))) {
            assertFalse(kokoro.isAvailable());
            assertFalse(supertonic.isAvailable());
            assertFalse(musicGen.isAvailable());
            assertTrue(kokoro.trySynthesize("Hello world.", "af_heart", "en-us", 1.0f).isEmpty());
            assertTrue(supertonic.trySynthesize("Hello world.", "F1", "en", 1.0f).isEmpty());
            assertTrue(musicGen.tryGenerate("ambient synth pad", 2.0, 42L).isEmpty());
        }

        // Stub/corrupt Kokoro files should fail ONNX open and fall back cleanly to built-in synth.
        Path kokoroDir = corruptCache.resolve("kokoro-82m");
        Files.createDirectories(kokoroDir.resolve("voices"));
        Files.writeString(kokoroDir.resolve("model_quantized.onnx"), "not-a-valid-onnx-model");
        Files.writeString(kokoroDir.resolve("tokenizer.json"), "{}");
        Files.write(kokoroDir.resolve("voices").resolve("af_heart.bin"), new byte[1024]);

        LocalAudioCatalogProvider local = new LocalAudioCatalogProvider(List.of(corruptCache));
        AudioMediaFacade facade = new AudioMediaFacade(List.of(local));
        Map<String, String> noSapi = Map.of("useWindowsSpeech", "false");

        AudioOutput kokoroOut = facade.synthesizeSpeech(
                new TtsRequest(null, "local-audio", "kokoro-82m", "Fallback check.", "af_heart", "en-us", 1.0, false, null),
                noSapi);
        assertTrue(WavIO.isWav(kokoroOut.wavBytes()));
        assertTrue(kokoroOut.notes().contains("formant-prosody"), "Should fall back to built-in synth on corrupt ONNX");

        AudioOutput supertonicOut = facade.synthesizeSpeech(
                new TtsRequest(null, "local-audio", "supertonic-3", "Fallback check.", "F1", "en", 1.0, false, null),
                noSapi);
        assertTrue(WavIO.isWav(supertonicOut.wavBytes()));
        assertTrue(supertonicOut.notes().contains("formant-prosody"));

        AudioOutput musicOut = facade.generateMusicOrSfx(
                new MusicGenerateRequest(null, "local-audio", "musicgen-small", AudioTaskType.MUSIC,
                        "gentle piano loop", 2.0, 7L, false, null));
        assertTrue(WavIO.isWav(musicOut.wavBytes()));
        assertTrue(musicOut.notes().contains("built-in local deterministic PCM synthesizer"));
    }

    @Test
    void whistleOutputParserHandlesCactusStdoutFormats() {
        String cactusOutput = "Loading whistle.cact...\r\n"
                + "Audio 16000 Hz, 2.1s\r\n"
                + "{\"text\":\"Hello Khayalia\",\"language\":\"en\",\"words\":[{\"word\":\"Hello\",\"start\":0.1,\"end\":0.5,\"probability\":0.98}]}\r\n";
        JsonNode parsed = LocalAudioCatalogProvider.parseWhistleOutputJson(cactusOutput);
        assertNotNull(parsed);
        assertEquals("Hello Khayalia", parsed.path("text").asText());
        assertEquals("en", parsed.path("language").asText());
        assertEquals(1, parsed.path("words").size());
    }

    @Test
    void externalHttpAudioProviderTtsAndSttAgainstStubServer() throws Exception {
        byte[] stubWav = WavIO.writeWavBytes(sineClip(22_050, 1.2, 330.0));
        AtomicReference<String> ttsAuthHeader = new AtomicReference<>();
        AtomicReference<JsonNode> ttsPayload = new AtomicReference<>();
        AtomicReference<String> sttAuthHeader = new AtomicReference<>();
        AtomicReference<String> sttContentType = new AtomicReference<>();
        AtomicReference<Integer> sttBodySize = new AtomicReference<>();
        AtomicReference<String> cloneAuthHeader = new AtomicReference<>();
        AtomicReference<String> musicAuthHeader = new AtomicReference<>();
        AtomicReference<JsonNode> musicPayload = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/v1/audio/speech", exchange -> {
                ttsAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] reqBytes = exchange.getRequestBody().readAllBytes();
                ttsPayload.set(JSON.readTree(reqBytes));
                exchange.getResponseHeaders().set("Content-Type", "audio/wav");
                exchange.sendResponseHeaders(200, stubWav.length);
                exchange.getResponseBody().write(stubWav);
                exchange.close();
            });
            server.createContext("/custom/voice-clone", exchange -> {
                cloneAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "audio/wav");
                exchange.sendResponseHeaders(200, stubWav.length);
                exchange.getResponseBody().write(stubWav);
                exchange.close();
            });
            server.createContext("/custom/music", exchange -> {
                musicAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
                musicPayload.set(JSON.readTree(exchange.getRequestBody().readAllBytes()));
                exchange.getResponseHeaders().set("Content-Type", "audio/wav");
                exchange.sendResponseHeaders(200, stubWav.length);
                exchange.getResponseBody().write(stubWav);
                exchange.close();
            });
            server.createContext("/v1/audio/transcriptions", exchange -> {
                sttAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
                sttContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
                byte[] reqBytes = exchange.getRequestBody().readAllBytes();
                sttBodySize.set(reqBytes.length);
                String jsonResp = """
                        {
                          "text": "Hello from Khayalia external stub",
                          "language": "en",
                          "words": [
                            {"word": "Hello", "start": 0.0, "end": 0.35, "probability": 0.98},
                            {"word": "Khayalia", "start": 0.40, "end": 0.95, "probability": 0.96}
                          ]
                        }
                        """;
                byte[] respBytes = jsonResp.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, respBytes.length);
                exchange.getResponseBody().write(respBytes);
                exchange.close();
            });
            server.start();

            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            Map<String, String> settings = Map.of(
                    "endpointUrl", baseUrl,
                    "voiceCloneEndpointUrl", baseUrl + "/custom/voice-clone",
                    "musicEndpointUrl", baseUrl + "/custom/music",
                    "apiKey", "test-secret-key");

            AudioMediaFacade facade = new AudioMediaFacade();

            // 1. External TTS
            TtsRequest ttsReq = new TtsRequest(
                    null, ExternalHttpAudioProvider.PROVIDER_ID, "gpt-4o-mini-tts",
                    "Hello from external TTS!", "nova", "en", 1.1, false, null);
            AudioOutput ttsOut = facade.synthesizeSpeech(ttsReq, settings);

            assertEquals("Bearer test-secret-key", ttsAuthHeader.get());
            assertEquals("gpt-4o-mini-tts", ttsPayload.get().path("model").asText());
            assertEquals("Hello from external TTS!", ttsPayload.get().path("input").asText());
            assertEquals("nova", ttsPayload.get().path("voice").asText());
            assertEquals("wav", ttsPayload.get().path("response_format").asText());

            assertEquals(ExternalHttpAudioProvider.PROVIDER_ID, ttsOut.providerId());
            assertEquals("audio/wav", ttsOut.mimeType());
            assertEquals(22_050, ttsOut.sampleRate());
            assertEquals(1.2, ttsOut.durationSeconds(), 0.01);
            assertArrayEquals(stubWav, ttsOut.wavBytes());

            // 2. External STT
            SttRequest sttReq = new SttRequest(
                    null, ExternalHttpAudioProvider.PROVIDER_ID, "whisper-1",
                    null, null, "en", true);
            SttResultDto sttOut = facade.transcribe(sttReq, stubWav, settings);

            assertEquals("Bearer test-secret-key", sttAuthHeader.get());
            assertTrue(sttContentType.get().startsWith("multipart/form-data; boundary="));
            assertTrue(sttBodySize.get() > stubWav.length);

            assertEquals(ExternalHttpAudioProvider.PROVIDER_ID, sttOut.providerId());
            assertEquals("whisper-1", sttOut.modelId());
            assertEquals("Hello from Khayalia external stub", sttOut.text());
            assertEquals("en", sttOut.detectedLanguage());
            assertEquals(2, sttOut.words().size());
            assertEquals("Khayalia", sttOut.words().get(1).word());
            assertEquals(0.95, sttOut.words().get(1).endSeconds(), 1e-4);

            // 3. External Voice Clone (configurable endpointUrl + Bearer auth)
            VoiceCloneRequest cloneReq = new VoiceCloneRequest(
                    null, ExternalHttpAudioProvider.PROVIDER_ID, "external-voice-clone",
                    "Cloned line from external endpoint.", null, null, 0.5, "en", false, null);
            AudioOutput cloneOut = facade.cloneVoice(cloneReq, stubWav, settings);
            assertEquals("Bearer test-secret-key", cloneAuthHeader.get());
            assertEquals(AudioTaskType.VOICE_CLONE, cloneOut.taskType());
            assertArrayEquals(stubWav, cloneOut.wavBytes());

            // 4. External Music Generation (configurable endpointUrl + Bearer auth)
            MusicGenerateRequest musicReq = new MusicGenerateRequest(
                    null, ExternalHttpAudioProvider.PROVIDER_ID, "external-music-gen",
                    AudioTaskType.MUSIC, "warm synth pad", 3.0, 7L, false, null);
            AudioOutput musicOut = facade.generateMusicOrSfx(musicReq, settings);
            assertEquals("Bearer test-secret-key", musicAuthHeader.get());
            assertEquals("warm synth pad", musicPayload.get().path("prompt").asText());
            assertEquals(AudioTaskType.MUSIC, musicOut.taskType());
            assertArrayEquals(stubWav, musicOut.wavBytes());
        } finally {
            server.stop(0);
        }
    }

    private static AudioClip sineClip(int sampleRate, double seconds, double freqHz) {
        int n = (int) Math.round(sampleRate * seconds);
        float[] samples = new float[n];
        for (int i = 0; i < n; i++) {
            samples[i] = (float) (0.5 * Math.sin(2.0 * Math.PI * freqHz * i / sampleRate));
        }
        return new AudioClip(samples, sampleRate);
    }

    private static byte[] buildStereoFloat32Wav(int sampleRate, int frames, float leftVal, float rightVal) {
        int channels = 2;
        int dataBytes = frames * channels * 4;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(36 + dataBytes);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 3); // IEEE float
        buf.putShort((short) channels);
        buf.putInt(sampleRate);
        buf.putInt(sampleRate * channels * 4);
        buf.putShort((short) (channels * 4));
        buf.putShort((short) 32);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataBytes);
        for (int i = 0; i < frames; i++) {
            buf.putFloat(leftVal);
            buf.putFloat(rightVal);
        }
        return buf.array();
    }
}
