package net.talaatharb.khayalia.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import net.talaatharb.khayalia.dto.ProductionDtos.ApprovalStatus;
import net.talaatharb.khayalia.dto.ProductionDtos.ProvenanceDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ReviewType;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotState;
import org.junit.jupiter.api.Test;

class ShotLifecycleTest {
    @Test
    void validShotTransitionsSucceed() {
        assertDoesNotThrow(() -> ShotLifecycle.assertTransition(ShotState.DRAFT, ShotState.BRIEF_READY));
        assertDoesNotThrow(() -> ShotLifecycle.assertTransition(ShotState.BRIEF_READY, ShotState.READY_TO_PRODUCE));
        assertDoesNotThrow(() -> ShotLifecycle.assertTransition(ShotState.READY_TO_PRODUCE, ShotState.PRODUCING));
        assertDoesNotThrow(() -> ShotLifecycle.assertTransition(ShotState.PRODUCING, ShotState.CANDIDATE_REVIEW));
        assertDoesNotThrow(() -> ShotLifecycle.assertTransition(ShotState.CANDIDATE_REVIEW, ShotState.APPROVED));
        assertDoesNotThrow(() -> ShotLifecycle.assertTransition(ShotState.APPROVED, ShotState.READY_FOR_ASSEMBLY));
    }

    @Test
    void skippingDirectlyFromDraftToApprovedIsRejected() {
        var ex = assertThrows(StudioDomainException.class,
                () -> ShotLifecycle.assertTransition(ShotState.DRAFT, ShotState.APPROVED));
        assertEquals("INVALID_SHOT_TRANSITION", ex.code());
        assertEquals(409, ex.httpStatus());
    }

    @Test
    void approvedArtifactIsImmutableAndAiCannotAutoApprove() {
        assertThrows(StudioDomainException.class,
                () -> ArtifactInvariants.assertMutable(ApprovalStatus.APPROVED, "Asset v1"));
        assertThrows(StudioDomainException.class,
                () -> ArtifactInvariants.assertReviewDecisionAllowed(ReviewType.AI_QC, "APPROVE"));
    }

    @Test
    void provenanceRedactsSecrets() {
        var dirty = new ProvenanceDto("AI_GENERATED", "openai", "gpt-image-1", "hero", "", 42L,
                Map.of("apiKey", "sk-secret", "steps", 20), List.of(), null, "MIT", "owner", Instant.now());
        var clean = ArtifactInvariants.sanitizeProvenance(dirty);
        assertEquals("[REDACTED]", clean.parameters().get("apiKey"));
        assertEquals(20, clean.parameters().get("steps"));
    }

    @Test
    void fountainParserExtractsScenesAndCharacters() {
        String script = """
                Title: The Golden Compass

                INT. OBSERVATORY - NIGHT

                NOUR adjusts a brass astrolabe.

                NOUR
                The alignment begins at midnight.

                TARIQ
                Then we have ten minutes.

                EXT. COURTYARD - DAWN

                Sunlight spills across the desert stone.
                """;
        var scenes = FountainParser.parseScenes(script);
        assertEquals(2, scenes.size());
        assertEquals("OBSERVATORY", scenes.get(0).locationName());
        assertEquals("NIGHT", scenes.get(0).timeOfDay());
        assertEquals(List.of("Nour", "Tariq"), scenes.get(0).characters());
        assertEquals("COURTYARD", scenes.get(1).locationName());
        assertEquals("DAWN", scenes.get(1).timeOfDay());
    }
}
