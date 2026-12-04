package pl.sca.fix.core.discovery;

import java.util.Objects;
import pl.sca.fix.core.model.ProjectModel;

/** Selector accepted by the CLI projects option. */
public record ProjectSelector(String value) {
    public ProjectSelector {
        Objects.requireNonNull(value, "selector must not be null");
        value = value.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("selector must not be blank");
        String[] parts = value.split(":", -1);
        if (!value.equals("*") && (parts.length < 2 || parts.length > 3
                || parts[0].isBlank() || parts[1].isBlank()
                || parts.length == 3 && parts[2].isBlank())) {
            throw new IllegalArgumentException("unsupported Maven project selector: " + value);
        }
    }

    boolean mayMatch(PomDescriptor descriptor) {
        if (value.equals("*")) return true;
        String[] parts = value.split(":", -1);
        return matchesKnown(parts[0], descriptor.groupId())
                && matchesKnown(parts[1], descriptor.artifactId())
                && (parts.length < 3 || matchesKnown(parts[2], descriptor.version()));
    }

    public boolean matches(ProjectModel project) {
        String[] parts = value.split(":", -1);
        if (value.equals("*")) return true;
        if (parts.length == 2) {
            return globMatches(parts[0], project.coordinate().groupId())
                    && globMatches(parts[1], project.coordinate().artifactId());
        }
        if (parts.length == 3) {
            return globMatches(parts[0], project.coordinate().groupId())
                    && globMatches(parts[1], project.coordinate().artifactId())
                    && globMatches(parts[2], project.coordinate().version());
        }
        return false;
    }

    private static boolean matchesKnown(String pattern, String value) {
        return value == null || globMatches(pattern, value);
    }

    private static boolean globMatches(String pattern, String value) {
        if (pattern.equals("*")) return true;
        if (value == null) return false;
        int patternIndex = 0, valueIndex = 0, star = -1, restart = -1;
        while (valueIndex < value.length()) {
            if (patternIndex < pattern.length()
                    && pattern.charAt(patternIndex) == value.charAt(valueIndex)) {
                patternIndex++;
                valueIndex++;
            } else if (patternIndex < pattern.length() && pattern.charAt(patternIndex) == '*') {
                star = patternIndex++;
                restart = valueIndex;
            } else if (star >= 0) {
                patternIndex = star + 1;
                valueIndex = ++restart;
            } else {
                return false;
            }
        }
        while (patternIndex < pattern.length() && pattern.charAt(patternIndex) == '*') patternIndex++;
        return patternIndex == pattern.length();
    }
}
