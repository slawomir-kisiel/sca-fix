package pl.sca.fix.core.plan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
import java.util.function.Predicate;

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
    private static final Logger LOG = LoggerFactory.getLogger(TransactionalPlanningService.class);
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
            for (BaselineOccurrence baseline : orderedOccurrences(run.baseline().entries())) {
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

    /**
     * Groups occurrences by their project before planning them.  The original
     * index remains the final tie-breaker, so the ordering stays deterministic
     * without losing the report order for equivalent occurrences.
     */
    private static List<BaselineOccurrence> orderedOccurrences(List<BaselineOccurrence> occurrences) {
        List<IndexedOccurrence> indexed = new ArrayList<>();
        for (int index = 0; index < occurrences.size(); index++) {
            indexed.add(new IndexedOccurrence(index, occurrences.get(index)));
        }
        indexed.sort(java.util.Comparator
                .comparing((IndexedOccurrence item) -> item.occurrence().candidate().projectId())
                .thenComparing(item -> item.occurrence().candidate().directRoot().key())
                .thenComparing(item -> item.occurrence().candidate().library().key())
                .thenComparingInt(IndexedOccurrence::index));
        return indexed.stream().map(IndexedOccurrence::occurrence).toList();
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
                Coordinate library = coordinate(entry.libraryKey());
                // A skipped library is excluded before an occurrence is created.
                // It must not select a strategy and must not produce a misleading
                // skipped PlanItem carrying the strategy of the first attempt.
                if (request.skips(library, occurrence.resolvedVersion())) {
                    LOG.info("Skipping occurrence library={} resolvedVersion={} project={} reason=skipLibraries",
                            library.key(), occurrence.resolvedVersion(), occurrence.projectId());
                    continue;
                }
                String rootId = directRootId(occurrence.vulnerableNodeId());
                DependencyTreeNode root = directRoot(state, occurrence.projectId(), rootId);
                if (root == null) continue;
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
            if ("project.version".equals(context.directRootVersionSource().propertyName())) {
                return run;
            }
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

    /** Re-correlates one occurrence below its baseline direct root. */
    private OccurrenceContext reconcileCurrentOccurrence(PlanningRun run, BaselineOccurrence baseline) {
        // The baseline identifies the project and the direct dependency root that
        // must remain the search boundary after earlier transaction changes.
        OccurrenceCandidate candidate = baseline.candidate();
        ProjectTree projectTree = run.state().trees().stream()
                .filter(tree -> candidate.projectId().equals(tree.projectId()))
                .findFirst().orElse(null);
        DirectRootIdentity rootIdentity = baseline.directRootIdentity();
        // Node ids and path ids may change after a POM edit, so the root is
        // rediscovered by its stable GA and dependency metadata.
        DependencyTreeNode root = projectTree == null || rootIdentity == null
                ? null : projectTree.tree().root().children().stream()
                        .filter(rootIdentity::matches).findFirst().orElse(null);
        Coordinate coordinate = candidate.library();
        // Prefer a newly declared direct dependency when the strategy currently
        // handles that GA directly. Otherwise search only below the baseline root
        // so an occurrence cannot silently move to another direct dependency.
        DependencyTreeNode selected = root == null ? null
                : findHighestVersion(root, coordinate.groupId(), coordinate.artifactId());
        DependencyTreeNode directSelected = directDependencyNode(run, candidate.projectId(), coordinate);
        if (directSelected != null && !coordinate.equals(candidate.directRoot())) {
            selected = directSelected;
        }
        // The dependency tree is the source of the current resolved version;
        // effective POM is loaded only for version-source and ownership data.
        String currentVersion = selected == null ? null : selected.coordinate().version();
        EffectivePom effectivePom = run.effectivePomFor(candidate.projectId());
        PlanningProject currentProject = run.projectFor(candidate.projectId());
        Set<String> repositoryProjectCoordinates = run.state().projects().stream()
                .map(item -> item.effectivePom().groupId() + ":" + item.effectivePom().artifactId())
                .collect(Collectors.toUnmodifiableSet());
        // The candidate itself is the occurrence being planned. Root planning
        // creates a separate candidate instead of mutating this context.
        OccurrenceContext context = new OccurrenceContext(candidate, candidate.reportedVersion(),
                baseline.baselineResolvedVersion(), currentVersion, baseline.targetVersion(), root,
                selected != null, effectivePom, repositoryProjectCoordinates,
                currentProject == null ? null : currentProject.pomPath(), dependencies.versionSources(),
                dependencies.projectStates(), null);
        // Every occurrence owns its source resolution. A synthetic root is a
        // normal occurrence whose library and direct root are the same, while
        // a vulnerable occurrence resolves the source of the vulnerable GA.
        OccurrenceContext resolved = context.withVersionSource(
                resolveVersionSource(context, run, coordinate));
        VersionSource source = resolved.directRootVersionSource();
        LOG.info("Planning occurrence project={} library={} root={} baselineVersion={} currentVersion={} targetVersion={} present={} sourceSection={} sourceCoordinates={} property={} propertyPom={} editable={}",
                candidate.projectId(), candidate.libraryKey(), candidate.directRoot().key(),
                baseline.baselineResolvedVersion(), currentVersion, baseline.targetVersion(), selected != null,
                source == null ? null : source.section(), source == null ? null : source.sourceCoordinates(),
                source == null ? null : source.propertyName(), source == null ? null : source.propertyPomPath(),
                source != null && source.editable());
        return resolved;
    }

    /** Resolves the source for the coordinate currently selected by the strategy path. */
    private VersionSource resolveVersionSource(OccurrenceContext context, PlanningRun run,
            Coordinate coordinate) {
        if (context == null || coordinate == null || coordinate.isBlank()) return null;
        PlanningProject project = run.projectFor(context.candidate().projectId());
        if (project == null) return null;
        DependencyTreeNode node = directDependencyNode(run, context.candidate().projectId(), coordinate);
        String version = node == null ? context.currentResolvedVersion() : node.coordinate().version();
        return dependencies.versionSources().resolve(new VulnerableLibrary(coordinate.groupId(),
                coordinate.artifactId(), version, List.of(), null, null, List.of()), project,
                run.state().projects(), run.request().repository());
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

        Coordinate bomCoordinates = bomImport.bomCoordinates();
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

        String expression = bomImport.definition().version();
        String bomTargetVersion = resolveBomImportTargetVersion(context, bomImport, bomCoordinates, run);
        if (bomTargetVersion == null) return null;
        String property = simpleProperty(expression);
        if (property != null) {
            // Resolve the property's physical declaration even when the BOM
            // import is inherited from an external parent. The effective POM
            // contains the value, while the source-POM chain identifies the
            // POM that can be used to determine the repository boundary.
            Path propertyPom = propertyDeclarationPom(bomImport.importerPom(), property, run);
            PlanningProject owner = selectedProjectByPomPath(propertyPom, run);
            if (owner != null) {
                // A property declared in a selected project is edited directly,
                // exactly like a property controlling an ordinary dependency.
                return new PropertyStrategyAttempt(owner.projectId(), property, bomTargetVersion);
            }
            // An external property cannot be edited in place. Override it in
            // the selected local project immediately before its external owner.
            Coordinate ownerCoordinates = propertyPom == null
                    ? null : coordinate(dependencies.projectStates().sourceCoordinates(propertyPom));
            PlanningProject target = overrideTargetProject(context, ownerCoordinates, run);
            if (target != null && ownerCoordinates != null && !ownerCoordinates.isBlank()) {
                return new ParentPropertyOverrideStrategyAttempt(target.projectId(), property,
                        context.currentResolvedVersion(), bomTargetVersion);
            }
            return null;
        }
        // A literal version can only be edited when the import declaration is
        // located in a selected local project; an external literal import has
        // no property that can be overridden at the repository boundary.
        if (bomImport.importer() == null || !bomImport.importer().editable()) return null;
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
    private String resolveBomImportTargetVersion(OccurrenceContext context, BomImport bomImport,
            Coordinate bomCoordinates,
            PlanningRun run) {
        // An external BOM deliberately has no selected importer project; its
        // version can still be resolved from the occurrence effective POM.
        if (bomImport == null || bomCoordinates == null || bomCoordinates.isBlank()
                || bomImport.definition() == null) {
            return null;
        }
        String expression = bomImport.definition().version();
        String currentVersion = expression == null ? null : expression.trim();
        String property = simpleProperty(expression);
        if (property != null) {
            // Prefer the occurrence effective POM because an external BOM
            // importer has no selected PlanningProject from which to read it.
            EffectivePom.Property definition = context == null || context.effectivePom() == null
                    ? null : context.effectivePom().properties().get(property);
            if (definition == null && bomImport.importer() != null) {
                definition = bomImport.importer().effectivePom().properties().get(property);
            }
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

    /** Finds the source POM that declares a property used by an imported BOM. */
    private Path propertyDeclarationPom(Path importerPom, String property, PlanningRun run) {
        if (importerPom == null || property == null || property.isBlank()) return null;
        Path importer = importerPom.toAbsolutePath().normalize();
        List<Path> chain = new java.util.ArrayList<>();
        chain.add(importer);
        chain.addAll(dependencies.projectStates().parentChain(importer, run.request().repository()));
        return chain.stream()
                .filter(path -> {
                    PomSourceModelReader.Model source = dependencies.projectStates().sourceModel(path);
                    return source != null && source.properties().containsKey(property);
                })
                .findFirst().orElse(null);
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
                return new BomImport(pom, definition, selectedProjectByPomPath(pom, run), bom);
            }
            // The version source may point at an external parent that imports
            // the BOM. In that case the source coordinates are the parent GA,
            // not the BOM GA, so identify the imported BOM by the management
            // entry it contributes for the vulnerable library.
            Coordinate library = context.library();
            for (PomSourceModelReader.DependencyDefinition imported
                    : dependencies.projectStates().findImportedBoms(pom)) {
                Coordinate importedCoordinates = coordinate(imported.groupId() + ":" + imported.artifactId());
                String importedVersion = importedBomVersion(pom, imported, context);
                Path importedPom = dependencies.projectStates().resolveSourcePom(
                        importedCoordinates.groupId(), importedCoordinates.artifactId(), importedVersion,
                        run.request().repository());
                if (importedPom == null) continue;
                PomSourceModelReader.Model importedSource = dependencies.projectStates().sourceModel(importedPom);
                boolean managesLibrary = importedSource != null && importedSource.dependencies().stream()
                        .anyMatch(item -> item.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                                && library.key().equals(item.key()));
                if (managesLibrary) {
                    return new BomImport(pom, imported, selectedProjectByPomPath(pom, run),
                            importedCoordinates);
                }
            }
        }
        return null;
    }

    /** Resolves the version used by one BOM import from the importer context. */
    private String importedBomVersion(Path importerPom,
            PomSourceModelReader.DependencyDefinition imported, OccurrenceContext context) {
        String expression = imported.version();
        String property = simpleProperty(expression);
        if (property == null) return expression == null ? null : expression.trim();
        PomSourceModelReader.Model source = dependencies.projectStates().sourceModel(importerPom);
        PomSourceModelReader.PropertyDefinition definition = source == null
                ? null : source.properties().get(property);
        if (definition != null && definition.value() != null) return definition.value().trim();
        EffectivePom.Property effectiveDefinition = context == null || context.effectivePom() == null
                ? null : context.effectivePom().properties().get(property);
        return effectiveDefinition == null || effectiveDefinition.value() == null
                ? null : effectiveDefinition.value().trim();
    }

    /** Returns the current source POM followed by all readable parent POMs. */
    private List<Path> sourcePomChain(EffectivePom effectivePom, PlanningProject project,
            Path repository) {
        List<Path> paths = new java.util.ArrayList<>();
        addSourcePom(paths, project.pomPath());
        // Use the source-POM parent chain maintained by MavenProjectStateProvider.
        // It resolves local parents by repository GA and external parents from
        // the Maven repository, so BOM imports inherited from an external
        // parent remain discoverable even when effective-POM metadata omits or
        // normalizes their source path.
        dependencies.projectStates().parentChain(project.pomPath(), repository)
                .forEach(path -> addSourcePom(paths, path));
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
        Coordinate targetCoordinate = context.library();
        if (targetCoordinate == null || !isDirectDependencyDeclared(run, context, targetCoordinate)) {
            return null;
        }
        DependencyTreeNode root = directDependencyNode(run, context.candidate().projectId(), targetCoordinate);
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

    /** Returns the selected project's direct dependency node for a GA. */
    private DependencyTreeNode directDependencyNode(PlanningRun run, String projectId,
            Coordinate coordinate) {
        if (run == null || coordinate == null || coordinate.isBlank()) return null;
        return run.state().trees().stream()
                .filter(tree -> projectId.equals(tree.projectId()))
                .flatMap(tree -> tree.tree().root().children().stream())
                .filter(node -> node.coordinate() != null
                        && coordinate.groupId().equals(node.coordinate().groupId())
                        && coordinate.artifactId().equals(node.coordinate().artifactId()))
                .max(java.util.Comparator.comparing(node -> node.coordinate().version(),
                        new MavenVersionComparator()))
                .orElse(null);
    }

    /**
     * Confirms that the strategy target is declared directly in the source POM.
     * Effective-POM entries inherited from a parent are deliberately excluded.
     */
    private boolean isDirectDependencyDeclared(PlanningRun run, OccurrenceContext context,
            Coordinate coordinate) {
        PlanningProject project = run.projectFor(context.candidate().projectId());
        if (project == null) return false;
        PomSourceModelReader.Model source = dependencies.projectStates().sourceModel(project.pomPath());
        return source != null && source.dependencies().stream()
                .anyMatch(item -> item.section() == VersionSource.SourceSection.DEPENDENCIES
                        && coordinate.groupId().equals(item.groupId())
                        && coordinate.artifactId().equals(item.artifactId()));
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
        String targetVersion = strategyTargetVersion(context, run);
        return tryProperty(context, targetVersion, run);
    }

    /**
     * Creates a property attempt for the artifact whose version source is being
     * edited. The target is always derived from this occurrence's library.
     */
    private StrategyAttempt tryProperty(OccurrenceContext context, String targetVersion,
            PlanningRun run) {
        if (context == null || !context.hasPropertyVersion() || !context.propertyIsInsideRepository()) {
            return null;
        }
        if (targetVersion == null || targetVersion.isBlank()) {
            return null;
        }
        String propertyName = context.propertyName();
        PlanningProject owner = propertyOwnerProject(context, run);
        if (propertyName == null || propertyName.isBlank() || owner == null || !owner.editable()) {
            LOG.info("PROPERTY unavailable project={} library={} property={} owner={} ownerEditable={} insideRepository={} targetVersion={}",
                    context == null || context.candidate() == null ? null : context.candidate().projectId(),
                    context == null || context.candidate() == null ? null : context.candidate().libraryKey(),
                    propertyName, owner == null ? null : owner.projectId(), owner != null && owner.editable(),
                    context != null && context.propertyIsInsideRepository(), targetVersion);
            return null;
        }
        LOG.info("PROPERTY candidate project={} library={} owner={} property={} currentVersion={} targetVersion={}",
                context.candidate().projectId(), context.candidate().libraryKey(), owner.projectId(), propertyName,
                context.currentResolvedVersion(), targetVersion);
        return new PropertyStrategyAttempt(owner.projectId(), propertyName, targetVersion);
    }

    /** Resolves the preferred target for the direct dependency root itself. */
    private String directRootTargetVersion(OccurrenceContext context, PlanningRun run) {
        if (context == null || context.directDependencyRoot() == null
                || context.directDependencyRoot().coordinate() == null) {
            return null;
        }
        DependencyTreeNode root = context.directDependencyRoot();
        String currentVersion = root.coordinate().version();
        if (currentVersion == null || currentVersion.isBlank()) {
            return null;
        }
        Coordinate coordinate = new Coordinate(root.coordinate().groupId(), root.coordinate().artifactId());
        List<VersionCacheDocument.VersionEntry> versions = run.request().versionCatalog().versions()
                .getOrDefault(coordinate.key(), List.of());
        var recommendation = run.request().versionPolicy().recommendNormal(
                coordinate.groupId(), coordinate.artifactId(), currentVersion, versions);
        String targetVersion = recommendation.recommendedVersion();
        return targetVersion != null && !targetVersion.isBlank()
                && MavenVersionComparator.compareVersions(targetVersion, currentVersion) > 0
                ? targetVersion : null;
    }

    /** Builds an independent occurrence for the direct root of a transitive path. */
    private BaselineOccurrence rootBaseline(BaselineOccurrence vulnerableBaseline,
            DependencyTreeNode root, String targetVersion) {
        Coordinate coordinate = new Coordinate(root.coordinate().groupId(), root.coordinate().artifactId());
        OccurrenceCandidate vulnerable = vulnerableBaseline.candidate();
        OccurrenceCandidate rootCandidate = new OccurrenceCandidate(vulnerable.projectId(),
                root.coordinate().groupId() + ":" + root.coordinate().artifactId() + ":"
                        + root.coordinate().version(),
                root.coordinate().version(), root.coordinate().version(),
                root.nodeId(), root.nodeId(), coordinate, coordinate);
        return new BaselineOccurrence(rootCandidate, root.coordinate().version(), targetVersion, null,
                DirectRootIdentity.from(root));
    }

    /** Resolves the preferred target for the coordinate currently handled by a strategy. */
    private String strategyTargetVersion(OccurrenceContext context, PlanningRun run) {
        if (context == null || context.library() == null) return null;

        // The target belongs to the occurrence and was calculated from its
        // baseline version before strategy execution.  A transitive library is
        // not a direct child of the project, so looking it up with
        // directDependencyNode would incorrectly return null and skip
        // PROPERTY or DEPENDENCY_MANAGEMENT in favour of CVE_OVERRIDE.
        if (context.targetVersion() != null && !context.targetVersion().isBlank()) {
            return context.targetVersion();
        }

        DependencyTreeNode node = directDependencyNode(run, context.candidate().projectId(),
                context.library());
        if (node == null && context.library().equals(context.directRoot())) {
            node = context.directDependencyRoot();
        }
        if (node == null || node.coordinate() == null) return null;
        String currentVersion = node.coordinate().version();
        List<VersionCacheDocument.VersionEntry> versions = run.request().versionCatalog().versions()
                .getOrDefault(context.library().groupId() + ":" + context.library().artifactId(), List.of());
        var recommendation = run.request().versionPolicy().recommendNormal(
                context.library().groupId(), context.library().artifactId(),
                currentVersion, versions);
        String target = recommendation.recommendedVersion();
        return target != null && !target.isBlank()
                && MavenVersionComparator.compareVersions(target, currentVersion) > 0 ? target : null;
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
        Coordinate coordinate = context.library();
        if (coordinate == null || coordinate.isBlank()) {
            return null;
        }
        String targetVersion = strategyTargetVersion(context, run);
        if (targetVersion == null || targetVersion.isBlank()) {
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
                coordinate.groupId(), coordinate.artifactId(), targetVersion);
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
        // A source must be resolved and identify an external owner before the
        // generic parent strategy can walk toward the local repository edge.
        if (!context.directRootVersionSource().resolved()
                || context.directRootVersionSource().sourceCoordinates() == null
                || context.directRootVersionSource().sourceCoordinates().isBlank()) {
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

        // A selected local source is editable and must never enter the
        // external-parent upgrade branch. This explicit coordinate check is a
        // safety net for incomplete or stale provenance metadata: accepting
        // such an attempt with validate-change=NEVER would leave the local POM
        // pointing at a version that Maven cannot resolve on the next refresh.
        if (run.selectedProjectByCoordinates(sourceCoordinates, PlanningProject::editable) != null) {
            return null;
        }

        // Resolve the source parent chain without generating another
        // effective POM.
        List<Path> parentChain = dependencies.projectStates().parentChain(
                project.pomPath(), run.request().repository());

        // UPGRADE_PARENT is valid only when the resolved source is an actual
        // parent in this chain. A BOM can supply the same management entry,
        // but its coordinates are not present in the parent chain and must be
        // handled by the BOM/override branch instead.
        Coordinate source = coordinate(sourceCoordinates);
        if (source == null || source.isBlank() || parentChain.stream()
                .noneMatch(pom -> sourceCoordinates.equals(
                        dependencies.projectStates().sourceCoordinates(pom)))) return null;

        // The boundary is determined by physical repository membership, not
        // by the --projects selection. An excluded local parent must not be
        // misclassified as an external parent and cause an update in the
        // occurrence project.
        Path boundaryProject = project.pomPath();
        Path externalParent = null;
        Path repository = run.request().repository().toAbsolutePath().normalize();
        for (Path parent : parentChain) {
            // Keep walking through physical local projects so that the edit
            // is made in the last local POM before the external boundary.
            if (parent.toAbsolutePath().normalize().startsWith(repository)) {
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
        VersionSource source = context.directRootVersionSource();
        if (source == null || !source.resolved()
                || source.sourceCoordinates() == null || source.sourceCoordinates().isBlank()
                || source.propertyName() == null || source.propertyName().isBlank()) {
            return null;
        }
        String targetVersion = strategyTargetVersion(context, run);
        if (targetVersion == null || targetVersion.isBlank()) {
            return null;
        }
        // Use the source resolved for this occurrence's library. Root and
        // vulnerable occurrences are now independent objects.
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
                context.currentResolvedVersion(), targetVersion);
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
        return overrideTargetProject(context, sourceCoordinate, run);
    }

    /**
     * Finds the local repository boundary for a source POM that is not part of
     * the selected project set. This overload is also used for a property
     * discovered while tracing an external BOM import, where no VersionSource
     * exists for the BOM declaration itself.
     */
    private PlanningProject overrideTargetProject(OccurrenceContext context, Coordinate sourceCoordinate,
            PlanningRun run) {
        // The analyzed project is the default target for a local override.
        PlanningProject analyzed = run.projectFor(context.candidate().projectId());
        if (analyzed == null) return null;
        ParentPropertyOverrideStrategy strategy = run.request().parentOverrideStrategy();
        if (strategy == null || strategy == ParentPropertyOverrideStrategy.PROJECT) return analyzed;
        // Missing owner coordinates mean that the external property's source
        // could not be mapped to a boundary, so no safe override can be made.
        if (sourceCoordinate == null || sourceCoordinate.isBlank()) {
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
            LOG.info("CVE_OVERRIDE skipped project={} library={} currentVersion={} targetVersion={} reason=target-already-met",
                    context.candidate().projectId(), context.candidate().libraryKey(),
                    context.currentResolvedVersion(), targetVersion);
            return null;
        }
        LOG.info("CVE_OVERRIDE candidate project={} library={} currentVersion={} targetVersion={} directRoot={}",
                context.candidate().projectId(), context.candidate().libraryKey(),
                context.currentResolvedVersion(), targetVersion, context.candidate().directRoot().key());
        return new CveOverrideStrategyAttempt(project.projectId(), coordinate.groupId(), coordinate.artifactId(),
                context.currentResolvedVersion(), targetVersion);
    }

    /** Applies one attempt, invalidates the affected graph, reloads it and validates its effect. */
    private AttemptResult applyAndValidateStrategy(PlanningRun run, OccurrenceContext context,
            BaselineOccurrence baseline, StrategyAttempt attempt) {
        // Resolve competing accepted changes before touching the source file.
        // This keeps a domain conflict from leaving a second physical edit in
        // the cumulative transaction.
        PlanItem existing = run.planItems().stream()
                .filter(item -> samePhysicalAttempt(run, item, attempt))
                .findFirst().orElse(null);
        if (existing != null) {
            String existingValue = existing.targetVersion() + "|" + existing.strategy();
            String incomingValue = attempt.targetVersion() + "|" + attempt.getClass().getSimpleName();
            if (existing.targetVersion() != null
                    && existing.targetVersion().equals(attempt.targetVersion())
                    && normalizedStrategy(existing.strategy()).equals(normalizedStrategy(attempt))) {
                // The change is already present in the cumulative transaction;
                // let the caller refresh and evaluate the occurrence again.
                return new AttemptResult(AttemptStatus.PARTIAL, run.state(), List.of(), List.of(), null);
            }
            PlanIssue warning = new PlanIssue("PLAN_CHANGE_CONFLICT",
                    "changeKey=" + attempt.changeKey() + " project=" + attempt.projectId()
                            + " existing=" + existingValue + " incoming=" + incomingValue
                            + " existingArtifact=" + existing.artifact().groupId() + ":"
                            + existing.artifact().artifactId()
                            + " vulnerableArtifact=" + context.candidate().library().key()
                            + " directRoot=" + context.candidate().directRoot().key());
            return new AttemptResult(AttemptStatus.FAILED, run.state(), List.of(warning), List.of(), null);
        }
        try {
            PlanItem planItem = applyAttempt(run, context, attempt);
            if (planItem == null) return rejectAttemptAndFallback(run, attempt);
            if (run.request().validateChange() == ValidateChange.NEVER) {
                // Keep downstream stages honest without paying the per-attempt
                // Maven validation cost. The next explicit state read rebuilds
                // the invalidated models lazily.
                invalidateAffectedState(run, context, attempt);
                LOG.info("Strategy accepted without technical validation strategy={} project={} library={} targetVersion={}",
                        attempt.getClass().getSimpleName(), attempt.projectId(), context.candidate().libraryKey(),
                        attempt.targetVersion());
                // The change is kept, but without rebuilding the models we cannot
                // prove that it reached the target. Reconcile the occurrence on
                // the next loop iteration so a complementary fallback can run.
                return acceptAttempt(run, attempt, run.state(), AttemptStatus.PARTIAL, planItem);
            }
            invalidateAffectedState(run, context, attempt);
            CurrentState state = reloadInvalidatedState(run, context, attempt);
            AttemptStatus status = validateAttempt(context, baseline, state);
            LOG.info("Strategy validation strategy={} project={} library={} status={} beforeVersion={} targetVersion={}",
                    attempt.getClass().getSimpleName(), attempt.projectId(), context.candidate().libraryKey(), status,
                    context.currentResolvedVersion(), baseline.targetVersion());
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

    /** Matches an attempt to a previously accepted edit in the same POM. */
    private static boolean samePhysicalAttempt(PlanningRun run, PlanItem item, StrategyAttempt attempt) {
        if (item == null || attempt == null) return false;
        PlanningProject target = run.projectFor(attempt.projectId());
        if (target == null) return false;
        Path targetPom = target.pomPath().toAbsolutePath().normalize();
        Path itemPom = Path.of(item.project().pomPath());
        if (!itemPom.isAbsolute()) itemPom = run.request().repository().resolve(itemPom);
        if (!targetPom.equals(itemPom.toAbsolutePath().normalize())) return false;
        String changeKey = item.details().get("changeKey");
        return changeKey != null && changeKey.equals(attempt.changeKey());
    }

    private static String normalizedStrategy(StrategyAttempt attempt) {
        return attempt.getClass().getSimpleName().replace("StrategyAttempt", "").toUpperCase();
    }

    private static String normalizedStrategy(String strategy) {
        return strategy == null ? "" : strategy.toUpperCase().replace("_", "");
    }

    /**
     * Keeps a technically valid partial change and refreshes the occurrence
     * before selecting the next complementary strategy. A partial result is
     * never rolled back merely because it did not reach the target by itself.
     */
    private OccurrenceContext continueAfterPartialAttempt(PlanningRun run,
            BaselineOccurrence baseline, OccurrenceContext previousContext) {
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
        // Keep the strategy target separate from the dependency that introduced
        // the vulnerability. A transitive fallback changes the vulnerable
        // library; a temporary root occurrence changes the direct root itself.
        // The occurrence library is the dependency whose version the attempt
        // changes. A synthetic root has its own occurrence library, so no
        // transitive-specific coordinate override is needed.
        Coordinate affectedLibrary = context.library();
        Coordinate vulnerableLibrary = context.candidate().library();
        Coordinate directRoot = context.directRoot();
        return new PlanItem(shortHash(identity),
                new PlanProject(effectivePom.groupId(), effectivePom.artifactId(), effectivePom.version(), pomPath),
                new PlanArtifact(affectedLibrary.groupId(), affectedLibrary.artifactId()), descriptor.currentVersion(),
                attempt.targetVersion(), descriptor.strategy().name(), finding(run, context),
                run.transaction().originalHash(project.pomPath()), run.request().commitSha(), "PLANNED",
                List.of(), List.of(), details, null,
                new PlanArtifact(vulnerableLibrary.groupId(), vulnerableLibrary.artifactId()),
                new PlanArtifact(directRoot.groupId(), directRoot.artifactId()));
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
    private void invalidateAffectedState(PlanningRun run, OccurrenceContext context,
            StrategyAttempt attempt) {
        PlanningProject project = run.projectFor(attempt.projectId());
        if (project == null) {
            throw new IllegalStateException("Cannot invalidate unknown strategy target project: "
                    + attempt.projectId());
        }
        // EffectivePomProvider propagates invalidation through its registered reverse graph.
        dependencies.projectStates().invalidate(project.pomPath());
        // The occurrence is the immediate validation target. Mark it explicitly
        // as stale as well; the subsequent get(...) performs the lazy rebuild.
        if (context != null && context.candidate() != null
                && !attempt.projectId().equals(context.candidate().projectId())) {
            PlanningProject occurrence = run.projectFor(context.candidate().projectId());
            if (occurrence != null) dependencies.projectStates().invalidate(occurrence.pomPath());
        }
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
        Coordinate coordinate = context.library();
        if (coordinate == null) return null;
        DirectRootIdentity rootIdentity = DirectRootIdentity.from(context.directDependencyRoot());
        DependencyTreeNode root = state.trees().stream()
                .filter(tree -> context.candidate().projectId().equals(tree.projectId()))
                .flatMap(tree -> tree.tree().root().children().stream())
                .filter(node -> rootIdentity != null && rootIdentity.matches(node))
                .findFirst()
                .orElse(null);
        DependencyTreeNode selected = root == null ? null
                : findHighestVersion(root, coordinate.groupId(), coordinate.artifactId());
        DependencyTreeNode directSelected = state.trees().stream()
                .filter(tree -> context.candidate().projectId().equals(tree.projectId()))
                .flatMap(tree -> tree.tree().root().children().stream())
                .filter(node -> node.coordinate() != null
                        && coordinate.groupId().equals(node.coordinate().groupId())
                        && coordinate.artifactId().equals(node.coordinate().artifactId()))
                .max(java.util.Comparator.comparing(node -> node.coordinate().version(),
                        new MavenVersionComparator())).orElse(null);
        if (directSelected != null && !coordinate.equals(context.candidate().directRoot())) {
            selected = directSelected;
        }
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
        String changeKey = PlanChangeKey.forItem(planItem);
        // Once a target is marked conflicting, do not reintroduce a later
        // occurrence for the same target into the executable plan.
        if (run.warnings().stream().anyMatch(issue -> "PLAN_CHANGE_CONFLICT".equals(issue.reason())
                && issue.message().contains("changeKey=" + changeKey))) {
            return run;
        }
        PlanItem conflicting = planItems.stream()
                .filter(item -> changeKey.equals(PlanChangeKey.forItem(item)))
                .findFirst().orElse(null);
        if (conflicting != null) {
            String existingValue = conflicting.targetVersion() + "|" + conflicting.strategy();
            String incomingValue = planItem.targetVersion() + "|" + planItem.strategy();
            if (existingValue.equalsIgnoreCase(incomingValue)) {
                // The same physical change was already accepted by another
                // occurrence; keep one executable PlanItem only.
                return run;
            }
            // A domain conflict must not abort the whole pipeline. Remove all
            // executable items for this target and retain one warning instead.
            planItems.removeIf(item -> changeKey.equals(PlanChangeKey.forItem(item)));
            String message = "changeKey=" + changeKey
                    + " existing=" + existingValue
                    + " incoming=" + incomingValue;
            PlanIssue warning = new PlanIssue("PLAN_CHANGE_CONFLICT", message);
            List<PlanIssue> warnings = new ArrayList<>(run.warnings());
            if (!warnings.contains(warning)) warnings.add(warning);
            return new PlanningRun(run.request(), run.transaction(), run.state(), run.baseline(),
                    List.copyOf(planItems), List.copyOf(warnings), run.errors());
        }
        planItems.add(planItem);
        return new PlanningRun(run.request(), run.transaction(), run.state(), run.baseline(),
                List.copyOf(planItems), run.warnings(), run.errors());
    }

    /** Recognizes an accepted root attempt using only durable plan metadata. */
    private boolean hasAcceptedRootChange(PlanningRun run, OccurrenceCandidate candidate) {
        return run.planItems().stream()
                .anyMatch(item -> candidate.directRoot().key().equals(item.directRoot().groupId()
                        + ":" + item.directRoot().artifactId())
                        && item.finding() != null
                        && item.finding().occurrencePathId() != null
                        && item.finding().occurrencePathId().startsWith(candidate.projectId() + "/"));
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
        Set<Path> changed = run.transaction().changedSources();
        if (!successful || !run.request().apply()) {
            rollbackTransaction(run.transaction());
            dependencies.projectStates().purgeCache(changed);
            return;
        }
        if (run.transaction().state() == PlanningSourceTransaction.State.OPEN) {
            run.transaction().commit();
        }
        dependencies.projectStates().purgeCache(changed);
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
            ParentPropertyOverrideStrategy parentOverrideStrategy, List<String> skipLibraries, boolean apply,
            ValidateChange validateChange) {
        public Request(
                CanonicalScanReport report, CorrelationResult correlation, List<PlanningProject> projects,
                List<ProjectTree> trees, PlanningVersionCatalog versionCatalog, Path repository,
                Path cacheRoot, PipelineVersionPolicy versionPolicy, String commitSha,
                ParentPropertyOverrideStrategy parentOverrideStrategy, boolean apply) {
            this(report, correlation, projects, trees, versionCatalog, repository, cacheRoot,
                    versionPolicy, commitSha, parentOverrideStrategy, List.of(), apply, ValidateChange.NEVER);
        }

        public Request {
            projects = List.copyOf(Objects.requireNonNullElse(projects, List.of()));
            trees = List.copyOf(Objects.requireNonNullElse(trees, List.of()));
            skipLibraries = List.copyOf(Objects.requireNonNullElse(skipLibraries, List.of()));
            validateChange = validateChange == null ? ValidateChange.NEVER : validateChange;
            PlanSkipRule.parseAll(skipLibraries);
            Objects.requireNonNull(versionCatalog, "versionCatalog must not be null");
            repository = Objects.requireNonNull(repository, "repository must not be null")
                    .toAbsolutePath().normalize();
            cacheRoot = Objects.requireNonNull(cacheRoot, "cacheRoot must not be null")
                    .toAbsolutePath().normalize();
            Objects.requireNonNull(versionPolicy, "versionPolicy must not be null");
        }

        boolean skips(Coordinate coordinate, String currentVersion) {
            return coordinate != null && !coordinate.isBlank()
                    && PlanSkipRule.parseAll(skipLibraries).stream()
                    .anyMatch(rule -> rule.matches(coordinate.groupId(), coordinate.artifactId(), currentVersion));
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

        /** Finds a selected project by GA without reading its effective POM. */
        PlanningProject selectedProjectByCoordinates(String coordinates,
                Predicate<PlanningProject> filter) {
            if (coordinates == null || coordinates.isBlank()) return null;
            Coordinate expected = Coordinate.parse(coordinates);
            return state.projects().stream()
                    .filter(filter == null ? project -> true : filter)
                    .filter(project -> expected.key().equals(Coordinate.parse(project.projectId()).key()))
                    .findFirst()
                    .orElse(null);
        }

        PlanningRun withState(CurrentState value) {
            return new PlanningRun(request, transaction, value, baseline, planItems, warnings, errors);
        }
        /** Adds warnings produced by a non-technical domain decision. */
        PlanningRun withWarnings(List<PlanIssue> additional) {
            if (additional == null || additional.isEmpty()) return this;
            List<PlanIssue> merged = new ArrayList<>(warnings);
            for (PlanIssue issue : additional) if (!merged.contains(issue)) merged.add(issue);
            return new PlanningRun(request, transaction, state, baseline, planItems, List.copyOf(merged), errors);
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
            PlanningProject importer, Coordinate bomCoordinates) { }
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
            if (!candidate.library().equals(candidate.directRoot())
                    && !service.hasAcceptedRootChange(initialRun, candidate)) {
                DependencyTreeNode root = service.directDependencyNode(initialRun, candidate.projectId(),
                        candidate.directRoot());
                boolean rootSkipped = root != null && root.coordinate() != null && initialRun.request().skips(
                        new Coordinate(root.coordinate().groupId(), root.coordinate().artifactId()),
                        root.coordinate().version());
                if (rootSkipped) {
                    // skipLibraries applies to the synthetic root occurrence as
                    // well. The vulnerable child remains eligible for its own
                    // strategies, including CVE_OVERRIDE, below this branch.
                    LOG.info("Skipping transitive root library={} project={} reason=skipLibraries",
                            candidate.directRoot().key(), candidate.projectId());
                }
                String rootTarget = rootSkipped ? null : service.directRootTargetVersion(this, initialRun);
                if (!rootSkipped && root != null && rootTarget != null) {
                    BaselineOccurrence rootBaseline = service.rootBaseline(baseline, root, rootTarget);
                    OccurrenceContext rootContext = service.reconcileCurrentOccurrence(initialRun,
                            rootBaseline);
                    LOG.info("Planning transitive root project={} vulnerable={} root={} rootVersion={} rootTarget={}",
                            candidate.projectId(), candidate.library().key(), candidate.directRoot().key(),
                            root.coordinate().version(), rootTarget);
                    initialRun = rootContext.applyStrategyPath(service, initialRun, rootBaseline);
                }

                OccurrenceContext vulnerableContext = service.reconcileCurrentOccurrence(initialRun, baseline);
                if (vulnerableContext == null || !vulnerableContext.present()
                        || service.meetsTarget(vulnerableContext, baseline.targetVersion())) {
                    return initialRun;
                }
                return vulnerableContext.applyStrategyPath(service, initialRun, baseline);
            }
            return applyStrategyPath(service, initialRun, baseline);
        }

        /** Runs the common strategy chain for this already-selected occurrence. */
        private PlanningRun applyStrategyPath(TransactionalPlanningService service, PlanningRun initialRun,
                BaselineOccurrence baseline) {
            Set<String> attemptedChanges = new java.util.LinkedHashSet<>();
            PlanningRun currentRun = initialRun;
            OccurrenceContext currentContext = this;
            while (true) {
                StrategyAttempt attempt = currentContext.nextStrategy(service, currentRun, baseline,
                        attemptedChanges);
                if (attempt == null) return currentRun;

                LOG.info("Strategy selected project={} library={} strategy={} changeKey={} targetVersion={} currentVersion={}",
                        currentContext.candidate().projectId(), currentContext.candidate().libraryKey(),
                        attempt.getClass().getSimpleName(), attempt.changeKey(), attempt.targetVersion(),
                        currentContext.currentResolvedVersion());

                AttemptResult result = service.applyAndValidateStrategy(currentRun, currentContext, baseline, attempt);
                currentRun = currentRun.withState(result.state()).withWarnings(result.warnings());
                if (result.status() == AttemptStatus.FAILED) {
                    continue;
                }

                currentRun = service.registerAcceptedPlanItem(currentRun, result.planItem());
                if (result.status() == AttemptStatus.RESOLVED) return currentRun;
                if (currentRun.request().validateChange() == ValidateChange.NEVER) {
                    // The attempt invalidated its affected models, but the
                    // no-validation path deliberately did not reload them.
                    // Refresh only the attempt target and occurrence project
                    // before deciding whether a fallback is still required.
                    currentRun = currentRun.withState(service.reloadInvalidatedState(
                            currentRun, currentContext, attempt));
                }
                currentContext = service.continueAfterPartialAttempt(currentRun, baseline, currentContext);
                if (currentContext == null) return currentRun;
            }
        }

        /** Selects only the next not-yet-attempted strategy for this context. */
        private StrategyAttempt nextStrategy(TransactionalPlanningService service, PlanningRun run,
                BaselineOccurrence baseline, Set<String> attemptedChanges) {
            VersionSource source = versionSource(service, run);
            if (service.isImportedBomManagement(this, run)) {
                StrategyAttempt bomAttempt = service.tryBomDependencyManagement(this, baseline, run);
                if (isNew(bomAttempt, attemptedChanges)) return bomAttempt;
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

        OccurrenceContext withVersionSource(VersionSource source) {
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
            Coordinate coordinate = candidate.library();
            DependencyTreeNode node = service.directDependencyNode(run, candidate.projectId(), coordinate);
            String version = node == null ? currentResolvedVersion : node.coordinate().version();
            return service.dependencies.versionSources().resolve(
                    new VulnerableLibrary(coordinate.groupId(), coordinate.artifactId(), version,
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

    /** Keeps the original report position available as a stable sort tie-breaker. */
    private record IndexedOccurrence(int index, BaselineOccurrence occurrence) { }
}
