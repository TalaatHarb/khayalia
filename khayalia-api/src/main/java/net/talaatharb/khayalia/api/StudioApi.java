package net.talaatharb.khayalia.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.talaatharb.khayalia.dto.AiDtos.*;
import net.talaatharb.khayalia.dto.ApiDtos.*;
import net.talaatharb.khayalia.dto.McpDtos.*;
import net.talaatharb.khayalia.dto.MediaDtos.*;
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import net.talaatharb.khayalia.dto.StoryDtos.*;
import org.springframework.web.bind.annotation.*;

/**
 * Shared REST contract for Khayalia Studio (/api/v1/**).
 * Implemented by the Spring Boot server and consumed by both the JavaFX desktop client and the MCP agent bridge.
 */
public interface StudioApi {

    // ---- Capabilities & Identity ----
    @GetMapping("/api/v1/capabilities")
    CapabilitiesResponse capabilities();

    @GetMapping("/api/v1/me")
    CallerInfo me();

    // ---- Projects ----
    @GetMapping("/api/v1/projects")
    List<ProjectSummary> listProjects();

    @PostMapping("/api/v1/projects")
    ProjectDetail createProject(@RequestBody CreateProjectRequest request);

    @PostMapping("/api/v1/projects/sample")
    ProjectDetail createSampleProject();

    @GetMapping("/api/v1/projects/{projectId}")
    ProjectDetail getProject(@PathVariable("projectId") UUID projectId);

    @PutMapping("/api/v1/projects/{projectId}")
    ProjectDetail updateProject(@PathVariable("projectId") UUID projectId, @RequestBody UpdateProjectRequest request);

    @DeleteMapping("/api/v1/projects/{projectId}")
    void archiveProject(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/export-package")
    ExportPackageResult exportProjectPackage(@PathVariable("projectId") UUID projectId);

    // ---- Story Bible & Screenplay ----
    @GetMapping("/api/v1/projects/{projectId}/story-bible")
    List<StoryBibleEntryDto> listStoryBible(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/story-bible")
    StoryBibleEntryDto createStoryBibleEntry(@PathVariable("projectId") UUID projectId,
                                             @RequestBody CreateStoryBibleEntryRequest request);

    @PutMapping("/api/v1/projects/{projectId}/story-bible/{entryId}")
    StoryBibleEntryDto updateStoryBibleEntry(@PathVariable("projectId") UUID projectId,
                                             @PathVariable("entryId") UUID entryId,
                                             @RequestBody CreateStoryBibleEntryRequest request);

    @DeleteMapping("/api/v1/projects/{projectId}/story-bible/{entryId}")
    void deleteStoryBibleEntry(@PathVariable("projectId") UUID projectId, @PathVariable("entryId") UUID entryId);

    @GetMapping("/api/v1/projects/{projectId}/screenplay")
    ScreenplayDto getScreenplay(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/screenplay/revisions")
    ScreenplayDto saveScreenplayRevision(@PathVariable("projectId") UUID projectId,
                                         @RequestBody SaveScreenplayRequest request);

    @GetMapping("/api/v1/projects/{projectId}/screenplay/export")
    FountainExportDto exportScreenplayFountain(@PathVariable("projectId") UUID projectId);

    // ---- Scenes & Shots ----
    @GetMapping("/api/v1/projects/{projectId}/scenes")
    List<SceneDto> listScenes(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/scenes")
    SceneDto createScene(@PathVariable("projectId") UUID projectId, @RequestBody CreateSceneRequest request);

    @DeleteMapping("/api/v1/projects/{projectId}/scenes/{sceneId}")
    void deleteScene(@PathVariable("projectId") UUID projectId, @PathVariable("sceneId") UUID sceneId);

    @GetMapping("/api/v1/projects/{projectId}/shots")
    List<ShotDto> listShots(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/shots")
    ShotDto createShot(@PathVariable("projectId") UUID projectId, @RequestBody CreateShotRequest request);

    @PutMapping("/api/v1/projects/{projectId}/shots/{shotId}")
    ShotDto updateShot(@PathVariable("projectId") UUID projectId, @PathVariable("shotId") UUID shotId,
                       @RequestBody UpdateShotRequest request);

    @PostMapping("/api/v1/projects/{projectId}/shots/{shotId}/state")
    ShotDto transitionShotState(@PathVariable("projectId") UUID projectId, @PathVariable("shotId") UUID shotId,
                                @RequestBody TransitionShotStateRequest request);

    // ---- Storyboards ----
    @GetMapping("/api/v1/projects/{projectId}/storyboards")
    List<StoryboardPanelDto> listStoryboardPanels(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/storyboards")
    StoryboardPanelDto createStoryboardPanel(@PathVariable("projectId") UUID projectId,
                                             @RequestBody CreateStoryboardPanelRequest request);

    @PostMapping("/api/v1/projects/{projectId}/storyboards/reorder")
    List<StoryboardPanelDto> reorderStoryboardPanels(@PathVariable("projectId") UUID projectId,
                                                     @RequestBody ReorderPanelsRequest request);

    // ---- Assets & Versions ----
    @GetMapping("/api/v1/projects/{projectId}/assets")
    List<AssetDto> listAssets(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/assets")
    AssetDto createAsset(@PathVariable("projectId") UUID projectId, @RequestBody CreateAssetRequest request);

    @PostMapping("/api/v1/projects/{projectId}/assets/{assetId}/versions")
    AssetVersionDto createAssetVersion(@PathVariable("projectId") UUID projectId,
                                       @PathVariable("assetId") UUID assetId,
                                       @RequestBody CreateAssetVersionRequest request);

    @GetMapping("/api/v1/projects/{projectId}/assets/versions/{versionId}/content")
    Map<String, String> getAssetVersionContent(@PathVariable("projectId") UUID projectId,
                                               @PathVariable("versionId") UUID versionId);

    @PostMapping("/api/v1/projects/{projectId}/assets/versions/{versionId}/approval")
    AssetVersionDto approveAssetVersion(@PathVariable("projectId") UUID projectId,
                                        @PathVariable("versionId") UUID versionId,
                                        @RequestBody ApproveArtifactRequest request);

    // ---- Takes, QC, Reviews & Jobs ----
    @GetMapping("/api/v1/projects/{projectId}/takes")
    List<TakeDto> listTakes(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/takes")
    TakeDto createTake(@PathVariable("projectId") UUID projectId, @RequestBody CreateTakeRequest request);

    @PostMapping("/api/v1/projects/{projectId}/takes/{takeId}/approval")
    TakeDto approveTake(@PathVariable("projectId") UUID projectId, @PathVariable("takeId") UUID takeId,
                        @RequestBody ApproveArtifactRequest request);

    @PostMapping("/api/v1/projects/{projectId}/takes/{takeId}/technical-qc")
    TechnicalQcResultDto runTechnicalQc(@PathVariable("projectId") UUID projectId,
                                        @PathVariable("takeId") UUID takeId);

    @PostMapping("/api/v1/projects/{projectId}/reviews")
    ReviewDto createReview(@PathVariable("projectId") UUID projectId, @RequestBody CreateReviewRequest request);

    @GetMapping("/api/v1/projects/{projectId}/jobs")
    List<ProductionJobDto> listJobs(@PathVariable("projectId") UUID projectId);

    // ---- Timeline & Movie Export ----
    @GetMapping("/api/v1/projects/{projectId}/timeline")
    TimelineDto getTimeline(@PathVariable("projectId") UUID projectId);

    @PutMapping("/api/v1/projects/{projectId}/timeline")
    TimelineDto saveTimeline(@PathVariable("projectId") UUID projectId, @RequestBody SaveTimelineRequest request);

    @PostMapping("/api/v1/projects/{projectId}/timeline/export")
    ExportMovieResultDto exportMovie(@PathVariable("projectId") UUID projectId,
                                     @RequestBody ExportMovieRequest request);

    // ---- Media: Image Generation & Editing (Local + External) ----
    @GetMapping("/api/v1/media/image/models")
    List<ImageModelInfo> listImageModels();

    @PostMapping("/api/v1/media/image/generate")
    ImageResultDto generateImage(@RequestBody ImageGenerateRequest request);

    @PostMapping("/api/v1/media/image/edit")
    ImageResultDto editImage(@RequestBody ImageEditRequest request);

    // ---- Media: Audio Generation, Cloning, Music & STT (Local + External) ----
    @GetMapping("/api/v1/media/audio/models")
    List<AudioModelInfo> listAudioModels();

    @PostMapping("/api/v1/media/audio/tts")
    AudioResultDto synthesizeSpeech(@RequestBody TtsRequest request);

    @PostMapping("/api/v1/media/audio/voice-clone")
    AudioResultDto cloneVoice(@RequestBody VoiceCloneRequest request);

    @PostMapping("/api/v1/media/audio/music")
    AudioResultDto generateMusicOrSfx(@RequestBody MusicGenerateRequest request);

    @PostMapping("/api/v1/media/audio/stt")
    SttResultDto transcribeAudio(@RequestBody SttRequest request);

    // ---- Provider Registry ----
    @GetMapping("/api/v1/providers")
    List<ProviderConfigDto> listProviders();

    @PutMapping("/api/v1/providers")
    ProviderConfigDto saveProvider(@RequestBody SaveProviderConfigRequest request);

    // ---- External MCP Hub (Direct tool execution without AI) ----
    @GetMapping("/api/v1/mcp/servers")
    List<McpServerConfigDto> listMcpServers();

    @PostMapping("/api/v1/mcp/servers")
    McpServerConfigDto saveMcpServer(@RequestBody SaveMcpServerRequest request);

    @DeleteMapping("/api/v1/mcp/servers/{serverId}")
    void deleteMcpServer(@PathVariable("serverId") UUID serverId);

    @PostMapping("/api/v1/mcp/servers/{serverId}/connect")
    McpConnectionStatusDto connectMcpServer(@PathVariable("serverId") UUID serverId);

    @PostMapping("/api/v1/mcp/servers/{serverId}/disconnect")
    McpConnectionStatusDto disconnectMcpServer(@PathVariable("serverId") UUID serverId);

    @GetMapping("/api/v1/mcp/servers/{serverId}/status")
    McpConnectionStatusDto getMcpServerStatus(@PathVariable("serverId") UUID serverId);

    @GetMapping("/api/v1/mcp/servers/{serverId}/tools")
    List<McpToolInfoDto> listMcpServerTools(@PathVariable("serverId") UUID serverId);

    @PostMapping("/api/v1/mcp/servers/{serverId}/tools/call")
    McpToolCallResultDto callMcpServerTool(@PathVariable("serverId") UUID serverId,
                                           @RequestBody McpToolCallRequest request);

    // ---- In-App AI Assistant & Draft Proposals ----
    @PostMapping("/api/v1/ai/assist")
    AiAssistResponse aiAssist(@RequestBody AiAssistRequest request);

    @GetMapping("/api/v1/projects/{projectId}/proposals")
    List<AiProposalDto> listProposals(@PathVariable("projectId") UUID projectId);

    @PostMapping("/api/v1/projects/{projectId}/proposals/{proposalId}/decide")
    AiProposalDto decideProposal(@PathVariable("projectId") UUID projectId,
                                 @PathVariable("proposalId") UUID proposalId,
                                 @RequestBody ProposalDecisionRequest request);
}
