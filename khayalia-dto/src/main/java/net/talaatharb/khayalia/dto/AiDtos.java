package net.talaatharb.khayalia.dto;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AiDtos {
    private AiDtos() {}

    public enum AiProposalType {
        SCREENPLAY_REVISION,
        STORY_BIBLE_ENTRY,
        SHOT_BREAKDOWN,
        STORYBOARD_PROMPT,
        CONTINUITY_NOTE,
        TIMELINE_SUGGESTION
    }

    public record AiProposalDto(
            UUID id,
            UUID projectId,
            AiProposalType type,
            String title,
            String summary,
            String rationale,
            Map<String, Object> payload,
            String status, // PENDING, ACCEPTED, REJECTED
            String providerId,
            String modelId,
            Instant createdAt,
            Instant decidedAt
    ) {}

    public record AiAssistRequest(
            UUID projectId,
            String providerId,
            String modelId,
            @NotBlank String prompt,
            String contextSection, // PROJECT, STORY, SCENES, SHOTS, STORYBOARD, REVIEW, TIMELINE
            boolean createProposal
    ) {}

    public record AiAssistResponse(
            String providerId,
            String modelId,
            String reply,
            List<AiProposalDto> proposals,
            Instant respondedAt
    ) {}

    public record ProposalDecisionRequest(
            boolean accept,
            String comment
    ) {}
}
