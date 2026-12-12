package pl.sca.fix.core.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Ordered coordinate rules that reject candidate versions containing a regex match. */
public final class RejectPatternRules {
    private final List<Rule> rules;

    private RejectPatternRules(List<Rule> rules) {
        this.rules = List.copyOf(rules);
    }

    public static RejectPatternRules empty() {
        return new RejectPatternRules(List.of());
    }

    public static RejectPatternRules parse(List<String> descriptors) {
        List<Rule> result = new ArrayList<>();
        if (descriptors != null) {
            for (String descriptor : descriptors) {
                if (descriptor == null || descriptor.isBlank()) continue;
                result.add(Rule.parse(descriptor.trim()));
            }
        }
        return new RejectPatternRules(result);
    }

    public RejectPatternRules plus(RejectPatternRules additional) {
        if (additional == null || additional.rules.isEmpty()) return this;
        List<Rule> combined = new ArrayList<>(rules);
        combined.addAll(additional.rules);
        return new RejectPatternRules(combined);
    }

    public String matchingDescriptor(String groupId, String artifactId, String version) {
        for (Rule rule : rules) {
            if (rule.matches(groupId, artifactId, version)) return rule.descriptor();
        }
        return null;
    }

    public boolean rejects(String groupId, String artifactId, String version) {
        return matchingDescriptor(groupId, artifactId, version) != null;
    }

    public List<String> descriptors() {
        return rules.stream().map(Rule::descriptor).toList();
    }

    private record Rule(String groupPattern, String artifactPattern, String regex,
                        String descriptor, Pattern groupRegex, Pattern artifactRegex,
                        Pattern versionRegex) {
        static Rule parse(String descriptor) {
            int firstSeparator = descriptor.indexOf(':');
            int secondSeparator = firstSeparator < 0 ? -1 : descriptor.indexOf(':', firstSeparator + 1);
            if (firstSeparator <= 0 || secondSeparator <= firstSeparator + 1
                    || secondSeparator == descriptor.length() - 1) {
                throw new IllegalArgumentException("Invalid reject pattern: " + descriptor
                        + "; expected groupId:artifactId:regularExpression");
            }
            String group = descriptor.substring(0, firstSeparator).trim();
            String artifact = descriptor.substring(firstSeparator + 1, secondSeparator).trim();
            String regex = descriptor.substring(secondSeparator + 1).trim();
            if (group.isBlank() || artifact.isBlank() || regex.isBlank()) {
                throw new IllegalArgumentException("Invalid reject pattern: " + descriptor
                        + "; expected groupId:artifactId:regularExpression");
            }
            try {
                return new Rule(group, artifact, regex, group + ":" + artifact + ":" + regex,
                        wildcard(group), wildcard(artifact), Pattern.compile(regex));
            } catch (RuntimeException exception) {
                throw new IllegalArgumentException("Invalid regular expression in reject pattern: "
                        + descriptor, exception);
            }
        }

        boolean matches(String groupId, String artifactId, String version) {
            return groupRegex.matcher(Objects.toString(groupId, "")).matches()
                    && artifactRegex.matcher(Objects.toString(artifactId, "")).matches()
                    && versionRegex.matcher(Objects.toString(version, "")).find();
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
