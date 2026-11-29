package pl.sca.fix.core.plan;

import java.util.List;
import java.util.Objects;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.VulnerableLibrary;

/** A finding occurrence mapped to one physical version source and target. */
public record PlanningCandidate(VulnerableLibrary library, PlanningProject project,
                                VersionSource source, List<DependencyTreeOccurrence> occurrences,
                                String currentVersion, String targetVersion,
                                String cveOverrideTargetVersion, List<String> affectedLibraries) {
    public PlanningCandidate {
        Objects.requireNonNull(library, "library must not be null");
        Objects.requireNonNull(project, "project must not be null");
        Objects.requireNonNull(source, "source must not be null");
        occurrences = List.copyOf(occurrences == null ? List.of() : occurrences);
        affectedLibraries = List.copyOf(affectedLibraries == null ? List.of() : affectedLibraries);
    }

    public PlanningCandidate(VulnerableLibrary library, PlanningProject project, VersionSource source,
            List<DependencyTreeOccurrence> occurrences, String currentVersion, String targetVersion,
            List<String> affectedLibraries) {
        this(library, project, source, occurrences, currentVersion, targetVersion, targetVersion, affectedLibraries);
    }

    public PlanningCandidate withTarget(String version, List<String> affected) {
        return new PlanningCandidate(library, project, source, occurrences, currentVersion, version,
                cveOverrideTargetVersion, affected);
    }

    public PlanningCandidate withTargets(String version, String cveOverrideVersion, List<String> affected) {
        return new PlanningCandidate(library, project, source, occurrences, currentVersion, version,
                cveOverrideVersion, affected);
    }
}
