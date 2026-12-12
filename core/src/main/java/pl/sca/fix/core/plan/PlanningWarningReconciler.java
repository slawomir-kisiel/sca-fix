package pl.sca.fix.core.plan;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Reconciles warnings from the initial model with warnings from a parent/BOM replan. */
final class PlanningWarningReconciler {
    private static final Set<String> MODEL_DEPENDENT_WARNING_REASONS = Set.of(
            "VERSION_CANDIDATES_UNAVAILABLE",
            "NO_VERSION_RECOMMENDATION",
            "NO_COMMON_SAFE_VERSION",
            "NO_UPDATE_AVAILABLE",
            "SHARED_PROPERTY_LIMITS_UPDATE");

    private PlanningWarningReconciler() { }

    static List<PlanIssue> reconcile(List<PlanIssue> initial, List<PlanIssue> replanned,
                                     boolean successful) {
        Set<PlanIssue> result = new LinkedHashSet<>();
        if (!successful) {
            addAll(result, initial);
            addAll(result, replanned);
            return List.copyOf(result);
        }
        for (PlanIssue issue : initial == null ? List.<PlanIssue>of() : initial) {
            if (!MODEL_DEPENDENT_WARNING_REASONS.contains(issue.reason())) result.add(issue);
        }
        addAll(result, replanned);
        return List.copyOf(result);
    }

    private static void addAll(Set<PlanIssue> target, List<PlanIssue> issues) {
        if (issues != null) target.addAll(issues);
    }
}
