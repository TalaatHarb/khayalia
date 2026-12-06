package net.talaatharb.khayalia.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.talaatharb.khayalia.api.StudioApi;
import net.talaatharb.khayalia.connector.ConnectorException;
import net.talaatharb.khayalia.dto.AiDtos.AiAssistRequest;
import net.talaatharb.khayalia.dto.AiDtos.ProposalDecisionRequest;
import net.talaatharb.khayalia.dto.ApiDtos.ApiError;
import net.talaatharb.khayalia.dto.ApiDtos.CreateProjectRequest;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectSettings;
import net.talaatharb.khayalia.dto.McpDtos.McpToolCallRequest;
import net.talaatharb.khayalia.dto.MediaDtos.AudioTaskType;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditMode;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.MusicGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttRequest;
import net.talaatharb.khayalia.dto.MediaDtos.TtsRequest;
import net.talaatharb.khayalia.dto.MediaDtos.VoiceCloneRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.ApprovalStatus;
import net.talaatharb.khayalia.dto.ProductionDtos.ApproveArtifactRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.AssetCategory;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateSceneRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateShotRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateStoryboardPanelRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateTakeRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.ExportMovieRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.ProvenanceDto;
import net.talaatharb.khayalia.dto.ProductionDtos.SaveTimelineRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotBriefDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotState;
import net.talaatharb.khayalia.dto.ProductionDtos.TimelineClipDto;
import net.talaatharb.khayalia.dto.ProductionDtos.TransitionShotStateRequest;
import net.talaatharb.khayalia.dto.StoryDtos.CreateStoryBibleEntryRequest;
import net.talaatharb.khayalia.dto.StoryDtos.SaveScreenplayRequest;
import net.talaatharb.khayalia.dto.StoryDtos.StoryBibleCategory;

/**
 * First-class MCP tool catalog for Khayalia Studio.
 * Every tool delegates to {@link StudioApi} (via {@code StudioClient}), enforcing consistent
 * server-side validation, audit trails, and policy gating.
 */
public final class StudioMcpTools {

    private static final Map<String, Object> UUID_SCHEMA = Map.of("type", "string", "format", "uuid");
    private static final Map<String, Object> TEXT = Map.of("type", "string", "minLength", 1);
    private static final Map<String, Object> OPT_TEXT = Map.of("type", "string");
    private static final Map<String, Object> NUMBER = Map.of("type", "number");
    private static final Map<String, Object> INTEGER = Map.of("type", "integer");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final Map<String, Object> STRING_ARRAY = Map.of("type", "array", "items", Map.of("type", "string"));
    private static final Map<String, Object> UUID_ARRAY = Map.of("type", "array", "items", UUID_SCHEMA);
    private static final Map<String, Object> STRING_MAP = Map.of("type", "object",
            "additionalProperties", Map.of("type", "string"));
    private static final Map<String, Object> ANY_OBJECT = Map.of("type", "object", "additionalProperties", true);

    private static final Map<String, Object> SHOT_BRIEF_SCHEMA = objectSchema(Map.of(
            "narrativePurpose", OPT_TEXT,
            "cameraFraming", OPT_TEXT,
            "cameraAngle", OPT_TEXT,
            "cameraMovement", OPT_TEXT,
            "durationSeconds", NUMBER,
            "aspectRatio", OPT_TEXT,
            "visualRequirements", STRING_ARRAY,
            "continuityNotes", OPT_TEXT,
            "preferredMethods", STRING_ARRAY), List.of());

    private static final Map<String, Object> PROVENANCE_SCHEMA = objectSchema(provenanceProperties(), List.of());

    private static final Map<String, Object> TIMELINE_CLIP_SCHEMA = objectSchema(
            timelineClipProperties(), List.of("trackName", "trackType", "durationSeconds"));

    private record Arg(String name, Map<String, Object> schema, boolean required) {}

    private final StudioApi api;
    private final ObjectMapper mapper;
    private final ObjectMapper strictMapper;
    private final McpPolicy policy;

    public StudioMcpTools(StudioApi api, ObjectMapper mapper, McpPolicy policy) {
        this.api = api;
        this.mapper = mapper;
        this.strictMapper = mapper.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        this.policy = policy == null ? McpPolicy.full() : policy;
    }

    public List<SyncToolSpecification> specifications() {
        var tools = new ArrayList<SyncToolSpecification>();

        // ---- Capabilities ----
        add(tools, "khayalia_capabilities", "Studio Capabilities",
                "Inspect Khayalia server capabilities, local tools (FFmpeg/Blender), and configured media/AI providers.",
                false, List.of(), args -> api.capabilities());

        // ---- Projects ----
        add(tools, "khayalia_list_projects", "List Projects",
                "List all Khayalia studio projects with summary counts and metadata.",
                false, List.of(), args -> api.listProjects());

        add(tools, "khayalia_get_project", "Get Project",
                "Fetch complete project details including story bible, screenplay, scenes, shots, storyboards, assets, takes, and timeline.",
                false, List.of(req("projectId", UUID_SCHEMA)),
                args -> api.getProject(args.uuid("projectId")));

        add(tools, "khayalia_create_project", "Create Project",
                "Create a new Khayalia creative production project.",
                true, List.of(
                        req("title", TEXT),
                        opt("description", OPT_TEXT),
                        opt("format", OPT_TEXT),
                        opt("aspectRatio", OPT_TEXT),
                        opt("frameRate", NUMBER),
                        opt("width", INTEGER),
                        opt("height", INTEGER),
                        opt("language", OPT_TEXT),
                        opt("targetMedium", enumSchema("FILM", "ANIMATION", "GRAPHIC_NOVEL"))),
                args -> {
                    var defaults = ProjectSettings.defaults();
                    var settings = new ProjectSettings(
                            args.optionalString("format", defaults.format()),
                            args.optionalString("aspectRatio", defaults.aspectRatio()),
                            args.optionalDouble("frameRate", defaults.frameRate()),
                            args.optionalInt("width", 16, 16384, defaults.width()),
                            args.optionalInt("height", 16, 16384, defaults.height()),
                            args.optionalString("language", defaults.language()),
                            args.optionalChoice("targetMedium", List.of("FILM", "ANIMATION", "GRAPHIC_NOVEL"),
                                    defaults.targetMedium()));
                    return api.createProject(new CreateProjectRequest(
                            args.string("title"), args.optionalString("description"), settings));
                });

        add(tools, "khayalia_create_sample_project", "Create Sample Project",
                "Create a pre-populated sample Khayalia project for testing or exploration.",
                true, List.of(), args -> api.createSampleProject());

        add(tools, "khayalia_export_project", "Export Project Package",
                "Export a self-contained archive package of a project with SHA-256 digest and artifact count.",
                true, List.of(req("projectId", UUID_SCHEMA)),
                args -> api.exportProjectPackage(args.uuid("projectId")));

        // ---- Story Bible & Screenplay ----
        add(tools, "khayalia_list_story_bible", "List Story Bible",
                "List all story bible entries (characters, locations, props, world rules, style notes) for a project.",
                false, List.of(req("projectId", UUID_SCHEMA)),
                args -> api.listStoryBible(args.uuid("projectId")));

        add(tools, "khayalia_create_story_bible_entry", "Create Story Bible Entry",
                "Add a character, location, prop, world rule, or style note to the project's story bible.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("category", enumSchema(StoryBibleCategory.class)),
                        req("name", TEXT),
                        opt("summary", OPT_TEXT),
                        opt("details", OPT_TEXT),
                        opt("tags", STRING_ARRAY),
                        opt("attributes", STRING_MAP),
                        opt("primaryAssetVersionId", UUID_SCHEMA)),
                args -> api.createStoryBibleEntry(
                        args.uuid("projectId"),
                        new CreateStoryBibleEntryRequest(
                                args.enumValue("category", StoryBibleCategory.class),
                                args.string("name"),
                                args.optionalString("summary"),
                                args.optionalString("details"),
                                args.optionalStringList("tags"),
                                args.optionalStringMap("attributes"),
                                args.optionalUuid("primaryAssetVersionId"))));

        add(tools, "khayalia_get_screenplay", "Get Screenplay",
                "Retrieve the current screenplay and revision history for a project.",
                false, List.of(req("projectId", UUID_SCHEMA)),
                args -> api.getScreenplay(args.uuid("projectId")));

        add(tools, "khayalia_save_screenplay", "Save Screenplay Revision",
                "Save a new Fountain screenplay revision for a project.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("title", TEXT),
                        req("fountainText", TEXT),
                        opt("changeSummary", OPT_TEXT),
                        opt("approve", BOOLEAN)),
                args -> api.saveScreenplayRevision(
                        args.uuid("projectId"),
                        new SaveScreenplayRequest(
                                args.string("title"),
                                args.string("fountainText"),
                                args.optionalString("changeSummary"),
                                args.optionalBoolean("approve", false))));

        // ---- Scenes, Shots & Storyboards ----
        add(tools, "khayalia_create_scene", "Create Scene",
                "Create a production scene in a project.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        opt("sceneNumber", INTEGER),
                        req("heading", TEXT),
                        opt("locationName", OPT_TEXT),
                        opt("timeOfDay", OPT_TEXT),
                        opt("synopsis", OPT_TEXT),
                        opt("characterNames", STRING_ARRAY),
                        opt("propNames", STRING_ARRAY)),
                args -> api.createScene(
                        args.uuid("projectId"),
                        new CreateSceneRequest(
                                args.optionalInt("sceneNumber", 0, Integer.MAX_VALUE, 1),
                                args.string("heading"),
                                args.optionalString("locationName"),
                                args.optionalString("timeOfDay"),
                                args.optionalString("synopsis"),
                                args.optionalStringList("characterNames"),
                                args.optionalStringList("propNames"))));

        add(tools, "khayalia_create_shot", "Create Shot",
                "Create a shot belonging to a scene, with optional shot brief and linked asset versions.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("sceneId", UUID_SCHEMA),
                        req("shotCode", TEXT),
                        opt("orderIndex", INTEGER),
                        req("title", TEXT),
                        opt("brief", SHOT_BRIEF_SCHEMA),
                        opt("linkedAssetVersionIds", UUID_ARRAY)),
                args -> api.createShot(
                        args.uuid("projectId"),
                        new CreateShotRequest(
                                args.uuid("sceneId"),
                                args.string("shotCode"),
                                args.optionalInt("orderIndex", 0, Integer.MAX_VALUE, 0),
                                args.string("title"),
                                args.optionalConverted("brief", ShotBriefDto.class, strictMapper),
                                args.optionalUuidList("linkedAssetVersionIds"))));

        add(tools, "khayalia_update_shot_status", "Update Shot Status",
                "Transition a shot to a new workflow state.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("shotId", UUID_SCHEMA),
                        req("targetState", enumSchema(ShotState.class)),
                        opt("rationale", OPT_TEXT)),
                args -> api.transitionShotState(
                        args.uuid("projectId"),
                        args.uuid("shotId"),
                        new TransitionShotStateRequest(
                                args.enumValue("targetState", ShotState.class),
                                args.optionalString("rationale"))));

        add(tools, "khayalia_create_storyboard_panel", "Create Storyboard Panel",
                "Create a storyboard panel optionally linked to a scene, shot, and image asset version.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        opt("sceneId", UUID_SCHEMA),
                        opt("shotId", UUID_SCHEMA),
                        opt("orderIndex", INTEGER),
                        req("title", TEXT),
                        opt("visualPrompt", OPT_TEXT),
                        opt("cameraNotes", OPT_TEXT),
                        opt("dialogueNotes", OPT_TEXT),
                        opt("durationSeconds", NUMBER),
                        opt("imageAssetVersionId", UUID_SCHEMA)),
                args -> api.createStoryboardPanel(
                        args.uuid("projectId"),
                        new CreateStoryboardPanelRequest(
                                args.optionalUuid("sceneId"),
                                args.optionalUuid("shotId"),
                                args.optionalInt("orderIndex", 0, Integer.MAX_VALUE, 0),
                                args.string("title"),
                                args.optionalString("visualPrompt"),
                                args.optionalString("cameraNotes"),
                                args.optionalString("dialogueNotes"),
                                args.optionalDouble("durationSeconds", 3.0),
                                args.optionalUuid("imageAssetVersionId"))));

        // ---- Media: Images ----
        add(tools, "khayalia_list_image_models", "List Image Models",
                "List available local and external image generation and editing models.",
                false, List.of(), args -> api.listImageModels());

        add(tools, "khayalia_generate_image", "Generate Image",
                "Generate an image from a text prompt using a configured local or external image provider.",
                true, List.of(
                        opt("projectId", UUID_SCHEMA),
                        opt("providerId", OPT_TEXT),
                        opt("modelId", OPT_TEXT),
                        req("prompt", TEXT),
                        opt("negativePrompt", OPT_TEXT),
                        opt("width", INTEGER),
                        opt("height", INTEGER),
                        opt("steps", INTEGER),
                        opt("guidanceScale", NUMBER),
                        opt("seed", INTEGER),
                        opt("saveAsAsset", BOOLEAN),
                        opt("assetName", OPT_TEXT),
                        opt("assetCategory", enumSchema(AssetCategory.class)),
                        opt("storyboardPanelId", UUID_SCHEMA)),
                args -> api.generateImage(new ImageGenerateRequest(
                        args.optionalUuid("projectId"),
                        args.optionalString("providerId"),
                        args.optionalString("modelId"),
                        args.string("prompt"),
                        args.optionalString("negativePrompt"),
                        args.optionalInt("width", 64, 4096, 1024),
                        args.optionalInt("height", 64, 4096, 1024),
                        args.optionalInt("steps", 1, 200, 20),
                        args.optionalDouble("guidanceScale", 7.0),
                        args.optionalLong("seed", -1L),
                        args.optionalBoolean("saveAsAsset", true),
                        args.optionalString("assetName"),
                        args.optionalEnum("assetCategory", AssetCategory.class),
                        args.optionalUuid("storyboardPanelId"))));

        add(tools, "khayalia_edit_image", "Edit Image",
                "Edit an existing image via img2img, inpainting, or instruction-guided editing.",
                true, List.of(
                        opt("projectId", UUID_SCHEMA),
                        opt("providerId", OPT_TEXT),
                        opt("modelId", OPT_TEXT),
                        req("prompt", TEXT),
                        opt("negativePrompt", OPT_TEXT),
                        opt("mode", enumSchema(ImageEditMode.class)),
                        opt("inputImageBase64", OPT_TEXT),
                        opt("inputAssetVersionId", UUID_SCHEMA),
                        opt("maskImageBase64", OPT_TEXT),
                        opt("strength", NUMBER),
                        opt("width", INTEGER),
                        opt("height", INTEGER),
                        opt("steps", INTEGER),
                        opt("guidanceScale", NUMBER),
                        opt("seed", INTEGER),
                        opt("saveAsAsset", BOOLEAN),
                        opt("assetName", OPT_TEXT),
                        opt("storyboardPanelId", UUID_SCHEMA)),
                args -> api.editImage(new ImageEditRequest(
                        args.optionalUuid("projectId"),
                        args.optionalString("providerId"),
                        args.optionalString("modelId"),
                        args.string("prompt"),
                        args.optionalString("negativePrompt"),
                        args.optionalEnum("mode", ImageEditMode.class, ImageEditMode.IMG2IMG),
                        args.optionalString("inputImageBase64"),
                        args.optionalUuid("inputAssetVersionId"),
                        args.optionalString("maskImageBase64"),
                        args.optionalDouble("strength", 0.75),
                        args.optionalInt("width", 64, 4096, 1024),
                        args.optionalInt("height", 64, 4096, 1024),
                        args.optionalInt("steps", 1, 200, 20),
                        args.optionalDouble("guidanceScale", 7.0),
                        args.optionalLong("seed", -1L),
                        args.optionalBoolean("saveAsAsset", true),
                        args.optionalString("assetName"),
                        args.optionalUuid("storyboardPanelId"))));

        // ---- Media: Audio ----
        add(tools, "khayalia_list_audio_models", "List Audio Models",
                "List available local and external audio models (TTS, voice cloning, music, SFX, STT).",
                false, List.of(), args -> api.listAudioModels());

        add(tools, "khayalia_generate_tts", "Synthesize Speech (TTS)",
                "Generate spoken dialogue or narration audio from text.",
                true, List.of(
                        opt("projectId", UUID_SCHEMA),
                        opt("providerId", OPT_TEXT),
                        opt("modelId", OPT_TEXT),
                        req("text", TEXT),
                        opt("voiceId", OPT_TEXT),
                        opt("language", OPT_TEXT),
                        opt("speed", NUMBER),
                        opt("saveAsAsset", BOOLEAN),
                        opt("assetName", OPT_TEXT)),
                args -> api.synthesizeSpeech(new TtsRequest(
                        args.optionalUuid("projectId"),
                        args.optionalString("providerId"),
                        args.optionalString("modelId"),
                        args.string("text"),
                        args.optionalString("voiceId"),
                        args.optionalString("language", "en"),
                        args.optionalDouble("speed", 1.0),
                        args.optionalBoolean("saveAsAsset", true),
                        args.optionalString("assetName"))));

        add(tools, "khayalia_clone_voice", "Clone Voice",
                "Synthesize speech using a reference audio sample or existing audio asset version.",
                true, List.of(
                        opt("projectId", UUID_SCHEMA),
                        opt("providerId", OPT_TEXT),
                        opt("modelId", OPT_TEXT),
                        req("text", TEXT),
                        opt("referenceAudioBase64", OPT_TEXT),
                        opt("referenceAssetVersionId", UUID_SCHEMA),
                        opt("exaggeration", NUMBER),
                        opt("language", OPT_TEXT),
                        opt("saveAsAsset", BOOLEAN),
                        opt("assetName", OPT_TEXT)),
                args -> api.cloneVoice(new VoiceCloneRequest(
                        args.optionalUuid("projectId"),
                        args.optionalString("providerId"),
                        args.optionalString("modelId"),
                        args.string("text"),
                        args.optionalString("referenceAudioBase64"),
                        args.optionalUuid("referenceAssetVersionId"),
                        args.optionalDouble("exaggeration", 0.5),
                        args.optionalString("language", "en"),
                        args.optionalBoolean("saveAsAsset", true),
                        args.optionalString("assetName"))));

        add(tools, "khayalia_generate_music_or_sfx", "Generate Music or SFX",
                "Generate background music or sound effects from a text prompt.",
                true, List.of(
                        opt("projectId", UUID_SCHEMA),
                        opt("providerId", OPT_TEXT),
                        opt("modelId", OPT_TEXT),
                        opt("taskType", enumSchema("MUSIC", "SFX")),
                        req("prompt", TEXT),
                        opt("durationSeconds", NUMBER),
                        opt("seed", INTEGER),
                        opt("saveAsAsset", BOOLEAN),
                        opt("assetName", OPT_TEXT)),
                args -> {
                    AudioTaskType taskType = AudioTaskType.valueOf(
                            args.optionalChoice("taskType", List.of("MUSIC", "SFX"), "MUSIC"));
                    return api.generateMusicOrSfx(new MusicGenerateRequest(
                            args.optionalUuid("projectId"),
                            args.optionalString("providerId"),
                            args.optionalString("modelId"),
                            taskType,
                            args.string("prompt"),
                            args.optionalDouble("durationSeconds", 5.0),
                            args.optionalLong("seed", -1L),
                            args.optionalBoolean("saveAsAsset", true),
                            args.optionalString("assetName")));
                });

        add(tools, "khayalia_transcribe_audio", "Transcribe Audio (STT)",
                "Transcribe audio from base64 data or an asset version with optional word timestamps.",
                true, List.of(
                        opt("projectId", UUID_SCHEMA),
                        opt("providerId", OPT_TEXT),
                        opt("modelId", OPT_TEXT),
                        opt("audioBase64", OPT_TEXT),
                        opt("assetVersionId", UUID_SCHEMA),
                        opt("language", OPT_TEXT),
                        opt("wordTimestamps", BOOLEAN)),
                args -> api.transcribeAudio(new SttRequest(
                        args.optionalUuid("projectId"),
                        args.optionalString("providerId"),
                        args.optionalString("modelId"),
                        args.optionalString("audioBase64"),
                        args.optionalUuid("assetVersionId"),
                        args.optionalString("language"),
                        args.optionalBoolean("wordTimestamps", false))));

        // ---- Takes & Quality Control ----
        add(tools, "khayalia_create_take", "Create Take",
                "Register a produced take for a shot with optional linked media version and provenance.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("shotId", UUID_SCHEMA),
                        req("productionMethod", TEXT),
                        opt("label", OPT_TEXT),
                        opt("mediaAssetVersionId", UUID_SCHEMA),
                        opt("durationSeconds", NUMBER),
                        opt("provenance", PROVENANCE_SCHEMA)),
                args -> api.createTake(
                        args.uuid("projectId"),
                        new CreateTakeRequest(
                                args.uuid("shotId"),
                                args.string("productionMethod"),
                                args.optionalString("label"),
                                args.optionalUuid("mediaAssetVersionId"),
                                args.optionalDouble("durationSeconds", 3.0),
                                args.optionalConverted("provenance", ProvenanceDto.class, strictMapper))));

        add(tools, "khayalia_run_technical_qc", "Run Technical QC",
                "Run automated technical quality control checks on a take.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("takeId", UUID_SCHEMA)),
                args -> api.runTechnicalQc(args.uuid("projectId"), args.uuid("takeId")));

        add(tools, "khayalia_decide_take_approval", "Decide Take Approval",
                "Approve, reject, or update the approval status of a take.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("takeId", UUID_SCHEMA),
                        req("status", enumSchema(ApprovalStatus.class)),
                        opt("comment", OPT_TEXT)),
                args -> api.approveTake(
                        args.uuid("projectId"),
                        args.uuid("takeId"),
                        new ApproveArtifactRequest(
                                args.enumValue("status", ApprovalStatus.class),
                                args.optionalString("comment"))));

        // ---- Timeline & Export ----
        add(tools, "khayalia_save_timeline", "Save Timeline",
                "Replace and persist the project's timeline clips across video, audio, and subtitle tracks.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("clips", Map.of("type", "array", "items", TIMELINE_CLIP_SCHEMA))),
                args -> api.saveTimeline(
                        args.uuid("projectId"),
                        new SaveTimelineRequest(args.listOf("clips", TimelineClipDto.class, strictMapper))));

        add(tools, "khayalia_export_timeline", "Export Timeline",
                "Render/export the project timeline to MP4, animatic MP4, or OpenTimelineIO JSON.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        opt("outputFileName", OPT_TEXT),
                        opt("width", INTEGER),
                        opt("height", INTEGER),
                        opt("frameRate", NUMBER),
                        opt("format", enumSchema("MP4", "ANIMATIC_MP4", "OTIO_JSON"))),
                args -> api.exportMovie(
                        args.uuid("projectId"),
                        new ExportMovieRequest(
                                args.optionalString("outputFileName"),
                                args.optionalInt("width", 64, 7680, 1920),
                                args.optionalInt("height", 64, 4320, 1080),
                                args.optionalDouble("frameRate", 24.0),
                                args.optionalChoice("format", List.of("MP4", "ANIMATIC_MP4", "OTIO_JSON"), "MP4"))));

        // ---- External MCP Hub ----
        add(tools, "khayalia_list_mcp_connections", "List External MCP Connections",
                "List external MCP servers configured in Khayalia's MCP Hub.",
                false, List.of(), args -> api.listMcpServers());

        add(tools, "khayalia_list_mcp_tools", "List External MCP Server Tools",
                "Discover tools exposed by a connected external MCP server.",
                false, List.of(req("serverId", UUID_SCHEMA)),
                args -> api.listMcpServerTools(args.uuid("serverId")));

        add(tools, "khayalia_invoke_mcp_tool", "Invoke External MCP Tool",
                "Invoke a tool on a configured external MCP server, optionally saving binary output as a project asset.",
                true, List.of(
                        req("serverId", UUID_SCHEMA),
                        req("toolName", TEXT),
                        opt("arguments", ANY_OBJECT),
                        opt("saveToProjectId", UUID_SCHEMA),
                        opt("saveAssetName", OPT_TEXT)),
                args -> api.callMcpServerTool(
                        args.uuid("serverId"),
                        new McpToolCallRequest(
                                args.string("toolName"),
                                args.optionalObjectMap("arguments"),
                                args.optionalUuid("saveToProjectId"),
                                args.optionalString("saveAssetName"))));

        // ---- AI Assistant & Draft Proposals ----
        add(tools, "khayalia_ai_chat", "AI Studio Assistant Chat",
                "Send a prompt to Khayalia's in-app AI assistant and optionally generate structured draft proposals.",
                true, List.of(
                        opt("projectId", UUID_SCHEMA),
                        opt("providerId", OPT_TEXT),
                        opt("modelId", OPT_TEXT),
                        req("prompt", TEXT),
                        opt("contextSection", enumSchema("PROJECT", "STORY", "SCENES", "SHOTS", "STORYBOARD",
                                "REVIEW", "TIMELINE")),
                        opt("createProposal", BOOLEAN)),
                args -> api.aiAssist(new AiAssistRequest(
                        args.optionalUuid("projectId"),
                        args.optionalString("providerId"),
                        args.optionalString("modelId"),
                        args.string("prompt"),
                        args.optionalChoice("contextSection",
                                List.of("PROJECT", "STORY", "SCENES", "SHOTS", "STORYBOARD", "REVIEW", "TIMELINE"),
                                "PROJECT"),
                        args.optionalBoolean("createProposal", true))));

        add(tools, "khayalia_list_ai_proposals", "List AI Proposals",
                "List AI-generated draft proposals for a project.",
                false, List.of(req("projectId", UUID_SCHEMA)),
                args -> api.listProposals(args.uuid("projectId")));

        add(tools, "khayalia_decide_ai_proposal", "Decide AI Proposal",
                "Accept or reject an AI-generated draft proposal.",
                true, List.of(
                        req("projectId", UUID_SCHEMA),
                        req("proposalId", UUID_SCHEMA),
                        req("accept", BOOLEAN),
                        opt("comment", OPT_TEXT)),
                args -> api.decideProposal(
                        args.uuid("projectId"),
                        args.uuid("proposalId"),
                        new ProposalDecisionRequest(
                                args.bool("accept"),
                                args.optionalString("comment"))));

        return tools;
    }

    // ---- Tool registration & error handling ----

    private void add(List<SyncToolSpecification> tools, String name, String title, String description,
                     boolean mutating, List<Arg> arguments, Function<Args, Object> handler) {
        if (!policy.isAllowed(name, mutating)) {
            return;
        }
        var properties = new LinkedHashMap<String, Object>();
        arguments.forEach(a -> properties.put(a.name(), a.schema()));
        var required = arguments.stream().filter(Arg::required).map(Arg::name).toList();
        var schemaMap = new LinkedHashMap<String, Object>();
        schemaMap.put("type", "object");
        schemaMap.put("properties", properties);
        schemaMap.put("required", required);
        schemaMap.put("additionalProperties", false);
        String schemaJson = serialize(schemaMap);

        var annotations = new McpSchema.ToolAnnotations(title, !mutating, false, !mutating, false, null);
        var tool = McpSchema.Tool.builder()
                .name(name)
                .title(title)
                .description(description)
                .inputSchema(new JacksonMcpJsonMapper(mapper), schemaJson)
                .annotations(annotations)
                .build();

        tools.add(SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> {
                    String denial = policy.denialReason(name, mutating);
                    if (denial != null) {
                        return result(new ApiError("POLICY_DENIED", denial, null), true);
                    }
                    Map<String, Object> values = request.arguments() == null ? Map.of() : request.arguments();
                    try {
                        for (String key : values.keySet()) {
                            if (!properties.containsKey(key)) {
                                throw new IllegalArgumentException(
                                        "Unknown argument '" + key + "'; allowed: " + properties.keySet());
                            }
                        }
                        for (String key : required) {
                            if (values.get(key) == null) {
                                throw new IllegalArgumentException("Missing required argument '" + key + "'");
                            }
                        }
                        Object data = handler.apply(new Args(values));
                        var payload = new LinkedHashMap<String, Object>();
                        payload.put("data", data);
                        return result(payload, false);
                    } catch (ConnectorException e) {
                        ApiError error = e.error() != null
                                ? e.error()
                                : new ApiError("REMOTE_ERROR", e.getMessage(), null);
                        return result(error, true);
                    } catch (IllegalArgumentException e) {
                        return result(new ApiError("INVALID_ARGUMENT", e.getMessage(), null), true);
                    } catch (FeignException e) {
                        return result(new ApiError("SERVER_UNAVAILABLE",
                                "Cannot contact Khayalia server: " + rootMessage(e), null), true);
                    } catch (RuntimeException e) {
                        return result(new ApiError("INTERNAL_ERROR", rootMessage(e), null), true);
                    }
                })
                .build());
    }

    private McpSchema.CallToolResult result(Object value, boolean error) {
        return McpSchema.CallToolResult.builder()
                .content(List.of(new McpSchema.TextContent(serialize(value))))
                .isError(error)
                .build();
    }

    private String serialize(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize MCP JSON payload", e);
        }
    }

    private static Arg req(String name, Map<String, Object> schema) {
        return new Arg(name, schema, true);
    }

    private static Arg opt(String name, Map<String, Object> schema) {
        return new Arg(name, schema, false);
    }

    private static Map<String, Object> enumSchema(String... values) {
        return Map.of("type", "string", "enum", List.of(values));
    }

    private static <E extends Enum<E>> Map<String, Object> enumSchema(Class<E> enumType) {
        List<String> names = Arrays.stream(enumType.getEnumConstants()).map(Enum::name).toList();
        return Map.of("type", "string", "enum", names);
    }

    private static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    private static Map<String, Object> provenanceProperties() {
        var props = new LinkedHashMap<String, Object>();
        props.put("origin", OPT_TEXT);
        props.put("providerId", OPT_TEXT);
        props.put("modelId", OPT_TEXT);
        props.put("prompt", OPT_TEXT);
        props.put("negativePrompt", OPT_TEXT);
        props.put("seed", INTEGER);
        props.put("parameters", ANY_OBJECT);
        props.put("inputArtifactVersionIds", UUID_ARRAY);
        props.put("jobId", UUID_SCHEMA);
        props.put("license", OPT_TEXT);
        props.put("author", OPT_TEXT);
        props.put("generatedAt", OPT_TEXT);
        return props;
    }

    private static Map<String, Object> timelineClipProperties() {
        var props = new LinkedHashMap<String, Object>();
        props.put("id", UUID_SCHEMA);
        props.put("trackName", TEXT);
        props.put("trackType", enumSchema("VIDEO", "AUDIO", "SUBTITLE"));
        props.put("orderIndex", INTEGER);
        props.put("sourceTakeId", UUID_SCHEMA);
        props.put("sourceAssetVersionId", UUID_SCHEMA);
        props.put("label", OPT_TEXT);
        props.put("startSeconds", NUMBER);
        props.put("durationSeconds", NUMBER);
        props.put("subtitleText", OPT_TEXT);
        return props;
    }

    private static String rootMessage(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        String message = root.getMessage() == null ? root.toString() : root.getMessage();
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }

    /** Validated, typed accessors for raw MCP argument maps. */
    private static final class Args {
        private final Map<String, Object> values;

        Args(Map<String, Object> values) {
            this.values = values;
        }

        UUID uuid(String key) {
            UUID id = optionalUuid(key);
            if (id == null) {
                throw new IllegalArgumentException(key + " must be a canonical UUID");
            }
            return id;
        }

        UUID optionalUuid(String key) {
            Object raw = values.get(key);
            if (raw == null) {
                return null;
            }
            if (!(raw instanceof String text) || text.length() != 36) {
                throw new IllegalArgumentException(key + " must be a canonical UUID");
            }
            try {
                UUID id = UUID.fromString(text);
                if (id.toString().equalsIgnoreCase(text)) {
                    return id;
                }
            } catch (IllegalArgumentException ignored) {
                // handled below
            }
            throw new IllegalArgumentException(key + " must be a canonical UUID");
        }

        String string(String key) {
            String value = optionalString(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(key + " must be a non-blank string");
            }
            return value;
        }

        String optionalString(String key) {
            Object raw = values.get(key);
            if (raw == null) {
                return null;
            }
            if (!(raw instanceof String text)) {
                throw new IllegalArgumentException(key + " must be a string");
            }
            return text;
        }

        String optionalString(String key, String fallback) {
            String value = optionalString(key);
            return (value == null || value.isBlank()) ? fallback : value;
        }

        String optionalChoice(String key, List<String> allowed, String fallback) {
            String value = optionalString(key);
            if (value == null || value.isBlank()) {
                return fallback;
            }
            String upper = value.trim().toUpperCase(Locale.ROOT);
            if (!allowed.contains(upper)) {
                throw new IllegalArgumentException(key + " must be one of " + allowed);
            }
            return upper;
        }

        <E extends Enum<E>> E enumValue(String key, Class<E> enumType) {
            E value = optionalEnum(key, enumType);
            if (value == null) {
                throw new IllegalArgumentException(key + " is required and must be one of "
                        + Arrays.toString(enumType.getEnumConstants()));
            }
            return value;
        }

        <E extends Enum<E>> E optionalEnum(String key, Class<E> enumType) {
            return optionalEnum(key, enumType, null);
        }

        <E extends Enum<E>> E optionalEnum(String key, Class<E> enumType, E fallback) {
            String raw = optionalString(key);
            if (raw == null || raw.isBlank()) {
                return fallback;
            }
            try {
                return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(key + " must be one of "
                        + Arrays.toString(enumType.getEnumConstants()));
            }
        }

        int optionalInt(String key, int minimum, int maximum, int fallback) {
            Object raw = values.get(key);
            if (raw == null) {
                return fallback;
            }
            if (!(raw instanceof Number number)
                    || !Double.isFinite(number.doubleValue())
                    || number.doubleValue() != Math.rint(number.doubleValue())
                    || number.doubleValue() < minimum
                    || number.doubleValue() > maximum) {
                throw new IllegalArgumentException(key + " must be an integer between " + minimum + " and " + maximum);
            }
            return number.intValue();
        }

        long optionalLong(String key, long fallback) {
            Object raw = values.get(key);
            if (raw == null) {
                return fallback;
            }
            if (!(raw instanceof Number number)
                    || !Double.isFinite(number.doubleValue())
                    || number.doubleValue() != Math.rint(number.doubleValue())) {
                throw new IllegalArgumentException(key + " must be an integer");
            }
            return number.longValue();
        }

        double optionalDouble(String key, double fallback) {
            Object raw = values.get(key);
            if (raw == null) {
                return fallback;
            }
            if (!(raw instanceof Number number) || !Double.isFinite(number.doubleValue())) {
                throw new IllegalArgumentException(key + " must be a finite number");
            }
            return number.doubleValue();
        }

        boolean bool(String key) {
            Object raw = values.get(key);
            if (!(raw instanceof Boolean value)) {
                throw new IllegalArgumentException(key + " must be a boolean");
            }
            return value;
        }

        boolean optionalBoolean(String key, boolean fallback) {
            Object raw = values.get(key);
            if (raw == null) {
                return fallback;
            }
            if (!(raw instanceof Boolean value)) {
                throw new IllegalArgumentException(key + " must be a boolean");
            }
            return value;
        }

        List<String> optionalStringList(String key) {
            Object raw = values.get(key);
            if (raw == null) {
                return null;
            }
            if (!(raw instanceof List<?> list)) {
                throw new IllegalArgumentException(key + " must be an array of strings");
            }
            var result = new ArrayList<String>(list.size());
            for (Object item : list) {
                if (!(item instanceof String text)) {
                    throw new IllegalArgumentException(key + " must contain only strings");
                }
                result.add(text);
            }
            return result;
        }

        List<UUID> optionalUuidList(String key) {
            Object raw = values.get(key);
            if (raw == null) {
                return null;
            }
            if (!(raw instanceof List<?> list)) {
                throw new IllegalArgumentException(key + " must be an array of UUID strings");
            }
            var result = new ArrayList<UUID>(list.size());
            for (Object item : list) {
                if (!(item instanceof String text) || text.length() != 36) {
                    throw new IllegalArgumentException(key + " must contain canonical UUID strings");
                }
                try {
                    UUID id = UUID.fromString(text);
                    if (!id.toString().equalsIgnoreCase(text)) {
                        throw new IllegalArgumentException(key + " must contain canonical UUID strings");
                    }
                    result.add(id);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(key + " must contain canonical UUID strings");
                }
            }
            return result;
        }

        Map<String, String> optionalStringMap(String key) {
            Object raw = values.get(key);
            if (raw == null) {
                return null;
            }
            if (!(raw instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException(key + " must be an object with string values");
            }
            var result = new LinkedHashMap<String, String>();
            map.forEach((k, v) -> {
                if (v == null) {
                    throw new IllegalArgumentException(key + "." + k + " must be a string");
                }
                if (!(v instanceof String) && !(v instanceof Number) && !(v instanceof Boolean)) {
                    throw new IllegalArgumentException(key + "." + k + " must be a string");
                }
                result.put(String.valueOf(k), String.valueOf(v));
            });
            return result;
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> optionalObjectMap(String key) {
            Object raw = values.get(key);
            if (raw == null) {
                return Map.of();
            }
            if (!(raw instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException(key + " must be a JSON object");
            }
            return (Map<String, Object>) map;
        }

        <T> T optionalConverted(String key, Class<T> targetType, ObjectMapper converter) {
            Object raw = values.get(key);
            if (raw == null) {
                return null;
            }
            if (!(raw instanceof Map<?, ?>)) {
                throw new IllegalArgumentException(key + " must be a JSON object");
            }
            try {
                return converter.convertValue(raw, targetType);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid " + key + ": " + rootMessage(e));
            }
        }

        <T> List<T> listOf(String key, Class<T> elementType, ObjectMapper converter) {
            Object raw = values.get(key);
            if (!(raw instanceof List<?> list)) {
                throw new IllegalArgumentException(key + " must be an array");
            }
            var result = new ArrayList<T>(list.size());
            for (int i = 0; i < list.size(); i++) {
                try {
                    result.add(converter.convertValue(list.get(i), elementType));
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Invalid " + key + "[" + i + "]: " + rootMessage(e));
                }
            }
            return result;
        }
    }
}
