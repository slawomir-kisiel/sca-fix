package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.pipeline.ScaFixPipeline;
import pl.sca.fix.core.workspace.WorkspaceState;

class PlanTableRendererTest {
    private final PlanTableRenderer renderer = new PlanTableRenderer();

    @Test
    void shortensGroupBeforeArtifactAndKeepsArtifact() {
        String dependency = "org.apache.collections.deep.group:" + "a".repeat(40);
        String shortened = renderer.shortenDependency(dependency);

        assertTrue(shortened.length() <= 60);
        assertTrue(shortened.endsWith(":" + "a".repeat(40)));
        assertTrue(shortened.startsWith("o."));
    }

    @Test
    void choosesTheLeastAbbreviatedGroupThatFits() {
        String shortened = renderer.shortenDependency("org.apache.collections:artifact");

        assertEquals("org.apache.collections:artifact", shortened);
    }

    @Test
    void rendersContinuousBordersAndWidthsBasedOnContent() {
        String table = renderer.render(List.of(new PlanTableRenderer.PlanRow(
                "org.example:library", "1.2.3", "1.4.0", "service-a", "PROPERTY", "PLANNED")));
        String[] lines = table.split("\\R");
        assertEquals(6, lines.length);
        assertEquals("Plan:", lines[0]);
        assertEquals(lines[1].length(), lines[2].length());
        assertEquals(lines[1].length(), lines[3].length());
        assertEquals(lines[1].length(), lines[5].length());
        assertTrue(lines[1].startsWith("+") && lines[1].endsWith("+"));
        assertTrue(lines[2].startsWith("|") && lines[2].endsWith("|"));
    }

    @Test
    void rendersCommitPlanWithoutStatusColumn() {
        String table = renderer.renderCommitPlan(List.of(new PlanTableRenderer.PlanRow(
                "org.example:library", "1.2.3", "1.4.0", "service-a", "PROPERTY", "APPLIED")));

        assertTrue(table.startsWith("Plan:\n"));
        assertTrue(table.contains("| Dependency / Property Name"));
        assertTrue(table.contains("| Strategy"));
        assertTrue(!table.contains("Status"));
        assertTrue(!table.contains("APPLIED"));
        assertTrue(java.util.Arrays.stream(table.split("\\R")).skip(1)
                .allMatch(line -> line.length() == table.split("\\R")[1].length()));
    }

    @Test
    void wrapsWarningMessagesAtOneHundredCharacters() {
        WorkspaceState.Issue warning = new WorkspaceState.Issue(
                "NO_VERSION_RECOMMENDATION",
                "x".repeat(101),
                "PLANNING",
                Instant.parse("2026-11-23T10:00:00Z"));

        String table = renderer.renderWarnings(List.of(warning));
        String[] lines = table.split("\\R");

        assertTrue(table.startsWith("Warnings:\n"));
        assertTrue(table.contains("| STAGE"));
        assertTrue(table.contains("PLANNING"));
        assertTrue(table.contains("NO_VERSION_RECOMMENDATION"));
        assertTrue(table.contains("x".repeat(100)));
        assertTrue(lines[5].startsWith("|          |                           | x"));
        assertTrue(lines[5].endsWith("|") && !lines[5].contains("PLANNING"));
        assertTrue(table.endsWith("+----------+---------------------------+" + "-".repeat(102) + "+\n"));
        assertTrue(table.lines().noneMatch(line -> line.contains("...")));
        assertTrue(java.util.Arrays.stream(lines).skip(1).allMatch(line -> line.length() == lines[1].length()));
        assertEquals("", renderer.renderWarnings(List.of()));
    }

    @Test
    void rendersErrorsWithWrappedMessagesAndKeepsStageAndReasonOnlyOnFirstLine() {
        WorkspaceState.Issue error = new WorkspaceState.Issue(
                "MAVEN_ANALYSIS_FAILED",
                "C:\\workspace\\project\\pom.xml \"dependency with unicode żółć\" " + "x".repeat(90),
                "OVERRIDE_REVIEW",
                Instant.parse("2026-11-23T10:00:00Z"));

        String table = renderer.renderErrors(List.of(error));
        String[] lines = table.split("\\R");

        assertTrue(table.startsWith("Errors:\n"));
        assertTrue(table.contains("OVERRIDE_REVIEW"));
        assertTrue(table.contains("MAVEN_ANALYSIS_FAILED"));
        assertTrue(lines.length > 5);
        assertTrue(lines[5].startsWith("| "));
        assertTrue(!lines[5].contains("OVERRIDE_REVIEW"));
        assertTrue(!lines[5].contains("MAVEN_ANALYSIS_FAILED"));
        assertTrue(java.util.Arrays.stream(lines).skip(1).allMatch(line -> line.length() == lines[1].length()));
        assertEquals("", renderer.renderErrors(List.of()));
    }

    @Test
    void redactsSecretsFromErrorMessages() {
        WorkspaceState.Issue error = new WorkspaceState.Issue(
                "PROCESS_FAILED", "-DnvdApiKey=secret-value", "REPORT",
                Instant.parse("2026-11-23T10:00:00Z"));

        String table = renderer.renderErrors(List.of(error));

        assertTrue(!table.contains("secret-value"));
        assertTrue(table.contains("-DnvdApiKey=***"));
    }

    @Test
    void rendersMultilineErrorMessagesWithoutFailing() {
        WorkspaceState.Issue error = new WorkspaceState.Issue(
                "PROCESS_FAILED", "first line\r\nsecond line\n" + "x".repeat(104), "REPORT",
                Instant.parse("2026-11-23T10:00:00Z"));

        String table = renderer.renderErrors(List.of(error));

        assertTrue(table.contains("first line"));
        assertTrue(table.contains("second line"));
        assertTrue(java.util.Arrays.stream(table.split("\\R"))
                .filter(line -> line.startsWith("|"))
                .allMatch(line -> line.length() == table.split("\\R")[2].length()));
    }

    @Test
    void keepsHeaderWidthWhenIssuesHaveNoStage() {
        WorkspaceState.Issue error = new WorkspaceState.Issue(
                "PIPELINE_STAGE_FAILED", "failure details", null,
                Instant.parse("2026-11-23T10:00:00Z"));

        String table = renderer.renderErrors(List.of(error));
        String[] lines = table.split("\\R");

        assertTrue(lines[1].startsWith("+-------+"));
        assertTrue(lines[2].contains("| STAGE "));
        assertTrue(lines[4].startsWith("|       |"));
        assertTrue(java.util.Arrays.stream(lines).skip(1)
                .allMatch(line -> line.length() == lines[1].length()));
    }

    @Test
    void rendersStageProgressHeaderWithDescription() {
        String table = PlanTableRenderer.renderStageHeader(
                new ScaFixPipeline.StageProgress(2, 9, WorkspaceState.Stage.PLANNING));
        String[] lines = table.split("\\R");

        assertEquals(3, lines.length);
        assertTrue(lines[1].contains("Stage: 2 of 9"));
        assertTrue(lines[1].contains("PLANNING"));
        assertTrue(lines[1].contains("Builds PlanItems with recommended dependency updates"));
        assertEquals(lines[0].length(), lines[1].length());
        assertEquals(lines[0].length(), lines[2].length());
    }
}
