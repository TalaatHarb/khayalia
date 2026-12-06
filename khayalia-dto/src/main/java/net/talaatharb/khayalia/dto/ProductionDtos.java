package net.talaatharb.khayalia.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ProductionDtos {
    private ProductionDtos() {}

    public enum ShotState {
        DRAFT,
        BRIEF_READY,
        WAITING_FOR_ASSETS,
        READY_TO_PRODUCE,
        PRODUCING,
        CANDIDATE_REVIEW,
        APPROVED,
        READY_FOR_ASSEMBLY
    }

    public enum AssetCategory {
        CHARACTER, LOCATION, PROP, AUDIO, VIDEO, STORYBOARD, MODEL_3D, GENERAL
    }

    public enum ApprovalStatus {
        DRAFT, REVIEW, APPROVED, REJECTED, SUPERSEDED
    }

    public enum ReviewType {
        TECHNICAL_QC, AI_QC, HUMAN_QC
    }

    public enum JobStatus {
        PENDING, SUBMITTED, RUNNING, COMPLETED, FAILED, CANCELLED
    }

    public record SceneDto(
            UUID id,
            UUID projectId,
            int sceneNumber,
            String heading,
            String locationName,
            String timeOfDay,
            String synopsis,
            List<String> characterNames,
            List<String> propNames,
            Instant updatedAt
    ) {}

    public record CreateSceneRequest(
            int sceneNumber,
            @NotBlank String heading,
            String locationName,
            String timeOfDay,
            String synopsis,
            List<String> characterNames,
            List<String> propNames
    ) {}

    public record ShotBriefDto(
            String narrativePurpose,
            String cameraFraming,
            String cameraAngle,
            String cameraMovement,
            double durationSeconds,
            String aspectRatio,
            List<String> visualRequirements,
            String continuityNotes,
            List<String> preferredMethods
    ) {}

    public record ShotDto(
            UUID id,
            UUID projectId,
            UUID sceneId,
            String shotCode,
            int orderIndex,
            String title,
            ShotState state,
            ShotBriefDto brief,
            List<UUID> linkedAssetVersionIds,
            UUID approvedTakeId,
            Instant updatedAt
    ) {}

    public record CreateShotRequest(
            @NotNull UUID sceneId,
            @NotBlank String shotCode,
            int orderIndex,
            @NotBlank String title,
            ShotBriefDto brief,
            List<UUID> linkedAssetVersionIds
    ) {}

    public record UpdateShotRequest(
            String title,
            Integer orderIndex,
            ShotBriefDto brief,
            List<UUID> linkedAssetVersionIds
    ) {}

    public record TransitionShotStateRequest(
            @NotNull ShotState targetState,
            String rationale
    ) {}

    public record StoryboardPanelDto(
            UUID id,
            UUID projectId,
            UUID sceneId,
            UUID shotId,
            int orderIndex,
            String title,
            String visualPrompt,
            String cameraNotes,
            String dialogueNotes,
            double durationSeconds,
            UUID imageAssetVersionId,
            int version,
            Instant updatedAt
    ) {}

    public record CreateStoryboardPanelRequest(
            UUID sceneId,
            UUID shotId,
            int orderIndex,
            @NotBlank String title,
            String visualPrompt,
            String cameraNotes,
            String dialogueNotes,
            double durationSeconds,
            UUID imageAssetVersionId
    ) {}

    public record ReorderPanelsRequest(List<UUID> panelIds) {}

    public record ProvenanceDto(
            String origin, // HUMAN, AI_GENERATED, IMPORTED, EXTERNAL_LINK, MCP_TOOL
            String providerId,
            String modelId,
            String prompt,
            String negativePrompt,
            Long seed,
            Map<String, Object> parameters,
            List<UUID> inputArtifactVersionIds,
            UUID jobId,
            String license,
            String author,
            Instant generatedAt
    ) {}

    public record AssetVersionDto(
            UUID id,
            UUID assetId,
            int versionNumber,
            String label,
            String mimeType,
            String fileName,
            String storagePath,
            String sha256,
            long byteSize,
            ApprovalStatus approvalStatus,
            ProvenanceDto provenance,
            Instant createdAt
    ) {}

    public record AssetDto(
            UUID id,
            UUID projectId,
            AssetCategory category,
            String name,
            String description,
            List<String> tags,
            UUID currentVersionId,
            List<AssetVersionDto> versions,
            Instant updatedAt
    ) {}

    public record CreateAssetRequest(
            @NotNull AssetCategory category,
            @NotBlank String name,
            String description,
            List<String> tags
    ) {}

    public record CreateAssetVersionRequest(
            String label,
            @NotBlank String mimeType,
            @NotBlank String fileName,
            @NotBlank String base64Content,
            ProvenanceDto provenance
    ) {}

    public record ApproveArtifactRequest(
            @NotNull ApprovalStatus status,
            String comment
    ) {}

    public record TakeDto(
            UUID id,
            UUID projectId,
            UUID shotId,
            int takeNumber,
            String productionMethod, // IMAGE_GEN, VIDEO_GEN, BLENDER, AUDIO, IMPORTED, HYBRID
            String label,
            UUID mediaAssetVersionId,
            double durationSeconds,
            ApprovalStatus approvalStatus,
            ProvenanceDto provenance,
            List<ReviewDto> reviews,
            Instant createdAt
    ) {}

    public record CreateTakeRequest(
            @NotNull UUID shotId,
            @NotBlank String productionMethod,
            String label,
            UUID mediaAssetVersionId,
            double durationSeconds,
            ProvenanceDto provenance
    ) {}

    public record ReviewDto(
            UUID id,
            UUID projectId,
            UUID targetId,
            String targetType, // TAKE, ASSET_VERSION, SCREENPLAY
            ReviewType reviewType,
            String reviewer,
            String decision, // COMMENT, APPROVE, REQUEST_CHANGES, REJECT
            String summary,
            List<String> findings,
            Double confidence,
            Instant createdAt
    ) {}

    public record CreateReviewRequest(
            @NotNull UUID targetId,
            @NotBlank String targetType,
            @NotNull ReviewType reviewType,
            @NotBlank String decision,
            @NotBlank String summary,
            List<String> findings,
            Double confidence
    ) {}

    public record TechnicalQcCheck(String name, boolean passed, String detail) {}

    public record TechnicalQcResultDto(
            UUID targetId,
            boolean passed,
            List<TechnicalQcCheck> checks,
            Instant evaluatedAt
    ) {}

    public record ProductionJobDto(
            UUID id,
            UUID projectId,
            UUID targetArtifactId,
            String taskType,
            String providerId,
            String modelId,
            JobStatus status,
            double progress,
            String message,
            Map<String, Object> parameters,
            List<UUID> outputArtifactVersionIds,
            String errorCode,
            String errorDetails,
            Instant createdAt,
            Instant startedAt,
            Instant completedAt
    ) {}

    public record TimelineClipDto(
            UUID id,
            String trackName,
            String trackType, // VIDEO, AUDIO, SUBTITLE
            int orderIndex,
            UUID sourceTakeId,
            UUID sourceAssetVersionId,
            String label,
            double startSeconds,
            double durationSeconds,
            String subtitleText
    ) {}

    public record TimelineTrackDto(
            String name,
            String type,
            List<TimelineClipDto> clips
    ) {}

    public record TimelineDto(
            UUID projectId,
            int version,
            double totalDurationSeconds,
            List<TimelineTrackDto> tracks,
            Instant updatedAt
    ) {}

    public record SaveTimelineRequest(List<TimelineClipDto> clips) {}

    public record ExportMovieRequest(
            String outputFileName,
            int width,
            int height,
            double frameRate,
            String format // MP4, ANIMATIC_MP4, OTIO_JSON
    ) {}

    public record ExportMovieResultDto(
            UUID projectId,
            String format,
            String outputPath,
            boolean ffmpegUsed,
            long byteSize,
            double durationSeconds,
            String summary,
            Instant exportedAt
    ) {}
}
