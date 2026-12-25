package pl.sca.fix.core.plan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.HexFormat;
import java.util.stream.Collectors;

import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.EffectivePomCacheRequest;
import pl.sca.fix.core.maven.EffectivePomProvider;
import pl.sca.fix.core.maven.MavenVersionComparator;
import pl.sca.fix.core.maven.MavenProjectStateProvider;
import pl.sca.fix.core.maven.ProjectState;
import pl.sca.fix.core.maven.ProjectStateRequest;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionRecommendationService;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;

/**
 * Architectural skeleton of the replacement, transactional planning service.
 *
 * <p>The class is intentionally not wired into the runtime pipeline yet. Its
 * methods mirror the nodes of the target planning tree in {@code .ai/planning.md}.
 * The orchestration is explicit, while the domain operations are left as
 * implementation points for subsequent steps. UPDATE_ALL and OVERRIDE_REVIEW
 * are separate stages and are deliberately not part of this service.</p>
 */
public final class TransactionalPlanningService {
    private final Dependencies dependencies;

    public TransactionalPlanningService(Dependencies dependencies) {
        this.dependencies = Objects.requireNonNull(dependencies, "dependencies must not be null");
    }

    /** Runs report-based planning on one cumulative source transaction. */
    public Result plan(Request request) {
        return plan(request, null);
    }

    /**
     * Runs report-based planning using a caller-owned transaction when one is
     * supplied. The caller-owned transaction remains open after this method so
     * later pipeline stages can extend or roll it back.
     */
    public Result plan(Request request, PlanningSourceTransaction callerTransaction) {
        Objects.requireNonNull(request, "request must not be null");
        boolean ownsTransaction = callerTransaction == null;
        PlanningSourceTransaction transaction = beginPlanningTransaction(request, callerTransaction);
        try {
            PlanningRun run = createPlanningRun(request, transaction);
            warmUpStateCache(run);
            run = buildBaselineOccurrenceIndex(run);
            for (BaselineOccurrence baseline : run.baseline().entries()) {
                run = planOccurrence(run, baseline);
            }
            Result result = new Result(run.planItems(), run.warnings(), run.errors());
            if (ownsTransaction) completeTransaction(run, true);
            return result;
        } catch (RuntimeException failure) {
            if (ownsTransaction) rollbackTransaction(transaction);
            throw failure;
        }
    }

    /** Creates the reversible transaction; recovery of stale backups belongs here. */
    private PlanningSourceTransaction beginPlanningTransaction(Request request) {
        return beginPlanningTransaction(request, null);
    }

    private PlanningSourceTransaction beginPlanningTransaction(Request request,
            PlanningSourceTransaction callerTransaction) {
        if (callerTransaction != null) {
            if (callerTransaction.state() != PlanningSourceTransaction.State.OPEN) {
                throw new IllegalStateException("Planning transaction is not open: " + callerTransaction.state());
            }
            return callerTransaction;
        }
        Path repository = request.repository();
        PlanningSourceRecovery.RecoveryState recovery =
                new PlanningSourceRecovery(dependencies.files()).inspect(repository);
        if (recovery.unstable()) {
            throw new IllegalStateException("SOURCE_TRANSACTION_UNSTABLE: unfinished source transaction in "
                    + repository + "; backups=" + recovery.backups()
                    + "; temporary=" + recovery.temporary()
                    + "; run with --repair before planning");
        }
        return new PlanningSourceTransaction(dependencies.files());
    }

    /** Creates the mutable orchestration context shared by every planning stage. */
    private PlanningRun createPlanningRun(Request request, PlanningSourceTransaction transaction) {
        return new PlanningRun(request, transaction, null, null, List.of(), List.of(), List.of());
    }

    /** Warms the provider caches; this is the only stage that may run in parallel. */
    private void warmUpStateCache(PlanningRun run) {
        Request request = run.request();
        List<ProjectStateRequest> requests = stateRequests(request, request.projects());
        List<ProjectState> states = dependencies.projectStates().getAll(requests);
        dependencies.projectStates().registerProjectRelations(states);
    }

    /** Builds the immutable baseline index from the report and the initial dependency trees. */
    private PlanningRun buildBaselineOccurrenceIndex(PlanningRun run) {
        CurrentState state = loadCurrentState(run);
        List<OccurrenceCandidate> candidates = findOccurrenceCandidates(run.request(), state);
        BaselineOccurrenceIndex baseline = createBaselineIndex(run.request(), candidates);
        return run.withState(state).withBaseline(baseline);
    }

    /** Loads the current effective-POM and dependency-tree state, using the provider cache. */
    private CurrentState loadCurrentState(PlanningRun run) {
        Request request = run.request();
        List<PlanningProject> projects = request.projects();
        List<ProjectState> states = dependencies.projectStates().getAll(stateRequests(request, projects));
        List<PlanningProject> currentProjects = states.stream().map(state -> {
            PlanningProject source = projects.stream().filter(project ->
                    project.projectId().equals(state.projectId())).findFirst().orElseThrow();
            return new PlanningProject(source.projectId(), source.pomPath(), state.effectivePom(), source.editable());
        }).toList();
        return new CurrentState(currentProjects, states.stream().map(state ->
                new ProjectTree(state.projectId(), state.pomFile(), state.dependencyTree())).toList());
    }

    private static List<ProjectStateRequest> stateRequests(Request request, List<PlanningProject> projects) {
        return projects.stream().map(project -> new ProjectStateRequest(project.projectId(), request.repository(),
                project.pomPath(), request.cacheRoot())).toList();
    }

    /** Matches report entries to their original project and direct-dependency root. */
    private List<OccurrenceCandidate> findOccurrenceCandidates(Request request, CurrentState state) {
        if (request.correlation() == null) return List.of();
        java.util.Map<String, OccurrenceCandidate> unique = new LinkedHashMap<>();
        for (CorrelationEntry entry : request.correlation().entries()) {
            String reportedVersion = reportedVersion(entry.libraryKey());
            for (DependencyTreeOccurrence occurrence : entry.occurrences()) {
                if (!hasProject(state, occurrence.projectId())) continue;
                String rootId = directRootId(occurrence.vulnerableNodeId());
                DependencyTreeNode root = directRoot(state, occurrence.projectId(), rootId);
                if (root == null) continue;
                Coordinate library = coordinate(entry.libraryKey());
                Coordinate directRoot = new Coordinate(root.coordinate().groupId(), root.coordinate().artifactId());
                if (!hasExplicitDirectDependency(state, occurrence.projectId(), directRoot)
                        && hasLocalAncestorDeclaration(request, state, occurrence.projectId(), directRoot)) {
                    continue;
                }
                // Keep the project in which the occurrence was observed. The
                // physical owner of a later change is selected independently by
                // the strategy and carried by StrategyAttempt.projectId().
                OccurrenceCandidate candidate = new OccurrenceCandidate(occurrence.projectId(),
                        entry.libraryKey(), reportedVersion, occurrence.resolvedVersion(), rootId,
                        occurrence.pathId(), library, directRoot);
                unique.putIfAbsent(candidateKey(candidate), candidate);
            }
        }
        return List.copyOf(unique.values());
    }

    /**
     * Checks whether the dependency-tree root is declared in the main
     * {@code /project/dependencies} section of the project's source POM.
     *
     * <p>An inherited dependency is excluded only when its declaration can be
     * found in another selected project in the local parent chain. An external
     * inherited dependency is retained as a fallback candidate because the
     * local project may need a dependency-management override for it.
     */
    private boolean hasExplicitDirectDependency(CurrentState state, String projectId,
            Coordinate root) {
        if (root == null || root.isBlank()) return false;
        PlanningProject project = state.projectFor(projectId);
        if (project == null) return false;
        PomSourceModelReader.Model source = dependencies.projectStates().sourceModel(project.pomPath());
        return source != null && source.dependencies().stream()
                .anyMatch(dependency -> dependency.section() == VersionSource.SourceSection.DEPENDENCIES
                        && root.groupId().equals(dependency.groupId())
                        && root.artifactId().equals(dependency.artifactId()));
    }

    /** Returns whether a selected local ancestor explicitly declares the root dependency. */
    private boolean hasLocalAncestorDeclaration(Request request, CurrentState state,
            String projectId, Coordinate root) {
        PlanningProject project = state.projectFor(projectId);
        if (project == null) return false;
        return dependencies.projectStates().parentChain(project.pomPath(), request.repository()).stream()
                .map(parentPath -> state.projects().stream()
                        .filter(candidate -> candidate.pomPath().toAbsolutePath().normalize()
                                .equals(parentPath.toAbsolutePath().normalize()))
                        .findFirst().orElse(null))
                .filter(Objects::nonNull)
                .anyMatch(parent -> hasExplicitDirectDependency(state, parent.projectId(), root));
    }

    private static boolean hasProject(CurrentState state, String projectId) {
        return projectId != null && state.projects().stream()
                .anyMatch(project -> projectId.equals(project.projectId()));
    }

    private static String directRootId(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) return null;
        int separator = nodeId.indexOf('.');
        return separator < 0 ? nodeId : nodeId.substring(0, separator);
    }

    private static String reportedVersion(String libraryKey) {
        if (libraryKey == null || libraryKey.isBlank()) return null;
        int separator = libraryKey.lastIndexOf(':');
        return separator < 0 ? null : libraryKey.substring(separator + 1);
    }

    private static String candidateKey(OccurrenceCandidate candidate) {
        return candidate.projectId() + '|' + candidate.library().key() + '|'
                + candidate.directRoot().key();
    }

    /** Creates the index with reported, baseline-resolved and fixed preferred target versions. */
    private BaselineOccurrenceIndex createBaselineIndex(Request request,
            List<OccurrenceCandidate> candidates) {
        return new BaselineOccurrenceIndex(candidates.stream()
                .map(candidate -> baselineOccurrence(request, candidate))
                .toList());
    }

    private BaselineOccurrence baselineOccurrence(Request request, OccurrenceCandidate candidate) {
        Coordinate coordinate = candidate.library();
        List<VersionCacheDocument.VersionEntry> versions = request.versionCatalog().versions()
                .getOrDefault(coordinate.key(), List.of());
        PlanningProject occurrenceProject = request.projects().stream()
                .filter(project -> candidate.projectId().equals(project.projectId()))
                .findFirst().orElse(null);
        VersionSource propertySource = occurrenceProject == null ? null
                : dependencies.versionSources().resolve(new VulnerableLibrary(coordinate.groupId(),
                        coordinate.artifactId(), candidate.resolvedVersion(), List.of(), null, null, List.of()),
                        occurrenceProject, request.projects(), request.repository());
        var normal = propertySource != null && propertySource.propertyName() != null
                ? dependencies.versionRequirements().recommendSharedProperty(propertySource,
                        coordinate.groupId(), coordinate.artifactId(), candidate.resolvedVersion(), versions,
                        request.versionPolicy(), request.projects(), request.repository(),
                        request.versionCatalog().versions(), false)
                : request.versionPolicy().recommendNormal(coordinate.groupId(), coordinate.artifactId(),
                        candidate.resolvedVersion(), versions);
        var cve = propertySource != null && propertySource.propertyName() != null
                ? dependencies.versionRequirements().recommendSharedProperty(propertySource,
                        coordinate.groupId(), coordinate.artifactId(), candidate.resolvedVersion(), versions,
                        request.versionPolicy(), request.projects(), request.repository(),
                        request.versionCatalog().versions(), true)
                : request.versionPolicy().recommendCveOverride(coordinate.groupId(), coordinate.artifactId(),
                        candidate.resolvedVersion(), versions);
        DependencyTreeNode root = directRoot(
                new CurrentState(request.projects(), request.trees()), candidate.projectId(),
                candidate.directRootId());
        return new BaselineOccurrence(candidate, candidate.resolvedVersion(), normal.recommendedVersion(),
                cve.recommendedVersion(), DirectRootIdentity.from(root));
    }

    private static Coordinate coordinate(String libraryKey) {
        if (libraryKey == null || libraryKey.isBlank()) {
            return new Coordinate("", "");
        }
        int first = libraryKey.indexOf(':');
        if (first <= 0) {
            return new Coordinate(libraryKey, "");
        }
        int second = libraryKey.indexOf(':', first + 1);
        int artifactEnd = second < 0 ? libraryKey.length() : second;
        return new Coordinate(libraryKey.substring(0, first),
                libraryKey.substring(first + 1, artifactEnd));
    }

    /** Re-evaluates one baseline occurrence against the current transaction state. */
    private PlanningRun planOccurrence(PlanningRun run, BaselineOccurrence baseline) {
        run = reloadProjects(run, java.util.Set.of(baseline.candidate().projectId()));
        OccurrenceContext context = reconcileCurrentOccurrence(run, baseline);
        if (context == null || !context.present()
                || meetsTarget(context, baseline.targetVersion())) {
            return run;
        }
        if (baseline.targetVersion() == null && baseline.cveOverrideTargetVersion() == null
                && context.directRootVersionSource() != null
                && context.directRootVersionSource().propertyName() != null) {
            return addNoCommonSafeVersionWarning(run, context);
        }
        return context.applyStrategies(this, run, baseline);
    }

    /** Records that a shared property has no version accepted by all consumers. */
    private PlanningRun addNoCommonSafeVersionWarning(PlanningRun run, OccurrenceContext context) {
        VersionSource source = context.directRootVersionSource();
        String affectedLibraries = dependencies.versionRequirements()
                .librariesFor(source, run.state().projects(), run.request().repository()).stream()
                .map(item -> item.key() + ":" + item.currentVersion())
                .sorted()
                .toList()
                .toString();
        String message = "property=" + source.propertyName()
                + " source=" + (source.sourcePomRelativePath() == null
                        ? String.valueOf(source.sourceCoordinates()) : source.sourcePomRelativePath())
                + " affectedLibraries=" + affectedLibraries;
        PlanIssue warning = new PlanIssue("NO_COMMON_SAFE_VERSION", message);
        if (run.warnings().contains(warning)) return run;
        List<PlanIssue> warnings = new ArrayList<>(run.warnings());
        warnings.add(warning);
        return new PlanningRun(run.request(), run.transaction(), run.state(), run.baseline(),
                run.planItems(), List.copyOf(warnings), run.errors());
    }

    /** Re-correlates only below the baseline direct root and refreshes currentVersion. */
    private OccurrenceContext reconcileCurrentOccurrence(PlanningRun run, BaselineOccurrence baseline) {
        OccurrenceCandidate candidate = baseline.candidate();
        ProjectTree projectTree = run.state().trees().stream()
                .filter(tree -> candidate.projectId().equals(tree.projectId()))
                .findFirst().orElse(null);
        DirectRootIdentity rootIdentity = baseline.directRootIdentity();
        DependencyTreeNode root = projectTree == null || rootIdentity == null
                ? null : projectTree.tree().root().children().stream()
                        .filter(rootIdentity::matches).findFirst().orElse(null);
        Coordinate coordinate = coordinate(candidate.libraryKey());
        DependencyTreeNode selected = root == null ? null
                : findHighestVersion(root, coordinate.groupId(), coordinate.artifactId());
        String currentVersion = selected == null ? null : selected.coordinate().version();
        EffectivePom effectivePom = run.effectivePomFor(candidate.projectId());
        PlanningProject currentProject = run.projectFor(candidate.projectId());
        Set<String> repositoryProjectCoordinates = run.state().projects().stream()
                .map(item -> item.effectivePom().groupId() + ":" + item.effectivePom().artifactId())
                .collect(Collectors.toUnmodifiableSet());
        OccurrenceContext context = new OccurrenceContext(candidate, candidate.reportedVersion(),
                baseline.baselineResolvedVersion(), currentVersion, baseline.targetVersion(), root,
                selected != null, effectivePom, repositoryProjectCoordinates,
                currentProject == null ? null : currentProject.pomPath(), dependencies.versionSources(),
                dependencies.projectStates(), null);
        return context.withDirectRootVersionSource(resolveDirectRootVersionSource(context, run));
    }

    private VersionSource resolveDirectRootVersionSource(OccurrenceContext context, PlanningRun run) {
        if (context == null || context.directDependencyRoot() == null) return null;
        PlanningProject project = run.projectFor(context.candidate().projectId());
        if (project == null) return null;
        var coordinate = context.directDependencyRoot().coordinate();
        return dependencies.versionSources().resolve(new VulnerableLibrary(coordinate.groupId(),
                coordinate.artifactId(), coordinate.version(), List.of(), null, null, List.of()),
                project, run.state().projects(), run.request().repository());
    }

    private static DependencyTreeNode findHighestVersion(DependencyTreeNode root, String groupId,
            String artifactId) {
        List<DependencyTreeNode> matches = new java.util.ArrayList<>();
        collectMatchingNodes(root, groupId, artifactId, matches);
        return matches.stream().max(java.util.Comparator.comparing(
                node -> node.coordinate().version(), new MavenVersionComparator())).orElse(null);
    }

    private static void collectMatchingNodes(DependencyTreeNode node, String groupId, String artifactId,
            List<DependencyTreeNode> matches) {
        if (groupId.equals(node.coordinate().groupId()) && artifactId.equals(node.coordinate().artifactId())) {
            matches.add(node);
        }
        node.children().forEach(child -> collectMatchingNodes(child, groupId, artifactId, matches));
    }

    /** Checks whether the currently resolved version already satisfies the fixed target. */
    private boolean meetsTarget(OccurrenceContext context, String targetVersion) {
        if (context == null || !context.present()
                || context.currentResolvedVersion() == null || context.currentResolvedVersion().isBlank()
                || targetVersion == null || targetVersion.isBlank()) {
            return false;
        }
        return new MavenVersionComparator().compare(context.currentResolvedVersion(), targetVersion) >= 0;
    }

    /** Checks whether the direct root's management originates in an imported BOM. */
    private boolean isImportedBomManagement(OccurrenceContext context, PlanningRun run) {
        VersionSource source = context == null ? null : context.directRootVersionSource();
        if (source == null || source.sourceCoordinates() == null) return false;
        Coordinate bom = coordinate(source.sourceCoordinates());
        return findBomImport(context, run, bom) != null;
    }

    /**
     * Resolves a management entry supplied by an imported BOM. A local BOM is
     * inspected as a Maven project; an external BOM can still be changed when
     * its import declaration is local to the selected repository.
     */
    private StrategyAttempt tryBomDependencyManagement(OccurrenceContext context,
            BaselineOccurrence baseline, PlanningRun run) {
        BomImport bomImport = findBomImport(context, run, context.directRootVersionSource() == null
                ? null : coordinate(context.directRootVersionSource().sourceCoordinates()));
        if (bomImport == null) return null;

        Coordinate bomCoordinates = coordinate(context.directRootVersionSource().sourceCoordinates());
        PlanningProject bomProject = run.state().projects().stream()
                .filter(PlanningProject::editable)
                .filter(project -> bomCoordinates.groupId().equals(project.effectivePom().groupId())
                        && bomCoordinates.artifactId().equals(project.effectivePom().artifactId()))
                .findFirst().orElse(null);
        if (bomProject != null) {
            VersionSource bomSource = resolveBomManagementSource(context, bomProject, run);
            if (bomSource != null && bomSource.resolved()) {
                StrategyAttempt attempt = strategyForBomSource(context, baseline, run, bomSource);
                if (attempt != null) return attempt;
            }
        }

        // The BOM itself is external. Only a local import declaration is
        // editable; an import inherited exclusively from an external parent
        // falls through to the occurrence-level CVE override.
        if (bomImport.importer() == null || !bomImport.importer().editable()) return null;
        String expression = bomImport.definition().version();
        String bomTargetVersion = resolveBomImportTargetVersion(bomImport, bomCoordinates, run);
        if (bomTargetVersion == null) return null;
        String property = simpleProperty(expression);
        if (property != null) {
            PlanningProject owner = propertyOwnerProject(bomImport.importer(), property, run);
            return owner == null ? null : new PropertyStrategyAttempt(owner.projectId(), property,
                    bomTargetVersion);
        }
        if (expression == null || expression.isBlank() || expression.contains("${")) return null;
        return new DependencyManagementStrategyAttempt(bomImport.importer().projectId(),
                bomCoordinates.groupId(), bomCoordinates.artifactId(), bomTargetVersion);
    }

    /**
     * Resolves the preferred version of an external BOM import. The target of
     * this attempt belongs to the BOM import, not to the vulnerable library
     * managed by that BOM. The vulnerable-library target remains the criterion
     * used later when validating the effective dependency tree.
     */
    private String resolveBomImportTargetVersion(BomImport bomImport, Coordinate bomCoordinates,
            PlanningRun run) {
        if (bomImport == null || bomCoordinates == null || bomCoordinates.isBlank()
                || bomImport.importer() == null || bomImport.definition() == null) {
            return null;
        }
        String expression = bomImport.definition().version();
        String currentVersion = expression == null ? null : expression.trim();
        String property = simpleProperty(expression);
        if (property != null) {
            EffectivePom.Property definition = bomImport.importer().effectivePom().properties().get(property);
            currentVersion = definition == null || definition.value() == null
                    ? null : definition.value().trim();
        }
        if (currentVersion == null || currentVersion.isBlank() || currentVersion.contains("${")) {
            return null;
        }
        List<VersionCacheDocument.VersionEntry> versions = run.request().versionCatalog().versions()
                .getOrDefault(bomCoordinates.key(), List.of());
        var recommendation = run.request().versionPolicy().recommendNormal(
                bomCoordinates.groupId(), bomCoordinates.artifactId(), currentVersion, versions);
        String targetVersion = recommendation.recommendedVersion();
        return targetVersion == null || targetVersion.isBlank()
                || MavenVersionComparator.compareVersions(targetVersion, currentVersion) <= 0
                ? null : targetVersion;
    }

    private VersionSource resolveBomManagementSource(OccurrenceContext context, PlanningProject bomProject,
            PlanningRun run) {
        Coordinate library = context.library();
        return dependencies.versionSources().resolve(
                new VulnerableLibrary(library.groupId(), library.artifactId(), context.currentResolvedVersion(),
                        List.of(), null, null, List.of()), bomProject, run.state().projects(),
                run.request().repository());
    }

    private StrategyAttempt strategyForBomSource(OccurrenceContext context, BaselineOccurrence baseline,
            PlanningRun run, VersionSource source) {
        String property = source.propertyName();
        if (property != null && !property.isBlank()) {
            PlanningProject owner = selectedProjectByPomPath(source.propertyPomPath(), run);
            return owner == null ? null : new PropertyStrategyAttempt(owner.projectId(), property,
                    baseline.targetVersion());
        }
        if (source.section() != VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                || source.sourcePomPath() == null) return null;
        PlanningProject owner = selectedProjectByPomPath(source.sourcePomPath(), run);
        return owner == null ? null : new DependencyManagementStrategyAttempt(owner.projectId(),
                context.library().groupId(), context.library().artifactId(), baseline.targetVersion());
    }

    private PlanningProject propertyOwnerProject(PlanningProject importer, String property, PlanningRun run) {
        EffectivePom.Property definition = importer.effectivePom().properties().get(property);
        if (definition == null || definition.location() == null || definition.location().artifact() == null) {
            return null;
        }
        Coordinate owner = coordinate(definition.location().artifact());
        return run.state().projects().stream()
                .filter(PlanningProject::editable)
                .filter(project -> owner.groupId().equals(project.effectivePom().groupId())
                        && owner.artifactId().equals(project.effectivePom().artifactId()))
                .findFirst().orElse(null);
    }

    private static String simpleProperty(String expression) {
        if (expression == null) return null;
        String value = expression.trim();
        if (value.startsWith("${") && value.endsWith("}") && value.indexOf("${", 2) < 0) {
            return value.substring(2, value.length() - 1).trim();
        }
        return null;
    }

    private BomImport findBomImport(OccurrenceContext context, PlanningRun run, Coordinate bom) {
        if (context == null || bom == null || bom.isBlank()) return null;
        PlanningProject project = run.projectFor(context.candidate().projectId());
        if (project == null) return null;
        EffectivePom effectivePom = run.effectivePomFor(project.projectId());
        if (effectivePom == null) return null;
        for (Path pom : sourcePomChain(effectivePom, project, run.request().repository())) {
            PomSourceModelReader.DependencyDefinition definition = dependencies.projectStates()
                    .findImportedBom(pom, bom.groupId(), bom.artifactId());
            if (definition != null) {
                return new BomImport(pom, definition, selectedProjectByPomPath(pom, run));
            }
        }
        return null;
    }

    /** Returns the current source POM followed by all readable parent POMs. */
    private List<Path> sourcePomChain(EffectivePom effectivePom, PlanningProject project,
            Path repository) {
        List<Path> paths = new java.util.ArrayList<>();
        addSourcePom(paths, project.pomPath());
        effectivePom.pomChain().forEach(source -> {
            if (source.pomPath() == null || source.pomPath().isBlank()) return;
            Path path = source.pomPath().startsWith("file:")
                    ? Path.of(java.net.URI.create(source.pomPath()))
                    : Path.of(source.pomPath());
            if (!path.isAbsolute()) path = repository.resolve(path);
            addSourcePom(paths, path);
        });
        return List.copyOf(paths);
    }

    private void addSourcePom(List<Path> paths, Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        if (dependencies.files().exists(normalized) && !paths.contains(normalized)) {
            paths.add(normalized);
        }
    }

    /** Strategy node: edit the directly declared dependency version. */
    private StrategyAttempt tryDirectDependency(OccurrenceContext context, BaselineOccurrence baseline,
            PlanningRun run) {
        if (context == null || !context.hasLiteralVersion()
                || context.directRootVersionSource() == null
                || !context.directRootVersionSource().editable()) {
            return null;
        }
        DependencyTreeNode root = context.directDependencyRoot();
        if (root == null) {
            return null;
        }
        String currentVersion = root.coordinate().version();
        if (currentVersion == null || currentVersion.isBlank()) {
            return null;
        }
        Coordinate rootCoordinate = new Coordinate(root.coordinate().groupId(), root.coordinate().artifactId());
        List<VersionCacheDocument.VersionEntry> versions = run.request().versionCatalog().versions()
                .getOrDefault(rootCoordinate.key(), List.of());
        var recommendation = run.request().versionPolicy().recommendNormal(
                rootCoordinate.groupId(), rootCoordinate.artifactId(), currentVersion, versions);
        String targetVersion = recommendation.recommendedVersion();
        if (targetVersion == null || targetVersion.isBlank()
                || MavenVersionComparator.compareVersions(targetVersion, currentVersion) <= 0) {
            return null;
        }
        // The editor details and source location will be resolved by the next stage;
        // this attempt already identifies the physical project and target version.
        return new DirectDependencyStrategyAttempt(context.candidate().projectId(), root,
                targetVersion);
    }

    /**
     * Provides the direct-dependency branch's fallback for a still-vulnerable
     * transitive library. The direct root and the vulnerable library must have
     * different GA coordinates; a directly declared vulnerable library remains
     * on the ordinary strategy path.
     */
    private StrategyAttempt tryCveOverrideForTransitiveDependency(OccurrenceContext context,
            BaselineOccurrence baseline, PlanningRun run) {
        if (context == null || context.library() == null || context.directRoot() == null
                || context.library().equals(context.directRoot())) {
            return null;
        }
        return tryCveOverride(context, baseline, run);
    }

    private static DependencyTreeNode directRoot(CurrentState state, String projectId, String rootId) {
        if (projectId == null || rootId == null) {
            return null;
        }
        return state.trees().stream()
                .filter(tree -> projectId.equals(tree.projectId()))
                .flatMap(tree -> tree.tree().root().children().stream())
                .filter(node -> rootId.equals(node.nodeId()))
                .findFirst().orElse(null);
    }

    /** Strategy node: edit the physical owner of a single version property. */
    private StrategyAttempt tryProperty(OccurrenceContext context, BaselineOccurrence baseline,
            PlanningRun run) {
        if (context == null || !context.hasPropertyVersion() || !context.propertyIsInsideRepository()) {
            return null;
        }
        if (baseline.targetVersion() == null || baseline.targetVersion().isBlank()) {
            return null;
        }
        String propertyName = context.propertyName();
        PlanningProject owner = propertyOwnerProject(context, run);
        if (propertyName == null || propertyName.isBlank() || owner == null || !owner.editable()) {
            return null;
        }
        return new PropertyStrategyAttempt(owner.projectId(), propertyName, baseline.targetVersion());
    }

    /** Finds the selected local POM that physically owns the effective property. */
    private PlanningProject propertyOwnerProject(OccurrenceContext context, PlanningRun run) {
        VersionSource source = context.directRootVersionSource();
        if (source == null || source.propertyPomPath() == null) return null;
        Path propertyPom = source.propertyPomPath().toAbsolutePath().normalize();
        return selectedProjectByPomPath(propertyPom, run);
    }

    /** Finds the selected local POM that declares the effective management entry. */
    private PlanningProject managementOwnerProject(OccurrenceContext context, PlanningRun run) {
        VersionSource source = context.directRootVersionSource();
        if (source == null || source.sourcePomPath() == null) return null;
        return selectedProjectByPomPath(source.sourcePomPath().toAbsolutePath().normalize(), run);
    }

    private PlanningProject selectedProjectByPomPath(Path pomPath, PlanningRun run) {
        if (pomPath == null) return null;
        Path normalized = pomPath.toAbsolutePath().normalize();
        return run.state().projects().stream()
                .filter(PlanningProject::editable)
                .filter(project -> project.pomPath().toAbsolutePath().normalize().equals(normalized))
                .findFirst()
                .orElse(null);
    }

    /** Strategy node: edit a local dependencyManagement entry. */
    private StrategyAttempt tryDependencyManagement(OccurrenceContext context,
            BaselineOccurrence baseline, PlanningRun run) {
        if (context == null || !context.hasNoVersion()
                || context.directRootVersionSource() == null
                || !context.directRootVersionSource().editable()) {
            return null;
        }
        if (baseline.targetVersion() == null || baseline.targetVersion().isBlank()) {
            return null;
        }
        Coordinate coordinate = context.directRoot();
        if (coordinate == null || coordinate.isBlank()) {
            return null;
        }
        EffectivePom.Dependency management = context.findDependencyManagement(coordinate);
        PlanningProject owner = managementOwnerProject(context, run);
        if (owner == null) {
            return null;
        }
        // A management entry controlled by a property is handled by tryProperty.
        // This strategy is reserved for a literal management version.
        if (management == null || management.versionProperty() != null
                || management.version() == null || management.version().isBlank()) {
            return null;
        }
        return new DependencyManagementStrategyAttempt(owner.projectId(),
                coordinate.groupId(), coordinate.artifactId(), baseline.targetVersion());
    }

    /** Strategy node: try the available parent or BOM upgrade. */
    private StrategyAttempt tryUpgradeParent(OccurrenceContext context, BaselineOccurrence baseline,
            PlanningRun run) {
        // This branch is available only when the direct root is controlled by
        // a source outside the selected repository projects.
        if (context == null || context.directRootVersionSource() == null
                || context.directRootVersionSource().editable()) {
            return null;
        }

        // The effective POM is used for the occurrence project; it supplies
        // the direct parent declaration when the repository boundary is the
        // occurrence project itself.
        EffectivePom effectivePom = run.effectivePomFor(context.candidate().projectId());
        if (effectivePom == null) {
            return null;
        }

        // The source coordinates identify the origin of the inherited
        // management, not necessarily the parent that must be upgraded.
        String sourceCoordinates = context.directRootVersionSource().sourceCoordinates();
        PlanningProject project = run.projectFor(context.candidate().projectId());
        if (project == null) return null;

        // Resolve the source parent chain without generating another
        // effective POM. The chain is also used to detect local BOM imports.
        List<Path> parentChain = dependencies.projectStates().parentChain(
                project.pomPath(), run.request().repository());
        List<Path> sourceChain = new java.util.ArrayList<>();
        sourceChain.add(project.pomPath());
        sourceChain.addAll(parentChain);

        // A management entry supplied by an imported BOM must use the BOM
        // branch. It must not be mistaken for an upgrade of a parent POM.
        Coordinate source = coordinate(sourceCoordinates);
        if (source != null && sourceChain.stream()
                .filter(pom -> selectedProjectByPomPath(pom, run) != null)
                .anyMatch(pom -> dependencies.projectStates()
                        .findImportedBom(pom, source.groupId(), source.artifactId()) != null)) {
            // A local BOM import has its own strategy path and must not be
            // treated as an inherited parent-management update.
            return null;
        }

        // The parent to upgrade is the first external parent after the last
        // selected local project, not necessarily the POM containing the
        // inherited management entry.
        Path boundaryProject = project.pomPath();
        Path externalParent = null;
        for (Path parent : parentChain) {
            // Keep walking through selected local projects so that the edit
            // is made in the last local POM before the external boundary.
            if (selectedProjectByPomPath(parent, run) != null) {
                boundaryProject = parent;
                continue;
            }
            // The first non-selected parent is the parent whose version is
            // declared at the repository boundary and can be recommended.
            externalParent = parent;
            break;
        }
        if (externalParent == null) return null;

        // For the occurrence project the effective POM has the direct parent;
        // for a deeper local boundary read that declaration from its source
        // POM without creating an effective POM.
        EffectivePom.Dependency candidate = boundaryProject.equals(project.pomPath())
                ? effectivePom.parent() : sourceParentDependency(boundaryProject);
        if (candidate == null || candidate.version() == null || candidate.version().isBlank()) {
            return null;
        }

        // Use the normal version policy for the parent itself. The resulting
        // attempt is validated later against the vulnerable library target.
        String coordinate = candidate.key();
        List<VersionCacheDocument.VersionEntry> versions = run.request().versionCatalog().versions()
                .getOrDefault(coordinate, List.of());
        var recommendation = run.request().versionPolicy().recommendNormal(candidate.groupId(),
                candidate.artifactId(), candidate.version(), versions);
        if (recommendation.recommendedVersion() != null
                && !recommendation.recommendedVersion().isBlank()) {
            PlanningProject editProject = selectedProjectByPomPath(boundaryProject, run);
            if (editProject == null) return null;
            return new UpgradeParentStrategyAttempt(editProject.projectId(),
                    candidate.groupId(), candidate.artifactId(), candidate.version(),
                    recommendation.recommendedVersion(), "PARENT");
        }
        return null;
    }

    /** Reads the parent declaration of the local project at the repository boundary. */
    private EffectivePom.Dependency sourceParentDependency(Path projectPom) {
        PomSourceModelReader.Model model = dependencies.projectStates().sourceModel(projectPom);
        if (model == null || model.parentGroupId() == null || model.parentArtifactId() == null) return null;
        return new EffectivePom.Dependency(model.parentGroupId(), model.parentArtifactId(),
                model.parentVersion(), null, null, null, null);
    }

    /** Strategy node: add or update a property at the repository boundary. */
    private StrategyAttempt tryParentPropertyOverride(OccurrenceContext context,
            BaselineOccurrence baseline, PlanningRun run) {
        if (context == null || !context.hasPropertyVersion() || context.propertyIsInsideRepository()) {
            return null;
        }
        if (baseline.targetVersion() == null || baseline.targetVersion().isBlank()) {
            return null;
        }
        // Use the source already resolved for the direct dependency root. Re-resolving
        // the vulnerable library here can select a different effective declaration,
        // especially when the root has no version and receives it from management.
        VersionSource source = context.directRootVersionSource();
        if (source == null || source.propertyName() == null || source.propertyName().isBlank()) {
            return null;
        }
        Path propertyPom = source.propertyPomPath();
        Path repository = run.request().repository();
        if (propertyPom != null && propertyPom.startsWith(repository)) {
            return null;
        }

        PlanningProject target = overrideTargetProject(context, source, run);
        if (target == null || !target.editable()) {
            return null;
        }
        return new ParentPropertyOverrideStrategyAttempt(target.projectId(), source.propertyName(),
                context.currentResolvedVersion(), baseline.targetVersion());
    }

    /**
     * Selects the editable local project that will receive an override for a
     * property owned outside the repository. PROJECT keeps the override in the
     * analyzed project; parent-based strategies place it at the local boundary
     * immediately before the external source when that boundary is known.
     */
    private PlanningProject overrideTargetProject(OccurrenceContext context, VersionSource source,
            PlanningRun run) {
        // The analyzed project is the default target for a local override.
        PlanningProject analyzed = run.projectFor(context.candidate().projectId());
        if (analyzed == null) {
            // Without the analyzed project there is no valid local POM to edit.
            return null;
        }
        ParentPropertyOverrideStrategy strategy = run.request().parentOverrideStrategy();
        if (strategy == null || strategy == ParentPropertyOverrideStrategy.PROJECT) {
            // PROJECT deliberately keeps the override next to the occurrence.
            return analyzed;
        }
        String sourceCoordinates = source.sourceCoordinates();
        EffectivePom.VersionLocation propertyLocation = context.propertyDefinitionLocation();
        if (context.hasPropertyVersion() && propertyLocation != null
                && propertyLocation.artifact() != null && !propertyLocation.artifact().isBlank()) {
            sourceCoordinates = propertyLocation.artifact();
        }
        Coordinate sourceCoordinate = Coordinate.parse(sourceCoordinates);
        if (sourceCoordinate.isBlank()) {
            // A parent-based override requires a resolvable external source.
            return null;
        }
        // Build the repository-wide parent/BOM graph to locate the external boundary.
        ParentsTree tree = ParentsTree.build(run.state().projects(), run.request().repository(),
                dependencies.versionRequirements().sourceReader(), dependencies.files());
        // The boundary's local node is the last editable project before the external source.
        Coordinate analyzedCoordinate = Coordinate.parse(analyzed.projectId());
        if (analyzedCoordinate.isBlank()) return null;
        ParentsTree.Boundary boundary = tree.boundary(analyzedCoordinate.key(), sourceCoordinate.key());
        if (boundary == null) return null;
        // Resolve the graph node back to the actual project model used by the transaction.
        return run.state().projects().stream()
                .filter(project -> Coordinate.parse(project.projectId()).key()
                        .equals(boundary.localProject().id()))
                .findFirst()
                .orElse(null);
    }

    /** Strategy node: create the final local CVE override fallback. */
    private StrategyAttempt tryCveOverride(OccurrenceContext context, BaselineOccurrence baseline,
            PlanningRun run) {
        String targetVersion = baseline.cveOverrideTargetVersion();
        if (targetVersion == null || targetVersion.isBlank()
                || context == null || !context.present()) {
            return null;
        }
        Coordinate coordinate = coordinate(context.candidate().libraryKey());
        if (coordinate.isBlank()) {
            return null;
        }
        PlanningProject project = run.projectFor(context.candidate().projectId());
        if (project == null || !project.editable()) {
            return null;
        }
        if (context.currentResolvedVersion() != null
                && MavenVersionComparator.compareVersions(context.currentResolvedVersion(), targetVersion) >= 0) {
            return null;
        }
        return new CveOverrideStrategyAttempt(project.projectId(), coordinate.groupId(), coordinate.artifactId(),
                context.currentResolvedVersion(), targetVersion);
    }

    /** Applies one attempt, invalidates the affected graph, reloads it and validates its effect. */
    private AttemptResult applyAndValidateStrategy(PlanningRun run, OccurrenceContext context,
            BaselineOccurrence baseline, StrategyAttempt attempt) {
        try {
            PlanItem planItem = applyAttempt(run, context, attempt);
            if (planItem == null) return rejectAttemptAndFallback(run, attempt);
            invalidateAffectedState(run, attempt);
            CurrentState state = reloadInvalidatedState(run, context, attempt);
            AttemptStatus status = validateAttempt(context, baseline, state);
            return status == AttemptStatus.FAILED
                    ? rejectAttemptAndFallback(run, attempt)
                    : acceptAttempt(run, attempt, state, status, planItem);
        } catch (RuntimeException failure) {
            try {
                rejectAttemptIfPossible(run, attempt);
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
                throw failure;
            }
            return new AttemptResult(AttemptStatus.FAILED, run.state(), List.of(), List.of(), null);
        }
    }

    /**
     * Keeps a technically valid partial change and refreshes the occurrence
     * before selecting the next complementary strategy. A partial result is
     * never rolled back merely because it did not reach the target by itself.
     */
    private OccurrenceContext continueAfterPartialAttempt(PlanningRun run,
            BaselineOccurrence baseline) {
        OccurrenceContext refreshed = reconcileCurrentOccurrence(run, baseline);
        if (refreshed == null || !refreshed.present()
                || meetsTarget(refreshed, baseline.targetVersion())) {
            return null;
        }
        return refreshed;
    }

    /**
     * Applies the strategy through the POM editor inside the shared transaction.
     *
     * <p>The transaction keeps the {@code .scafix-tmp} snapshot alive after this
     * method returns. It is therefore possible to validate the physical change
     * before either accepting or rejecting it.</p>
     *
     * @return a deployed plan item, or {@code null} when the editor produced no
     *         change
     */
    private PlanItem applyAttempt(PlanningRun run, OccurrenceContext context, StrategyAttempt attempt) {
        PlanningProject project = run.projectFor(attempt.projectId());
        if (project == null || !project.editable()) {
            throw new IllegalStateException("Strategy target project is not editable: " + attempt.projectId());
        }
        Path pom = project.pomPath();
        run.transaction().snapshot(pom);
        PomEditRequest request = attempt.toPomEditRequest(pom, project.effectivePom(),
                run.transaction().expectedHash(pom));
        PomChange change = dependencies.pomEditor().prepare(request);
        if (!change.changed()) {
            return null;
        }
        dependencies.files().writeAtomically(pom, change.changedContent().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        run.transaction().markWritten(pom);
        return deployedPlanItem(run, project, context, attempt);
    }

    /** Builds the physical change description while its temporary snapshot is still available. */
    private PlanItem deployedPlanItem(PlanningRun run, PlanningProject project,
            OccurrenceContext context, StrategyAttempt attempt) {
        EffectivePom effectivePom = project.effectivePom();
        StrategyAttemptDescription descriptor = attempt.describe(effectivePom);
        Map<String, String> details = new LinkedHashMap<>(descriptor.details());
        details.put("changeKey", attempt.changeKey());
        details.put("scafixTmp", PlanningSourceTransaction.temp(project.pomPath()).toString());
        if (descriptor.propertyName() != null) {
            details.put("propertyName", descriptor.propertyName());
        }
        List<String> targetElements = targetElements(descriptor.strategy(), descriptor.propertyName());
        if (!targetElements.isEmpty()) {
            details.put("targetElements", String.join(",", targetElements));
        }
        String identity = project.pomPath() + "|" + descriptor.groupId() + ":"
                + descriptor.artifactId() + "|" + descriptor.strategy() + "|" + attempt.targetVersion();
        String pomPath = run.request().repository().relativize(project.pomPath()).toString().replace('\\', '/');
        Coordinate affectedLibrary = context.candidate().library();
        return new PlanItem(shortHash(identity),
                new PlanProject(effectivePom.groupId(), effectivePom.artifactId(), effectivePom.version(), pomPath),
                new PlanArtifact(affectedLibrary.groupId(), affectedLibrary.artifactId()), descriptor.currentVersion(),
                attempt.targetVersion(), descriptor.strategy().name(), finding(run, context),
                run.transaction().originalHash(project.pomPath()), run.request().commitSha(), "PLANNED",
                List.of(), List.of(), details, null);
    }

    /** Keeps the vulnerability identity that caused this occurrence in the plan item. */
    private PlanFinding finding(PlanningRun run, OccurrenceContext context) {
        if (run.request().report() == null || context == null || context.candidate() == null) return null;
        String libraryKey = context.candidate().libraryKey();
        String identifier = run.request().report().vulnerableLibraries().stream()
                .filter(library -> (library.groupId() + ":" + library.artifactId() + ":" + library.version())
                        .equals(libraryKey))
                .flatMap(library -> library.cve().stream())
                .findFirst()
                .orElse(null);
        if (identifier == null) return null;
        return new PlanFinding(identifier, "CANONICAL_REPORT", context.candidate().baselinePathId());
    }

    private static String shortHash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to hash deployed plan item identity", exception);
        }
    }

    /** Invalidates the changed project and all reverse parent/BOM/dependency dependents. */
    private void invalidateAffectedState(PlanningRun run, StrategyAttempt attempt) {
        PlanningProject project = run.projectFor(attempt.projectId());
        if (project == null) {
            throw new IllegalStateException("Cannot invalidate unknown strategy target project: "
                    + attempt.projectId());
        }
        // EffectivePomProvider propagates invalidation through its registered reverse graph.
        dependencies.projectStates().invalidate(project.pomPath());
        // Source declarations and property ownership may have changed together with the POM.
        dependencies.versionSources().clearSourceCache();
        dependencies.versionRequirements().invalidate();
    }

    /** Reloads only projects required to validate the current attempt. */
    private CurrentState reloadInvalidatedState(PlanningRun run, OccurrenceContext context,
            StrategyAttempt attempt) {
        java.util.Set<String> projectIds = new java.util.LinkedHashSet<>();
        projectIds.add(attempt.projectId());
        projectIds.add(context.candidate().projectId());
        return reloadProjects(run, projectIds).state();
    }

    /**
     * Reads selected projects through the provider and keeps all other models in
     * the current state. The provider decides whether each selected model can be
     * served from cache or must be regenerated.
     */
    private PlanningRun reloadProjects(PlanningRun run, java.util.Set<String> projectIds) {
        List<PlanningProject> selected = run.state().projects().stream()
                .filter(project -> projectIds.contains(project.projectId()))
                .toList();
        if (selected.isEmpty()) return run;
        List<ProjectState> loaded = dependencies.projectStates().getAll(stateRequests(run.request(), selected));
        if (loaded.size() != selected.size()) {
            throw new IllegalStateException("Effective-POM provider returned an unexpected number of selected projects: "
                    + loaded.size() + " instead of " + selected.size());
        }
        java.util.Map<String, EffectivePom> refreshed = new LinkedHashMap<>();
        for (int index = 0; index < selected.size(); index++) {
            refreshed.put(selected.get(index).projectId(), loaded.get(index).effectivePom());
        }
        Map<String, ProjectTree> refreshedTrees = new LinkedHashMap<>();
        loaded.forEach(state -> refreshedTrees.put(state.projectId(),
                new ProjectTree(state.projectId(), state.pomFile(), state.dependencyTree())));
        List<PlanningProject> projects = run.state().projects().stream()
                .map(project -> refreshed.containsKey(project.projectId())
                        ? new PlanningProject(project.projectId(), project.pomPath(),
                                refreshed.get(project.projectId()), project.editable())
                        : project)
                .toList();
        List<ProjectTree> trees = run.state().trees().stream()
                .map(tree -> refreshedTrees.getOrDefault(tree.projectId(), tree)).toList();
        return run.withState(new CurrentState(projects, trees));
    }

    /** Classifies the actual resolved version after an attempt. */
    private AttemptStatus validateAttempt(OccurrenceContext context, BaselineOccurrence baseline,
            CurrentState state) {
        String targetVersion = baseline.targetVersion();
        if (targetVersion == null || targetVersion.isBlank()) {
            return AttemptStatus.FAILED;
        }
        String currentVersion = currentResolvedVersion(state, context);
        // A dependency removed by the accepted change no longer represents an occurrence.
        if (currentVersion == null || currentVersion.isBlank()) {
            return AttemptStatus.RESOLVED;
        }
        return MavenVersionComparator.compareVersions(currentVersion, targetVersion) >= 0
                ? AttemptStatus.RESOLVED : AttemptStatus.PARTIAL;
    }

    private String currentResolvedVersion(CurrentState state, OccurrenceContext context) {
        Coordinate coordinate = coordinate(context.candidate().libraryKey());
        DirectRootIdentity rootIdentity = DirectRootIdentity.from(context.directDependencyRoot());
        DependencyTreeNode root = state.trees().stream()
                .filter(tree -> context.candidate().projectId().equals(tree.projectId()))
                .flatMap(tree -> tree.tree().root().children().stream())
                .filter(node -> rootIdentity != null && rootIdentity.matches(node))
                .findFirst()
                .orElse(null);
        DependencyTreeNode selected = root == null ? null
                : findHighestVersion(root, coordinate.groupId(), coordinate.artifactId());
        return selected == null ? null : selected.coordinate().version();
    }

    /** Keeps a resolved or partially successful edit and removes its .scafix-tmp snapshot. */
    private AttemptResult acceptAttempt(PlanningRun run, StrategyAttempt attempt, CurrentState state,
            AttemptStatus status, PlanItem planItem) {
        PlanningProject project = run.projectFor(attempt.projectId());
        if (project == null) {
            throw new IllegalStateException("Cannot accept strategy for unknown project: " + attempt.projectId());
        }
        run.transaction().accept(project.pomPath());
        return new AttemptResult(status, state, List.of(), List.of(), planItem);
    }

    /** Restores only the failed attempt, leaving earlier accepted changes in place. */
    private AttemptResult rejectAttemptAndFallback(PlanningRun run, StrategyAttempt attempt) {
        PlanningProject project = run.projectFor(attempt.projectId());
        if (project == null) {
            throw new IllegalStateException("Cannot reject strategy for unknown project: " + attempt.projectId());
        }
        run.transaction().reject(project.pomPath());
        return new AttemptResult(AttemptStatus.FAILED, run.state(), List.of(), List.of(), null);
    }

    private void rejectAttemptIfPossible(PlanningRun run, StrategyAttempt attempt) {
        PlanningProject project = run.projectFor(attempt.projectId());
        if (project == null) return;
        run.transaction().reject(project.pomPath());
    }

    /** Adds one PlanItem after its physical change passed technical validation. */
    private PlanningRun registerAcceptedPlanItem(PlanningRun run, PlanItem planItem) {
        if (planItem == null || run.planItems().stream()
                .anyMatch(item -> item.itemId().equals(planItem.itemId()))) {
            return run;
        }
        List<PlanItem> planItems = new java.util.ArrayList<>(run.planItems());
        planItems.add(planItem);
        return new PlanningRun(run.request(), run.transaction(), run.state(), run.baseline(),
                List.copyOf(planItems), run.warnings(), run.errors());
    }

    private static List<String> targetElements(PlanningStrategy strategy, String propertyName) {
        return switch (strategy) {
            case DIRECT_DEPENDENCY -> List.of("/project/dependencies/dependency/version");
            case DEPENDENCY_MANAGEMENT -> List.of("/project/dependencyManagement/dependencies/dependency/version");
            case PROPERTY, PARENT_PROPERTY_OVERRIDE -> List.of("/project/properties/" + propertyName);
            case CVE_OVERRIDE -> List.of("/project/dependencyManagement/dependencies/dependency",
                    "/project/properties/cve-override");
            case UPGRADE_PARENT, UPGRADE_EXT_PARENT -> List.of("/project/parent/version");
            default -> List.of();
        };
    }

    /** Commits applied source changes or restores the initial source state. */
    private void completeTransaction(PlanningRun run, boolean successful) {
        if (!successful || !run.request().apply()) {
            rollbackTransaction(run.transaction());
            return;
        }
        if (run.transaction().state() == PlanningSourceTransaction.State.OPEN) {
            run.transaction().commit();
        }
    }

    /** Rolls back the complete transaction after a critical planning failure. */
    private void rollbackTransaction(PlanningSourceTransaction transaction) {
        if (transaction == null || transaction.state() != PlanningSourceTransaction.State.OPEN) {
            return;
        }
        transaction.rollback();
    }

    /** All external ports and domain services required by the future service. */
    public record Dependencies(
            FileSystemPort files, MavenPort maven, EffectivePomProvider effectivePoms,
            MavenProjectStateProvider projectStates,
            PomEditor pomEditor, VersionRecommendationService versionRecommendations,
            VersionSourceResolver versionSources, PlanningVersionRequirements versionRequirements,
            PlanningStrategyResolver strategies) {
        public Dependencies {
            Objects.requireNonNull(files, "files must not be null");
            Objects.requireNonNull(maven, "maven must not be null");
            Objects.requireNonNull(effectivePoms, "effectivePoms must not be null");
            Objects.requireNonNull(projectStates, "projectStates must not be null");
            Objects.requireNonNull(pomEditor, "pomEditor must not be null");
            Objects.requireNonNull(versionRecommendations, "versionRecommendations must not be null");
            Objects.requireNonNull(versionSources, "versionSources must not be null");
            Objects.requireNonNull(versionRequirements, "versionRequirements must not be null");
            Objects.requireNonNull(strategies, "strategies must not be null");
        }

        public static Dependencies defaults(FileSystemPort files, MavenPort maven) {
            EffectivePomProvider effectivePoms = new EffectivePomProvider(files, maven);
            MavenProjectStateProvider projectStates = new MavenProjectStateProvider(effectivePoms, files, maven);
            return new Dependencies(files, maven, effectivePoms,
                    projectStates,
                    new PomEditor(files), new VersionRecommendationService(),
                    new VersionSourceResolver(files, projectStates), new PlanningVersionRequirements(files),
                    new PlanningStrategyResolver());
        }
    }

    /** Immutable inputs shared by all stages of one planning run. */
    public record Request(
            CanonicalScanReport report, CorrelationResult correlation, List<PlanningProject> projects,
            List<ProjectTree> trees, PlanningVersionCatalog versionCatalog, Path repository,
            Path cacheRoot,
            PipelineVersionPolicy versionPolicy, String commitSha,
            ParentPropertyOverrideStrategy parentOverrideStrategy, boolean apply) {
        public Request {
            projects = List.copyOf(Objects.requireNonNullElse(projects, List.of()));
            trees = List.copyOf(Objects.requireNonNullElse(trees, List.of()));
            Objects.requireNonNull(versionCatalog, "versionCatalog must not be null");
            repository = Objects.requireNonNull(repository, "repository must not be null")
                    .toAbsolutePath().normalize();
            cacheRoot = Objects.requireNonNull(cacheRoot, "cacheRoot must not be null")
                    .toAbsolutePath().normalize();
            Objects.requireNonNull(versionPolicy, "versionPolicy must not be null");
        }
    }

    public record Result(List<PlanItem> items, List<PlanIssue> warnings, List<PlanIssue> errors) {
        public Result {
            items = List.copyOf(Objects.requireNonNullElse(items, List.of()));
            warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
            errors = List.copyOf(Objects.requireNonNullElse(errors, List.of()));
        }
    }

    private record PlanningRun(Request request, PlanningSourceTransaction transaction,
            CurrentState state, BaselineOccurrenceIndex baseline,
            List<PlanItem> planItems, List<PlanIssue> warnings,
            List<PlanIssue> errors) {
        EffectivePom effectivePomFor(String projectId) {
            PlanningProject project = projectFor(projectId);
            return project == null ? null : project.effectivePom();
        }

        PlanningProject projectFor(String projectId) {
            return state.projectFor(projectId);
        }

        PlanningRun withState(CurrentState value) {
            return new PlanningRun(request, transaction, value, baseline, planItems, warnings, errors);
        }
        PlanningRun withBaseline(BaselineOccurrenceIndex value) {
            return new PlanningRun(request, transaction, state, value, planItems, warnings, errors);
        }
    }

    private record CurrentState(List<PlanningProject> projects, List<ProjectTree> trees) {
        PlanningProject projectFor(String projectId) {
            return projects.stream()
                    .filter(project -> projectId.equals(project.projectId()))
                    .findFirst()
                    .orElse(null);
        }
    }
    private record BaselineOccurrenceIndex(List<BaselineOccurrence> entries) { }
    private record BaselineOccurrence(OccurrenceCandidate candidate, String baselineResolvedVersion,
            String targetVersion, String cveOverrideTargetVersion,
            DirectRootIdentity directRootIdentity) {

    }
    private record DirectRootIdentity(String groupId, String artifactId, String type, String classifier) {
        static DirectRootIdentity from(DependencyTreeNode node) {
            if (node == null || node.coordinate() == null) return null;
            return new DirectRootIdentity(node.coordinate().groupId(), node.coordinate().artifactId(),
                    node.coordinate().type(), node.coordinate().classifier());
        }

        boolean matches(DependencyTreeNode node) {
            return node != null && node.coordinate() != null
                    && Objects.equals(groupId, node.coordinate().groupId())
                    && Objects.equals(artifactId, node.coordinate().artifactId());
        }
    }
    private record BomImport(Path importerPom, PomSourceModelReader.DependencyDefinition definition,
            PlanningProject importer) { }
    private record OccurrenceCandidate(String projectId, String libraryKey, String reportedVersion,
            String resolvedVersion, String directRootId, String baselinePathId,
            Coordinate library, Coordinate directRoot) {
        private OccurrenceCandidate {
            Objects.requireNonNull(library, "library must not be null");
            Objects.requireNonNull(directRoot, "directRoot must not be null");
        }
    }
    private record OccurrenceContext(OccurrenceCandidate candidate, String reportedVersion,
            String baselineResolvedVersion, String currentResolvedVersion, String targetVersion,
            DependencyTreeNode directDependencyRoot, boolean present, EffectivePom effectivePom,
            Set<String> repositoryProjectCoordinates, Path sourcePomPath,
            VersionSourceResolver versionSourceResolver, MavenProjectStateProvider projectStates,
            VersionSource directRootVersionSource) {

        /**
         * Applies strategies one at a time against the cumulative transaction.
         * The next branch is selected only after the previous attempt has been
         * technically validated and the occurrence has been reconciled again.
         */
        PlanningRun applyStrategies(TransactionalPlanningService service, PlanningRun initialRun,
                BaselineOccurrence baseline) {
            Set<String> attemptedChanges = new java.util.LinkedHashSet<>();
            PlanningRun currentRun = initialRun;
            OccurrenceContext currentContext = this;
            StrategyAttempt previousAcceptedAttempt = null;
            while (true) {
                StrategyAttempt attempt = currentContext.nextStrategy(service, currentRun, baseline,
                        attemptedChanges, previousAcceptedAttempt);
                if (attempt == null) return currentRun;

                AttemptResult result = service.applyAndValidateStrategy(currentRun, currentContext, baseline, attempt);
                if (result.status() == AttemptStatus.FAILED) {
                    currentRun = currentRun.withState(result.state());
                    continue;
                }

                currentRun = service.registerAcceptedPlanItem(currentRun.withState(result.state()),
                        result.planItem());
                if (result.status() == AttemptStatus.RESOLVED) return currentRun;
                currentContext = service.continueAfterPartialAttempt(currentRun, baseline);
                if (currentContext == null) return currentRun;
                previousAcceptedAttempt = attempt;
            }
        }

        /** Selects only the next not-yet-attempted strategy for this context. */
        private StrategyAttempt nextStrategy(TransactionalPlanningService service, PlanningRun run,
                BaselineOccurrence baseline, Set<String> attemptedChanges,
                StrategyAttempt previousAcceptedAttempt) {
            VersionSource source = versionSource(service, run);
            if (service.isImportedBomManagement(this, run)) {
                StrategyAttempt bomAttempt = service.tryBomDependencyManagement(this, baseline, run);
                if (isNew(bomAttempt, attemptedChanges)) return bomAttempt;
            }
            if (previousAcceptedAttempt instanceof DirectDependencyStrategyAttempt
                    || previousAcceptedAttempt instanceof PropertyStrategyAttempt) {
                StrategyAttempt transitiveFallback = service.tryCveOverrideForTransitiveDependency(
                        this, baseline, run);
                if (isNew(transitiveFallback, attemptedChanges)) return transitiveFallback;
            }
            StrategyAttempt attempt = service.tryDirectDependency(this, baseline, run);
            if (isNew(attempt, attemptedChanges)) return attempt;
            attempt = service.tryProperty(this, baseline, run);
            if (isNew(attempt, attemptedChanges)) return attempt;
            attempt = tryWithNoVersion(service, baseline, run);
            if (isNew(attempt, attemptedChanges)) return attempt;
            attempt = tryExternalParentDependencyManagement(service, baseline, run);
            if (isNew(attempt, attemptedChanges)) return attempt;
            boolean importedBomManagement = hasNoVersion() && source != null
                    && isImportedBomSource(service, source, run);
            if (!importedBomManagement) {
                attempt = service.tryUpgradeParent(this, baseline, run);
                if (isNew(attempt, attemptedChanges)) return attempt;
            }
            if (!isImportedBomSource(service, source, run)) {
                attempt = service.tryParentPropertyOverride(this, baseline, run);
                if (isNew(attempt, attemptedChanges)) return attempt;
            }
            attempt = service.tryCveOverride(this, baseline, run);
            return isNew(attempt, attemptedChanges) ? attempt : null;
        }

        /** Resolves the management branch for a direct dependency without a version. */
        private StrategyAttempt tryWithNoVersion(TransactionalPlanningService service,
                BaselineOccurrence baseline, PlanningRun run) {
            if (!hasNoVersion()) return null;
            return service.tryDependencyManagement(this, baseline, run);
        }

        /**
         * Starts the external-parent management branch. Literal management has
         * no property fallback; property-backed management continues through
         * the common property branch after the parent attempt.
         */
        private StrategyAttempt tryExternalParentDependencyManagement(
                TransactionalPlanningService service, BaselineOccurrence baseline, PlanningRun run) {
            if (!hasNoVersion() || directRootVersionSource == null
                    || directRootVersionSource.editable()) {
                return null;
            }
            VersionSource source = versionSource(service, run);
            if (isImportedBomSource(service, source, run)) {
                return null;
            }
            return service.tryUpgradeParent(this, baseline, run);
        }

        private static boolean isNew(StrategyAttempt attempt, Set<String> attemptedChanges) {
            return attempt != null && attemptedChanges.add(attempt.changeKey());
        }

        OccurrenceContext withDirectRootVersionSource(VersionSource source) {
            return new OccurrenceContext(candidate, reportedVersion, baselineResolvedVersion,
                    currentResolvedVersion, targetVersion, directDependencyRoot, present, effectivePom,
                    repositoryProjectCoordinates, sourcePomPath, versionSourceResolver, projectStates, source);
        }

        boolean hasLiteralVersion() {
            return directRootVersionSource != null && directRootVersionSource.resolved()
                    && directRootVersionSource.propertyName() == null
                    && directRootVersionSource.section() == VersionSource.SourceSection.DEPENDENCIES;
        }

        boolean hasPropertyVersion() {
            return directRootVersionSource != null && directRootVersionSource.resolved()
                    && directRootVersionSource.propertyName() != null;
        }

        boolean hasNoVersion() {
            return directRootVersionSource != null && directRootVersionSource.resolved()
                    && directRootVersionSource.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
        }

        String propertyName() {
            return directRootVersionSource == null ? null : directRootVersionSource.propertyName();
        }

        EffectivePom.VersionLocation propertyDefinitionLocation() {
            EffectivePom.Property definition = propertyDefinition();
            return definition == null ? null : definition.location();
        }

        EffectivePom.Property propertyDefinition() {
            return effectivePom == null || propertyName() == null
                    ? null : effectivePom.properties().get(propertyName());
        }

        boolean propertyIsInsideRepository() {
            EffectivePom.VersionLocation location = propertyDefinitionLocation();
            if (location == null || location.artifact() == null) return false;
            Coordinate owner = coordinate(location.artifact());
            return repositoryProjectCoordinates.contains(owner.key());
        }

        EffectivePom.Dependency findDependencyManagement(Coordinate coordinate) {
            return effectivePom == null || coordinate == null ? null
                    : effectivePom.findDependencyManagement(coordinate.groupId(), coordinate.artifactId());
        }

        PomSourceModelReader.DependencyDefinition findImportedBom(Coordinate coordinate) {
            if (coordinate == null || sourcePomPath == null || projectStates == null) return null;
            return projectStates.findImportedBom(sourcePomPath, coordinate.groupId(), coordinate.artifactId());
        }

        /**
         * Resolves the physical version source for this occurrence in the
         * current planning state. The result is used only to choose the next
         * strategy branch; it is not a second occurrence model.
         */
        VersionSource versionSource(TransactionalPlanningService service, PlanningRun run) {
            PlanningProject project = run.projectFor(candidate.projectId());
            if (project == null) return null;
            Coordinate coordinate = coordinate(candidate.libraryKey());
            return service.dependencies.versionSources().resolve(
                    new VulnerableLibrary(coordinate.groupId(), coordinate.artifactId(), currentResolvedVersion,
                            List.of(), null, null, List.of()), project, run.state().projects(),
                    run.request().repository());
        }

        /**
         * Returns the coordinates of the POM supplying the direct root version,
         * or {@code null} when the source cannot be resolved.
         */
        String versionSourceCoordinates(TransactionalPlanningService service, PlanningRun run) {
            VersionSource source = versionSource(service, run);
            return source == null ? null : source.sourceCoordinates();
        }

        /**
         * Determines whether the resolved source is an explicitly imported BOM.
         * A parent match has precedence because effective-POM exposes the full
         * parent chain but does not expose BOM imports as inherited parents.
         */
        boolean isImportedBomSource(TransactionalPlanningService service, VersionSource source,
                PlanningRun run) {
            if (source == null || source.sourceCoordinates() == null) return false;
            PlanningProject project = run.projectFor(candidate.projectId());
            if (project == null) return false;
            Coordinate coordinates = coordinate(source.sourceCoordinates());
            EffectivePom currentPom = run.effectivePomFor(candidate.projectId());
            if (currentPom == null || coordinates.isBlank()) return false;
            String currentCoordinates = currentPom.groupId() + ":" + currentPom.artifactId();
            if (currentCoordinates.equals(source.sourceCoordinates())) return false;
            boolean parentSource = currentPom.pomChain().stream()
                    .anyMatch(parent -> coordinates.groupId().equals(parent.groupId())
                            && coordinates.artifactId().equals(parent.artifactId()));
            if (parentSource) return false;
            return service.sourcePomChain(currentPom, project, run.request().repository()).stream()
                    .anyMatch(pom -> service.dependencies.projectStates().findImportedBom(
                            pom, coordinates.groupId(), coordinates.artifactId()) != null);
        }

        Coordinate library() { return candidate.library(); }
        Coordinate directRoot() { return candidate.directRoot(); }
    }
    private enum AttemptStatus { RESOLVED, PARTIAL, FAILED }
    private record AttemptResult(AttemptStatus status, CurrentState state,
            List<PlanIssue> warnings, List<PlanIssue> errors, PlanItem planItem) { }
}
