package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class CommitMessageRendererTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-13T10:11:12Z"), ZoneOffset.UTC);
    private static final List<PlanTableRenderer.PlanRow> ROWS = List.of(
            new PlanTableRenderer.PlanRow("org.example:library", "1.2.3", "1.4.0", "service-a", "PROPERTY", "APPLIED"));

    @Test
    void rendersAllContextValuesAndEscapes() {
        String result = CommitMessageRenderer.render(
                "${current.date} ${current.time} ${current.datetime} ${current.branch} ${target.branch} ${current.commit} ${plan.id}\\n\\t${plan.list}",
                "plan-1", ROWS, "main", "sca-fix", "abc123", CLOCK);

        assertTrue(result.startsWith("2026-12-13 10:11:12 2026-12-13 10:11:12 main sca-fix abc123 plan-1\n\t- org.example:library: 1.2.3 -> 1.4.0, service-a (PROPERTY)"));
    }

    @Test
    void planIsAliasForPlanTable() {
        String table = CommitMessageRenderer.render("${plan.table}", "plan-1", ROWS, "main", "main", "abc", CLOCK);
        String alias = CommitMessageRenderer.render("${plan}", "plan-1", ROWS, "main", "main", "abc", CLOCK);

        assertEquals(table, alias);
        assertTrue(table.contains("Dependency"));
        assertTrue(!table.contains("Status"));
    }

    @Test
    void rejectsUnknownTokenAndEmptyAppliedList() {
        assertThrows(IllegalArgumentException.class, () -> CommitMessageRenderer.validate("${plan.unknown}"));
        assertThrows(IllegalArgumentException.class, () -> CommitMessageRenderer.render(
                "message", "plan-1", List.of(), "main", "main", "abc", CLOCK));
    }

    @Test
    void blankPatternUsesExistingSubjectAndPlanTable() {
        String result = CommitMessageRenderer.render(" ", "plan-1", ROWS, "main", "main", "abc", CLOCK);

        assertTrue(result.startsWith("Apply SCA fix plan plan-1\n\nPlan:\n"));
    }
}
