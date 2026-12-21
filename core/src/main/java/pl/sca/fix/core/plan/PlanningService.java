package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.CorrelationStatus;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.ReportStatus;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;

/** The single orchestration entry point for source-aware planning and override review. */
public final class PlanningService {
    private static final Logger LOG = LoggerFactory.getLogger(PlanningService.class);
    private final FileSystemPort files;
    private final MavenPort maven;
    private final Path probeDirectory;
    private final PlanningCandidateBuilder candidates;
    private final PlanningStrategyContextFactory contexts;
    private final PlanningVersionRequirements versionRequirements;
    private final PlanningStrategyResolver strategies = new PlanningStrategyResolver();
    private final ParentUpgradeSimulator parentSimulator;
    private final DirectDependencySimulator directDependencySimulator;
    private final PlanningOverrideReviewer overrideReviewer;
    private final PlanningPlanAssembler assembler = new PlanningPlanAssembler();

    public PlanningService(FileSystemPort files, MavenPort maven, Path probeDirectory) {
        this(files, maven, probeDirectory, new PlanningVersionRequirements(files));
    }

    public PlanningService(FileSystemPort files, MavenPort maven, Path probeDirectory,
                           PlanningVersionRequirements versionRequirements) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.maven = Objects.requireNonNull(maven, "maven must not be null");
        this.probeDirectory = Objects.requireNonNull(probeDirectory, "probeDirectory must not be null");
        this.versionRequirements = Objects.requireNonNull(versionRequirements, "versionRequirements must not be null");
        this.candidates = new PlanningCandidateBuilder(files, this.versionRequirements);
        this.contexts = new PlanningStrategyContextFactory(files, this.versionRequirements.sourceReader());
        this.parentSimulator = new ParentUpgradeSimulator(files, maven);
        this.directDependencySimulator = new DirectDependencySimulator(files, maven);
        this.overrideReviewer = new PlanningOverrideReviewer(files, maven, probeDirectory.resolve("override-review"));
    }

    public PlanningOverrideReviewResult reviewOverrides(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, Path repository,
            String commitSha, UpdateLevel updateLevel) {
        return reviewOverrides(projects, trees, versions, repository, commitSha, updateLevel,
                UpdateLevelPatternRules.empty());
    }

    public PlanningOverrideReviewResult reviewOverrides(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, Path repository,
            String commitSha, UpdateLevel updateLevel, UpdateLevelPatternRules patternRules) {
        return reviewOverrides(projects, trees, versions, repository, commitSha, updateLevel, patternRules,
                RejectPatternRules.empty());
    }

    public PlanningOverrideReviewResult reviewOverrides(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, Path repository,
            String commitSha, UpdateLevel updateLevel, UpdateLevelPatternRules patternRules,
            RejectPatternRules rejectRules) {
        return overrideReviewer.review(projects, trees, versions, repository, commitSha, updateLevel, patternRules,
                rejectRules);
    }

    public PlanningOverrideReviewResult reviewOverrides(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, Path repository,
            String commitSha, UpdateLevel updateLevel, UpdateLevelPatternRules patternRules,
            RejectPatternRules rejectRules, CustomUpdateLevelRules customRules) {
        return overrideReviewer.review(projects, trees, versions, repository, commitSha, updateLevel, patternRules,
                rejectRules, customRules);
    }

    /** Runs override review in a caller-owned source transaction. */
    public PlanningOverrideReviewResult reviewOverrides(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, Path repository,
            String commitSha, UpdateLevel updateLevel, UpdateLevelPatternRules patternRules,
            RejectPatternRules rejectRules, CustomUpdateLevelRules customRules,
            PlanningSourceTransaction transaction) {
        return overrideReviewer.review(projects, trees, versions, repository, commitSha, updateLevel, patternRules,
                rejectRules, customRules, transaction);
    }

    public PlanningOverrideReviewer overrideReviewer() { return overrideReviewer; }

    public AutomaticPlanningResult plan(CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commitSha, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
            AmbiguousStrategy ambiguousStrategy, ParentPropertyOverrideStrategy parentOverrideStrategy,
            boolean overrideReview, PlanningOverrideReviewResult reviewedOverrides) {
        return plan(report, correlation, projects, trees, PlanningVersionCatalog.complete(versions), repository,
                commitSha, updateLevel, cveOverrideUpdateLevel, ambiguousStrategy, parentOverrideStrategy,
                overrideReview, reviewedOverrides, CustomUpdateLevelRules.empty(), CustomUpdateLevelRules.empty(),
                UpdateLevelPatternRules.empty(), UpdateLevelPatternRules.empty(), ManagedExternalProjectRules.empty(),
                RejectPatternRules.empty(), RejectPatternRules.empty());
    }

    public AutomaticPlanningResult plan(CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, List<ProjectTree> trees, PlanningVersionCatalog versionCatalog,
            Path repository, String commitSha, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
            AmbiguousStrategy ambiguousStrategy, ParentPropertyOverrideStrategy parentOverrideStrategy,
            boolean overrideReview, PlanningOverrideReviewResult reviewedOverrides) {
        return plan(report, correlation, projects, trees, versionCatalog, repository, commitSha, updateLevel,
                cveOverrideUpdateLevel, ambiguousStrategy, parentOverrideStrategy, overrideReview, reviewedOverrides,
                CustomUpdateLevelRules.empty(), CustomUpdateLevelRules.empty(),
                UpdateLevelPatternRules.empty(), UpdateLevelPatternRules.empty(), ManagedExternalProjectRules.empty(),
                RejectPatternRules.empty(), RejectPatternRules.empty());
    }

    public AutomaticPlanningResult plan(CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, List<ProjectTree> trees, PlanningVersionCatalog versionCatalog,
            Path repository, String commitSha, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
            AmbiguousStrategy ambiguousStrategy, ParentPropertyOverrideStrategy parentOverrideStrategy,
            boolean overrideReview, PlanningOverrideReviewResult reviewedOverrides,
            CustomUpdateLevelRules customRules, CustomUpdateLevelRules cveOverrideCustomRules) {
        return plan(report, correlation, projects, trees, versionCatalog, repository, commitSha, updateLevel,
                cveOverrideUpdateLevel, ambiguousStrategy, parentOverrideStrategy, overrideReview,
                reviewedOverrides, customRules, cveOverrideCustomRules, UpdateLevelPatternRules.empty(),
                UpdateLevelPatternRules.empty(), ManagedExternalProjectRules.empty(),
                RejectPatternRules.empty(), RejectPatternRules.empty());
    }

    public AutomaticPlanningResult plan(CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, List<ProjectTree> trees, PlanningVersionCatalog versionCatalog,
            Path repository, String commitSha, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
            AmbiguousStrategy ambiguousStrategy, ParentPropertyOverrideStrategy parentOverrideStrategy,
            boolean overrideReview, PlanningOverrideReviewResult reviewedOverrides,
            CustomUpdateLevelRules customRules, CustomUpdateLevelRules cveOverrideCustomRules,
            UpdateLevelPatternRules patternRules, UpdateLevelPatternRules cveOverridePatternRules) {
        return plan(report, correlation, projects, trees, versionCatalog, repository, commitSha, updateLevel,
                cveOverrideUpdateLevel, ambiguousStrategy, parentOverrideStrategy, overrideReview,
                reviewedOverrides, customRules, cveOverrideCustomRules, patternRules, cveOverridePatternRules,
                ManagedExternalProjectRules.empty(), RejectPatternRules.empty(), RejectPatternRules.empty());
    }

    public AutomaticPlanningResult plan(CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, List<ProjectTree> trees, PlanningVersionCatalog versionCatalog,
            Path repository, String commitSha, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
            AmbiguousStrategy ambiguousStrategy, ParentPropertyOverrideStrategy parentOverrideStrategy,
            boolean overrideReview, PlanningOverrideReviewResult reviewedOverrides,
            CustomUpdateLevelRules customRules, CustomUpdateLevelRules cveOverrideCustomRules,
            UpdateLevelPatternRules patternRules, UpdateLevelPatternRules cveOverridePatternRules,
            ManagedExternalProjectRules managedExternalProjects,
            RejectPatternRules rejectRules, RejectPatternRules cveOverrideRejectRules) {
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = versionCatalog.versions();
        List<PlanningProject> projectList = projects == null ? List.of() : List.copyOf(projects);
        UpdateLevel level = updateLevel == null ? UpdateLevel.MINOR : updateLevel;
        PlanningOverrideReviewResult review = overrideReview
                ? (reviewedOverrides == null
                        ? reviewOverrides(projectList, trees, versions, repository, commitSha,
                                cveOverrideUpdateLevel, cveOverridePatternRules, cveOverrideRejectRules)
                        : reviewedOverrides)
                : new PlanningOverrideReviewResult(List.of(), List.of(), List.of(), List.of());
        CandidateBuildResult initial = candidates.build(report, correlation, projectList, versionCatalog,
                repository, level, cveOverrideUpdateLevel, ambiguousStrategy, customRules, cveOverrideCustomRules,
                patternRules, cveOverridePatternRules, rejectRules, cveOverrideRejectRules);
        StrategyResolution initialResolution = resolve(initial.candidates(), projectList, repository, versions,
                level, parentOverrideStrategy, true, customRules, patternRules, managedExternalProjects);
        List<PlanIssue> warnings = new ArrayList<>(review.warnings());
        warnings.addAll(initial.warnings());
        warnings.addAll(initialResolution.warnings());
        List<PlanIssue> errors = new ArrayList<>(review.errors());
        errors.addAll(initialResolution.errors());
        List<StrategyDecision> decisions = initialResolution.decisions();

        DirectPlanningResult directPlanning = planDirectTransitiveFallback(initial.candidates(), decisions, trees,
                projectList, versionCatalog, repository, level, cveOverrideUpdateLevel, ambiguousStrategy,
                customRules, cveOverrideCustomRules, patternRules, cveOverridePatternRules,
                parentOverrideStrategy, managedExternalProjects, rejectRules, cveOverrideRejectRules);
        decisions = directPlanning.decisions();
        warnings.addAll(directPlanning.warnings());
        errors.addAll(directPlanning.errors());

        if (decisions.stream().anyMatch(item -> item.strategy() == PlanningStrategy.UPGRADE_PARENT)) {
            versionRequirements.invalidate();
            ParentUpgradeSimulationResult simulation;
            try {
                simulation = parentSimulator.simulate(
                        new ParentUpgradeSimulationRequest(decisions, projectList, repository,
                                probeDirectory.resolve("parent-upgrades")),
                        updatedProjects -> {
                            CandidateBuildResult updated = candidates.build(report, correlation, updatedProjects,
                                    versionCatalog, repository, level, cveOverrideUpdateLevel, ambiguousStrategy,
                                    customRules, cveOverrideCustomRules, patternRules, cveOverridePatternRules,
                                    rejectRules, cveOverrideRejectRules);
                            StrategyResolution resolved = resolve(updated.candidates(), updatedProjects, repository,
                                    versions, level, parentOverrideStrategy, false, customRules, patternRules,
                                    managedExternalProjects);
                            List<PlanIssue> updatedWarnings = new ArrayList<>(updated.warnings());
                            updatedWarnings.addAll(resolved.warnings());
                            List<PlanIssue> updatedErrors = new ArrayList<>(resolved.errors());
                            return new StrategyResolution(resolved.decisions(), updatedWarnings, updatedErrors);
                        });
            } finally {
                versionRequirements.invalidate();
            }
            decisions = simulation.decisions();
            warnings = new ArrayList<>(
                    PlanningWarningReconciler.reconcile(warnings, simulation.warnings(), simulation.successful())
            );
            errors.addAll(simulation.errors());
            if (!simulation.successful()) decisions = List.of();
        }

        decisions = concat(review.decisions(), withoutSupersededDecisions(decisions, review.decisions()));

        int findings = report == null ? 0 : report.cves().size();
        int libraryGroups = report == null ? 0 : report.vulnerableLibraries().size();
        int occurrenceCount = correlation == null ? 0 : correlation.entries().stream()
                .mapToInt(entry -> entry.occurrences().size()).sum();
        int skipped = Math.max(0, libraryGroups - (int) initial.candidates().stream()
                .map(item -> item.library().groupId() + ":" + item.library().artifactId() + ":" + item.library().version())
                .distinct().count());
        return assembler.assemble(decisions, warnings, errors, repository, commitSha, level,
                findings, libraryGroups, occurrenceCount, skipped);
    }

    /**
     * For a transitive finding, first recommends and tests the direct root
     * dependency. The original CVE override is retained when the test does not
     * prove that the vulnerable library has reached the required version.
     */
    private DirectPlanningResult planDirectTransitiveFallback(List<PlanningCandidate> candidates,
            List<StrategyDecision> initialDecisions, List<ProjectTree> trees, List<PlanningProject> projects,
            PlanningVersionCatalog versionCatalog, Path repository, UpdateLevel updateLevel,
            UpdateLevel cveOverrideUpdateLevel, AmbiguousStrategy ambiguousStrategy,
            CustomUpdateLevelRules customRules, CustomUpdateLevelRules cveOverrideCustomRules,
            UpdateLevelPatternRules patternRules, UpdateLevelPatternRules cveOverridePatternRules,
            ParentPropertyOverrideStrategy parentOverrideStrategy,
            ManagedExternalProjectRules managedExternalProjects,
            RejectPatternRules rejectRules, RejectPatternRules cveOverrideRejectRules) {
        if (trees == null || trees.isEmpty()) return new DirectPlanningResult(initialDecisions, List.of(), List.of());
        List<StrategyDecision> result = new ArrayList<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        Set<String> processed = new java.util.LinkedHashSet<>();
        Map<String, ProjectTree> treesByProject = new LinkedHashMap<>();
        trees.forEach(tree -> treesByProject.put(tree.projectId(), tree));
        Set<String> workQueueKeys = new java.util.LinkedHashSet<>();
        for (StrategyDecision decision : initialDecisions) {
            PlanningCandidate candidate = candidates.stream().filter(item -> matches(item, decision)).findFirst().orElse(null);
            if (candidate == null || candidate.source().section() != VersionSource.SourceSection.TRANSITIVE
                    || decision.strategy() != PlanningStrategy.CVE_OVERRIDE) continue;
            String key = directFallbackKey(candidate);
            workQueueKeys.add(key);
        }
        processed.clear();
        int workIndex = 0;
        int workTotal = workQueueKeys.size();
        for (StrategyDecision decision : initialDecisions) {
            PlanningCandidate candidate = candidates.stream().filter(item -> matches(item, decision)).findFirst().orElse(null);
            if (candidate == null || candidate.source().section() != VersionSource.SourceSection.TRANSITIVE
                    || decision.strategy() != PlanningStrategy.CVE_OVERRIDE) {
                result.add(decision);
                continue;
            }
            String key = directFallbackKey(candidate);
            if (!processed.add(key)) { result.add(decision); continue; }
            workIndex++;
            LOG.info("Building direct dependency PlanItems ({}/{}) project={} library={} occurrencePath={}",
                    workIndex, workTotal, candidate.project().projectId(),
                    candidate.library().groupId() + ":" + candidate.library().artifactId(),
                    candidate.occurrences().stream().map(DependencyTreeOccurrence::pathId)
                            .sorted().findFirst().orElse(""));
            DirectProposal proposal = directProposal(candidate, treesByProject.get(candidate.project().projectId()),
                    projects, versionCatalog, repository, updateLevel, cveOverrideUpdateLevel, ambiguousStrategy,
                    customRules, cveOverrideCustomRules, patternRules, cveOverridePatternRules,
                    parentOverrideStrategy, managedExternalProjects, rejectRules, cveOverrideRejectRules);
            if (proposal == null) {
                result.add(decision);
                continue;
            }
            DirectDependencySimulationResult simulation = directDependencySimulator.simulate(proposal.decisions(),
                    candidate.project(), treesByProject.get(candidate.project().projectId()), candidate.library(),
                    candidate.cveOverrideTargetVersion(), repository,
                    probeDirectory.resolve("direct-dependencies"));
            warnings.addAll(simulation.warnings());
            errors.addAll(simulation.errors());
            result.addAll(proposal.decisions());
            if (!simulation.successful() || !simulation.vulnerabilityResolved()) result.add(decision);
        }
        return new DirectPlanningResult(List.copyOf(result), List.copyOf(warnings), List.copyOf(errors));
    }

    private static String directFallbackKey(PlanningCandidate candidate) {
        return candidate.project().projectId() + "|" + candidate.library().groupId() + ":"
                + candidate.library().artifactId() + "|" + candidate.occurrences().stream()
                .map(DependencyTreeOccurrence::pathId).sorted().findFirst().orElse("");
    }

    private DirectProposal directProposal(PlanningCandidate vulnerable, ProjectTree tree,
            List<PlanningProject> projects, PlanningVersionCatalog versionCatalog, Path repository,
            UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel, AmbiguousStrategy ambiguousStrategy,
            CustomUpdateLevelRules customRules, CustomUpdateLevelRules cveOverrideCustomRules,
            UpdateLevelPatternRules patternRules, UpdateLevelPatternRules cveOverridePatternRules,
            ParentPropertyOverrideStrategy parentOverrideStrategy,
            ManagedExternalProjectRules managedExternalProjects,
            RejectPatternRules rejectRules, RejectPatternRules cveOverrideRejectRules) {
        if (tree == null || vulnerable.occurrences().isEmpty()) return null;
        DependencyTreeNode direct = directNode(tree.tree().root(), vulnerable.occurrences().get(0).vulnerableNodeId());
        if (direct == null || direct.coordinate().groupId().equals(vulnerable.library().groupId())
                && direct.coordinate().artifactId().equals(vulnerable.library().artifactId())) return null;
        VulnerableLibrary directLibrary = new VulnerableLibrary(direct.coordinate().groupId(),
                direct.coordinate().artifactId(), direct.coordinate().version(), List.of(), Severity.UNKNOWN, null, List.of());
        DependencyTreeOccurrence directOccurrence = new DependencyTreeOccurrence(vulnerable.project().projectId(),
                vulnerable.project().projectId() + "/" + direct.nodeId(), direct.nodeId(), direct.depth(),
                direct.nodeId().contains(".") ? direct.nodeId().substring(0, direct.nodeId().lastIndexOf('.')) : null,
                direct.coordinate().version(), "DEPENDENCY");
        CorrelationEntry entry = new CorrelationEntry(directLibrary.groupId() + ":" + directLibrary.artifactId()
                + ":" + directLibrary.version(), CorrelationStatus.MATCHED, List.of(directOccurrence), List.of());
        CanonicalScanReport report = new CanonicalScanReport(1, ReportStatus.PARSED, null,
                List.of(directLibrary), List.of(), List.of(), List.of());
        CandidateBuildResult built = candidates.build(report, new CorrelationResult(1, List.of(entry), List.of(), List.of()),
                projects, versionCatalog, repository, updateLevel, cveOverrideUpdateLevel, ambiguousStrategy,
                customRules, cveOverrideCustomRules, patternRules, cveOverridePatternRules,
                rejectRules, cveOverrideRejectRules);
        if (built.candidates().isEmpty()) return null;
        List<StrategyDecision> directDecisions = new ArrayList<>();
        for (PlanningCandidate directCandidate : built.candidates()) {
            PlanningStrategyContext context = contexts.create(directCandidate, projects, repository,
                    versionCatalog.versions(), updateLevel, parentOverrideStrategy, false, null,
                    customRules, patternRules, managedExternalProjects, built.candidates());
            StrategyResolution resolved = strategies.resolve(directCandidate, context);
            resolved.decisions().stream().filter(item -> item.strategy() != PlanningStrategy.CVE_OVERRIDE
                    && item.strategy() != PlanningStrategy.UPGRADE_EXT_PARENT).forEach(directDecisions::add);
        }
        if (directDecisions.isEmpty()) return null;
        if (directDecisions.stream().anyMatch(item -> !item.targetProject().editable())) return null;
        return new DirectProposal(List.copyOf(directDecisions));
    }

    private static DependencyTreeNode directNode(DependencyTreeNode root, String vulnerableNodeId) {
        if (vulnerableNodeId == null || vulnerableNodeId.isBlank()) return null;
        String first = vulnerableNodeId.contains(".") ? vulnerableNodeId.substring(0, vulnerableNodeId.indexOf('.'))
                : vulnerableNodeId;
        try {
            int index = Integer.parseInt(first);
            return index >= 0 && index < root.children().size() ? root.children().get(index) : null;
        } catch (NumberFormatException ignored) { return null; }
    }

    private static boolean matches(PlanningCandidate candidate, StrategyDecision decision) {
        return decision.targetProject() != null && decision.targetProject().projectId().equals(candidate.project().projectId())
                && decision.artifact().groupId().equals(candidate.library().groupId())
                && decision.artifact().artifactId().equals(candidate.library().artifactId())
                && java.util.Objects.equals(decision.currentVersion(), candidate.currentVersion());
    }

    private record DirectProposal(List<StrategyDecision> decisions) { }
    private record DirectPlanningResult(List<StrategyDecision> decisions, List<PlanIssue> warnings,
                                        List<PlanIssue> errors) { }

    public AutomaticPlanningResult reviewOnly(PlanningOverrideReviewResult review, Path repository,
            String commitSha, UpdateLevel updateLevel) {
        return assembler.assemble(review == null ? List.of() : review.decisions(),
                review == null ? List.of() : review.warnings(), review == null ? List.of() : review.errors(),
                repository, commitSha, updateLevel, 0, 0, 0, 0);
    }

    private StrategyResolution resolve(List<PlanningCandidate> candidateList, List<PlanningProject> projects,
            Path repository, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel level, ParentPropertyOverrideStrategy overrideStrategy, boolean allowParentUpgrade,
            CustomUpdateLevelRules customRules, UpdateLevelPatternRules patternRules,
            ManagedExternalProjectRules managedExternalProjects) {
        List<StrategyDecision> decisions = new ArrayList<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        Map<PlanningCandidate, PlanningStrategyContext> contextsByCandidate = new LinkedHashMap<>();
        for (PlanningCandidate candidate : candidateList) {
            PlanningStrategyContext context = contexts.create(candidate, projects, repository, versions, level,
                    overrideStrategy, allowParentUpgrade, null, customRules, patternRules, managedExternalProjects,
                    candidateList);
            contextsByCandidate.put(candidate, context);
        }
        Map<PlanningCandidate, PlanningProject> overrideTargets = switch (overrideStrategy) {
            case DEEPEST_COMMON_PARENT -> contexts.deepestCommonParentTargets(candidateList, contextsByCandidate,
                    projects, repository);
            case DEEPEST_PARENT -> contexts.deepestParentTargets(candidateList, contextsByCandidate, projects,
                    repository);
            default -> Map.of();
        };
        for (PlanningCandidate candidate : candidateList) {
            PlanningStrategyContext context = contextsByCandidate.get(candidate);
            if (overrideTargets.containsKey(candidate))
                context = context.withDeepestCommonParentProject(overrideTargets.get(candidate));
            StrategyResolution result = strategies.resolve(candidate, context);
            decisions.addAll(result.decisions());
            warnings.addAll(result.warnings());
            errors.addAll(result.errors());
        }
        return new StrategyResolution(decisions, warnings, errors);
    }

    private static List<StrategyDecision> concat(List<StrategyDecision> left, List<StrategyDecision> right) {
        List<StrategyDecision> result = new ArrayList<>(left);
        result.addAll(right);
        return List.copyOf(result);
    }

    private static List<StrategyDecision> withoutSupersededDecisions(List<StrategyDecision> decisions,
            List<StrategyDecision> reviewDecisions) {
        if (reviewDecisions == null || reviewDecisions.isEmpty()) return decisions == null ? List.of() : decisions;
        return (decisions == null ? List.<StrategyDecision>of() : decisions).stream()
                .filter(decision -> reviewDecisions.stream().noneMatch(review -> supersedes(review, decision)))
                .toList();
    }

    private static boolean supersedes(StrategyDecision review, StrategyDecision candidate) {
        if (review.targetProject() == null || candidate.targetProject() == null
                || !review.targetProject().pomPath().toAbsolutePath().normalize()
                        .equals(candidate.targetProject().pomPath().toAbsolutePath().normalize())) return false;
        if (review.strategy() == PlanningStrategy.REMOVE_PROPERTY) {
            return candidate.propertyName() != null
                    && java.util.Objects.equals(review.propertyName(), candidate.propertyName());
        }
        if (review.strategy() == PlanningStrategy.REMOVE_DEPENDENCY_MANAGEMENT) {
            return candidate.artifact() != null && review.artifact() != null
                    && candidate.artifact().groupId().equals(review.artifact().groupId())
                    && candidate.artifact().artifactId().equals(review.artifact().artifactId())
                    && (candidate.strategy() == PlanningStrategy.DEPENDENCY_MANAGEMENT
                        || candidate.strategy() == PlanningStrategy.CVE_OVERRIDE);
        }
        if (review.strategy() == PlanningStrategy.REMOVE_VERSION) {
            return candidate.artifact() != null && review.artifact() != null
                    && candidate.artifact().groupId().equals(review.artifact().groupId())
                    && candidate.artifact().artifactId().equals(review.artifact().artifactId());
        }
        return false;
    }
}
