package pl.sca.fix.cli;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import pl.sca.fix.core.workspace.WorkspaceState;
import pl.sca.fix.core.pipeline.ScaFixPipeline;

/** Renders a fixed-width plan table with continuous ASCII borders. */
public final class PlanTableRenderer {
    private static final int DEPENDENCY_LIMIT = 60;
    private static final int WARNING_MESSAGE_LIMIT = 100;
    private static final String[] HEADERS = {"Dependency / Property Name", "Current", "Target", "Project", "Strategy", "Status"};

    public static String renderStageHeader(ScaFixPipeline.StageProgress progress) {
        Objects.requireNonNull(progress, "progress must not be null");
        String[] headers = {"Stage: " + progress.number() + " of " + progress.total(),
                progress.stage().name(), stageDescription(progress.stage())};
        int[] widths = {headers[0].length(), headers[1].length(), headers[2].length()};
        StringBuilder result = new StringBuilder();
        border(result, widths);
        row(result, headers, widths);
        border(result, widths);
        return result.toString();
    }

    private static String stageDescription(WorkspaceState.Stage stage) {
        return switch (stage) {
            case DISCOVERY -> "Finds tracked Maven POM files and project metadata";
            case MAVEN_ANALYSIS -> "Generates effective POMs and dependency trees";
            case REPORT -> "Loads and normalizes the security report";
            case CORRELATION -> "Matches findings with dependency tree occurrences";
            case COMPACTING -> "Compacts compatible PlanItems and selects final targets";
            case UPDATE_ALL -> "Plans updates of direct dependencies, parents and imported BOMs";
            case OVERRIDE_REVIEW -> "Checks whether CVE overrides are still necessary";
            case PLANNING -> "Builds PlanItems with recommended dependency updates";
            case APPLY -> "Applies selected plan changes to source POM files";
            case PUBLISH -> "Commits and pushes applied changes when requested";
            case SUMMARY -> "Persists and presents the final pipeline summary";
        };
    }

    public String render(List<PlanRow> rows) {
        return renderPlan(rows, true);
    }

    /** Renders the plan body used in a Git commit message, without a status column. */
    public String renderCommitPlan(List<PlanRow> rows) {
        return renderPlan(rows, false);
    }

    private String renderPlan(List<PlanRow> rows, boolean includeStatus) {
        List<PlanRow> safeRows = rows == null ? List.of() : List.copyOf(rows);
        List<String[]> values = new ArrayList<>();
        for (PlanRow row : safeRows) {
            Objects.requireNonNull(row, "rows must not contain null");
            if (includeStatus) {
                values.add(new String[]{shortenDependency(row.dependency()), text(row.current()), text(row.target()),
                        text(row.project()), text(row.strategy()), text(row.status())});
            } else {
                values.add(new String[]{shortenDependency(row.dependency()), text(row.current()), text(row.target()),
                        text(row.project()), text(row.strategy())});
            }
        }
        String[] headers = includeStatus
                ? HEADERS
                : new String[]{"Dependency / Property Name", "Current", "Target", "Project", "Strategy"};
        int[] widths = widths(values, headers);
        StringBuilder result = new StringBuilder("Plan:\n");
        border(result, widths);
        row(result, headers, widths);
        border(result, widths);
        for (String[] value : values) row(result, value, widths);
        border(result, widths);
        return result.toString();
    }

    public String renderWarnings(List<WorkspaceState.Issue> warnings) {
        return renderIssues("Warnings:", warnings);
    }

    public String renderErrors(List<WorkspaceState.Issue> errors) {
        return renderIssues("Errors:", errors);
    }

    private String renderIssues(String title, List<WorkspaceState.Issue> issues) {
        List<WorkspaceState.Issue> safe = issues == null ? List.of() : issues.stream()
                .filter(Objects::nonNull).toList();
        if (safe.isEmpty()) return "";
        String[] headers = {"STAGE", "reason", "message"};
        List<String[]> values = safe.stream()
                .map(issue -> new String[]{text(issue.stage()), text(issue.reason()), safeMessage(issue.message())})
                .toList();
        int[] widths = new int[headers.length];
        for (int i = 0; i < headers.length; i++) widths[i] = headers[i].length();
        widths[0] = Math.max(headers[0].length(), values.stream().mapToInt(value -> value[0].length()).max().orElse(0));
        widths[1] = Math.max(headers[1].length(), values.stream().mapToInt(value -> value[1].length()).max().orElse(0));
        widths[2] = Math.min(WARNING_MESSAGE_LIMIT,
                values.stream().mapToInt(value -> value[2].length()).max().orElse(widths[2]));
        StringBuilder result = new StringBuilder(title).append('\n');
        border(result, widths);
        row(result, headers, widths);
        border(result, widths);
        for (String[] value : values) {
            List<String> messageLines = wrap(value[2], WARNING_MESSAGE_LIMIT);
            row(result, new String[]{value[0], value[1], messageLines.get(0)}, widths);
            for (int line = 1; line < messageLines.size(); line++) {
                row(result, new String[]{"", "", messageLines.get(line)}, widths);
            }
        }
        border(result, widths);
        return result.toString();
    }

    public String shortenDependency(String dependency) {
        String value = text(dependency);
        if (value.length() <= DEPENDENCY_LIMIT) return value;
        int separator = value.indexOf(':');
        if (separator < 1 || separator == value.length() - 1) return value;
        String group = value.substring(0, separator);
        String artifact = value.substring(separator + 1);
        int groupLimit = DEPENDENCY_LIMIT - artifact.length() - 1;
        if (groupLimit >= group.length()) return value;
        if (groupLimit <= 0) return group.substring(0, Math.max(0, DEPENDENCY_LIMIT - 1)) + "…" + ":" + artifact;
        String abbreviated = abbreviateGroup(group, groupLimit);
        return abbreviated + ":" + artifact;
    }

    private static String abbreviateGroup(String group, int limit) {
        String[] parts = group.split("\\.", -1);
        for (int abbreviatedParts = 1; abbreviatedParts <= parts.length; abbreviatedParts++) {
            StringBuilder candidate = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) candidate.append('.');
                candidate.append(i < abbreviatedParts ? firstCharacter(parts[i]) : parts[i]);
            }
            if (candidate.length() <= limit) return candidate.toString();
        }
        if (limit <= 1) return "…";
        return group.substring(0, limit - 1) + "…";
    }

    private static int[] widths(List<String[]> rows, String[] headers) {
        int[] result = new int[headers.length];
        for (int i = 0; i < headers.length; i++) result[i] = headers[i].length();
        for (String[] row : rows) for (int i = 0; i < result.length; i++) result[i] = Math.max(result[i], row[i].length());
        return result;
    }

    private static void border(StringBuilder result, int[] widths) {
        result.append('+');
        for (int width : widths) result.append("-".repeat(width + 2)).append('+');
        result.append('\n');
    }

    private static void row(StringBuilder result, String[] values, int[] widths) {
        result.append('|');
        for (int i = 0; i < values.length; i++) {
            String value = values[i] == null ? "" : values[i];
            result.append(' ').append(value);
            result.append(" ".repeat(Math.max(1, widths[i] - value.length() + 1))).append('|');
        }
        result.append('\n');
    }

    private static String firstCharacter(String value) { return value.isEmpty() ? value : value.substring(0, 1); }
    private static String text(String value) { return value == null ? "" : value; }
    private static String safeMessage(String value) {
        return text(value)
                .replaceAll("(?i)(-D(?:nvdApiKey|nvd-api-key|proxy-password|password)=)[^\\s]+", "$1***")
                .replaceAll("(?i)((?:nvdApiKey|nvd-api-key|password|secret)\\s*[=:]\\s*)[^\\s,]+", "$1***");
    }
    private static List<String> wrap(String value, int limit) {
        String text = text(value);
        if (text.isEmpty()) return List.of("");
        List<String> lines = new ArrayList<>();
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        for (String sourceLine : normalized.split("\n", -1)) {
            if (sourceLine.isEmpty()) {
                lines.add("");
                continue;
            }
            for (int offset = 0; offset < sourceLine.length(); offset += limit) {
                lines.add(sourceLine.substring(offset, Math.min(offset + limit, sourceLine.length())));
            }
        }
        return lines;
    }

    public record PlanRow(String dependency, String current, String target, String project,
                          String strategy, String status) { }
}
