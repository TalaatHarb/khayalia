package net.talaatharb.khayalia.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.khayalia.domain.StudioDomainException;
import net.talaatharb.khayalia.dto.AiDtos.*;
import net.talaatharb.khayalia.dto.MediaDtos.ProviderConfigDto;
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import net.talaatharb.khayalia.dto.StoryDtos.*;
import net.talaatharb.khayalia.persistence.JdbcStudioRepository;

/**
 * First-class AI Assistant service. Supports OpenAI-compatible local (Ollama/vLLM/llama.cpp) or cloud LLMs,
 * auto-discovers a local Ollama instance when no explicit LLM provider is configured,
 * and degrades gracefully to a deterministic local production copilot when no LLM endpoint is reachable.
 * Always stages proposed project edits as reviewable drafts rather than silently mutating approved work.
 */
@Slf4j
public class AiAssistantService {
    public static final String OLLAMA_PROVIDER_ID = "ollama-local";
    public static final String DEFAULT_OLLAMA_URL = "http://127.0.0.1:11434";
    private static final Duration OLLAMA_DISCOVERY_CONNECT_TIMEOUT = Duration.ofMillis(1500);
    private static final Duration OLLAMA_DISCOVERY_READ_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration OLLAMA_DISCOVERY_CACHE_TTL = Duration.ofSeconds(30);
    private static final Duration LOCAL_LLM_READ_TIMEOUT = Duration.ofSeconds(90);
    private static final Duration EXTERNAL_LLM_READ_TIMEOUT = Duration.ofSeconds(45);
    static final int MAX_PROJECT_CONTEXT_CHARS = 2000;

    private static final List<String> EMBEDDING_PREFIXES = List.of(
            "nomic-embed", "mxbai-embed", "bge-", "all-minilm"
    );
    private static final List<String> PREFERRED_CHAT_PREFIXES = List.of(
            "qwen", "llama", "gemma", "mistral", "phi", "deepseek"
    );
    private static final List<String> SPECIALIZED_MODALITY_MARKERS = List.of(
            "llava", "moondream", "bakllava", "minicpm-v", "whisper", "-vision", "-audio", "-omni", "omni:", "vision:"
    );

    private static final HttpClient OLLAMA_DISCOVERY_HTTP = HttpClient.newBuilder()
            .connectTimeout(OLLAMA_DISCOVERY_CONNECT_TIMEOUT)
            .build();
    private static final ObjectMapper SHARED_MAPPER = new ObjectMapper();
    private static final Object DISCOVERY_CACHE_LOCK = new Object();
    private static String cachedOllamaBaseUrl;
    private static List<String> cachedOllamaModels = List.of();
    private static Instant cachedOllamaAt;

    private final JdbcStudioRepository repository;
    private final StudioApplicationService studioService;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public AiAssistantService(JdbcStudioRepository repository, StudioApplicationService studioService, ObjectMapper mapper) {
        this.repository = repository;
        this.studioService = studioService;
        this.mapper = mapper;
    }

    /**
     * Resolves the configured local Ollama base URL from {@code khayalia.ollama.url} system property,
     * {@code OLLAMA_HOST} environment variable, or defaults to {@code http://127.0.0.1:11434}.
     */
    public static String resolveOllamaBaseUrl() {
        String prop = System.getProperty("khayalia.ollama.url");
        String raw = (prop != null && !prop.isBlank()) ? prop : System.getenv("OLLAMA_HOST");
        if (raw == null || raw.isBlank()) {
            return DEFAULT_OLLAMA_URL;
        }
        String normalized = raw.trim().replaceAll("/+$", "");
        if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) {
            normalized = "http://" + normalized;
        }
        // Ollama servers often bind OLLAMA_HOST=0.0.0.0:11434; connect via loopback.
        normalized = normalized.replace("://0.0.0.0", "://127.0.0.1");
        if (normalized.endsWith("/v1")) {
            normalized = normalized.substring(0, normalized.length() - 3);
        }
        return normalized;
    }

    /**
     * Queries local Ollama ({@code GET /api/tags}) with short timeouts and a 30-second cache,
     * returning chat-capable models ordered with general chat families first and embedding-only models excluded.
     */
    public List<String> discoverLocalOllamaModels() {
        return probeLocalOllamaModels(this.mapper);
    }

    /**
     * Static cached probe shared by {@link StudioApplicationService#capabilities(String)} and {@link AiAssistantService}.
     */
    public static List<String> probeLocalOllamaModels() {
        return probeLocalOllamaModels(SHARED_MAPPER);
    }

    static void clearOllamaDiscoveryCache() {
        synchronized (DISCOVERY_CACHE_LOCK) {
            cachedOllamaBaseUrl = null;
            cachedOllamaModels = List.of();
            cachedOllamaAt = null;
        }
    }

    private static List<String> probeLocalOllamaModels(ObjectMapper jsonMapper) {
        String baseUrl = resolveOllamaBaseUrl();
        Instant now = Instant.now();
        synchronized (DISCOVERY_CACHE_LOCK) {
            if (cachedOllamaAt != null
                    && baseUrl.equals(cachedOllamaBaseUrl)
                    && now.isBefore(cachedOllamaAt.plus(OLLAMA_DISCOVERY_CACHE_TTL))) {
                return cachedOllamaModels;
            }
        }

        List<String> discovered = List.of();
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/tags"))
                    .timeout(OLLAMA_DISCOVERY_READ_TIMEOUT)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = OLLAMA_DISCOVERY_HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300 && response.body() != null) {
                JsonNode root = jsonMapper.readTree(response.body());
                discovered = parseAndRankOllamaModels(root);
            }
        } catch (Exception e) {
            log.debug("Local Ollama auto-discovery at {} unavailable: {}", baseUrl, e.getMessage());
        }

        synchronized (DISCOVERY_CACHE_LOCK) {
            cachedOllamaBaseUrl = baseUrl;
            cachedOllamaModels = discovered;
            cachedOllamaAt = Instant.now();
        }
        return discovered;
    }

    /**
     * Parses Ollama {@code /api/tags} JSON payload, filters out embedding-only models, and orders general chat models
     * ahead of audio/vision-only ones.
     */
    static List<String> parseAndRankOllamaModels(JsonNode tagsRoot) {
        if (tagsRoot == null) {
            return List.of();
        }
        JsonNode modelsNode = tagsRoot.path("models");
        if (!modelsNode.isArray()) {
            return List.of();
        }
        LinkedHashSet<String> filtered = new LinkedHashSet<>();
        for (JsonNode modelNode : modelsNode) {
            String name = modelNode.path("name").asText("").trim();
            if (name.isEmpty()) {
                continue;
            }
            if (isEmbeddingOnlyModel(name, modelNode.path("capabilities"))) {
                continue;
            }
            filtered.add(name);
        }
        List<String> ranked = new ArrayList<>(filtered);
        ranked.sort(Comparator.comparingInt(AiAssistantService::ollamaModelRank));
        return List.copyOf(ranked);
    }

    private static boolean isEmbeddingOnlyModel(String name, JsonNode capabilitiesNode) {
        if (capabilitiesNode != null && capabilitiesNode.isArray() && !capabilitiesNode.isEmpty()) {
            boolean hasEmbedding = false;
            boolean hasCompletion = false;
            for (JsonNode cap : capabilitiesNode) {
                String value = cap.asText("").trim().toLowerCase(Locale.ROOT);
                if ("embedding".equals(value) || "embeddings".equals(value)) {
                    hasEmbedding = true;
                } else if ("completion".equals(value)) {
                    hasCompletion = true;
                }
            }
            if (hasEmbedding && !hasCompletion) {
                return true;
            }
        }
        String shortName = shortLowerModelName(name);
        for (String prefix : EMBEDDING_PREFIXES) {
            if (shortName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static int ollamaModelRank(String name) {
        String shortName = shortLowerModelName(name);
        boolean specialized = false;
        for (String marker : SPECIALIZED_MODALITY_MARKERS) {
            if (shortName.contains(marker)) {
                specialized = true;
                break;
            }
        }
        if (!specialized) {
            for (String prefix : PREFERRED_CHAT_PREFIXES) {
                if (shortName.startsWith(prefix)) {
                    return 0;
                }
            }
            return 1;
        }
        return 2;
    }

    private static String shortLowerModelName(String name) {
        String lower = name.trim().toLowerCase(Locale.ROOT);
        int slash = lower.lastIndexOf('/');
        return slash >= 0 && slash + 1 < lower.length() ? lower.substring(slash + 1) : lower;
    }

    public AiAssistResponse assist(AiAssistRequest request) {
        String contextSummary = buildProjectContext(request.projectId());
        var providerOpt = resolveLlmProvider(request.providerId());
        String effectiveProvider = providerOpt.map(p -> p.dto().providerId()).orElse("local-studio-copilot");
        String effectiveModel = (request.modelId() != null && !request.modelId().isBlank())
                ? request.modelId().trim()
                : providerOpt.map(p -> p.dto().defaultModel()).filter(m -> !m.isBlank()).orElse("rule-based-v1");

        String reply;
        if (providerOpt.isPresent() && providerOpt.get().dto().endpointUrl() != null
                && !providerOpt.get().dto().endpointUrl().isBlank()) {
            reply = callOpenAiCompatibleChat(providerOpt.get(), effectiveModel, contextSummary, request.prompt());
        } else {
            reply = localStudioAdvice(request, contextSummary);
        }

        List<AiProposalDto> createdProposals = new ArrayList<>();
        if (request.createProposal() && request.projectId() != null) {
            AiProposalDto proposal = buildDraftProposal(request, effectiveProvider, effectiveModel, reply);
            createdProposals.add(proposal);
        }
        return new AiAssistResponse(effectiveProvider, effectiveModel, reply, createdProposals, Instant.now());
    }

    public List<AiProposalDto> listProposals(UUID projectId) {
        return repository.listProposals(projectId);
    }

    public AiProposalDto decideProposal(UUID projectId, UUID proposalId, ProposalDecisionRequest decision) {
        AiProposalDto proposal = repository.findProposal(projectId, proposalId)
                .orElseThrow(() -> StudioDomainException.notFound("PROPOSAL_NOT_FOUND", "Proposal not found: " + proposalId));
        if (!"PENDING".equals(proposal.status())) {
            throw StudioDomainException.conflict("PROPOSAL_ALREADY_DECIDED", "Proposal already " + proposal.status());
        }
        if (!decision.accept()) {
            return repository.updateProposalStatus(projectId, proposalId, "REJECTED");
        }
        applyProposal(projectId, proposal);
        return repository.updateProposalStatus(projectId, proposalId, "ACCEPTED");
    }

    private void applyProposal(UUID projectId, AiProposalDto proposal) {
        Map<String, Object> payload = proposal.payload() == null ? Map.of() : proposal.payload();
        switch (proposal.type()) {
            case STORY_BIBLE_ENTRY -> {
                String catStr = String.valueOf(payload.getOrDefault("category", "CHARACTER"));
                StoryBibleCategory cat = StoryBibleCategory.valueOf(catStr);
                studioService.createStoryBibleEntry(projectId, new CreateStoryBibleEntryRequest(
                        cat,
                        String.valueOf(payload.getOrDefault("name", proposal.title())),
                        String.valueOf(payload.getOrDefault("summary", proposal.summary())),
                        String.valueOf(payload.getOrDefault("details", proposal.rationale())),
                        List.of("ai-proposed"),
                        Map.of(),
                        null
                ));
            }
            case SCREENPLAY_REVISION -> {
                var current = studioService.getScreenplay(projectId);
                String addition = String.valueOf(payload.getOrDefault("fountainAppend", "\n\n// AI Draft Note\n"));
                studioService.saveScreenplayRevision(projectId, new SaveScreenplayRequest(
                        current.title(),
                        current.fountainText() + addition,
                        "Accepted AI proposal: " + proposal.title(),
                        false
                ), "ai-proposal-accepted");
            }
            case SHOT_BREAKDOWN -> {
                var scenes = studioService.listScenes(projectId);
                UUID sceneId = scenes.isEmpty()
                        ? studioService.createScene(projectId, new CreateSceneRequest(1, "INT. STUDIO - DAY",
                        "Studio", "DAY", proposal.summary(), List.of(), List.of())).id()
                        : scenes.get(0).id();
                int nextOrder = studioService.listShots(projectId).size() + 1;
                studioService.createShot(projectId, new CreateShotRequest(
                        sceneId,
                        "SH-" + String.format("%02d", nextOrder),
                        nextOrder,
                        proposal.title(),
                        new ShotBriefDto(proposal.summary(), "Medium", "Eye-level", "Slow dolly in",
                                4.0, "16:9", List.of(proposal.rationale()), "Match Story Bible lighting",
                                List.of("IMAGE_GEN", "BLENDER")),
                        List.of()
                ));
            }
            case STORYBOARD_PROMPT -> {
                int nextOrder = studioService.listStoryboardPanels(projectId).size() + 1;
                studioService.createStoryboardPanel(projectId, new CreateStoryboardPanelRequest(
                        null, null, nextOrder, proposal.title(),
                        String.valueOf(payload.getOrDefault("visualPrompt", proposal.summary())),
                        "Slow push-in, golden rim light", "", 3.5, null
                ));
            }
            case CONTINUITY_NOTE, TIMELINE_SUGGESTION -> {
                studioService.createStoryBibleEntry(projectId, new CreateStoryBibleEntryRequest(
                        StoryBibleCategory.STYLE_NOTE,
                        proposal.title(),
                        proposal.summary(),
                        proposal.rationale(),
                        List.of("continuity", "ai-proposed"),
                        Map.of(),
                        null
                ));
            }
        }
    }

    private AiProposalDto buildDraftProposal(AiAssistRequest request, String providerId, String modelId, String reply) {
        String section = request.contextSection() == null ? "STORY" : request.contextSection().toUpperCase(Locale.ROOT);
        AiProposalType type = switch (section) {
            case "SCENES", "SHOTS" -> AiProposalType.SHOT_BREAKDOWN;
            case "STORYBOARD" -> AiProposalType.STORYBOARD_PROMPT;
            case "REVIEW" -> AiProposalType.CONTINUITY_NOTE;
            case "TIMELINE" -> AiProposalType.TIMELINE_SUGGESTION;
            default -> request.prompt().toLowerCase(Locale.ROOT).contains("screenplay")
                    ? AiProposalType.SCREENPLAY_REVISION
                    : AiProposalType.STORY_BIBLE_ENTRY;
        };
        String title = "Draft: " + (request.prompt().length() > 48
                ? request.prompt().substring(0, 48).trim() + "..." : request.prompt().trim());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("prompt", request.prompt());
        payload.put("visualPrompt", request.prompt());
        payload.put("fountainAppend", "\n\n/* AI Proposal: " + request.prompt() + " */\n" + reply + "\n");
        payload.put("category", "WORLD_RULE");
        payload.put("name", title);
        payload.put("summary", reply.length() > 220 ? reply.substring(0, 220) + "..." : reply);
        payload.put("details", reply);
        return repository.insertProposal(request.projectId(), type, title,
                reply.length() > 220 ? reply.substring(0, 220) + "..." : reply,
                "Proposed from " + section + " context; awaiting explicit human approval.",
                payload, providerId, modelId);
    }

    private Optional<JdbcStudioRepository.StoredProviderConfig> resolveLlmProvider(String providerId) {
        if (providerId != null && !providerId.isBlank()) {
            String trimmed = providerId.trim();
            Optional<JdbcStudioRepository.StoredProviderConfig> stored = repository.findProviderConfig(trimmed)
                    .filter(p -> p.dto().enabled()
                            && p.dto().endpointUrl() != null && !p.dto().endpointUrl().isBlank());
            if (stored.isPresent()) {
                return stored;
            }
            if (OLLAMA_PROVIDER_ID.equalsIgnoreCase(trimmed)) {
                return autoDiscoverOllamaProvider();
            }
            return repository.findProviderConfig(trimmed);
        }
        Optional<JdbcStudioRepository.StoredProviderConfig> configured = repository.listProviderConfigs().stream()
                .filter(p -> "LLM".equalsIgnoreCase(p.dto().category()) && p.dto().enabled()
                        && p.dto().endpointUrl() != null && !p.dto().endpointUrl().isBlank())
                .findFirst();
        if (configured.isPresent()) {
            return configured;
        }
        return autoDiscoverOllamaProvider();
    }

    private Optional<JdbcStudioRepository.StoredProviderConfig> autoDiscoverOllamaProvider() {
        List<String> models = discoverLocalOllamaModels();
        if (models.isEmpty()) {
            return Optional.empty();
        }
        ProviderConfigDto dto = new ProviderConfigDto(
                OLLAMA_PROVIDER_ID,
                "Local Ollama LLM (Auto-Detected)",
                "LLM",
                "LOCAL",
                resolveOllamaBaseUrl() + "/v1",
                models.get(0),
                false,
                true,
                Map.of("autoDiscovered", "true")
        );
        return Optional.of(new JdbcStudioRepository.StoredProviderConfig(dto, null));
    }

    private String callOpenAiCompatibleChat(JdbcStudioRepository.StoredProviderConfig cfg, String model,
                                            String contextSummary, String userPrompt) {
        try {
            String base = cfg.dto().endpointUrl().trim().replaceAll("/+$", "");
            boolean isLocalOllama = OLLAMA_PROVIDER_ID.equalsIgnoreCase(cfg.dto().providerId())
                    || "LOCAL".equalsIgnoreCase(cfg.dto().locality())
                    || base.contains("11434");
            String url;
            if (base.endsWith("/chat/completions")) {
                url = base;
            } else if (isLocalOllama && !base.endsWith("/v1")) {
                url = base + "/v1/chat/completions";
            } else {
                url = base + "/chat/completions";
            }
            Duration readTimeout = isLocalOllama ? LOCAL_LLM_READ_TIMEOUT : EXTERNAL_LLM_READ_TIMEOUT;
            Map<String, Object> body = Map.of(
                    "model", model,
                    "messages", List.of(
                            Map.of("role", "system", "content",
                                    "You are Khayalia Studio's creative production assistant. Be concise, practical, "
                                            + "and respect continuity.\n\nProject context:\n" + contextSummary),
                            Map.of("role", "user", "content", userPrompt)
                    )
            );
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(readTimeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            if (cfg.apiKey() != null && !cfg.apiKey().isBlank()) {
                req.header("Authorization", "Bearer " + cfg.apiKey().strip());
            }
            HttpResponse<String> resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = mapper.readTree(resp.body());
                JsonNode content = root.path("choices").path(0).path("message").path("content");
                if (!content.isMissingNode() && !content.asText("").isBlank()) {
                    return content.asText();
                }
            }
            log.warn("LLM endpoint returned HTTP {}, falling back to local studio copilot", resp.statusCode());
        } catch (Exception e) {
            log.warn("LLM request failed ({}), falling back to local studio copilot", e.getMessage());
        }
        return "[LLM endpoint unreachable; local copilot response]\n" + localStudioAdvice(
                new AiAssistRequest(null, null, null, userPrompt, "PROJECT", false), contextSummary);
    }

    String buildProjectContext(UUID projectId) {
        if (projectId == null) {
            return "No active project selected.";
        }
        try {
            var p = studioService.getProject(projectId);
            StringBuilder sb = new StringBuilder();
            sb.append("Project: ").append(p.title()).append(" (rev ").append(p.revision()).append(")\n");
            if (p.description() != null && !p.description().isBlank()) {
                sb.append("Logline: ").append(truncateText(p.description().trim(), 240)).append("\n");
            }
            double timelineDur = p.timeline() != null ? p.timeline().totalDurationSeconds() : 0.0;
            sb.append("Summary: ")
                    .append(p.storyBible().size()).append(" Story Bible entries, ")
                    .append(p.scenes().size()).append(" Scenes, ")
                    .append(p.shots().size()).append(" Shots, ")
                    .append(p.storyboardPanels().size()).append(" Panels, ")
                    .append(p.assets().size()).append(" Assets, ")
                    .append(p.takes().size()).append(" Takes, ")
                    .append("Timeline ").append(String.format(Locale.US, "%.1fs", timelineDur)).append("\n");

            if (!p.storyBible().isEmpty()) {
                sb.append("Story Bible:\n");
                for (StoryBibleEntryDto entry : p.storyBible()) {
                    String line = "- [" + entry.category() + "] " + entry.name()
                            + (entry.summary() != null && !entry.summary().isBlank()
                            ? ": " + truncateText(entry.summary().trim(), 100) : "")
                            + "\n";
                    if (sb.length() + line.length() > MAX_PROJECT_CONTEXT_CHARS - 350) break;
                    sb.append(line);
                }
            }

            if (!p.scenes().isEmpty()) {
                sb.append("Scenes:\n");
                for (SceneDto scene : p.scenes()) {
                    String line = "- Sc " + scene.sceneNumber() + ": " + scene.heading()
                            + (scene.synopsis() != null && !scene.synopsis().isBlank()
                            ? " — " + truncateText(scene.synopsis().trim(), 80) : "")
                            + "\n";
                    if (sb.length() + line.length() > MAX_PROJECT_CONTEXT_CHARS - 200) break;
                    sb.append(line);
                }
            }

            if (!p.shots().isEmpty()) {
                sb.append("Shots:\n");
                for (ShotDto shot : p.shots()) {
                    String line = "- " + shot.shotCode() + " [" + shot.state() + "]: "
                            + truncateText(shot.title(), 70) + "\n";
                    if (sb.length() + line.length() > MAX_PROJECT_CONTEXT_CHARS - 4) break;
                    sb.append(line);
                }
            }

            String result = sb.toString().trim();
            if (result.length() > MAX_PROJECT_CONTEXT_CHARS) {
                return result.substring(0, MAX_PROJECT_CONTEXT_CHARS - 3) + "...";
            }
            return result;
        } catch (Exception e) {
            return "Project lookup unavailable.";
        }
    }

    private static String truncateText(String text, int maxLen) {
        if (text == null) return "";
        String normalized = text.replaceAll("\\s+", " ").trim();
        if (normalized.length() <= maxLen) return normalized;
        return normalized.substring(0, Math.max(0, maxLen - 3)).trim() + "...";
    }

    private static String localStudioAdvice(AiAssistRequest request, String contextSummary) {
        String section = request.contextSection() == null ? "PROJECT" : request.contextSection().toUpperCase(Locale.ROOT);
        return """
                Khayalia Local Production Copilot (%s)
                %s

                Recommendation for: "%s"
                1. Keep canonical character/location details anchored in the Story Bible before generating panels.
                2. Link approved Asset Versions by ID into each Shot Brief so takes preserve exact provenance.
                3. Generate candidate takes via Local/External Image or Audio studios (or connected MCP tools), run Technical QC, then approve explicitly before adding to the Timeline.

                Tip: Configure an Ollama (http://127.0.0.1:11434/v1) or OpenAI-compatible LLM provider in AI & Settings for live generative writing.
                """.formatted(section, contextSummary, request.prompt());
    }
}
