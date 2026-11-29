package pl.sca.fix.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.workspace.WorkspaceState;

class MavenPluginResultEvaluatorTest {
    private final MavenPluginResultEvaluator evaluator = new MavenPluginResultEvaluator();

    @Test
    void normalFailsOnlyForPipelineErrors() {
        assertEquals(MavenPluginResultEvaluator.Outcome.SUCCESS,
                evaluator.evaluate(MavenPluginMode.NORMAL, state(WorkspaceState.Status.COMPLETED, List.of()), 0));
        assertEquals(MavenPluginResultEvaluator.Outcome.RESULT_ERROR,
                evaluator.evaluate(MavenPluginMode.NORMAL, state(WorkspaceState.Status.FAILED,
                        List.of(issue("failed"))), 0));
    }

    @Test
    void quietDoesNotFailBuildForPipelineErrors() {
        assertEquals(MavenPluginResultEvaluator.Outcome.SUCCESS,
                evaluator.evaluate(MavenPluginMode.QUIET, state(WorkspaceState.Status.FAILED,
                        List.of(issue("failed"))), 0));
    }

    @Test
    void upToDateFailsForRemainingPlannedItemsButAllowsAppliedItems() {
        assertEquals(MavenPluginResultEvaluator.Outcome.NOT_UP_TO_DATE,
                evaluator.evaluate(MavenPluginMode.UP_TO_DATE,
                        state(WorkspaceState.Status.COMPLETED, List.of()), 1));
        assertEquals(MavenPluginResultEvaluator.Outcome.SUCCESS,
                evaluator.evaluate(MavenPluginMode.UP_TO_DATE,
                        state(WorkspaceState.Status.COMPLETED, List.of()), 0));
    }

    @Test
    void upToDateKeepsPipelineFailureDistinctFromStalePlan() {
        assertEquals(MavenPluginResultEvaluator.Outcome.EXECUTION_ERROR,
                evaluator.evaluate(MavenPluginMode.UP_TO_DATE,
                        state(WorkspaceState.Status.FAILED, List.of(issue("failed"))), 0));
    }

    private static WorkspaceState state(WorkspaceState.Status status, List<WorkspaceState.Issue> errors) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return new WorkspaceState(1, "test.1", now, now, status, WorkspaceState.Stage.SUMMARY,
                new WorkspaceState.Configuration("repo", "poms", List.of("*"), false, "MINOR"),
                List.of(), List.of(), new WorkspaceState.Artifacts(null, null, List.of()), List.of(), List.of(), errors);
    }

    private static WorkspaceState.Issue issue(String message) {
        return new WorkspaceState.Issue("PIPELINE_FAILED", message, "PLANNING", Instant.now());
    }
}
