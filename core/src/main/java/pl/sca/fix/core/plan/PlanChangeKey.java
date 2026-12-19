package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Identifies the physical source element affected by a plan change. */
final class PlanChangeKey {
    private PlanChangeKey() { }

    static String forDecision(StrategyDecision decision) {
        String pom = decision.targetProject() == null ? "?"
                : normalize(decision.targetProject().pomPath());
        return pom + "|" + scope(decision.strategy().name(), decision.artifact(),
                decision.propertyName(), decision.targetElements());
    }

    static String forItem(PlanItem item) {
        Map<String, String> details = item.details();
        String property = details.get("propertyName");
        List<String> targetElements = split(details.get("targetElements"));
        return item.project().pomPath() + "|" + scope(item.strategy(), item.artifact(), property, targetElements);
    }

    private static String scope(String strategy, PlanArtifact artifact, String property,
            List<String> targetElements) {
        String normalized = strategy == null ? "" : strategy.toUpperCase();
        String coordinates = artifact == null ? "?" : artifact.groupId() + ":" + artifact.artifactId();
        if (normalized.equals("REMOVE_PROPERTY") || normalized.equals("PROPERTY")
                || normalized.equals("PARENT_PROPERTY_OVERRIDE")) {
            return "property:" + (property == null ? "?" : property);
        }
        if (normalized.equals("REMOVE_DEPENDENCY_MANAGEMENT")
                || normalized.equals("DEPENDENCY_MANAGEMENT")) {
            return "dependencyManagement:" + coordinates;
        }
        if (normalized.equals("UPGRADE_PARENT") || normalized.equals("UPGRADE_EXT_PARENT")) {
            return "parent:" + coordinates + ":" + String.join(",", targetElements);
        }
        if (normalized.equals("REMOVE_VERSION") || normalized.equals("DIRECT_DEPENDENCY")
                || normalized.equals("CVE_OVERRIDE")) {
            return "dependencies:" + coordinates;
        }
        return normalized + ":" + coordinates + ":" + String.join(",", targetElements);
    }

    private static List<String> split(String value) {
        return value == null || value.isBlank() ? List.of() : List.of(value.split(","));
    }

    private static String normalize(Path path) {
        return path.toAbsolutePath().normalize().toString();
    }
}
