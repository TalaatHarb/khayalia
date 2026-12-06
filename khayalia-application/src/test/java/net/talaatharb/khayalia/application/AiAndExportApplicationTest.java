package net.talaatharb.khayalia.application;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.talaatharb.khayalia.dto.AiDtos.AiAssistRequest;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectSettings;
import net.talaatharb.khayalia.dto.ApiDtos.ProviderCapability;
import net.talaatharb.khayalia.dto.MediaDtos.ProviderConfigDto;
import net.talaatharb.khayalia.dto.ProductionDtos.SceneDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotBriefDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotState;
import net.talaatharb.khayalia.dto.ProductionDtos.TimelineDto;
import net.talaatharb.khayalia.dto.StoryDtos.StoryBibleCategory;
import net.talaatharb.khayalia.dto.StoryDtos.StoryBibleEntryDto;
import net.talaatharb.khayalia.media.audio.AudioMediaFacade;
import net.talaatharb.khayalia.media.image.ImageMediaFacade;
import net.talaatharb.khayalia.persistence.JdbcStudioRepository;
import net.talaatharb.khayalia.persistence.LocalMediaStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AiAndExportApplicationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @AfterEach
    void cleanupOllamaProp() {
        System.clearProperty("khayalia.ollama.url");
        AiAssistantService.clearOllamaDiscoveryCache();
    }

    @Test
    void parseAndRankOllamaModelsFiltersEmbeddingsAndPrefersChatModels() throws Exception {
        String tagsJson = """
                {
                  "models": [
                    { "name": "nomic-embed-text:latest" },
                    { "name": "mxbai-embed-large:latest" },
                    { "name": "bge-m3:latest" },
                    { "name": "all-minilm:latest" },
                    { "name": "custom-embedder:v1", "capabilities": ["embedding"] },
                    { "name": "lfm3-omni:latest", "capabilities": ["completion", "audio"] },
                    { "name": "llava:13b" },
                    { "name": "qwen2.5:3b", "capabilities": ["completion", "embedding"] },
                    { "name": "llama3.2:latest" }
                  ]
                }
                """;
        List<String> ranked = AiAssistantService.parseAndRankOllamaModels(MAPPER.readTree(tagsJson));
        assertEquals(List.of("qwen2.5:3b", "llama3.2:latest", "lfm3-omni:latest", "llava:13b"), ranked);
    }

    @Test
    void autoDiscoversLocalOllamaCachesTagsAndRoutesAssistWithProjectContext() throws Exception {
        AtomicInteger tagsHits = new AtomicInteger();
        AtomicReference<String> capturedChatBody = new AtomicReference<>();

        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/api/tags", exchange -> {
            tagsHits.incrementAndGet();
            byte[] resp = """
                    {"models":[
                      {"name":"nomic-embed-text:latest"},
                      {"name":"lfm3-omni:latest"},
                      {"name":"qwen2.5:3b"}
                    ]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        stub.createContext("/v1/chat/completions", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedChatBody.set(reqBody);
            byte[] resp = """
                    {"choices":[{"message":{"content":"Suggested closing shot: Layla lifts the Astrolabe Lantern."}}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        stub.start();
        try {
            String baseUrl = "http://127.0.0.1:" + stub.getAddress().getPort();
            System.setProperty("khayalia.ollama.url", baseUrl);
            AiAssistantService.clearOllamaDiscoveryCache();

            JdbcStudioRepository repo = mock(JdbcStudioRepository.class);
            StudioApplicationService studio = mock(StudioApplicationService.class);
            when(repo.listProviderConfigs()).thenReturn(List.of());

            UUID projectId = UUID.randomUUID();
            ProjectDetail detail = sampleProjectDetail(projectId);
            when(studio.getProject(projectId)).thenReturn(detail);

            AiAssistantService ai = new AiAssistantService(repo, studio, MAPPER);

            // Discovery returns ranked models and caches subsequent calls
            assertEquals(List.of("qwen2.5:3b", "lfm3-omni:latest"), ai.discoverLocalOllamaModels());
            assertEquals(List.of("qwen2.5:3b", "lfm3-omni:latest"), ai.discoverLocalOllamaModels());
            assertEquals(1, tagsHits.get(), "Ollama /api/tags result should be cached for 30s");

            // Assist automatically routes to ollama-local with grounded project context
            var resp = ai.assist(new AiAssistRequest(projectId, null, null,
                    "Propose a dramatic final beat", "SHOTS", false));
            assertEquals(AiAssistantService.OLLAMA_PROVIDER_ID, resp.providerId());
            assertEquals("qwen2.5:3b", resp.modelId());
            assertTrue(resp.reply().contains("Astrolabe Lantern"));

            String sentJson = capturedChatBody.get();
            assertNotNull(sentJson);
            assertTrue(sentJson.contains("The Golden Lantern"));
            assertTrue(sentJson.contains("Layla"));
            assertTrue(sentJson.contains("EXT. OBSERVATORY - NIGHT"));
            assertTrue(sentJson.contains("SC01-SH01"));

            // Project context length stays within 2000 chars
            String context = ai.buildProjectContext(projectId);
            assertTrue(context.length() <= AiAssistantService.MAX_PROJECT_CONTEXT_CHARS);
        } finally {
            stub.stop(0);
        }
    }

    @Test
    void explicitDbProviderTakesPrecedenceOverAutoDiscoveredOllama() throws Exception {
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/v1/chat/completions", exchange -> {
            byte[] resp = """
                    {"choices":[{"message":{"content":"Explicit cloud provider reply"}}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        stub.start();
        try {
            JdbcStudioRepository repo = mock(JdbcStudioRepository.class);
            StudioApplicationService studio = mock(StudioApplicationService.class);
            String endpoint = "http://127.0.0.1:" + stub.getAddress().getPort() + "/v1";
            var explicit = new JdbcStudioRepository.StoredProviderConfig(
                    new ProviderConfigDto("external-llm", "Explicit LLM", "LLM", "EXTERNAL",
                            endpoint, "gpt-4o-mini", true, true, Map.of()),
                    "test-key");
            when(repo.listProviderConfigs()).thenReturn(List.of(explicit));

            AiAssistantService ai = new AiAssistantService(repo, studio, MAPPER);
            var resp = ai.assist(new AiAssistRequest(null, null, null, "Hello", "STORY", false));
            assertEquals("external-llm", resp.providerId());
            assertEquals("gpt-4o-mini", resp.modelId());
            assertEquals("Explicit cloud provider reply", resp.reply());
        } finally {
            stub.stop(0);
        }
    }

    @Test
    void capabilitiesIncludesDetectedAndUnavailableOllamaProvider() {
        JdbcStudioRepository repo = mock(JdbcStudioRepository.class);
        LocalMediaStorage storage = mock(LocalMediaStorage.class);
        ImageMediaFacade imageFacade = mock(ImageMediaFacade.class);
        AudioMediaFacade audioFacade = mock(AudioMediaFacade.class);
        when(repo.listProviderConfigs()).thenReturn(List.of());
        when(imageFacade.listModels()).thenReturn(List.of());

        StudioApplicationService withOllama = new StudioApplicationService(
                repo, storage, imageFacade, audioFacade, MAPPER,
                () -> List.of("qwen2.5:3b", "lfm3-omni:latest"));
        ProviderCapability cap = withOllama.capabilities("LOCAL").providers().stream()
                .filter(p -> AiAssistantService.OLLAMA_PROVIDER_ID.equals(p.providerId()))
                .findFirst()
                .orElseThrow();
        assertTrue(cap.available());
        assertTrue(cap.configured());
        assertTrue(cap.modelFamily().contains("qwen2.5:3b"));
        assertTrue(cap.notes().contains("lfm3-omni:latest"));

        StudioApplicationService withoutOllama = new StudioApplicationService(
                repo, storage, imageFacade, audioFacade, MAPPER, List::of);
        ProviderCapability offlineCap = withoutOllama.capabilities("LOCAL").providers().stream()
                .filter(p -> AiAssistantService.OLLAMA_PROVIDER_ID.equals(p.providerId()))
                .findFirst()
                .orElseThrow();
        assertFalse(offlineCap.available());
        assertFalse(offlineCap.configured());
    }

    @Test
    void ffmpegExportCommandsSupportWavMixAndMultiTrackMp4() {
        var clip1 = new StudioApplicationService.TimelineAudioClip(Path.of("voice.wav"), 0.0, 3.0);
        var clip2 = new StudioApplicationService.TimelineAudioClip(Path.of("music.wav"), 1.5, 5.0);

        List<String> singleWav = StudioApplicationService.buildWavMixCommand(List.of(clip1), Path.of("out.wav"));
        assertTrue(singleWav.contains("pcm_s16le"));
        assertTrue(singleWav.contains("out.wav"));
        assertFalse(singleWav.contains("-filter_complex"));

        List<String> multiWav = StudioApplicationService.buildWavMixCommand(List.of(clip1, clip2), Path.of("mix.wav"));
        assertTrue(multiWav.contains("-filter_complex"));
        int fcIdx = multiWav.indexOf("-filter_complex");
        assertTrue(multiWav.get(fcIdx + 1).contains("amix=inputs=2"));
        assertTrue(multiWav.get(fcIdx + 1).contains("adelay=1500|1500"));

        List<String> videoOnlyMp4 = StudioApplicationService.buildMp4ExportCommand(
                Path.of("concat.txt"), List.of(), 1280, 720, 24.0, 6.0, Path.of("silent.mp4"));
        assertFalse(videoOnlyMp4.contains("-filter_complex"));
        assertFalse(videoOnlyMp4.contains("aac"));

        List<String> multiAudioMp4 = StudioApplicationService.buildMp4ExportCommand(
                Path.of("concat.txt"), List.of(clip1, clip2), 1280, 720, 24.0, 8.0, Path.of("movie.mp4"));
        assertTrue(multiAudioMp4.contains("-filter_complex"));
        assertTrue(multiAudioMp4.contains("aac"));
        int mp4FcIdx = multiAudioMp4.indexOf("-filter_complex");
        assertTrue(multiAudioMp4.get(mp4FcIdx + 1).contains("amix=inputs=2"));
        assertTrue(multiAudioMp4.get(mp4FcIdx + 1).contains("apad[aout]"));
    }

    private static ProjectDetail sampleProjectDetail(UUID projectId) {
        Instant now = Instant.now();
        UUID sceneId = UUID.randomUUID();
        var bible = List.of(new StoryBibleEntryDto(
                UUID.randomUUID(), projectId, StoryBibleCategory.CHARACTER,
                "Layla", "Young celestial cartographer with brass lantern",
                "Details", List.of("hero"), Map.of(), null, 1, now));
        var scenes = List.of(new SceneDto(
                sceneId, projectId, 1, "EXT. OBSERVATORY - NIGHT", "Observatory", "NIGHT",
                "Layla aligns the lantern with the North Star", List.of("Layla"), List.of("Lantern"), now));
        var shots = List.of(new ShotDto(
                UUID.randomUUID(), projectId, sceneId, "SC01-SH01", 1, "Wide establishing shot",
                ShotState.BRIEF_READY,
                new ShotBriefDto("Establish mood", "Wide", "Low", "Crane", 4.0, "16:9", List.of(), "", List.of()),
                List.of(), null, now));
        return new ProjectDetail(
                projectId, "The Golden Lantern", "A celestial cartographer unlocks an ancient observatory.",
                1L, ProjectSettings.defaults(), false, now, now,
                bible, null, scenes, shots, List.of(), List.of(), List.of(),
                new TimelineDto(projectId, 1, 12.0, List.of(), now));
    }
}
