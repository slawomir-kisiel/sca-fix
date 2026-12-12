package pl.sca.fix.core.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import pl.sca.fix.core.report.UpdateLevel;

/**
 * Ordered per-coordinate update-level rules. A star is a substring wildcard.
 * When more than one rule matches, the rule with the longest literal part wins;
 * declaration order breaks ties.
 */
public final class CustomUpdateLevelRules {
    private final List<Rule> rules;
    private final CustomUpdateLevelRules fallback;

    private CustomUpdateLevelRules(List<Rule> rules) {
        this(rules, null);
    }

    private CustomUpdateLevelRules(List<Rule> rules, CustomUpdateLevelRules fallback) {
        this.rules = List.copyOf(rules);
        this.fallback = fallback;
    }

    public static CustomUpdateLevelRules empty() {
        return new CustomUpdateLevelRules(List.of());
    }

    public static CustomUpdateLevelRules parse(List<String> descriptors) {
        List<Rule> result = new ArrayList<>();
        if (descriptors != null) {
            for (String descriptor : descriptors) {
                if (descriptor == null || descriptor.isBlank()) continue;
                result.add(Rule.parse(descriptor.trim(), result.size()));
            }
        }
        return new CustomUpdateLevelRules(result);
    }

    public UpdateLevel resolve(String groupId, String artifactId, UpdateLevel fallback) {
        Rule selected = select(groupId, artifactId);
        return selected == null ? fallback : selected.level();
    }

    public String matchingDescriptor(String groupId, String artifactId) {
        Rule selected = select(groupId, artifactId);
        return selected == null ? null : selected.descriptor();
    }

    public CustomUpdateLevelRules withFallback(CustomUpdateLevelRules fallback) {
        if (fallback == null || fallback == this) return this;
        return new CustomUpdateLevelRules(rules, fallback);
    }

    private Rule select(String groupId, String artifactId) {
        Rule selected = null;
        for (Rule rule : rules) {
            if (!rule.matches(groupId, artifactId)) continue;
            if (selected == null || rule.literalLength() > selected.literalLength()) selected = rule;
        }
        return selected == null && fallback != null ? fallback.select(groupId, artifactId) : selected;
    }

    public List<String> descriptors() {
        return rules.stream().map(Rule::descriptor).toList();
    }

    private record Rule(String groupPattern, String artifactPattern, UpdateLevel level,
                        String descriptor, int literalLength, Pattern groupRegex, Pattern artifactRegex) {
        static Rule parse(String descriptor, int order) {
            String[] parts = descriptor.split(":", -1);
            if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank())
                throw new IllegalArgumentException("Invalid custom update level: " + descriptor
                        + "; expected groupId:artifactId:level");
            UpdateLevel level;
            try {
                level = UpdateLevel.valueOf(parts[2].trim().toUpperCase());
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Invalid update level in custom rule: " + descriptor,
                        exception);
            }
            String group = parts[0].trim();
            String artifact = parts[1].trim();
            return new Rule(group, artifact, level, group + ":" + artifact + ":" + level,
                    literalLength(group) + literalLength(artifact), wildcard(group), wildcard(artifact));
        }

        boolean matches(String groupId, String artifactId) {
            return groupRegex.matcher(Objects.toString(groupId, "")).matches()
                    && artifactRegex.matcher(Objects.toString(artifactId, "")).matches();
        }

        private static int literalLength(String value) {
            return value.replace("*", "").length();
        }

        private static Pattern wildcard(String value) {
            String[] fragments = value.split("\\*", -1);
            StringBuilder regex = new StringBuilder("^");
            for (int i = 0; i < fragments.length; i++) {
                if (i > 0) regex.append(".*");
                regex.append(Pattern.quote(fragments[i]));
            }
            return Pattern.compile(regex.append('$').toString());
        }
    }
}
