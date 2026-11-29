package pl.sca.fix.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.plan.PlanDocument;
import pl.sca.fix.core.plan.PlanDocumentJsonCodec;
import pl.sca.fix.core.workspace.WorkspaceState;

/** Maps the persisted pipeline result to the selected process exit-code policy. */
final class CliResultCodeResolver {
    private static final Logger LOG = LoggerFactory.getLogger(CliResultCodeResolver.class);

    int resolve(CliResultMode mode, WorkspaceState state, Path planPath, boolean verbose) {
        Objects.requireNonNull(mode);
        Objects.requireNonNull(state);
        if (mode == CliResultMode.SUCCESS) return CliPipelineSummary.from(state).exitCode();
        if (state.status() == WorkspaceState.Status.FAILED || !state.errors().isEmpty()) return 2;
        if (planPath == null || !Files.isRegularFile(planPath)) {
            LOG.error("Cannot calculate UPGRADE result: plan file is missing path={}", planPath);
            return 2;
        }
        try {
            PlanDocument document = new PlanDocumentJsonCodec().read(Files.readAllBytes(planPath));
            return document.items().stream().anyMatch(item ->
                    "PLANNED".equalsIgnoreCase(item.status()) || "APPLIED".equalsIgnoreCase(item.status())) ? 1 : 0;
        } catch (RuntimeException | IOException exception) {
            LOG.error("Cannot calculate UPGRADE result: unable to read plan path={} message={}", planPath, exception.getMessage());
            if (verbose) exception.printStackTrace(System.err);
            return 2;
        }
    }
}
