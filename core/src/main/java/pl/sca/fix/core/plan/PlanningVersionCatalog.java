package pl.sca.fix.core.plan;

import java.util.List;
import java.util.Map;
import java.util.Set;
import pl.sca.fix.core.maven.VersionCacheDocument;

/** Version candidates plus lookup completeness for one planning run. */
public record PlanningVersionCatalog(Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                                     Set<String> requestedCoordinates,
                                     Map<String, List<String>> unavailable,
                                     boolean requireRequestedCoordinates) {
    public PlanningVersionCatalog {
        if (versions == null) versions = Map.of();
        else versions = versions.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> entry.getValue() == null ? List.of() : List.copyOf(entry.getValue())));
        requestedCoordinates = requestedCoordinates == null ? Set.of() : Set.copyOf(requestedCoordinates);
        if (unavailable == null) unavailable = Map.of();
        else unavailable = unavailable.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> entry.getValue() == null ? List.of() : List.copyOf(entry.getValue())));
    }

    /** Compatibility factory for callers that already provide a complete candidate map. */
    public static PlanningVersionCatalog complete(Map<String, List<VersionCacheDocument.VersionEntry>> versions) {
        return new PlanningVersionCatalog(versions, versions == null ? Set.of() : versions.keySet(), Map.of(), false);
    }

    public boolean available(String coordinate) {
        return !unavailable.containsKey(coordinate)
                && (!requireRequestedCoordinates || requestedCoordinates.contains(coordinate));
    }

    public List<String> failureReasons(String coordinate) {
        return unavailable.getOrDefault(coordinate, List.of("VERSION_METADATA_NOT_LOADED"));
    }
}
