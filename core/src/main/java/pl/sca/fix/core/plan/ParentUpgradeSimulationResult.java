package pl.sca.fix.core.plan;

import java.util.List;

/** Result of simulating all eligible external-parent/BOM upgrades as one batch. */
public record ParentUpgradeSimulationResult(boolean successful,
                                            List<PlanningProject> projects,
                                            List<StrategyDecision> decisions,
                                            List<PlanIssue> warnings,
                                            List<PlanIssue> errors,
                                            int effectivePomCount) {
    public ParentUpgradeSimulationResult {
        projects = List.copyOf(projects == null ? List.of() : projects);
        decisions = List.copyOf(decisions == null ? List.of() : decisions);
        warnings = List.copyOf(warnings == null ? List.of() : warnings);
        errors = List.copyOf(errors == null ? List.of() : errors);
    }
}
