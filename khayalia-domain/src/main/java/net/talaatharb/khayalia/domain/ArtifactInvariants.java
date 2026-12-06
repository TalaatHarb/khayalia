package net.talaatharb.khayalia.domain;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import net.talaatharb.khayalia.dto.ProductionDtos.ApprovalStatus;
import net.talaatharb.khayalia.dto.ProductionDtos.ProvenanceDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ReviewType;

/**
 * Core creative production invariants:
 * - Approved versions are immutable (must be superseded via a new version, never mutated in place).
 * - AI review findings cannot directly approve creative work.
 * - Provenance metadata must never persist API keys or secrets.
 */
public final class ArtifactInvariants {
    private ArtifactInvariants() {}

    public static void assertMutable(ApprovalStatus status, String artifactLabel) {
        if (status == ApprovalStatus.APPROVED) {
            throw StudioDomainException.conflict("APPROVED_ARTIFACT_IMMUTABLE",
                    artifactLabel + " is APPROVED and immutable. Create a new version or revision instead.");
        }
    }

    public static void assertReviewDecisionAllowed(ReviewType reviewType, String decision) {
        if (reviewType == ReviewType.AI_QC && "APPROVE".equalsIgnoreCase(decision)) {
            throw StudioDomainException.forbidden("AI_CANNOT_AUTO_APPROVE",
                    "AI review findings are advisory only and cannot approve creative work without explicit human approval.");
        }
    }

    public static ProvenanceDto sanitizeProvenance(ProvenanceDto provenance) {
        if (provenance == null) {
            return null;
        }
        Map<String, Object> safeParams = null;
        if (provenance.parameters() != null) {
            safeParams = new LinkedHashMap<>();
            for (var entry : provenance.parameters().entrySet()) {
                String k = entry.getKey() == null ? "" : entry.getKey().toLowerCase(Locale.ROOT);
                if (k.contains("key") || k.contains("token") || k.contains("secret") || k.contains("password")
                        || k.contains("authorization")) {
                    safeParams.put(entry.getKey(), "[REDACTED]");
                } else {
                    safeParams.put(entry.getKey(), entry.getValue());
                }
            }
        }
        return new ProvenanceDto(
                provenance.origin(),
                provenance.providerId(),
                provenance.modelId(),
                provenance.prompt(),
                provenance.negativePrompt(),
                provenance.seed(),
                safeParams,
                provenance.inputArtifactVersionIds(),
                provenance.jobId(),
                provenance.license(),
                provenance.author(),
                provenance.generatedAt()
        );
    }
}
