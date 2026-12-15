package pl.sca.fix.core.plan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import pl.sca.fix.core.report.UpdateLevel;

/** Deterministically aggregates typed strategy decisions into the public plan JSON model. */
public final class PlanningPlanAssembler {
    public AutomaticPlanningResult assemble(List<StrategyDecision> decisions, List<PlanIssue> warnings,
            List<PlanIssue> errors, Path repository, String commitSha, UpdateLevel updateLevel,
            int findings, int libraryGroups, int occurrences, int skippedItems) {
        Path root = repository.toAbsolutePath().normalize();
        List<PlanIssue> allWarnings = new ArrayList<>(warnings == null ? List.of() : warnings);
        List<PlanIssue> allErrors = new ArrayList<>(errors == null ? List.of() : errors);
        Map<String, List<StrategyDecision>> grouped = new LinkedHashMap<>();
        for (StrategyDecision decision : decisions == null ? List.<StrategyDecision>of() : decisions) {
            if (decision.targetProject() == null || decision.artifact() == null) {
                allErrors.add(new PlanIssue("INVALID_STRATEGY_DECISION", "strategy=" + decision.strategy()
                        + " is missing a target project or artifact"));
                continue;
            }
            String path = decision.targetProject().pomPath().toAbsolutePath().normalize().toString();
            if (!Path.of(path).startsWith(root)) {
                allErrors.add(new PlanIssue("PLAN_TARGET_OUTSIDE_REPOSITORY", "pomPath=" + path));
                continue;
            }
            grouped.computeIfAbsent(physicalKey(decision), ignored -> new ArrayList<>()).add(decision);
            allWarnings.addAll(decision.warnings());
        }

        List<PlanItem> items = new ArrayList<>();
        for (Map.Entry<String, List<StrategyDecision>> entry : grouped.entrySet()) {
            List<StrategyDecision> group = entry.getValue();
            Set<String> targets = group.stream().map(item -> String.valueOf(item.targetVersion()))
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            Set<String> currentVersions = group.stream().map(item -> String.valueOf(item.currentVersion()))
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            if (targets.size() > 1 || currentVersions.size() > 1) {
                List<PlanItem> conflictingItems = new ArrayList<>();
                for (StrategyDecision decision : group) {
                    conflictingItems.add(toPlanItem(List.of(decision), root, commitSha));
                }
                String relatedItemIds = conflictingItems.stream().map(PlanItem::itemId)
                        .collect(java.util.stream.Collectors.joining(","));
                PlanIssue conflict = new PlanIssue("PLAN_CHANGE_CONFLICT", "source=" + entry.getKey()
                        + " currentVersions=" + currentVersions + " targetVersions=" + targets
                        + " relatedItemIds=" + relatedItemIds);
                allErrors.add(conflict);
                conflictingItems.forEach(item -> items.add(withErrors(item, List.of(conflict))));
                continue;
            }
            items.add(toPlanItem(group, root, commitSha));
        }
        items.sort(Comparator.comparingInt((PlanItem item) -> strategyRank(item.strategy()))
                .thenComparing(item -> item.project().pomPath()).thenComparing(item -> item.artifact().groupId())
                .thenComparing(item -> item.artifact().artifactId()).thenComparing(item -> String.valueOf(item.currentVersion()))
                .thenComparing(item -> String.valueOf(item.targetVersion())).thenComparing(PlanItem::strategy));
        List<PlanIssue> uniqueWarnings = List.copyOf(new LinkedHashSet<>(allWarnings));
        List<PlanIssue> uniqueErrors = List.copyOf(new LinkedHashSet<>(allErrors));
        UpdateLevel level = updateLevel == null ? UpdateLevel.MINOR : updateLevel;
        String planId = "plan-" + hash(String.valueOf(commitSha) + "|" + items.stream()
                .map(item -> item.project().pomPath() + "|" + item.artifact().groupId() + ":"
                        + item.artifact().artifactId() + "|" + item.strategy() + "|" + item.targetVersion())
                .collect(java.util.stream.Collectors.joining(";"))).substring(0, 16);
        PlanDocument plan = new PlanDocument(1, planId, Instant.now(), new PlanRepository(root.toString(), commitSha),
                level, items, uniqueWarnings, uniqueErrors);
        PlanningSummary summary = new PlanningSummary(findings, libraryGroups, occurrences, items.size(),
                skippedItems, uniqueWarnings);
        return new AutomaticPlanningResult(plan, summary);
    }

    private static PlanItem toPlanItem(List<StrategyDecision> group, Path repository, String commitSha) {
        StrategyDecision first = group.get(0);
        List<String> libraries = group.stream().flatMap(item -> item.affectedLibraries().stream()).distinct().sorted().toList();
        List<String> cves = group.stream().flatMap(item -> item.affectedCves().stream()).distinct().sorted().toList();
        Map<String, String> details = new LinkedHashMap<>();
        group.forEach(item -> item.details().forEach(details::putIfAbsent));
        if (!libraries.isEmpty()) details.put("affectedLibraries", String.join(",", libraries));
        if (!cves.isEmpty()) details.put("affectedCves", String.join(",", cves));
        if (!first.targetElements().isEmpty()) details.put("targetElements", String.join(",", first.targetElements()));
        if (first.propertyName() != null) details.put("propertyName", first.propertyName());
        if (first.strategy() == PlanningStrategy.REMOVE_PROPERTY
                || first.strategy() == PlanningStrategy.REMOVE_DEPENDENCY_MANAGEMENT)
            details.put("operation", first.strategy().name());
        String pomPath = repository.relativize(first.targetProject().pomPath().toAbsolutePath().normalize())
                .toString().replace('\\', '/');
        String identity = physicalKey(first) + "|" + first.currentVersion() + "|" + first.targetVersion();
        String cve = cves.isEmpty() ? null : cves.get(0);
        String occurrence = group.stream().flatMap(item -> item.occurrences().stream())
                .map(occurrenceItem -> occurrenceItem.pathId()).distinct().sorted().findFirst().orElse(null);
        PlanFinding finding = cve == null ? null : new PlanFinding(cve, "CANONICAL_REPORT", occurrence);
        return new PlanItem(hash(identity).substring(0, 16),
                new PlanProject(first.targetProject().effectivePom().groupId(),
                        first.targetProject().effectivePom().artifactId(), first.targetProject().effectivePom().version(),
                        pomPath), first.artifact(), first.currentVersion(), first.targetVersion(),
                first.strategy().name(), finding, first.targetProject().effectivePom().metadata().hash(),
                commitSha, "PLANNED", group.stream().flatMap(item -> item.warnings().stream()).distinct().toList(),
                List.of(), details);
    }

    private static PlanItem withErrors(PlanItem item, List<PlanIssue> errors) {
        return new PlanItem(item.itemId(), item.project(), item.artifact(), item.currentVersion(), item.targetVersion(),
                item.strategy(), item.finding(), item.pomSha256(), item.baseCommitSha(), item.status(),
                item.warnings(), errors, item.details(), item.errorMessage());
    }

    private static String physicalKey(StrategyDecision decision) {
        String pom = decision.targetProject() == null ? "?"
                : decision.targetProject().pomPath().toAbsolutePath().normalize().toString();
        String target = switch (decision.strategy()) {
            case PROPERTY, PARENT_PROPERTY_OVERRIDE, REMOVE_PROPERTY -> "property:" + decision.propertyName();
            case UPGRADE_PARENT, UPGRADE_EXT_PARENT -> "parent:" + decision.artifact().groupId() + ":" + decision.artifact().artifactId()
                    + ":" + String.join(",", decision.targetElements());
            case DIRECT_DEPENDENCY -> "dependencies:" + decision.artifact().groupId() + ":" + decision.artifact().artifactId();
            case DEPENDENCY_MANAGEMENT, REMOVE_DEPENDENCY_MANAGEMENT ->
                    "dependencyManagement:" + decision.artifact().groupId() + ":" + decision.artifact().artifactId();
            case CVE_OVERRIDE -> "cve-override:" + decision.artifact().groupId() + ":" + decision.artifact().artifactId();
        };
        return pom + "|" + target;
    }

    private static int strategyRank(String strategy) {
        return switch (strategy) {
            case "UPGRADE_PARENT" -> 0;
            case "UPGRADE_EXT_PARENT" -> 1;
            case "PARENT_PROPERTY_OVERRIDE" -> 1;
            default -> 2;
        };
    }

    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }
}
