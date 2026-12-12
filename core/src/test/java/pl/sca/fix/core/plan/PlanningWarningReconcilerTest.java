package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class PlanningWarningReconcilerTest {
    @Test
    void removesInitialCommonVersionWarningWhenParentReplanNoLongerReportsIt() {
        PlanIssue stale = new PlanIssue("NO_COMMON_SAFE_VERSION",
                "property=hibernate.version affectedLibraries=[org.hibernate.orm:hibernate-agroal:7.4.15.Final]");
        PlanIssue replan = new PlanIssue("PARENT_UPGRADE_APPLIED", "parent=org.example:parent target=2.0");

        List<PlanIssue> result = PlanningWarningReconciler.reconcile(List.of(stale), List.of(replan), true);

        assertEquals(List.of(replan), result);
    }

    @Test
    void keepsCommonVersionWarningWhenReplanStillReportsIt() {
        PlanIssue initial = new PlanIssue("NO_COMMON_SAFE_VERSION", "old model");
        PlanIssue current = new PlanIssue("NO_COMMON_SAFE_VERSION", "new model");

        List<PlanIssue> result = PlanningWarningReconciler.reconcile(List.of(initial), List.of(current), true);

        assertEquals(List.of(current), result);
    }

    @Test
    void keepsInitialAndSimulationWarningsWhenSimulationFails() {
        PlanIssue initial = new PlanIssue("NO_COMMON_SAFE_VERSION", "initial");
        PlanIssue failure = new PlanIssue("PARENT_REPLAN_MAVEN_FAILED", "maven failed");

        List<PlanIssue> result = PlanningWarningReconciler.reconcile(List.of(initial), List.of(failure), false);

        assertTrue(result.contains(initial));
        assertTrue(result.contains(failure));
    }

    @Test
    void preservesWarningsIndependentOfEffectivePomOnSuccessfulReplan() {
        PlanIssue missingCorrelation = new PlanIssue("MISSING_CORRELATION", "library=org.example:missing");
        PlanIssue stale = new PlanIssue("NO_COMMON_SAFE_VERSION", "old model");

        List<PlanIssue> result = PlanningWarningReconciler.reconcile(List.of(missingCorrelation, stale), List.of(), true);

        assertEquals(List.of(missingCorrelation), result);
    }
}
