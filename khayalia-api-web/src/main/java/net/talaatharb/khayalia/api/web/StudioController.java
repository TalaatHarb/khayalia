package net.talaatharb.khayalia.api.web;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.talaatharb.khayalia.api.StudioApi;
import net.talaatharb.khayalia.application.AiAssistantService;
import net.talaatharb.khayalia.application.McpHubService;
import net.talaatharb.khayalia.application.MediaApplicationService;
import net.talaatharb.khayalia.application.StudioApplicationService;
import net.talaatharb.khayalia.dto.AiDtos.*;
import net.talaatharb.khayalia.dto.ApiDtos.*;
import net.talaatharb.khayalia.dto.McpDtos.*;
import net.talaatharb.khayalia.dto.MediaDtos.*;
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import net.talaatharb.khayalia.dto.StoryDtos.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@RestController
public class StudioController implements StudioApi {
    private final StudioApplicationService studio;
    private final MediaApplicationService media;
    private final McpHubService mcpHub;
    private final AiAssistantService ai;
    private final String deploymentMode;

    public StudioController(StudioApplicationService studio, MediaApplicationService media,
                            McpHubService mcpHub, AiAssistantService ai,
                            @Value("${khayalia.deployment-mode:LOCAL}") String deploymentMode) {
        this.studio = studio;
        this.media = media;
        this.mcpHub = mcpHub;
        this.ai = ai;
        this.deploymentMode = deploymentMode;
    }

    @Override
    public CapabilitiesResponse capabilities() {
        return studio.capabilities(deploymentMode);
    }

    @Override
    public CallerInfo me() {
        String caller = currentCaller();
        boolean canWrite = !"reader".equals(caller);
        return new CallerInfo(caller, caller, "token", canWrite, "owner".equals(caller));
    }

    @Override
    public List<ProjectSummary> listProjects() {
        return studio.listProjects();
    }

    @Override
    public ProjectDetail createProject(@Valid CreateProjectRequest request) {
        return studio.createProject(request);
    }

    @Override
    public ProjectDetail createSampleProject() {
        return studio.createSampleProject();
    }

    @Override
    public ProjectDetail getProject(UUID projectId) {
        return studio.getProject(projectId);
    }

    @Override
    public ProjectDetail updateProject(UUID projectId, @Valid UpdateProjectRequest request) {
        return studio.updateProject(projectId, request);
    }

    @Override
    public void archiveProject(UUID projectId) {
        studio.archiveProject(projectId);
    }

    @Override
    public ExportPackageResult exportProjectPackage(UUID projectId) {
        return studio.exportProjectPackage(projectId);
    }

    @Override
    public List<StoryBibleEntryDto> listStoryBible(UUID projectId) {
        return studio.listStoryBible(projectId);
    }

    @Override
    public StoryBibleEntryDto createStoryBibleEntry(UUID projectId, @Valid CreateStoryBibleEntryRequest request) {
        return studio.createStoryBibleEntry(projectId, request);
    }

    @Override
    public StoryBibleEntryDto updateStoryBibleEntry(UUID projectId, UUID entryId, @Valid CreateStoryBibleEntryRequest request) {
        return studio.updateStoryBibleEntry(projectId, entryId, request);
    }

    @Override
    public void deleteStoryBibleEntry(UUID projectId, UUID entryId) {
        studio.deleteStoryBibleEntry(projectId, entryId);
    }

    @Override
    public ScreenplayDto getScreenplay(UUID projectId) {
        return studio.getScreenplay(projectId);
    }

    @Override
    public ScreenplayDto saveScreenplayRevision(UUID projectId, @Valid SaveScreenplayRequest request) {
        return studio.saveScreenplayRevision(projectId, request, currentCaller());
    }

    @Override
    public FountainExportDto exportScreenplayFountain(UUID projectId) {
        return studio.exportScreenplayFountain(projectId);
    }

    @Override
    public List<SceneDto> listScenes(UUID projectId) {
        return studio.listScenes(projectId);
    }

    @Override
    public SceneDto createScene(UUID projectId, @Valid CreateSceneRequest request) {
        return studio.createScene(projectId, request);
    }

    @Override
    public void deleteScene(UUID projectId, UUID sceneId) {
        studio.deleteScene(projectId, sceneId);
    }

    @Override
    public List<ShotDto> listShots(UUID projectId) {
        return studio.listShots(projectId);
    }

    @Override
    public ShotDto createShot(UUID projectId, @Valid CreateShotRequest request) {
        return studio.createShot(projectId, request);
    }

    @Override
    public ShotDto updateShot(UUID projectId, UUID shotId, UpdateShotRequest request) {
        return studio.updateShot(projectId, shotId, request);
    }

    @Override
    public ShotDto transitionShotState(UUID projectId, UUID shotId, @Valid TransitionShotStateRequest request) {
        return studio.transitionShotState(projectId, shotId, request);
    }

    @Override
    public List<StoryboardPanelDto> listStoryboardPanels(UUID projectId) {
        return studio.listStoryboardPanels(projectId);
    }

    @Override
    public StoryboardPanelDto createStoryboardPanel(UUID projectId, @Valid CreateStoryboardPanelRequest request) {
        return studio.createStoryboardPanel(projectId, request);
    }

    @Override
    public List<StoryboardPanelDto> reorderStoryboardPanels(UUID projectId, ReorderPanelsRequest request) {
        return studio.reorderStoryboardPanels(projectId, request);
    }

    @Override
    public List<AssetDto> listAssets(UUID projectId) {
        return studio.listAssets(projectId);
    }

    @Override
    public AssetDto createAsset(UUID projectId, @Valid CreateAssetRequest request) {
        return studio.createAsset(projectId, request);
    }

    @Override
    public AssetVersionDto createAssetVersion(UUID projectId, UUID assetId, @Valid CreateAssetVersionRequest request) {
        return studio.createAssetVersion(projectId, assetId, request);
    }

    @Override
    public Map<String, String> getAssetVersionContent(UUID projectId, UUID versionId) {
        return studio.getAssetVersionContent(projectId, versionId);
    }

    @Override
    public AssetVersionDto approveAssetVersion(UUID projectId, UUID versionId, @Valid ApproveArtifactRequest request) {
        return studio.approveAssetVersion(projectId, versionId, request);
    }

    @Override
    public List<TakeDto> listTakes(UUID projectId) {
        return studio.listTakes(projectId);
    }

    @Override
    public TakeDto createTake(UUID projectId, @Valid CreateTakeRequest request) {
        return studio.createTake(projectId, request);
    }

    @Override
    public TakeDto approveTake(UUID projectId, UUID takeId, @Valid ApproveArtifactRequest request) {
        return studio.approveTake(projectId, takeId, request, currentCaller());
    }

    @Override
    public TechnicalQcResultDto runTechnicalQc(UUID projectId, UUID takeId) {
        return studio.runTechnicalQc(projectId, takeId);
    }

    @Override
    public ReviewDto createReview(UUID projectId, @Valid CreateReviewRequest request) {
        return studio.createReview(projectId, request, currentCaller());
    }

    @Override
    public List<ProductionJobDto> listJobs(UUID projectId) {
        return studio.listJobs(projectId);
    }

    @Override
    public TimelineDto getTimeline(UUID projectId) {
        return studio.getTimeline(projectId);
    }

    @Override
    public TimelineDto saveTimeline(UUID projectId, SaveTimelineRequest request) {
        return studio.saveTimeline(projectId, request);
    }

    @Override
    public ExportMovieResultDto exportMovie(UUID projectId, ExportMovieRequest request) {
        return studio.exportMovie(projectId, request);
    }

    @Override
    public List<ImageModelInfo> listImageModels() {
        return media.listImageModels();
    }

    @Override
    public ImageResultDto generateImage(@Valid ImageGenerateRequest request) {
        return media.generateImage(request);
    }

    @Override
    public ImageResultDto editImage(@Valid ImageEditRequest request) {
        return media.editImage(request);
    }

    @Override
    public List<AudioModelInfo> listAudioModels() {
        return media.listAudioModels();
    }

    @Override
    public AudioResultDto synthesizeSpeech(@Valid TtsRequest request) {
        return media.synthesizeSpeech(request);
    }

    @Override
    public AudioResultDto cloneVoice(@Valid VoiceCloneRequest request) {
        return media.cloneVoice(request);
    }

    @Override
    public AudioResultDto generateMusicOrSfx(@Valid MusicGenerateRequest request) {
        return media.generateMusicOrSfx(request);
    }

    @Override
    public SttResultDto transcribeAudio(@Valid SttRequest request) {
        return media.transcribeAudio(request);
    }

    @Override
    public List<ProviderConfigDto> listProviders() {
        return studio.listProviders();
    }

    @Override
    public ProviderConfigDto saveProvider(@Valid SaveProviderConfigRequest request) {
        return studio.saveProvider(request);
    }

    @Override
    public List<McpServerConfigDto> listMcpServers() {
        return mcpHub.listServers();
    }

    @Override
    public McpServerConfigDto saveMcpServer(@Valid SaveMcpServerRequest request) {
        return mcpHub.saveServer(request);
    }

    @Override
    public void deleteMcpServer(UUID serverId) {
        mcpHub.deleteServer(serverId);
    }

    @Override
    public McpConnectionStatusDto connectMcpServer(UUID serverId) {
        return mcpHub.connect(serverId);
    }

    @Override
    public McpConnectionStatusDto disconnectMcpServer(UUID serverId) {
        return mcpHub.disconnect(serverId);
    }

    @Override
    public McpConnectionStatusDto getMcpServerStatus(UUID serverId) {
        return mcpHub.status(serverId);
    }

    @Override
    public List<McpToolInfoDto> listMcpServerTools(UUID serverId) {
        return mcpHub.listTools(serverId);
    }

    @Override
    public McpToolCallResultDto callMcpServerTool(UUID serverId, @Valid McpToolCallRequest request) {
        return mcpHub.callTool(serverId, request);
    }

    @Override
    public AiAssistResponse aiAssist(@Valid AiAssistRequest request) {
        return ai.assist(request);
    }

    @Override
    public List<AiProposalDto> listProposals(UUID projectId) {
        return ai.listProposals(projectId);
    }

    @Override
    public AiProposalDto decideProposal(UUID projectId, UUID proposalId, ProposalDecisionRequest request) {
        return ai.decideProposal(projectId, proposalId, request);
    }

    private static String currentCaller() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes sra) {
            Principal p = sra.getRequest().getUserPrincipal();
            if (p != null && p.getName() != null) {
                return p.getName();
            }
        }
        return "owner";
    }
}
