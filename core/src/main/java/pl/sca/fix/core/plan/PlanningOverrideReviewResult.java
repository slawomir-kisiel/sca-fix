package pl.sca.fix.core.plan;

import java.util.List;

/** Typed outcome of CVE-override and repeated-property review. */
public record PlanningOverrideReviewResult(List<OverrideReviewEntry> entries,
                                           List<StrategyDecision> decisions,
                                           List<PlanIssue> warnings,
                                           List<PlanIssue> errors) {
    public PlanningOverrideReviewResult {
        entries = List.copyOf(entries == null ? List.of() : entries);
        decisions = List.copyOf(decisions == null ? List.of() : decisions);
        warnings = List.copyOf(warnings == null ? List.of() : warnings);
        errors = List.copyOf(errors == null ? List.of() : errors);
    }
}
