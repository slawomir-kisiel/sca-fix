package pl.sca.fix.core.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Coordinate patterns identifying projects managed in another repository. */
public final class ManagedExternalProjectRules {
    private final List<Rule> rules;

    private ManagedExternalProjectRules(List<Rule> rules) {
        this.rules = List.copyOf(rules);
    }

    public static ManagedExternalProjectRules empty() {
        return new ManagedExternalProjectRules(List.of());
    }

    public static ManagedExternalProjectRules parse(List<String> descriptors) {
        List<Rule> parsed = new ArrayList<>();
        if (descriptors != null) {
            for (String descriptor : descriptors) {
                if (descriptor == null || descriptor.isBlank()) continue;
                parsed.add(Rule.parse(descriptor.trim()));
            }
        }
        return new ManagedExternalProjectRules(parsed);
    }

    public boolean matches(String groupId, String artifactId) {
        return rules.stream().anyMatch(rule -> rule.matches(groupId, artifactId));
    }

    public List<String> descriptors() {
        return rules.stream().map(Rule::descriptor).toList();
    }

    private record Rule(String descriptor, Pattern group, Pattern artifact) {
        private static Rule parse(String descriptor) {
            String[] parts = descriptor.split(":", -1);
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                throw new IllegalArgumentException("Invalid managed external project: " + descriptor
                        + "; expected groupId:artifactId");
            }
            return new Rule(parts[0].trim() + ":" + parts[1].trim(), wildcard(parts[0].trim()),
                    wildcard(parts[1].trim()));
        }

        private boolean matches(String groupId, String artifactId) {
            return group.matcher(Objects.toString(groupId, "")).matches()
                    && artifact.matcher(Objects.toString(artifactId, "")).matches();
        }

        private static Pattern wildcard(String value) {
            String[] fragments = value.split("\\*", -1);
            StringBuilder regex = new StringBuilder("^");
            for (int index = 0; index < fragments.length; index++) {
                if (index > 0) regex.append(".*");
                regex.append(Pattern.quote(fragments[index]));
            }
            return Pattern.compile(regex.append('$').toString());
        }
    }
}
