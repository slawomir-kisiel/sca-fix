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
            grouped.computeIfAbsent(PlanChangeKey.forDecision(decision), ignored -> new ArrayList<>()).add(decision);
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
                allWarnings.add(conflictWarning(group, entry.getKey(), root, currentVersions, targets));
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
        String identity = PlanChangeKey.forDecision(first) + "|" + first.currentVersion() + "|" + first.targetVersion();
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

    private static PlanIssue conflictWarning(List<StrategyDecision> decisions, String source, Path repository,
            Set<String> currentVersions, Set<String> targetVersions) {
        String libraries = decisions.stream()
                .map(decision -> decision.artifact().groupId() + ":" + decision.artifact().artifactId())
                .distinct().sorted().collect(java.util.stream.Collectors.joining(","));
        String pomPaths = decisions.stream().map(decision -> relativePomPath(decision, repository))
                .distinct().sorted().collect(java.util.stream.Collectors.joining(","));
        String projects = decisions.stream().map(StrategyDecision::targetProject)
                .map(PlanningProject::projectId).distinct().sorted()
                .collect(java.util.stream.Collectors.joining(","));
        String strategies = decisions.stream().map(decision -> decision.strategy().name())
                .distinct().sorted().collect(java.util.stream.Collectors.joining(","));
        String occurrencePaths = decisions.stream().flatMap(decision -> decision.occurrences().stream())
                .map(occurrence -> occurrence.pathId()).filter(path -> path != null && !path.isBlank())
                .distinct().sorted().collect(java.util.stream.Collectors.joining(","));
        String decisionIds = decisions.stream().map(decision -> decisionIdentity(decision, repository))
                .distinct().sorted().collect(java.util.stream.Collectors.joining(","));
        String message = "library=" + libraries
                + " pomPaths=[" + pomPaths + "]"
                + " projects=[" + projects + "]"
                + " currentVersions=[" + sortedJoin(currentVersions) + "]"
                + " targetVersions=[" + sortedJoin(targetVersions) + "]"
                + " strategies=[" + strategies + "]"
                + " occurrencePaths=[" + occurrencePaths + "]"
                + " decisionIds=[" + decisionIds + "]"
                + " source=" + source;
        return new PlanIssue("PLAN_CHANGE_CONFLICT", message);
    }

    private static String sortedJoin(Set<String> values) {
        return values.stream().sorted().collect(java.util.stream.Collectors.joining(","));
    }

    private static String relativePomPath(StrategyDecision decision, Path repository) {
        return repository.relativize(decision.targetProject().pomPath().toAbsolutePath().normalize())
                .toString().replace('\\', '/');
    }

    private static String decisionIdentity(StrategyDecision decision, Path repository) {
        return relativePomPath(decision, repository) + "|"
                + decision.artifact().groupId() + ":" + decision.artifact().artifactId() + "|"
                + decision.strategy().name() + "|" + decision.currentVersion() + "|"
                + decision.targetVersion();
    }

    private static int strategyRank(String strategy) {
        return switch (strategy) {
            case "UPGRADE_PARENT" -> 0;
            case "UPGRADE_EXT_PARENT" -> 1;
            case "PARENT_PROPERTY_OVERRIDE" -> 1;
            case "REMOVE_VERSION" -> 2;
            case "REMOVE_PROPERTY" -> 3;
            case "REMOVE_DEPENDENCY_MANAGEMENT" -> 4;
            // Keep the established ordering among unrelated strategies while
            // ensuring the cumulative OverrideReview operations run first.
            default -> 5;
        };
    }

    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }
}
