package pl.sca.fix.cli;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Expands the user-configured Git commit message pattern. */
final class CommitMessageRenderer {
    private static final Pattern TOKEN = Pattern.compile("\\$\\{([^}]+)}");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private CommitMessageRenderer() { }

    static void validate(String pattern) {
        if (pattern == null || pattern.isBlank()) return;
        Matcher matcher = TOKEN.matcher(pattern);
        while (matcher.find()) {
            if (!values().containsKey(matcher.group(1))) {
                throw new IllegalArgumentException("Unknown commit message token: ${" + matcher.group(1) + "}");
            }
        }
    }

    static String render(String pattern, String planId, List<PlanTableRenderer.PlanRow> rows,
                         String currentBranch, String targetBranch, String currentCommit, Clock clock) {
        Objects.requireNonNull(rows, "rows must not be null");
        if (rows.isEmpty()) throw new IllegalArgumentException("Cannot render a commit message without applied plan items");
        String effective = pattern == null || pattern.isBlank()
                ? "Apply SCA fix plan ${plan.id}\\n\\n${plan.table}" : pattern;
        validate(effective);
        LocalDateTime now = LocalDateTime.now(clock == null ? Clock.systemDefaultZone() : clock);
        String table = new PlanTableRenderer().renderCommitPlan(rows);
        String list = rows.stream()
                .map(row -> "- " + row.dependency() + ": " + row.current() + " -> " + row.target()
                        + ", " + row.project() + " (" + row.strategy() + ")")
                .reduce((left, right) -> left + "\n" + right).orElse("");
        Map<String, String> values = new LinkedHashMap<>();
        values.put("current.date", DATE.format(now));
        values.put("current.time", TIME.format(now));
        values.put("current.datetime", DATETIME.format(now));
        values.put("current.branch", nullToEmpty(currentBranch));
        values.put("target.branch", nullToEmpty(targetBranch));
        values.put("current.commit", nullToEmpty(currentCommit));
        values.put("plan.table", table);
        values.put("plan", table);
        values.put("plan.list", list);
        values.put("plan.id", nullToEmpty(planId));
        Matcher matcher = TOKEN.matcher(effective);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(result, Matcher.quoteReplacement(values.get(matcher.group(1))));
        }
        matcher.appendTail(result);
        return result.toString().replace("\\n", "\n").replace("\\t", "\t");
    }

    private static Map<String, String> values() {
        return Map.of("current.date", "", "current.time", "", "current.datetime", "",
                "current.branch", "", "target.branch", "", "current.commit", "",
                "plan.table", "", "plan", "", "plan.list", "", "plan.id", "");
    }

    private static String nullToEmpty(String value) { return value == null ? "" : value; }
}
