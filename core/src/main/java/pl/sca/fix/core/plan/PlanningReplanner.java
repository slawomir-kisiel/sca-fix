package pl.sca.fix.core.plan;

import java.util.List;

/** Re-resolves every report finding against the temporary, regenerated effective-POM models. */
@FunctionalInterface
public interface PlanningReplanner {
    StrategyResolution replan(List<PlanningProject> updatedProjects);
}
