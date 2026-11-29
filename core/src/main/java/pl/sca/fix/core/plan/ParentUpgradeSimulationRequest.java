package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.List;

/** Inputs for one atomic parent/BOM update simulation and replan. */
public record ParentUpgradeSimulationRequest(List<StrategyDecision> proposals,
                                             List<PlanningProject> projects,
                                             Path repository,
                                             Path probeDirectory) {
    public ParentUpgradeSimulationRequest {
        proposals = List.copyOf(proposals == null ? List.of() : proposals);
        projects = List.copyOf(projects == null ? List.of() : projects);
        if (repository == null) throw new IllegalArgumentException("repository must not be null");
        if (probeDirectory == null) throw new IllegalArgumentException("probeDirectory must not be null");
    }
}
