package pl.sca.fix.core.dotnet.graph;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Resolved NuGet graph indexed by package ID and framework. */
public record NuGetDependencyGraph(Path assetsPath, String assetsHash, List<Occurrence> occurrences,
                                   Map<String, List<Occurrence>> byPackage) {
    public NuGetDependencyGraph {
        occurrences = List.copyOf(occurrences == null ? List.of() : occurrences);
        byPackage = byPackage == null ? Map.of() : byPackage.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> List.copyOf(e.getValue())));
    }

    public record Occurrence(String packageId, String version, String framework, boolean direct,
                             boolean projectReference, List<String> dependencyPath) {
        public Occurrence {
            dependencyPath = List.copyOf(dependencyPath == null ? List.of() : dependencyPath);
        }
    }
}
