package pl.sca.fix.core.plan;

import java.util.List;

public record CandidateBuildResult(List<PlanningCandidate> candidates, List<PlanIssue> warnings) {
    public CandidateBuildResult {
        candidates = List.copyOf(candidates == null ? List.of() : candidates);
        warnings = List.copyOf(warnings == null ? List.of() : warnings);
    }
}
