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
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import net.talaatharb.khayalia.dto.StoryDtos.*;
import net.talaatharb.khayalia.persistence.JdbcStudioRepository;

/**
 * First-class AI Assistant service. Supports OpenAI-compatible local (Ollama/vLLM/llama.cpp) or cloud LLMs,
 * and degrades gracefully to a deterministic local production copilot when no LLM endpoint is configured.
 * Always stages proposed project edits as reviewable drafts rather than silently mutating approved work.
 */
@Slf4j
public class AiAssistantService {
    private final JdbcStudioRepository repository;
    private final StudioApplicationService studioService;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public AiAssistantService(JdbcStudioRepository repository, StudioApplicationService studioService, ObjectMapper mapper) {
        this.repository = repository;
        this.studioService = studioService;
        this.mapper = mapper;
    }

    public AiAssistResponse assist(AiAssistRequest request) {
        String contextSummary = buildProjectContext(request.projectId());
        var providerOpt = resolveLlmProvider(request.providerId());
        String effectiveProvider = providerOpt.map(p -> p.dto().providerId()).orElse("local-studio-copilot");
        String effectiveModel = (request.modelId() != null && !request.modelId().isBlank())
                ? request.modelId()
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
            return repository.findProviderConfig(providerId);
        }
        return repository.listProviderConfigs().stream()
                .filter(p -> "LLM".equalsIgnoreCase(p.dto().category()) && p.dto().enabled()
                        && p.dto().endpointUrl() != null && !p.dto().endpointUrl().isBlank())
                .findFirst();
    }

    private String callOpenAiCompatibleChat(JdbcStudioRepository.StoredProviderConfig cfg, String model,
                                            String contextSummary, String userPrompt) {
        try {
            String base = cfg.dto().endpointUrl().replaceAll("/+$", "");
            String url = base.endsWith("/chat/completions") ? base : base + "/chat/completions";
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
                    .timeout(Duration.ofSeconds(45))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            if (cfg.apiKey() != null && !cfg.apiKey().isBlank()) {
                req.header("Authorization", "Bearer " + cfg.apiKey().strip());
            }
            HttpResponse<String> resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = mapper.readTree(resp.body());
                JsonNode content = root.path("choices").path(0).path("message").path("content");
                if (!content.isMissingNode()) {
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

    private String buildProjectContext(UUID projectId) {
        if (projectId == null) {
            return "No active project selected.";
        }
        try {
            var p = studioService.getProject(projectId);
            return "Project: " + p.title() + " (rev " + p.revision() + ")\n"
                    + "Story Bible entries: " + p.storyBible().size()
                    + ", Scenes: " + p.scenes().size()
                    + ", Shots: " + p.shots().size()
                    + ", Storyboard panels: " + p.storyboardPanels().size()
                    + ", Assets: " + p.assets().size()
                    + ", Takes: " + p.takes().size()
                    + ", Timeline duration: " + String.format("%.1fs", p.timeline().totalDurationSeconds());
        } catch (Exception e) {
            return "Project lookup unavailable.";
        }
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
