package pl.sca.fix.core.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ordered rules that filter candidates after the update level has been applied. */
public final class UpdateLevelPatternRules {
    private final List<Rule> rules;

    private UpdateLevelPatternRules(List<Rule> rules) {
        this.rules = List.copyOf(rules);
    }

    public static UpdateLevelPatternRules empty() {
        return new UpdateLevelPatternRules(List.of());
    }

    public static UpdateLevelPatternRules parse(List<String> descriptors) {
        List<Rule> result = new ArrayList<>();
        if (descriptors != null) {
            for (String descriptor : descriptors) {
                if (descriptor == null || descriptor.isBlank()) continue;
                result.add(Rule.parse(descriptor.trim(), result.size()));
            }
        }
        return new UpdateLevelPatternRules(result);
    }

    public Match matchingRule(String groupId, String artifactId) {
        Rule selected = null;
        for (Rule rule : rules) {
            if (!rule.matchesCoordinates(groupId, artifactId)) continue;
            if (selected == null || rule.literalLength() > selected.literalLength()) selected = rule;
        }
        return selected == null ? null : new Match(selected.descriptor(), selected.pattern());
    }

    public String matchingDescriptor(String groupId, String artifactId) {
        Match match = matchingRule(groupId, artifactId);
        return match == null ? null : match.descriptor();
    }

    public List<String> descriptors() {
        return rules.stream().map(Rule::descriptor).toList();
    }

    /** Returns rules from this set followed by rules from the supplied set. */
    public UpdateLevelPatternRules plus(UpdateLevelPatternRules other) {
        if (other == null || other.rules.isEmpty()) return this;
        List<String> descriptors = new ArrayList<>(descriptors());
        descriptors.addAll(other.descriptors());
        return parse(descriptors);
    }

    public record Match(String descriptor, Pattern pattern) {
        public boolean matchesVersions(String currentVersion, String candidateVersion) {
            Matcher current = pattern.matcher(Objects.toString(currentVersion, ""));
            Matcher candidate = pattern.matcher(Objects.toString(candidateVersion, ""));
            if (!current.matches() || !candidate.matches()) return false;
            if (current.groupCount() != candidate.groupCount()) return false;
            for (int index = 1; index <= current.groupCount(); index++) {
                if (!Objects.equals(current.group(index), candidate.group(index))) return false;
            }
            return true;
        }
    }

    private record Rule(String groupPattern, String artifactPattern, String regex,
                        String descriptor, int literalLength, Pattern groupRegex,
                        Pattern artifactRegex, Pattern pattern) {
        static Rule parse(String descriptor, int order) {
            int firstSeparator = descriptor.indexOf(':');
            int secondSeparator = firstSeparator < 0 ? -1 : descriptor.indexOf(':', firstSeparator + 1);
            if (firstSeparator <= 0 || secondSeparator <= firstSeparator + 1
                    || secondSeparator == descriptor.length() - 1) {
                throw new IllegalArgumentException("Invalid update level pattern: " + descriptor
                        + "; expected groupId:artifactId:regularExpression");
            }
            String group = descriptor.substring(0, firstSeparator).trim();
            String artifact = descriptor.substring(firstSeparator + 1, secondSeparator).trim();
            String regex = descriptor.substring(secondSeparator + 1).trim();
            if (group.isBlank() || artifact.isBlank() || regex.isBlank()) {
                throw new IllegalArgumentException("Invalid update level pattern: " + descriptor
                        + "; expected groupId:artifactId:regularExpression");
            }
            try {
                return new Rule(group, artifact, regex, group + ":" + artifact + ":" + regex,
                        literalLength(group) + literalLength(artifact), wildcard(group), wildcard(artifact),
                        Pattern.compile(regex));
            } catch (RuntimeException exception) {
                throw new IllegalArgumentException("Invalid regular expression in update level pattern: "
                        + descriptor, exception);
            }
        }

        boolean matchesCoordinates(String groupId, String artifactId) {
            return groupRegex.matcher(Objects.toString(groupId, "")).matches()
                    && artifactRegex.matcher(Objects.toString(artifactId, "")).matches();
        }

        private static int literalLength(String value) {
            return value.replace("*", "").length();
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
