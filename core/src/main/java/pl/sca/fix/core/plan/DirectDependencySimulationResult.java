package pl.sca.fix.core.plan;

import java.util.List;

/** Result of testing a direct dependency update against a transitive finding. */
public record DirectDependencySimulationResult(boolean successful, boolean vulnerabilityResolved,
                                               List<PlanIssue> warnings, List<PlanIssue> errors) {
    public DirectDependencySimulationResult {
        warnings = List.copyOf(warnings == null ? List.of() : warnings);
        errors = List.copyOf(errors == null ? List.of() : errors);
    }
}
