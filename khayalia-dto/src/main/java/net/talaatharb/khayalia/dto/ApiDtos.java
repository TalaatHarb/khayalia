package net.talaatharb.khayalia.dto;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ApiDtos {
    private ApiDtos() {}

    public record ApiError(String code, String message, Map<String, Object> details) {}

    public record ProviderCapability(
            String providerId,
            String displayName,
            String locality, // LOCAL or EXTERNAL
            List<String> taskTypes,
            boolean available,
            boolean configured,
            String modelFamily,
            String license,
            String notes
    ) {}

    public record CapabilitiesResponse(
            String applicationName,
            String apiVersion,
            String deploymentMode,
            boolean ffmpegAvailable,
            boolean blenderAvailable,
            List<ProviderCapability> providers,
            String mcpEndpointHint
    ) {}

    public record CallerInfo(
            String principalId,
            String displayName,
            String authMode,
            boolean canWrite,
            boolean admin
    ) {}

    public record ProjectSettings(
            String format,
            String aspectRatio,
            double frameRate,
            int width,
            int height,
            String language,
            String targetMedium // FILM, ANIMATION, GRAPHIC_NOVEL
    ) {
        public static ProjectSettings defaults() {
            return new ProjectSettings("1080p", "16:9", 24.0, 1920, 1080, "en", "FILM");
        }
    }

    public record ProjectSummary(
            UUID id,
            String title,
            String description,
            long revision,
            ProjectSettings settings,
            int sceneCount,
            int shotCount,
            int assetCount,
            boolean archived,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record ProjectDetail(
            UUID id,
            String title,
            String description,
            long revision,
            ProjectSettings settings,
            boolean archived,
            Instant createdAt,
            Instant updatedAt,
            List<StoryDtos.StoryBibleEntryDto> storyBible,
            StoryDtos.ScreenplayDto screenplay,
            List<ProductionDtos.SceneDto> scenes,
            List<ProductionDtos.ShotDto> shots,
            List<ProductionDtos.StoryboardPanelDto> storyboardPanels,
            List<ProductionDtos.AssetDto> assets,
            List<ProductionDtos.TakeDto> takes,
            ProductionDtos.TimelineDto timeline
    ) {}

    public record CreateProjectRequest(
            @NotBlank String title,
            String description,
            ProjectSettings settings
    ) {}

    public record UpdateProjectRequest(
            @NotBlank String title,
            String description,
            ProjectSettings settings,
            long expectedRevision
    ) {}

    public record ExportPackageResult(
            UUID projectId,
            String archivePath,
            String sha256,
            long byteSize,
            int artifactCount,
            Instant exportedAt
    ) {}
}
