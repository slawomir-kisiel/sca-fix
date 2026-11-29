package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.plan.PlanArtifact;
import pl.sca.fix.core.plan.PlanDocument;
import pl.sca.fix.core.plan.PlanDocumentJsonCodec;
import pl.sca.fix.core.plan.PlanItem;
import pl.sca.fix.core.plan.PlanProject;
import pl.sca.fix.core.plan.PlanRepository;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.workspace.WorkspaceState;

class CliResultCodeResolverTest {
    @TempDir Path temp;
    private final CliResultCodeResolver resolver = new CliResultCodeResolver();

    @Test
    void upgradeModeCountsOnlyActionablePlanItems() throws Exception {
        assertEquals(0, resolve(List.of()));
        assertEquals(0, resolve(List.of(item("SKIPPED"), item("FAILED"))));
        assertEquals(1, resolve(List.of(item("PLANNED"))));
        assertEquals(1, resolve(List.of(item("APPLIED"))));
    }

    @Test
    void missingOrMalformedPlanIsAnExecutionErrorInUpgradeMode() throws Exception {
        assertEquals(2, resolver.resolve(CliResultMode.UPGRADE, state(WorkspaceState.Status.COMPLETED),
                temp.resolve("missing.json"), false));
        Path malformed = temp.resolve("malformed.json");
        Files.writeString(malformed, "{}");
        assertEquals(2, resolver.resolve(CliResultMode.UPGRADE, state(WorkspaceState.Status.COMPLETED), malformed, false));
    }

    @Test
    void successModeKeepsExistingWarningAndFailureCodes() {
        assertEquals(0, resolver.resolve(CliResultMode.SUCCESS, state(WorkspaceState.Status.COMPLETED), null, false));
        assertEquals(2, resolver.resolve(CliResultMode.UPGRADE, state(WorkspaceState.Status.FAILED), null, false));
    }

    private int resolve(List<PlanItem> items) throws Exception {
        PlanDocument plan = new PlanDocument(1, "plan-1", Instant.parse("2026-11-29T00:00:00Z"),
                new PlanRepository(".", "commit"), UpdateLevel.MINOR, items, List.of(), List.of(), "PLANNED");
        Path file = temp.resolve("plan-" + System.nanoTime() + ".json");
        Files.write(file, new PlanDocumentJsonCodec().write(plan));
        return resolver.resolve(CliResultMode.UPGRADE, state(WorkspaceState.Status.COMPLETED), file, false);
    }

    private static PlanItem item(String status) {
        return new PlanItem("item-" + status, new PlanProject("g", "a", "1", "pom.xml"),
                new PlanArtifact("g", "lib" + status), "1", "2", "DIRECT_DEPENDENCY",
                null, "hash", "commit", status, List.of(), List.of(), Map.of(), null);
    }

    private static WorkspaceState state(WorkspaceState.Status status) {
        Instant now = Instant.parse("2026-11-29T00:00:00Z");
        return new WorkspaceState(1, "workspace-1", now, now, status, WorkspaceState.Stage.SUMMARY,
                new WorkspaceState.Configuration(".", "poms", List.of("*"), false, "MINOR"), List.of(), List.of(),
                new WorkspaceState.Artifacts(null, null, List.of()), List.of(), List.of(), List.of());
    }
}
