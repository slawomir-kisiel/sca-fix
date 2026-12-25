package pl.sca.fix.core.plan;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** A rule that prevents applying a plan item for a matching library coordinate. */
public record PlanSkipRule(String groupId, String artifactId, String versionPattern) {
    public PlanSkipRule {
        groupId = required(groupId, "groupId");
        artifactId = optional(artifactId);
        versionPattern = optional(versionPattern);
        if (artifactId == null && versionPattern != null) {
            throw new IllegalArgumentException("Version requires artifactId");
        }
    }

    public static PlanSkipRule parse(String descriptor) {
        if (descriptor == null || descriptor.isBlank()) {
            throw new IllegalArgumentException("Skip descriptor must not be blank");
        }
        String[] parts = descriptor.trim().split(":", -1);
        if (parts.length < 1 || parts.length > 3 || java.util.Arrays.stream(parts).anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Skip descriptor must be groupId, groupId:artifactId or groupId:artifactId:version");
        }
        return switch (parts.length) {
            case 1 -> new PlanSkipRule(parts[0], null, null);
            case 2 -> new PlanSkipRule(parts[0], parts[1], null);
            case 3 -> new PlanSkipRule(parts[0], parts[1], parts[2]);
            default -> throw new IllegalArgumentException("Unsupported skip descriptor: " + descriptor);
        };
    }

    public static List<PlanSkipRule> parseAll(List<String> descriptors) {
        return descriptors == null ? List.of() : descriptors.stream().filter(Objects::nonNull)
                .filter(value -> !value.isBlank()).map(PlanSkipRule::parse).distinct().toList();
    }

    public boolean matches(PlanItem item) {
        if (item == null || item.vulnerableArtifact() == null) return false;
        return matches(item.vulnerableArtifact().groupId(), item.vulnerableArtifact().artifactId(),
                item.currentVersion());
    }

    /** Matches a raw coordinate used by update-all before a PlanItem exists. */
    public boolean matches(String actualGroupId, String actualArtifactId, String actualVersion) {
        if (!matchesField(groupId, actualGroupId)) return false;
        if (artifactId != null && !matchesField(artifactId, actualArtifactId)) return false;
        if (versionPattern == null) return true;
        if (actualVersion == null) return false;
        return glob(versionPattern, actualVersion);
    }

    private static boolean matchesField(String pattern, String value) {
        if (value == null) return false;
        return pattern.indexOf('*') >= 0 ? glob(pattern, value) : pattern.equals(value);
    }

    private static boolean glob(String pattern, String value) {
        StringBuilder regex = new StringBuilder("^");
        int start = 0;
        for (int wildcard = pattern.indexOf('*'); wildcard >= 0; wildcard = pattern.indexOf('*', start)) {
            regex.append(Pattern.quote(pattern.substring(start, wildcard))).append(".*");
            start = wildcard + 1;
        }
        regex.append(Pattern.quote(pattern.substring(start))).append('$');
        return Pattern.matches(regex.toString(), value);
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }

    private static String optional(String value) { return value == null || value.isBlank() ? null : value.trim(); }
}
