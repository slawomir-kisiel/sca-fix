package pl.sca.fix.core.plan;

import java.util.Map;
import java.util.Objects;

/** Strategy-specific information needed to register an accepted physical change. */
public record StrategyAttemptDescription(PlanningStrategy strategy, String groupId, String artifactId,
        String currentVersion, String propertyName, VersionSource.SourceSection sourceSection,
        Map<String, String> details) {
    public StrategyAttemptDescription {
        Objects.requireNonNull(strategy, "strategy must not be null");
        Objects.requireNonNull(sourceSection, "sourceSection must not be null");
        details = Map.copyOf(details == null ? Map.of() : details);
    }
}
