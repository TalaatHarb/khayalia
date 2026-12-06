package net.talaatharb.khayalia.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotState;

/**
 * Enforces the canonical shot state machine from the production specification.
 */
public final class ShotLifecycle {
    private static final Map<ShotState, Set<ShotState>> ALLOWED = new EnumMap<>(ShotState.class);

    static {
        ALLOWED.put(ShotState.DRAFT, EnumSet.of(ShotState.BRIEF_READY));
        ALLOWED.put(ShotState.BRIEF_READY, EnumSet.of(ShotState.WAITING_FOR_ASSETS, ShotState.READY_TO_PRODUCE, ShotState.DRAFT));
        ALLOWED.put(ShotState.WAITING_FOR_ASSETS, EnumSet.of(ShotState.READY_TO_PRODUCE, ShotState.BRIEF_READY));
        ALLOWED.put(ShotState.READY_TO_PRODUCE, EnumSet.of(ShotState.PRODUCING, ShotState.WAITING_FOR_ASSETS, ShotState.BRIEF_READY));
        ALLOWED.put(ShotState.PRODUCING, EnumSet.of(ShotState.CANDIDATE_REVIEW, ShotState.READY_TO_PRODUCE));
        ALLOWED.put(ShotState.CANDIDATE_REVIEW, EnumSet.of(ShotState.APPROVED, ShotState.READY_TO_PRODUCE));
        ALLOWED.put(ShotState.APPROVED, EnumSet.of(ShotState.READY_FOR_ASSEMBLY, ShotState.BRIEF_READY));
        ALLOWED.put(ShotState.READY_FOR_ASSEMBLY, EnumSet.of(ShotState.APPROVED, ShotState.BRIEF_READY));
    }

    private ShotLifecycle() {}

    public static boolean canTransition(ShotState from, ShotState to) {
        if (from == null || to == null) {
            return false;
        }
        if (from == to) {
            return true;
        }
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static void assertTransition(ShotState from, ShotState to) {
        if (!canTransition(from, to)) {
            throw StudioDomainException.conflict("INVALID_SHOT_TRANSITION",
                    "Cannot transition shot from " + from + " to " + to + ". Allowed targets: "
                            + ALLOWED.getOrDefault(from, Set.of()));
        }
    }

    public static Set<ShotState> allowedTargets(ShotState from) {
        return Set.copyOf(ALLOWED.getOrDefault(from, Set.of()));
    }
}
