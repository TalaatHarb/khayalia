package net.talaatharb.khayalia.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.khayalia.domain.ArtifactInvariants;
import net.talaatharb.khayalia.domain.ShotLifecycle;
import net.talaatharb.khayalia.domain.StudioDomainException;
import net.talaatharb.khayalia.dto.ApiDtos.*;
import net.talaatharb.khayalia.dto.MediaDtos.*;
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import net.talaatharb.khayalia.dto.StoryDtos.*;
import net.talaatharb.khayalia.media.audio.AudioMediaFacade;
import net.talaatharb.khayalia.media.image.ImageMediaFacade;
import net.talaatharb.khayalia.persistence.JdbcStudioRepository;
import net.talaatharb.khayalia.persistence.LocalMediaStorage;

/**
 * Core application service implementing Khayalia Studio's end-to-end production workflow.
 */
@Slf4j
public class StudioApplicationService {
    record TimelineAudioClip(Path path, double startSeconds, double durationSeconds) {}

    private final JdbcStudioRepository repo;
    private final LocalMediaStorage storage;
    private final ImageMediaFacade imageFacade;
    private final AudioMediaFacade audioFacade;
    private final ObjectMapper mapper;
    private final Supplier<List<String>> ollamaModelSupplier;

    public StudioApplicationService(JdbcStudioRepository repo, LocalMediaStorage storage,
                                    ImageMediaFacade imageFacade, AudioMediaFacade audioFacade,
                                    ObjectMapper mapper) {
        this(repo, storage, imageFacade, audioFacade, mapper, AiAssistantService::probeLocalOllamaModels);
    }

    public StudioApplicationService(JdbcStudioRepository repo, LocalMediaStorage storage,
                                    ImageMediaFacade imageFacade, AudioMediaFacade audioFacade,
                                    ObjectMapper mapper, Supplier<List<String>> ollamaModelSupplier) {
        this.repo = repo;
        this.storage = storage;
        this.imageFacade = imageFacade;
        this.audioFacade = audioFacade;
        this.mapper = mapper;
        this.ollamaModelSupplier = ollamaModelSupplier != null
                ? ollamaModelSupplier
                : AiAssistantService::probeLocalOllamaModels;
    }

    public CapabilitiesResponse capabilities(String deploymentMode) {
        List<ProviderCapability> providers = new ArrayList<>();
        var configured = new HashMap<String, JdbcStudioRepository.StoredProviderConfig>();
        for (var p : repo.listProviderConfigs()) {
            configured.put(p.dto().providerId(), p);
        }
        providers.add(new ProviderCapability("local-sketch", "Local Storyboard & Concept Renderer", "LOCAL",
                List.of("TEXT_TO_IMAGE", "IMG2IMG", "INPAINT", "INSTRUCTION"), true, true,
                "Khayalia Java2D Procedural", "Apache-2.0", "Always available offline without downloads"));
        providers.add(new ProviderCapability("local-sdcpp", "Local stable-diffusion.cpp (image-gen flow)", "LOCAL",
                List.of("TEXT_TO_IMAGE", "IMG2IMG", "INPAINT", "INSTRUCTION"),
                imageFacade.listModels().stream().anyMatch(m -> "local-sdcpp".equals(m.providerId()) && m.installed()),
                true, "SD 1.5 / LCM / FLUX.2 Klein", "Model-specific", "Runs sd-cli locally when weights are cached"));
        providers.add(new ProviderCapability("external-http-image", "External HTTP Image API (OpenAI-compatible)", "EXTERNAL",
                List.of("TEXT_TO_IMAGE", "IMG2IMG", "INPAINT"), true,
                configured.containsKey("external-http-image") && configured.get("external-http-image").dto().apiKeyConfigured(),
                "OpenAI / Stability / Custom", "BYOK", "Configure endpoint URL & API key in AI & Settings"));
        providers.add(new ProviderCapability("local-audio", "Local Audio Engine (stt-tts flow)", "LOCAL",
                List.of("TTS", "VOICE_CLONE", "MUSIC", "SFX", "STT"), true, true,
                "Kokoro / Pocket / Chatterbox / MusicGen / StableAudio / Whistle + Built-in Synth", "Apache-2.0 / Model-specific",
                "Local WAV synthesis works out-of-the-box; ONNX/Whistle models used when cached"));
        providers.add(new ProviderCapability("external-http-audio", "External HTTP Audio API (OpenAI / ElevenLabs)", "EXTERNAL",
                List.of("TTS", "VOICE_CLONE", "MUSIC", "SFX", "STT"), true,
                configured.containsKey("external-http-audio") && configured.get("external-http-audio").dto().apiKeyConfigured(),
                "OpenAI Audio / ElevenLabs / Custom", "BYOK", "Configure endpoint URL & API key in AI & Settings"));

        List<String> ollamaModels = List.of();
        try {
            List<String> detected = ollamaModelSupplier.get();
            if (detected != null) {
                ollamaModels = detected;
            }
        } catch (Exception e) {
            log.debug("Ollama auto-discovery probe failed in capabilities(): {}", e.getMessage());
        }
        boolean ollamaAvailable = !ollamaModels.isEmpty();
        boolean ollamaConfigured = ollamaAvailable || configured.containsKey(AiAssistantService.OLLAMA_PROVIDER_ID);
        String ollamaFamily = ollamaAvailable
                ? String.join(", ", ollamaModels.stream().limit(5).toList())
                : "No local chat models detected";
        String ollamaNotes = ollamaAvailable
                ? "Detected local Ollama models: " + String.join(", ", ollamaModels)
                : "Start Ollama on " + AiAssistantService.resolveOllamaBaseUrl()
                + " (e.g. ollama pull qwen2.5:3b) for automatic local AI assistance";
        providers.add(new ProviderCapability(AiAssistantService.OLLAMA_PROVIDER_ID,
                "Local Ollama LLM (Auto-Detected)", "LOCAL",
                List.of("STORY_ASSIST", "SHOT_BREAKDOWN", "CONTINUITY_QC", "DRAFT_PROPOSALS"),
                ollamaAvailable, ollamaConfigured, ollamaFamily, "Model-specific", ollamaNotes));

        providers.add(new ProviderCapability("local-studio-copilot", "Khayalia AI Assistant", "LOCAL",
                List.of("STORY_ASSIST", "SHOT_BREAKDOWN", "CONTINUITY_QC", "DRAFT_PROPOSALS"), true, true,
                "OpenAI-compatible LLM + Local Fallback", "Apache-2.0", "All agent edits are staged as reviewable proposals"));

        return new CapabilitiesResponse(
                "Khayalia Studio",
                "v1",
                deploymentMode,
                isExecutableAvailable("ffmpeg", "-version"),
                isExecutableAvailable("blender", "--version"),
                providers,
                "stdio: java -jar khayalia-mcp.jar (connects via KHAYALIA_SERVER_URL & KHAYALIA_API_TOKEN)"
        );
    }

    // ---- Projects ----
    public List<ProjectSummary> listProjects() {
        return repo.listProjects();
    }

    public ProjectDetail createProject(CreateProjectRequest request) {
        UUID id = repo.insertProject(request.title().trim(), request.description(), request.settings());
        repo.insertScreenplayRevision(id, request.title().trim(),
                "Title: " + request.title().trim() + "\nAuthor: Creator\n\nINT. OPENING SCENE - DAY\n\nDescribe the opening visual beat.\n",
                "Initial screenplay template", "owner", ApprovalStatus.DRAFT);
        return getProject(id);
    }

    public ProjectDetail getProject(UUID projectId) {
        ProjectSummary header = repo.findProjectHeader(projectId)
                .orElseThrow(() -> StudioDomainException.notFound("PROJECT_NOT_FOUND", "Project not found: " + projectId));
        return new ProjectDetail(
                header.id(),
                header.title(),
                header.description(),
                header.revision(),
                header.settings(),
                header.archived(),
                header.createdAt(),
                header.updatedAt(),
                repo.listStoryBible(projectId),
                repo.getScreenplay(projectId),
                repo.listScenes(projectId),
                repo.listShots(projectId),
                repo.listStoryboardPanels(projectId),
                repo.listAssets(projectId),
                repo.listTakes(projectId),
                repo.getTimeline(projectId)
        );
    }

    public ProjectDetail updateProject(UUID projectId, UpdateProjectRequest request) {
        repo.updateProject(projectId, request.title().trim(), request.description(), request.settings(),
                request.expectedRevision());
        return getProject(projectId);
    }

    public void archiveProject(UUID projectId) {
        repo.archiveProject(projectId);
    }

    public ExportPackageResult exportProjectPackage(UUID projectId) {
        ProjectDetail detail = getProject(projectId);
        try {
            String manifestJson = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(detail);
            Map<String, String> files = new LinkedHashMap<>();
            for (AssetDto asset : detail.assets()) {
                for (AssetVersionDto v : asset.versions()) {
                    files.put(asset.id() + "/v" + v.versionNumber() + "-" + v.fileName(), v.storagePath());
                }
            }
            var stored = storage.writeExportZip(projectId, manifestJson, files);
            return new ExportPackageResult(projectId, storage.resolvePath(stored.relativePath()).toString(),
                    stored.sha256(), stored.byteSize(), files.size() + 1, Instant.now());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to export project package", e);
        }
    }

    // ---- Story Bible & Screenplay ----
    public List<StoryBibleEntryDto> listStoryBible(UUID projectId) {
        requireProject(projectId);
        return repo.listStoryBible(projectId);
    }

    public StoryBibleEntryDto createStoryBibleEntry(UUID projectId, CreateStoryBibleEntryRequest req) {
        requireProject(projectId);
        return repo.insertStoryBibleEntry(projectId, req);
    }

    public StoryBibleEntryDto updateStoryBibleEntry(UUID projectId, UUID entryId, CreateStoryBibleEntryRequest req) {
        requireProject(projectId);
        return repo.updateStoryBibleEntry(projectId, entryId, req);
    }

    public void deleteStoryBibleEntry(UUID projectId, UUID entryId) {
        requireProject(projectId);
        repo.deleteStoryBibleEntry(projectId, entryId);
    }

    public ScreenplayDto getScreenplay(UUID projectId) {
        requireProject(projectId);
        return repo.getScreenplay(projectId);
    }

    public ScreenplayDto saveScreenplayRevision(UUID projectId, SaveScreenplayRequest req, String author) {
        requireProject(projectId);
        ApprovalStatus status = req.approve() ? ApprovalStatus.APPROVED : ApprovalStatus.DRAFT;
        return repo.insertScreenplayRevision(projectId, req.title().trim(), req.fountainText(),
                req.changeSummary(), author, status);
    }

    public FountainExportDto exportScreenplayFountain(UUID projectId) {
        ScreenplayDto sp = getScreenplay(projectId);
        String filename = sp.title().replaceAll("[^A-Za-z0-9._-]", "_") + ".fountain";
        return new FountainExportDto(projectId, filename, sp.fountainText());
    }

    // ---- Scenes & Shots ----
    public List<SceneDto> listScenes(UUID projectId) {
        requireProject(projectId);
        return repo.listScenes(projectId);
    }

    public SceneDto createScene(UUID projectId, CreateSceneRequest req) {
        requireProject(projectId);
        return repo.insertScene(projectId, req);
    }

    public void deleteScene(UUID projectId, UUID sceneId) {
        requireProject(projectId);
        repo.deleteScene(projectId, sceneId);
    }

    public List<ShotDto> listShots(UUID projectId) {
        requireProject(projectId);
        return repo.listShots(projectId);
    }

    public ShotDto createShot(UUID projectId, CreateShotRequest req) {
        requireProject(projectId);
        return repo.insertShot(projectId, req);
    }

    public ShotDto updateShot(UUID projectId, UUID shotId, UpdateShotRequest req) {
        ShotDto current = repo.findShot(projectId, shotId)
                .orElseThrow(() -> StudioDomainException.notFound("SHOT_NOT_FOUND", "Shot not found: " + shotId));
        ShotDto next = new ShotDto(
                current.id(),
                current.projectId(),
                current.sceneId(),
                current.shotCode(),
                req.orderIndex() != null ? req.orderIndex() : current.orderIndex(),
                req.title() != null && !req.title().isBlank() ? req.title() : current.title(),
                current.state(),
                req.brief() != null ? req.brief() : current.brief(),
                req.linkedAssetVersionIds() != null ? req.linkedAssetVersionIds() : current.linkedAssetVersionIds(),
                current.approvedTakeId(),
                Instant.now()
        );
        return repo.updateShot(projectId, shotId, next);
    }

    public ShotDto transitionShotState(UUID projectId, UUID shotId, TransitionShotStateRequest req) {
        ShotDto current = repo.findShot(projectId, shotId)
                .orElseThrow(() -> StudioDomainException.notFound("SHOT_NOT_FOUND", "Shot not found: " + shotId));
        ShotLifecycle.assertTransition(current.state(), req.targetState());
        ShotDto next = new ShotDto(current.id(), current.projectId(), current.sceneId(), current.shotCode(),
                current.orderIndex(), current.title(), req.targetState(), current.brief(),
                current.linkedAssetVersionIds(), current.approvedTakeId(), Instant.now());
        return repo.updateShot(projectId, shotId, next);
    }

    // ---- Storyboards ----
    public List<StoryboardPanelDto> listStoryboardPanels(UUID projectId) {
        requireProject(projectId);
        return repo.listStoryboardPanels(projectId);
    }

    public StoryboardPanelDto createStoryboardPanel(UUID projectId, CreateStoryboardPanelRequest req) {
        requireProject(projectId);
        return repo.insertStoryboardPanel(projectId, req);
    }

    public List<StoryboardPanelDto> reorderStoryboardPanels(UUID projectId, ReorderPanelsRequest req) {
        requireProject(projectId);
        return repo.reorderStoryboardPanels(projectId, req.panelIds() == null ? List.of() : req.panelIds());
    }

    // ---- Assets & Versions ----
    public List<AssetDto> listAssets(UUID projectId) {
        requireProject(projectId);
        return repo.listAssets(projectId);
    }

    public AssetDto createAsset(UUID projectId, CreateAssetRequest req) {
        requireProject(projectId);
        return repo.insertAsset(projectId, req);
    }

    public AssetVersionDto createAssetVersion(UUID projectId, UUID assetId, CreateAssetVersionRequest req) {
        requireProject(projectId);
        byte[] bytes = Base64.getDecoder().decode(req.base64Content());
        return storeAssetVersionBytes(projectId, assetId, req.label(), req.mimeType(), req.fileName(), bytes, req.provenance());
    }

    public AssetVersionDto storeAssetVersionBytes(UUID projectId, UUID assetId, String label, String mimeType,
                                                  String fileName, byte[] bytes, ProvenanceDto provenance) {
        int versionNumber = repo.nextAssetVersionNumber(assetId);
        var stored = storage.storeAssetFile(projectId, assetId, versionNumber, fileName, bytes);
        ProvenanceDto clean = ArtifactInvariants.sanitizeProvenance(provenance);
        return repo.insertAssetVersion(projectId, assetId, versionNumber, label, mimeType, fileName,
                stored.relativePath(), stored.sha256(), stored.byteSize(), clean);
    }

    public Map<String, String> getAssetVersionContent(UUID projectId, UUID versionId) {
        requireProject(projectId);
        AssetVersionDto version = repo.findAssetVersion(versionId)
                .orElseThrow(() -> StudioDomainException.notFound("ASSET_VERSION_NOT_FOUND", "Asset version not found: " + versionId));
        if (!storage.exists(version.storagePath())) {
            throw StudioDomainException.notFound("ASSET_FILE_MISSING", "Stored media file is missing: " + version.storagePath());
        }
        byte[] data = storage.readFile(version.storagePath());
        return Map.of(
                "versionId", version.id().toString(),
                "mimeType", version.mimeType(),
                "fileName", version.fileName(),
                "sha256", version.sha256(),
                "base64Content", Base64.getEncoder().encodeToString(data)
        );
    }

    public byte[] readAssetVersionBytes(UUID versionId) {
        AssetVersionDto version = repo.findAssetVersion(versionId)
                .orElseThrow(() -> StudioDomainException.notFound("ASSET_VERSION_NOT_FOUND", "Asset version not found: " + versionId));
        return storage.readFile(version.storagePath());
    }

    public AssetVersionDto approveAssetVersion(UUID projectId, UUID versionId, ApproveArtifactRequest req) {
        requireProject(projectId);
        AssetVersionDto existing = repo.findAssetVersion(versionId)
                .orElseThrow(() -> StudioDomainException.notFound("ASSET_VERSION_NOT_FOUND", "Asset version not found: " + versionId));
        if (existing.approvalStatus() == ApprovalStatus.APPROVED && req.status() != ApprovalStatus.SUPERSEDED) {
            ArtifactInvariants.assertMutable(existing.approvalStatus(), "Asset version " + existing.label());
        }
        return repo.updateAssetVersionApproval(versionId, req.status());
    }

    // ---- Takes, QC & Reviews ----
    public List<TakeDto> listTakes(UUID projectId) {
        requireProject(projectId);
        return repo.listTakes(projectId);
    }

    public TakeDto createTake(UUID projectId, CreateTakeRequest req) {
        ShotDto shot = repo.findShot(projectId, req.shotId())
                .orElseThrow(() -> StudioDomainException.notFound("SHOT_NOT_FOUND", "Shot not found: " + req.shotId()));
        ProvenanceDto prov = req.provenance();
        if (prov == null && req.mediaAssetVersionId() != null) {
            prov = repo.findAssetVersion(req.mediaAssetVersionId())
                    .map(AssetVersionDto::provenance)
                    .orElse(null);
        }
        if (prov == null) {
            prov = new ProvenanceDto("HUMAN", null, null, null, null, null, Map.of(),
                    req.mediaAssetVersionId() == null ? List.of() : List.of(req.mediaAssetVersionId()),
                    null, "Project", "studio-user", Instant.now());
        }
        TakeDto take = repo.insertTake(projectId, req, ArtifactInvariants.sanitizeProvenance(prov));
        if (shot.state() == ShotState.READY_TO_PRODUCE || shot.state() == ShotState.PRODUCING
                || shot.state() == ShotState.DRAFT || shot.state() == ShotState.BRIEF_READY) {
            ShotDto next = new ShotDto(shot.id(), shot.projectId(), shot.sceneId(), shot.shotCode(),
                    shot.orderIndex(), shot.title(), ShotState.CANDIDATE_REVIEW, shot.brief(),
                    shot.linkedAssetVersionIds(), shot.approvedTakeId(), Instant.now());
            repo.updateShot(projectId, shot.id(), next);
        }
        return take;
    }

    public TakeDto approveTake(UUID projectId, UUID takeId, ApproveArtifactRequest req, String reviewer) {
        TakeDto take = repo.findTake(projectId, takeId)
                .orElseThrow(() -> StudioDomainException.notFound("TAKE_NOT_FOUND", "Take not found: " + takeId));
        TakeDto updated = repo.updateTakeApproval(projectId, takeId, req.status());
        repo.insertReview(projectId, new CreateReviewRequest(takeId, "TAKE", ReviewType.HUMAN_QC,
                req.status() == ApprovalStatus.APPROVED ? "APPROVE" : "REQUEST_CHANGES",
                req.comment() == null || req.comment().isBlank() ? "Status set to " + req.status() : req.comment(),
                List.of(), null), reviewer);
        if (req.status() == ApprovalStatus.APPROVED) {
            repo.findShot(projectId, take.shotId()).ifPresent(shot -> {
                ShotDto next = new ShotDto(shot.id(), shot.projectId(), shot.sceneId(), shot.shotCode(),
                        shot.orderIndex(), shot.title(), ShotState.READY_FOR_ASSEMBLY, shot.brief(),
                        shot.linkedAssetVersionIds(), takeId, Instant.now());
                repo.updateShot(projectId, shot.id(), next);
            });
        }
        return updated;
    }

    public TechnicalQcResultDto runTechnicalQc(UUID projectId, UUID takeId) {
        TakeDto take = repo.findTake(projectId, takeId)
                .orElseThrow(() -> StudioDomainException.notFound("TAKE_NOT_FOUND", "Take not found: " + takeId));
        List<TechnicalQcCheck> checks = new ArrayList<>();
        checks.add(new TechnicalQcCheck("Duration > 0", take.durationSeconds() > 0,
                "Duration is " + take.durationSeconds() + "s"));
        checks.add(new TechnicalQcCheck("Provenance present", take.provenance() != null && take.provenance().origin() != null,
                take.provenance() != null ? "Origin: " + take.provenance().origin() : "Missing provenance metadata"));
        if (take.mediaAssetVersionId() != null) {
            var av = repo.findAssetVersion(take.mediaAssetVersionId());
            boolean exists = av.isPresent() && storage.exists(av.get().storagePath());
            checks.add(new TechnicalQcCheck("Media file readable", exists,
                    exists ? av.get().fileName() + " (" + av.get().byteSize() + " bytes)" : "Referenced media missing"));
            if (exists) {
                String actualHash = LocalMediaStorage.sha256(storage.readFile(av.get().storagePath()));
                boolean hashOk = actualHash.equalsIgnoreCase(av.get().sha256());
                checks.add(new TechnicalQcCheck("SHA-256 checksum valid", hashOk,
                        hashOk ? "Checksum verified" : "Checksum mismatch"));
            }
        } else {
            checks.add(new TechnicalQcCheck("Media asset linked", false, "No media asset version attached to take"));
        }
        boolean passed = checks.stream().allMatch(TechnicalQcCheck::passed);
        repo.insertReview(projectId, new CreateReviewRequest(takeId, "TAKE", ReviewType.TECHNICAL_QC,
                passed ? "COMMENT" : "REQUEST_CHANGES",
                passed ? "All technical QC checks passed." : "One or more technical QC checks failed.",
                checks.stream().map(c -> (c.passed() ? "[PASS] " : "[FAIL] ") + c.name() + ": " + c.detail()).toList(),
                1.0), "technical-qc");
        return new TechnicalQcResultDto(takeId, passed, checks, Instant.now());
    }

    public ReviewDto createReview(UUID projectId, CreateReviewRequest req, String reviewer) {
        requireProject(projectId);
        ArtifactInvariants.assertReviewDecisionAllowed(req.reviewType(), req.decision());
        return repo.insertReview(projectId, req, reviewer);
    }

    public List<ProductionJobDto> listJobs(UUID projectId) {
        requireProject(projectId);
        return repo.listJobs(projectId);
    }

    // ---- Timeline & Movie Export ----
    public TimelineDto getTimeline(UUID projectId) {
        requireProject(projectId);
        return repo.getTimeline(projectId);
    }

    public TimelineDto saveTimeline(UUID projectId, SaveTimelineRequest req) {
        requireProject(projectId);
        return repo.saveTimeline(projectId, req.clips() == null ? List.of() : req.clips());
    }

    public ExportMovieResultDto exportMovie(UUID projectId, ExportMovieRequest req) {
        ProjectDetail project = getProject(projectId);
        TimelineDto timeline = project.timeline();
        String format = (req.format() == null || req.format().isBlank()) ? "ANIMATIC_MP4" : req.format().toUpperCase(Locale.ROOT);
        int width = req.width() > 0 ? req.width() : project.settings().width();
        int height = req.height() > 0 ? req.height() : project.settings().height();
        double fps = req.frameRate() > 0 ? req.frameRate() : project.settings().frameRate();
        String baseName = (req.outputFileName() == null || req.outputFileName().isBlank())
                ? project.title().replaceAll("[^A-Za-z0-9._-]", "_") + "-export"
                : req.outputFileName().replaceAll("[^A-Za-z0-9._-]", "_");

        Path exportDir = storage.exportDirectory(projectId);

        if ("OTIO_JSON".equals(format) || !isExecutableAvailable("ffmpeg", "-version")) {
            return exportOtioManifest(projectId, timeline, exportDir, baseName + ".otio.json");
        }

        // Collect image frames & audio clips from timeline tracks
        List<Path> imagePaths = new ArrayList<>();
        List<Double> durations = new ArrayList<>();
        List<TimelineAudioClip> audioClips = new ArrayList<>();

        for (TimelineTrackDto track : timeline.tracks()) {
            for (TimelineClipDto clip : track.clips()) {
                UUID verId = clip.sourceAssetVersionId();
                if (verId == null && clip.sourceTakeId() != null) {
                    verId = project.takes().stream()
                            .filter(t -> t.id().equals(clip.sourceTakeId()))
                            .map(TakeDto::mediaAssetVersionId)
                            .filter(Objects::nonNull)
                            .findFirst().orElse(null);
                }
                if (verId == null) continue;
                var av = repo.findAssetVersion(verId);
                if (av.isEmpty() || !storage.exists(av.get().storagePath())) continue;
                Path path = storage.resolvePath(av.get().storagePath());
                if ("AUDIO".equalsIgnoreCase(track.type()) || av.get().mimeType().startsWith("audio/")) {
                    audioClips.add(new TimelineAudioClip(
                            path,
                            Math.max(0.0, clip.startSeconds()),
                            Math.max(0.1, clip.durationSeconds())));
                } else if (av.get().mimeType().startsWith("image/")) {
                    imagePaths.add(path);
                    durations.add(Math.max(0.5, clip.durationSeconds()));
                }
            }
        }
        audioClips.sort(Comparator.comparingDouble(TimelineAudioClip::startSeconds));

        if ("WAV_MIX".equals(format)) {
            return exportWavMix(projectId, timeline, audioClips, exportDir, baseName);
        }

        if (imagePaths.isEmpty()) {
            // Fallback to storyboard panel images
            for (StoryboardPanelDto p : project.storyboardPanels()) {
                if (p.imageAssetVersionId() != null) {
                    repo.findAssetVersion(p.imageAssetVersionId()).ifPresent(av -> {
                        if (storage.exists(av.storagePath()) && av.mimeType().startsWith("image/")) {
                            imagePaths.add(storage.resolvePath(av.storagePath()));
                            durations.add(Math.max(0.5, p.durationSeconds()));
                        }
                    });
                }
            }
        }

        if (imagePaths.isEmpty()) {
            return exportOtioManifest(projectId, timeline, exportDir, baseName + ".otio.json");
        }

        try {
            Path concatFile = exportDir.resolve(baseName + "-concat.txt");
            StringBuilder sb = new StringBuilder();
            double totalDur = 0;
            for (int i = 0; i < imagePaths.size(); i++) {
                String p = imagePaths.get(i).toAbsolutePath().toString().replace("\\", "/").replace("'", "'\\''");
                sb.append("file '").append(p).append("'\n");
                sb.append("duration ").append(String.format(Locale.US, "%.2f", durations.get(i))).append("\n");
                totalDur += durations.get(i);
            }
            // FFmpeg concat demuxer requires repeating the last image
            String last = imagePaths.get(imagePaths.size() - 1).toAbsolutePath().toString().replace("\\", "/").replace("'", "'\\''");
            sb.append("file '").append(last).append("'\n");
            Files.writeString(concatFile, sb.toString(), StandardCharsets.UTF_8);

            Path outMp4 = exportDir.resolve(baseName.endsWith(".mp4") ? baseName : baseName + ".mp4");
            List<String> cmd = buildMp4ExportCommand(concatFile, audioClips, width, height, fps, totalDur, outMp4);

            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            boolean finished = p.waitFor(90, TimeUnit.SECONDS);
            if (!finished || p.exitValue() != 0 || !Files.isRegularFile(outMp4)) {
                log.warn("FFmpeg export failed (exit={}): {}", finished ? p.exitValue() : -1, output);
                return exportOtioManifest(projectId, timeline, exportDir, baseName + ".otio.json");
            }
            long size = Files.size(outMp4);
            String audioNote = audioClips.isEmpty()
                    ? ""
                    : (audioClips.size() == 1 ? " with 1 audio clip" : " with " + audioClips.size() + " mixed audio clips");
            return new ExportMovieResultDto(projectId, "MP4", outMp4.toString(), true, size, totalDur,
                    "Exported " + imagePaths.size() + " visual clip(s)" + audioNote + " via FFmpeg.",
                    Instant.now());
        } catch (Exception e) {
            log.warn("FFmpeg export error: {}", e.getMessage());
            return exportOtioManifest(projectId, timeline, exportDir, baseName + ".otio.json");
        }
    }

    private ExportMovieResultDto exportWavMix(UUID projectId, TimelineDto timeline,
                                              List<TimelineAudioClip> audioClips, Path exportDir, String baseName) {
        if (audioClips.isEmpty()) {
            return exportOtioManifest(projectId, timeline, exportDir, baseName + ".otio.json");
        }
        try {
            Path outWav = exportDir.resolve(baseName.endsWith(".wav") ? baseName : baseName + ".wav");
            List<String> cmd = buildWavMixCommand(audioClips, outWav);
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            boolean finished = p.waitFor(90, TimeUnit.SECONDS);
            if (!finished || p.exitValue() != 0 || !Files.isRegularFile(outWav)) {
                log.warn("FFmpeg WAV_MIX export failed (exit={}): {}", finished ? p.exitValue() : -1, output);
                return exportOtioManifest(projectId, timeline, exportDir, baseName + ".otio.json");
            }
            long size = Files.size(outWav);
            double mixDuration = audioClips.stream()
                    .mapToDouble(c -> c.startSeconds() + c.durationSeconds())
                    .max()
                    .orElse(timeline.totalDurationSeconds());
            return new ExportMovieResultDto(projectId, "WAV_MIX", outWav.toString(), true, size, mixDuration,
                    "Exported " + audioClips.size() + " timeline audio clip(s) to WAV via FFmpeg.",
                    Instant.now());
        } catch (Exception e) {
            log.warn("FFmpeg WAV_MIX export error: {}", e.getMessage());
            return exportOtioManifest(projectId, timeline, exportDir, baseName + ".otio.json");
        }
    }

    static List<String> buildWavMixCommand(List<TimelineAudioClip> audioClips, Path outWav) {
        List<String> cmd = new ArrayList<>();
        cmd.add("ffmpeg");
        cmd.add("-y");
        for (TimelineAudioClip clip : audioClips) {
            cmd.add("-i");
            cmd.add(clip.path().toString());
        }
        if (audioClips.size() == 1 && audioClips.get(0).startSeconds() <= 0.01) {
            cmd.addAll(List.of("-vn", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", outWav.toString()));
            return cmd;
        }
        String filter = buildAudioMixFilter(audioClips, 0, false);
        cmd.addAll(List.of(
                "-filter_complex", filter,
                "-map", "[aout]",
                "-acodec", "pcm_s16le",
                "-ar", "44100",
                "-ac", "2",
                outWav.toString()
        ));
        return cmd;
    }

    static List<String> buildMp4ExportCommand(Path concatFile, List<TimelineAudioClip> audioClips,
                                              int width, int height, double fps, double totalDur, Path outMp4) {
        List<String> cmd = new ArrayList<>(List.of(
                "ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", concatFile.toString()
        ));
        for (TimelineAudioClip clip : audioClips) {
            cmd.add("-i");
            cmd.add(clip.path().toString());
        }
        String videoFilter = "scale=" + width + ":" + height
                + ":force_original_aspect_ratio=decrease,pad=" + width + ":" + height
                + ":(ow-iw)/2:(oh-ih)/2:color=#07152F";
        if (audioClips.isEmpty()) {
            cmd.addAll(List.of(
                    "-vf", videoFilter,
                    "-r", String.format(Locale.US, "%.2f", fps),
                    "-c:v", "libx264", "-pix_fmt", "yuv420p",
                    outMp4.toString()
            ));
            return cmd;
        }
        String audioFilter = buildAudioMixFilter(audioClips, 1, true);
        cmd.addAll(List.of(
                "-filter_complex", audioFilter,
                "-map", "0:v:0",
                "-map", "[aout]",
                "-vf", videoFilter,
                "-r", String.format(Locale.US, "%.2f", fps),
                "-c:v", "libx264", "-pix_fmt", "yuv420p",
                "-c:a", "aac",
                "-t", String.format(Locale.US, "%.2f", Math.max(0.5, totalDur)),
                outMp4.toString()
        ));
        return cmd;
    }

    static String buildAudioMixFilter(List<TimelineAudioClip> audioClips, int inputOffset, boolean padSilence) {
        StringBuilder filter = new StringBuilder();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < audioClips.size(); i++) {
            int inputIdx = inputOffset + i;
            long delayMs = Math.max(0L, Math.round(audioClips.get(i).startSeconds() * 1000.0));
            String label = "[a" + i + "]";
            filter.append("[").append(inputIdx).append(":a]aformat=sample_rates=44100:channel_layouts=stereo");
            if (delayMs > 0) {
                filter.append(",adelay=").append(delayMs).append("|").append(delayMs);
            }
            filter.append(label).append(";");
            labels.add(label);
        }
        if (audioClips.size() == 1) {
            filter.append(labels.get(0));
            filter.append(padSilence ? "apad[aout]" : "anull[aout]");
        } else {
            for (String label : labels) {
                filter.append(label);
            }
            filter.append("amix=inputs=").append(audioClips.size())
                    .append(":duration=longest:dropout_transition=0");
            if (padSilence) {
                filter.append(",apad");
            }
            filter.append("[aout]");
        }
        return filter.toString();
    }

    private ExportMovieResultDto exportOtioManifest(UUID projectId, TimelineDto timeline, Path exportDir, String fileName) {
        try {
            Map<String, Object> otio = new LinkedHashMap<>();
            otio.put("OTIO_SCHEMA", "Timeline.1");
            otio.put("name", "Khayalia Export " + projectId);
            otio.put("khayaliaTimeline", timeline);
            Path out = exportDir.resolve(fileName);
            byte[] bytes = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(otio);
            Files.write(out, bytes);
            return new ExportMovieResultDto(projectId, "OTIO_JSON", out.toString(), false, bytes.length,
                    timeline.totalDurationSeconds(),
                    "Exported OpenTimelineIO-compatible JSON timeline manifest.", Instant.now());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to write timeline export", e);
        }
    }

    // ---- Providers ----
    public List<ProviderConfigDto> listProviders() {
        return repo.listProviderConfigs().stream().map(JdbcStudioRepository.StoredProviderConfig::dto).toList();
    }

    public ProviderConfigDto saveProvider(SaveProviderConfigRequest request) {
        return repo.upsertProviderConfig(request);
    }

    // ---- Sample Short Film Seeder (Acceptance Test Vertical Slice) ----
    public ProjectDetail createSampleProject() {
        UUID projectId = repo.insertProject(
                "The Golden Lantern",
                "A 30-second vertical-slice short film: two characters, one nocturnal bazaar location, 3 scenes, 3 storyboarded shots, generated artwork & audio, approved takes, and an assembled timeline.",
                new ProjectSettings("1080p", "16:9", 24.0, 1280, 720, "en", "FILM")
        );

        // Story Bible
        repo.insertStoryBibleEntry(projectId, new CreateStoryBibleEntryRequest(
                StoryBibleCategory.CHARACTER, "Layla", "Young celestial cartographer",
                "Wears a midnight-navy cloak embroidered with luminous gold star charts. Carries a brass lantern.",
                List.of("protagonist", "hero"), Map.of("costume", "midnight-navy cloak", "voice", "warm alto"), null));
        repo.insertStoryBibleEntry(projectId, new CreateStoryBibleEntryRequest(
                StoryBibleCategory.CHARACTER, "Tarek", "Clockmaker and guide",
                "Gentle mentor with brass spectacles and a satchel of glowing mechanical gears.",
                List.of("mentor"), Map.of("costume", "amber vest", "voice", "calm baritone"), null));
        repo.insertStoryBibleEntry(projectId, new CreateStoryBibleEntryRequest(
                StoryBibleCategory.LOCATION, "Moonlit Observatory Courtyard", "Rooftop courtyard above old Cairo",
                "Midnight-navy night sky (#07152F) lit by warm golden lanterns (#E9B66D) and arched stone alcoves.",
                List.of("exterior", "night"), Map.of("palette", "#07152F, #E9B66D"), null));
        repo.insertStoryBibleEntry(projectId, new CreateStoryBibleEntryRequest(
                StoryBibleCategory.PROP, "Astrolabe Lantern", "Ancient brass lantern that projects starlight",
                "Glows brighter whenever aligned with the North Star.",
                List.of("hero-prop"), Map.of("material", "aged brass"), null));

        // Screenplay
        repo.insertScreenplayRevision(projectId, "The Golden Lantern", """
                Title: The Golden Lantern
                Credit: Written in Khayalia Studio
                Author: Khayalia Sample

                EXT. MOONLIT OBSERVATORY COURTYARD - NIGHT

                A deep midnight-navy sky glimmers over carved sandstone arches.
                Warm golden lanterns sway gently in the evening breeze.

                LAYLA (24) lifts the ASTROLABE LANTERN toward the horizon.

                LAYLA
                If the chart is true, the hidden arch opens at midnight.

                TAREK (58) steps beside her, adjusting his brass spectacles.

                TAREK
                Hold it steady, Layla. Light remembers what stone forgets.

                The lantern flares luminous gold, projecting a shimmering constellation across the courtyard.

                FADE OUT.
                """, "Seeded sample short film screenplay", "system", ApprovalStatus.APPROVED);

        // Scenes
        SceneDto s1 = repo.insertScene(projectId, new CreateSceneRequest(
                1, "EXT. MOONLIT OBSERVATORY COURTYARD - NIGHT", "Moonlit Observatory Courtyard", "NIGHT",
                "Layla raises the Astrolabe Lantern beneath the midnight sky.", List.of("Layla"), List.of("Astrolabe Lantern")));
        SceneDto s2 = repo.insertScene(projectId, new CreateSceneRequest(
                2, "EXT. OBSERVATORY ARCHWAY - CONTINUOUS", "Moonlit Observatory Courtyard", "NIGHT",
                "Tarek advises Layla as the lantern awakens.", List.of("Layla", "Tarek"), List.of("Astrolabe Lantern")));

        // Shots
        ShotDto sh1 = repo.insertShot(projectId, new CreateShotRequest(s1.id(), "SC01-SH01", 1,
                "Wide establishing shot of courtyard",
                new ShotBriefDto("Establish nocturnal setting and golden lantern mood", "Wide", "Low-angle", "Slow crane down",
                        4.0, "16:9", List.of("Midnight navy sky #07152F", "Luminous gold lanterns #E9B66D"),
                        "Layla enters from frame left", List.of("IMAGE_GEN", "BLENDER")), List.of()));
        ShotDto sh2 = repo.insertShot(projectId, new CreateShotRequest(s1.id(), "SC01-SH02", 2,
                "Medium close-up: Layla lifts the Astrolabe Lantern",
                new ShotBriefDto("Reveal hero character and hero prop", "Medium Close-Up", "Eye-level", "Slow push-in",
                        4.5, "16:9", List.of("Warm gold rim light on cloak", "Brass lantern glowing"),
                        "Matches wind direction from SH01", List.of("IMAGE_GEN", "VIDEO_GEN")), List.of()));
        ShotDto sh3 = repo.insertShot(projectId, new CreateShotRequest(s2.id(), "SC02-SH01", 3,
                "Constellation projection across sandstone arches",
                new ShotBriefDto("Climactic visual reveal", "Wide", "Slightly low", "Orbit left",
                        5.0, "16:9", List.of("Golden starlight beams across archway", "Layla and Tarek silhouetted"),
                        "Continuous lighting from SH02", List.of("BLENDER", "HYBRID")), List.of()));

        // Generate real local storyboard images & dialogue audio for the sample project so it's immediately playable!
        try {
            var img1 = imageFacade.generate(new ImageGenerateRequest(projectId, "local-sketch", "storyboard-cinematic",
                    "Wide nocturnal rooftop observatory courtyard, midnight navy sky, warm luminous gold lanterns swaying",
                    "", 640, 384, 4, 1.0, 101, false, null, null, null), Map.of());
            var asset1 = repo.insertAsset(projectId, new CreateAssetRequest(AssetCategory.STORYBOARD,
                    "SC01-SH01 Establishing Frame", "Wide observatory courtyard concept frame", List.of("scene-1", "concept")));
            var ver1 = storeAssetVersionBytes(projectId, asset1.id(), "v1 Concept", "image/png", "sc01-sh01.png",
                    img1.pngBytes(), new ProvenanceDto("AI_GENERATED", img1.providerId(), img1.modelId(),
                            "Wide nocturnal rooftop observatory courtyard", "", img1.effectiveSeed(),
                            Map.of("width", 640, "height", 384), List.of(), null, "Apache-2.0", "system", Instant.now()));
            repo.updateAssetVersionApproval(ver1.id(), ApprovalStatus.APPROVED);
            repo.insertStoryboardPanel(projectId, new CreateStoryboardPanelRequest(s1.id(), sh1.id(), 1,
                    "Panel 1: Observatory Courtyard", "Wide nocturnal rooftop observatory courtyard, golden lanterns",
                    "Slow crane down, 24mm lens", "(Ambient wind)", 4.0, ver1.id()));
            TakeDto take1 = createTake(projectId, new CreateTakeRequest(sh1.id(), "IMAGE_GEN", "Take 1 - Establishing",
                    ver1.id(), 4.0, ver1.provenance()));
            approveTake(projectId, take1.id(), new ApproveArtifactRequest(ApprovalStatus.APPROVED, "Approved establishing mood"), "system");

            var img2 = imageFacade.generate(new ImageGenerateRequest(projectId, "local-sketch", "storyboard-cinematic",
                    "Medium close-up of Layla lifting glowing golden brass astrolabe lantern under starry navy night",
                    "", 640, 384, 4, 1.0, 202, false, null, null, null), Map.of());
            var asset2 = repo.insertAsset(projectId, new CreateAssetRequest(AssetCategory.CHARACTER,
                    "Layla Lantern Keyframe", "Hero medium close-up with astrolabe lantern", List.of("layla", "hero")));
            var ver2 = storeAssetVersionBytes(projectId, asset2.id(), "v1 Keyframe", "image/png", "sc01-sh02.png",
                    img2.pngBytes(), new ProvenanceDto("AI_GENERATED", img2.providerId(), img2.modelId(),
                            "Layla lifting glowing golden brass astrolabe lantern", "", img2.effectiveSeed(),
                            Map.of("width", 640, "height", 384), List.of(), null, "Apache-2.0", "system", Instant.now()));
            repo.updateAssetVersionApproval(ver2.id(), ApprovalStatus.APPROVED);
            repo.insertStoryboardPanel(projectId, new CreateStoryboardPanelRequest(s1.id(), sh2.id(), 2,
                    "Panel 2: Layla & Lantern", "Layla lifting golden brass astrolabe lantern",
                    "Slow push-in, 50mm", "LAYLA: If the chart is true, the hidden arch opens at midnight.", 4.5, ver2.id()));
            TakeDto take2 = createTake(projectId, new CreateTakeRequest(sh2.id(), "IMAGE_GEN", "Take 1 - Hero MCU",
                    ver2.id(), 4.5, ver2.provenance()));
            approveTake(projectId, take2.id(), new ApproveArtifactRequest(ApprovalStatus.APPROVED, "Approved hero framing"), "system");

            var img3 = imageFacade.generate(new ImageGenerateRequest(projectId, "local-sketch", "storyboard-cinematic",
                    "Luminous gold constellation projected across carved sandstone arches, two silhouettes watching in awe",
                    "", 640, 384, 4, 1.0, 303, false, null, null, null), Map.of());
            var asset3 = repo.insertAsset(projectId, new CreateAssetRequest(AssetCategory.LOCATION,
                    "Constellation Reveal", "Climax projection frame", List.of("climax", "lighting")));
            var ver3 = storeAssetVersionBytes(projectId, asset3.id(), "v1 Climax", "image/png", "sc02-sh01.png",
                    img3.pngBytes(), new ProvenanceDto("AI_GENERATED", img3.providerId(), img3.modelId(),
                            "Luminous gold constellation projected across arches", "", img3.effectiveSeed(),
                            Map.of("width", 640, "height", 384), List.of(), null, "Apache-2.0", "system", Instant.now()));
            repo.insertStoryboardPanel(projectId, new CreateStoryboardPanelRequest(s2.id(), sh3.id(), 3,
                    "Panel 3: Constellation Reveal", "Golden constellation beams across sandstone arches",
                    "Orbit left, 35mm", "TAREK: Light remembers what stone forgets.", 5.0, ver3.id()));
            TakeDto take3 = createTake(projectId, new CreateTakeRequest(sh3.id(), "HYBRID", "Take 1 - Climax Draft",
                    ver3.id(), 5.0, ver3.provenance()));

            // Sample music ambience track
            var music = audioFacade.generateMusicOrSfx(new MusicGenerateRequest(projectId, "local-audio", "local-synth-music",
                    AudioTaskType.MUSIC, "Nocturnal desert observatory golden starlight warm ambient strings",
                    6.0, 42, false, null), Map.of());
            var audioAsset = repo.insertAsset(projectId, new CreateAssetRequest(AssetCategory.AUDIO,
                    "Nocturnal Starlight Theme", "Sample ambient underscore", List.of("music", "underscore")));
            var audioVer = storeAssetVersionBytes(projectId, audioAsset.id(), "v1 Ambient", "audio/wav",
                    "starlight-theme.wav", music.wavBytes(), new ProvenanceDto("AI_GENERATED", music.providerId(),
                            music.modelId(), "Nocturnal desert observatory golden starlight", "", 42L,
                            Map.of("durationSeconds", 6.0), List.of(), null, "Apache-2.0", "system", Instant.now()));

            // Assemble sample timeline
            repo.saveTimeline(projectId, List.of(
                    new TimelineClipDto(UUID.randomUUID(), "V1", "VIDEO", 1, take1.id(), ver1.id(), "SC01-SH01 Establishing", 0.0, 4.0, null),
                    new TimelineClipDto(UUID.randomUUID(), "V1", "VIDEO", 2, take2.id(), ver2.id(), "SC01-SH02 Layla & Lantern", 4.0, 4.5, null),
                    new TimelineClipDto(UUID.randomUUID(), "V1", "VIDEO", 3, take3.id(), ver3.id(), "SC02-SH01 Constellation", 8.5, 5.0, null),
                    new TimelineClipDto(UUID.randomUUID(), "A1", "AUDIO", 4, null, audioVer.id(), "Starlight Theme", 0.0, 6.0, null),
                    new TimelineClipDto(UUID.randomUUID(), "S1", "SUBTITLE", 5, null, null, "Layla Line", 4.0, 4.5,
                            "LAYLA: If the chart is true, the hidden arch opens at midnight.")
            ));
        } catch (Exception e) {
            log.warn("Sample media generation warning: {}", e.getMessage());
        }

        return getProject(projectId);
    }

    public void requireProject(UUID projectId) {
        if (repo.findProjectHeader(projectId).isEmpty()) {
            throw StudioDomainException.notFound("PROJECT_NOT_FOUND", "Project not found: " + projectId);
        }
    }

    private static boolean isExecutableAvailable(String cmd, String arg) {
        try {
            Process p = new ProcessBuilder(cmd, arg).redirectErrorStream(true).start();
            return p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
