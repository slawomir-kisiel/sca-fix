package pl.sca.fix.maven;

import java.util.Objects;
import pl.sca.fix.core.workspace.WorkspaceState;

/** Applies the selected Maven build policy to the completed shared pipeline result. */
public final class MavenPluginResultEvaluator {
    public Outcome evaluate(MavenPluginMode mode, WorkspaceState state, int plannedItems) {
        Objects.requireNonNull(mode, "mode must not be null");
        Objects.requireNonNull(state, "state must not be null");
        if (mode == MavenPluginMode.QUIET) return Outcome.SUCCESS;
        if (state.status() == WorkspaceState.Status.FAILED || !state.errors().isEmpty()) {
            return mode == MavenPluginMode.UP_TO_DATE ? Outcome.EXECUTION_ERROR : Outcome.RESULT_ERROR;
        }
        if (mode == MavenPluginMode.UP_TO_DATE && plannedItems > 0) return Outcome.NOT_UP_TO_DATE;
        return Outcome.SUCCESS;
    }

    public enum Outcome { SUCCESS, RESULT_ERROR, EXECUTION_ERROR, NOT_UP_TO_DATE }
}
