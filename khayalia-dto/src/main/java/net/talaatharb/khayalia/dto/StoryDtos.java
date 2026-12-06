package net.talaatharb.khayalia.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class StoryDtos {
    private StoryDtos() {}

    public enum StoryBibleCategory {
        CHARACTER, LOCATION, PROP, WORLD_RULE, STYLE_NOTE
    }

    public record StoryBibleEntryDto(
            UUID id,
            UUID projectId,
            StoryBibleCategory category,
            String name,
            String summary,
            String details,
            List<String> tags,
            Map<String, String> attributes,
            UUID primaryAssetVersionId,
            int version,
            Instant updatedAt
    ) {}

    public record CreateStoryBibleEntryRequest(
            @NotNull StoryBibleCategory category,
            @NotBlank String name,
            String summary,
            String details,
            List<String> tags,
            Map<String, String> attributes,
            UUID primaryAssetVersionId
    ) {}

    public record ScreenplayRevisionDto(
            UUID id,
            int revisionNumber,
            String title,
            String fountainText,
            String changeSummary,
            String author,
            ProductionDtos.ApprovalStatus status,
            Instant createdAt
    ) {}

    public record ScreenplayDto(
            UUID projectId,
            int currentRevision,
            String title,
            String fountainText,
            ProductionDtos.ApprovalStatus status,
            List<ScreenplayRevisionDto> revisions,
            Instant updatedAt
    ) {}

    public record SaveScreenplayRequest(
            @NotBlank String title,
            @NotBlank String fountainText,
            String changeSummary,
            boolean approve
    ) {}

    public record FountainExportDto(
            UUID projectId,
            String filename,
            String content
    ) {}
}
