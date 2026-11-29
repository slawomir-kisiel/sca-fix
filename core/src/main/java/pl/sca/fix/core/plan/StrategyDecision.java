package pl.sca.fix.core.plan;

import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.LinkedHashMap;
import pl.sca.fix.core.report.DependencyTreeOccurrence;

/** Fully resolved, typed edit decision before PlanDocument aggregation. */
public record StrategyDecision(
        PlanningStrategy strategy,
        PlanningProject targetProject,
        PlanArtifact artifact,
        String currentVersion,
        String targetVersion,
        List<String> targetElements,
        String propertyName,
        VersionSource.SourceSection sourceSection,
        List<String> affectedLibraries,
        List<String> affectedCves,
        List<DependencyTreeOccurrence> occurrences,
        Map<String, String> details,
        List<PlanIssue> warnings) {

    public StrategyDecision {
        targetElements = List.copyOf(targetElements == null ? List.of() : targetElements);
        affectedLibraries = List.copyOf(affectedLibraries == null ? List.of() : affectedLibraries);
        affectedCves = List.copyOf(affectedCves == null ? List.of() : affectedCves);
        occurrences = List.copyOf(occurrences == null ? List.of() : occurrences);
        details = Collections.unmodifiableMap(new LinkedHashMap<>(details == null ? Map.of() : details));
        warnings = List.copyOf(warnings == null ? List.of() : warnings);
    }
}
