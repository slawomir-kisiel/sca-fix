package pl.sca.fix.core.dotnet.correlation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import pl.sca.fix.core.dotnet.graph.NuGetDependencyGraph;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.CorrelationStatus;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.VersionCompatibility;
import pl.sca.fix.core.report.VulnerableLibrary;
import pl.sca.fix.core.report.UpdateLevel;

/** Correlates confirmed NuGet packages with project.assets graphs. */
public final class NuGetCorrelationService {
    public CorrelationResult correlate(CanonicalScanReport report, List<NuGetProjectGraph> projects,
                                       UpdateLevel updateLevel) {
        List<CorrelationEntry> entries = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (VulnerableLibrary library : report.vulnerableLibraries()) {
            if (!"nuget".equalsIgnoreCase(library.groupId())) continue;
            List<DependencyTreeOccurrence> occurrences = new ArrayList<>();
            for (NuGetProjectGraph project : projects == null ? List.<NuGetProjectGraph>of() : projects) {
                for (NuGetDependencyGraph.Occurrence occurrence : project.graph().byPackage()
                        .getOrDefault(library.artifactId(), List.of())) {
                    if (!VersionCompatibility.matches(library.version(), occurrence.version(), updateLevel)) continue;
                    String node = occurrence.framework() + ":" + String.join("/", occurrence.dependencyPath());
                    occurrences.add(new DependencyTreeOccurrence(project.projectId(), project.projectId() + "/" + node,
                            node, occurrence.dependencyPath().size() - 1, null, occurrence.version(),
                            occurrence.direct() ? "DIRECT" : "TRANSITIVE"));
                }
            }
            occurrences.sort(Comparator.comparing(DependencyTreeOccurrence::projectId)
                    .thenComparing(DependencyTreeOccurrence::pathId));
            CorrelationStatus status = occurrences.isEmpty() ? CorrelationStatus.ORPHAN
                    : occurrences.size() == 1 ? CorrelationStatus.MATCHED : CorrelationStatus.AMBIGUOUS;
            entries.add(new CorrelationEntry(library.groupId() + ":" + library.artifactId() + ":" + library.version(),
                    status, occurrences, List.of()));
        }
        return new CorrelationResult(1, entries, warnings, List.of());
    }
}
