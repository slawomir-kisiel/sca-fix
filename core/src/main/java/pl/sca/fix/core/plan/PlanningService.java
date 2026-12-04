package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.UpdateLevel;

/** The single orchestration entry point for source-aware planning and override review. */
public final class PlanningService {
    private final FileSystemPort files;
    private final MavenPort maven;
    private final Path probeDirectory;
    private final PlanningCandidateBuilder candidates;
    private final PlanningStrategyContextFactory contexts;
    private final PlanningVersionRequirements versionRequirements;
    private final PlanningStrategyResolver strategies = new PlanningStrategyResolver();
    private final ParentUpgradeSimulator parentSimulator;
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
        return overrideReviewer.review(projects, trees, versions, repository, commitSha, updateLevel, patternRules);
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
                UpdateLevelPatternRules.empty(), UpdateLevelPatternRules.empty(), ManagedExternalProjectRules.empty());
    }

    public AutomaticPlanningResult plan(CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, List<ProjectTree> trees, PlanningVersionCatalog versionCatalog,
            Path repository, String commitSha, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
            AmbiguousStrategy ambiguousStrategy, ParentPropertyOverrideStrategy parentOverrideStrategy,
            boolean overrideReview, PlanningOverrideReviewResult reviewedOverrides) {
        return plan(report, correlation, projects, trees, versionCatalog, repository, commitSha, updateLevel,
                cveOverrideUpdateLevel, ambiguousStrategy, parentOverrideStrategy, overrideReview, reviewedOverrides,
                CustomUpdateLevelRules.empty(), CustomUpdateLevelRules.empty(),
                UpdateLevelPatternRules.empty(), UpdateLevelPatternRules.empty(), ManagedExternalProjectRules.empty());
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
                UpdateLevelPatternRules.empty(), ManagedExternalProjectRules.empty());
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
                ManagedExternalProjectRules.empty());
    }

    public AutomaticPlanningResult plan(CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, List<ProjectTree> trees, PlanningVersionCatalog versionCatalog,
            Path repository, String commitSha, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
            AmbiguousStrategy ambiguousStrategy, ParentPropertyOverrideStrategy parentOverrideStrategy,
            boolean overrideReview, PlanningOverrideReviewResult reviewedOverrides,
            CustomUpdateLevelRules customRules, CustomUpdateLevelRules cveOverrideCustomRules,
            UpdateLevelPatternRules patternRules, UpdateLevelPatternRules cveOverridePatternRules,
            ManagedExternalProjectRules managedExternalProjects) {
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = versionCatalog.versions();
        List<PlanningProject> projectList = projects == null ? List.of() : List.copyOf(projects);
        UpdateLevel level = updateLevel == null ? UpdateLevel.MINOR : updateLevel;
        CandidateBuildResult initial = candidates.build(report, correlation, projectList, versionCatalog,
                repository, level, cveOverrideUpdateLevel, ambiguousStrategy, customRules, cveOverrideCustomRules,
                patternRules, cveOverridePatternRules);
        StrategyResolution initialResolution = resolve(initial.candidates(), projectList, repository, versions,
                level, parentOverrideStrategy, true, customRules, patternRules, managedExternalProjects);
        List<PlanIssue> warnings = new ArrayList<>(initial.warnings());
        warnings.addAll(initialResolution.warnings());
        List<PlanIssue> errors = new ArrayList<>(initialResolution.errors());
        List<StrategyDecision> decisions = initialResolution.decisions();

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
                                    customRules, cveOverrideCustomRules, patternRules, cveOverridePatternRules);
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
            warnings.addAll(simulation.warnings());
            errors.addAll(simulation.errors());
            if (!simulation.successful()) decisions = List.of();
        }

        if (overrideReview) {
            PlanningOverrideReviewResult review = reviewedOverrides == null
                    ? reviewOverrides(projectList, trees, versions, repository, commitSha, cveOverrideUpdateLevel,
                            cveOverridePatternRules)
                    : reviewedOverrides;
            decisions = concat(decisions, review.decisions());
            warnings.addAll(review.warnings());
            errors.addAll(review.errors());
        }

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
        Map<PlanningCandidate, PlanningProject> overrideTargets = overrideStrategy == ParentPropertyOverrideStrategy.DEEPEST_COMMON_PARENT
                ? contexts.deepestCommonParentTargets(candidateList, contextsByCandidate, projects, repository) : Map.of();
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
}
