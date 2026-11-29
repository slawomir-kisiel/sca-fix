package pl.sca.fix.core.plan;

import java.util.List;

/** Complete, immutable result of resolving a candidate through the strategy matrix. */
public record StrategyResolution(List<StrategyDecision> decisions, List<PlanIssue> warnings, List<PlanIssue> errors) {
    public StrategyResolution {
        decisions = List.copyOf(decisions == null ? List.of() : decisions);
        warnings = List.copyOf(warnings == null ? List.of() : warnings);
        errors = List.copyOf(errors == null ? List.of() : errors);
    }

    public static StrategyResolution warning(String reason, String message) {
        return new StrategyResolution(List.of(), List.of(new PlanIssue(reason, message)), List.of());
    }
}
