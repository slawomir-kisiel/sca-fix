package pl.sca.fix.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.discovery.ProjectDiscoveryRequest;
import pl.sca.fix.core.discovery.ProjectDiscoveryResult;
import pl.sca.fix.core.discovery.ProjectDiscoveryService;
import pl.sca.fix.core.dotnet.discovery.DotNetDiscoveryRequest;
import pl.sca.fix.core.dotnet.discovery.DotNetDiscoveryResult;
import pl.sca.fix.core.dotnet.discovery.DotNetProject;
import pl.sca.fix.core.dotnet.discovery.DotNetProjectDiscoveryService;
import pl.sca.fix.core.dotnet.correlation.NuGetCorrelationService;
import pl.sca.fix.core.dotnet.correlation.NuGetProjectGraph;
import pl.sca.fix.core.dotnet.graph.NuGetAssetsParser;
import pl.sca.fix.core.dotnet.model.DotNetPackageDeclaration;
import pl.sca.fix.core.dotnet.model.DotNetProjectModel;
import pl.sca.fix.core.dotnet.parser.DotNetProjectParser;
import pl.sca.fix.core.dotnet.nuget.NuGetVersionRepositoryClient;
import pl.sca.fix.core.dotnet.nuget.NuGetVersionResult;
import pl.sca.fix.core.dotnet.plan.NuGetVersionRecommendation;
import pl.sca.fix.core.dotnet.plan.NuGetVersionRecommendationService;
import pl.sca.fix.core.dotnet.plan.DotNetPlanService;
import pl.sca.fix.core.dotnet.edit.DotNetEditRequest;
import pl.sca.fix.core.dotnet.edit.DotNetProjectEditor;
import pl.sca.fix.core.dotnet.model.DotNetChangeLocation;
import pl.sca.fix.core.discovery.MavenPomParser;
import pl.sca.fix.core.git.GitProcessAdapter;
import pl.sca.fix.core.maven.DependencyTreeFileWriter;
import pl.sca.fix.core.maven.DependencyTreeTextWriter;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.EffectivePomCacheRequest;
import pl.sca.fix.core.maven.EffectivePomCache;
import pl.sca.fix.core.maven.EffectivePomProvider;
import pl.sca.fix.core.maven.EffectivePomJsonCodec;
import pl.sca.fix.core.maven.MavenProjectStateProvider;
import pl.sca.fix.core.maven.ProjectState;
import pl.sca.fix.core.maven.ProjectStateRequest;
import pl.sca.fix.core.maven.JsonDependencyTreeParser;
import pl.sca.fix.core.maven.MavenMetadataClient;
import pl.sca.fix.core.maven.MavenSettingsProxyResolver;
import pl.sca.fix.core.maven.MavenProcessAdapter;
import pl.sca.fix.core.maven.MavenRepositorySpec;
import pl.sca.fix.core.maven.MavenToolConfiguration;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.maven.SystemProcessRunner;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionCacheService;
import pl.sca.fix.core.maven.VersionInfoTtl;
import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.model.ProjectModel;
import pl.sca.fix.core.model.ArtifactCoordinate;
import pl.sca.fix.core.plan.AmbiguousStrategy;
import pl.sca.fix.core.plan.CustomUpdateLevelRules;
import pl.sca.fix.core.plan.ManagedExternalProjectRules;
import pl.sca.fix.core.plan.UpdateLevelPatternRules;
import pl.sca.fix.core.plan.OverrideReviewService;
import pl.sca.fix.core.plan.TransactionalPlanningService;
import pl.sca.fix.core.plan.PipelineVersionPolicy;
import pl.sca.fix.core.plan.RejectPatternRules;
import pl.sca.fix.core.plan.PomEditor;
import pl.sca.fix.core.plan.VersionSourceResolver;
import pl.sca.fix.core.plan.PlanningStrategyResolver;
import pl.sca.fix.core.plan.PlanningVersionRequirements;
import pl.sca.fix.core.plan.PlanningVersionCatalog;
import pl.sca.fix.core.plan.PlanningOverrideReviewResult;
import pl.sca.fix.core.plan.PlanningSourceTransaction;
import pl.sca.fix.core.plan.PlanApplyRequest;
import pl.sca.fix.core.plan.PlanApplyResult;
import pl.sca.fix.core.plan.PlanDocument;
import pl.sca.fix.core.plan.PlanDocumentJsonCodec;
import pl.sca.fix.core.plan.PlanItem;
import pl.sca.fix.core.plan.PlanningProject;
import pl.sca.fix.core.plan.PomSourceModelReader;
import pl.sca.fix.core.plan.UpdateAllPlanner;
import pl.sca.fix.core.maven.VersionRecommendationService;
import pl.sca.fix.core.pipeline.PipelineStageExecutor;
import pl.sca.fix.core.pipeline.PipelineStageResult;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.GitPort;
import pl.sca.fix.core.port.GitPushMode;
import pl.sca.fix.core.port.GitStatus;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenOwaspReportRequest;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.VersionLookupRequest.ProxySettings;
import pl.sca.fix.core.port.ProcessRunnerPort;
import pl.sca.fix.core.port.ReportDocument;
import pl.sca.fix.core.report.CanonicalReportStore;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationJsonCodec;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationStatus;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.CorrelationService;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.ReportImportResult;
import pl.sca.fix.core.report.ScanReportImporter;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.workspace.WorkspaceState;

/**
 * Production stage executor used by the standalone CLI.  It deliberately
 * composes the existing core services instead of reimplementing their rules.
 */
final class CliRuntimeStageExecutor implements PipelineStageExecutor {
    private static final Logger LOG = LoggerFactory.getLogger(CliRuntimeStageExecutor.class);
    private static final String CENTRAL = "https://repo.maven.apache.org/maven2";

    private final CliConfiguration configuration;
    private final FileSystemPort files = new NioFileSystemAdapter();
    private final GitPort git;
    private final MavenProcessAdapter maven;
    private final ProcessRunnerPort processes;
    private final ProjectDiscoveryService discovery;
    private final DotNetProjectDiscoveryService dotnetDiscovery;
    private final EffectivePomProvider effectivePoms;
    private final MavenProjectStateProvider projectStates;
    private final TransactionalPlanningService transactionalPlanner;
    private final PipelineVersionPolicy versionPolicy;
    private final ScanReportImporter importer = new ScanReportImporter();
    private final CorrelationService correlationService = new CorrelationService();
    private final NuGetCorrelationService nugetCorrelationService = new NuGetCorrelationService();
    private final PlanDocumentJsonCodec planCodec = new PlanDocumentJsonCodec();
    private final PlanningVersionRequirements versionRequirements;
    private final PomSourceModelReader sourcePoms;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private ProjectDiscoveryResult discovered;
    private final List<ProjectTree> projectTrees = new ArrayList<>();
    private final List<PlanningProject> planningProjects = new ArrayList<>();
    private final List<NuGetProjectGraph> dotnetGraphs = new ArrayList<>();
    private CanonicalScanReport report;
    private CorrelationResult correlation;
    private PlanDocument plan;
    private PlanningOverrideReviewResult reviewedOverrides;
    private PlanningSourceTransaction sourceTransaction;
    private String baseBranch;
    private String baseCommitSha;
    private boolean branchPrepared;
    private boolean baseWasClean;

    CliRuntimeStageExecutor(CliConfiguration configuration) {
        this(configuration, new SystemProcessRunner(configuration.verbose()));
    }

    CliRuntimeStageExecutor(CliConfiguration configuration, ProcessRunnerPort processes) {
        this.configuration = Objects.requireNonNull(configuration, "configuration must not be null");
        Objects.requireNonNull(processes, "processes must not be null");
        this.processes = processes;
        this.git = new GitProcessAdapter(processes);
        MavenToolConfiguration tools = MavenToolConfiguration.defaults(isWindows());
        this.maven = new MavenProcessAdapter(processes, files, tools);
        this.discovery = new ProjectDiscoveryService(git, files);
        this.dotnetDiscovery = new DotNetProjectDiscoveryService(git, files);
        this.effectivePoms = new EffectivePomProvider(files, maven);
        this.projectStates = new MavenProjectStateProvider(effectivePoms, files, maven);
        this.versionRequirements = new PlanningVersionRequirements(files);
        this.sourcePoms = new PomSourceModelReader(files, true);
        VersionRecommendationService recommendations = new VersionRecommendationService();
        this.versionPolicy = new PipelineVersionPolicy(configuration.updateLevel(),
                CustomUpdateLevelRules.parse(configuration.customUpdateLevels()),
                UpdateLevelPatternRules.parse(configuration.updateLevelPatterns()),
                RejectPatternRules.parse(configuration.rejectPatterns()),
                configuration.cveOverrideUpdateLevel(),
                CustomUpdateLevelRules.parse(configuration.cveOverrideCustomUpdateLevels()),
                UpdateLevelPatternRules.parse(configuration.cveOverrideUpdateLevelPatterns()),
                RejectPatternRules.parse(configuration.cveOverrideRejectPatterns()), recommendations);
        this.transactionalPlanner = new TransactionalPlanningService(new TransactionalPlanningService.Dependencies(
                files, maven, effectivePoms, projectStates, new PomEditor(files),
                recommendations, new VersionSourceResolver(files), versionRequirements,
                new PlanningStrategyResolver()));
    }

    @Override
    public PipelineStageResult execute(WorkspaceState.Stage stage, WorkspaceState state) {
        LOG.info("Executing runtime pipeline stage workspaceId={} stage={}", state.workspaceId(), stage);
        try {
            PipelineStageResult result = switch (stage) {
                case DISCOVERY -> discover(state);
                case MAVEN_ANALYSIS -> analyseMaven(state);
                case REPORT -> importReport(state);
                case CORRELATION -> correlate(state);
                case PLANNING -> plan(state);
                case UPDATE_ALL -> updateAll(state);
                case OVERRIDE_REVIEW -> overrideReview(state);
                case COMPACTING -> compacting(state);
                case APPLY -> apply(state);
                case PUBLISH -> publish(state);
                case SUMMARY -> summary(state);
            };
            if (!result.errors().isEmpty() && sourceTransaction != null) {
                rollbackTransactionSafely();
            }
            return result;
        } catch (RuntimeException exception) {
            rollbackTransactionSafely();
            rollbackBranchAfterFailure();
            throw exception;
        }
    }

    private PipelineStageResult discover(WorkspaceState state) {
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return discoverDotnet(state);
        discovered = discovery.discover(ProjectDiscoveryRequest.cli(repository(), configuration.projects(),
                configuration.folders(), configuration.skipProjects(), configuration.skipFolders()));
        List<String> resolvedProjects = discovered.projects().stream()
                .map(project -> project.coordinate().groupId() + ":" + project.coordinate().artifactId()
                        + ":" + project.coordinate().version() + " (" + project.pomPath() + ")")
                .toList();
        LOG.info("Resolved Maven project scope projects={} folders={} skipProjects={} skipFolders={} resolvedProjects={}",
                configuration.projects(), configuration.folders(), configuration.skipProjects(),
                configuration.skipFolders(), resolvedProjects);
        List<String> artifacts = List.of(path(state, "discovery.json").toString());
        writeJson(path(state, "discovery.json"), discovered.projects().stream().map(project -> Map.of(
                "groupId", project.coordinate().groupId(), "artifactId", project.coordinate().artifactId(),
                "version", project.coordinate().version(), "pomPath", project.pomPath().toString(),
                "packaging", project.packaging())).toList());
        LOG.info("Discovered Maven projects workspaceId={} projects={}", state.workspaceId(), discovered.projects().size());
        return PipelineStageResult.completed(artifacts.toArray(String[]::new));
    }

    private PipelineStageResult discoverDotnet(WorkspaceState state) {
        DotNetDiscoveryResult result = dotnetDiscovery.discover(new DotNetDiscoveryRequest(repository(), configuration.projects()));
        writeJson(path(state, "discovery.json"), result);
        LOG.info("Discovered .NET projects workspaceId={} projects={} configs={}", state.workspaceId(),
                result.projects().size(), result.configurationFiles().size());
        return new PipelineStageResult(List.of(path(state, "discovery.json").toString()),
                result.unsupportedProjects().stream().map(path -> issue("UNSUPPORTED_PROJECT_TYPE", path.toString(), "DISCOVERY")).toList(), List.of());
    }

    private PipelineStageResult analyseMaven(WorkspaceState state) {
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return analyseDotnet(state);
        ensureDiscovered();
        projectTrees.clear();
        planningProjects.clear();
        List<String> artifacts = new ArrayList<>();
        Path workspace = workspace(state);
        List<ProjectModel> projects = discovered.projects();
        LOG.info("Starting Maven analysis workspaceId={} projects={}", state.workspaceId(), projects.size());
        List<ProjectStateRequest> requests = projects.stream().map(project -> new ProjectStateRequest(
                project.coordinate().gav(), repository(), repository().resolve(project.pomPath()).normalize(),
                configuration.pomsRoot())).toList();
        List<ProjectState> states = projectStates.getAll(requests);
        EffectivePomJsonCodec effectiveCodec = new EffectivePomJsonCodec(files);
        DependencyTreeFileWriter treeWriter = new DependencyTreeFileWriter(files, mapper);
        for (int index = 0; index < states.size(); index++) {
            ProjectModel project = projects.get(index);
            ProjectState stateModel = states.get(index);
            String key = project.coordinate().gav();
            Path projectOutput = workspace.resolve("projects").resolve(safeFileName(key));
            Path effectiveOutput = projectOutput.resolve("effective-pom.json");
            Path treeOutput = projectOutput.resolve("dependency-tree.json");
            effectiveCodec.writeAtomically(effectiveOutput, stateModel.effectivePom());
            treeWriter.write(treeOutput, stateModel.dependencyTree());
            projectTrees.add(new ProjectTree(key, stateModel.pomFile(), stateModel.dependencyTree()));
            planningProjects.add(new PlanningProject(key, stateModel.pomFile(), stateModel.effectivePom(), true));
            artifacts.add(effectiveOutput.toString());
            artifacts.add(treeOutput.toString());
        }
        LOG.info("Maven analysis finished workspaceId={} projects={}", state.workspaceId(), projectTrees.size());
        return new PipelineStageResult(artifacts, List.of(), List.of());
    }

    private PipelineStageResult analyseDotnet(WorkspaceState state) {
        dotnetGraphs.clear();
        DotNetDiscoveryResult result = dotnetDiscovery.discover(new DotNetDiscoveryRequest(repository(), configuration.projects()));
        NuGetAssetsParser parser = new NuGetAssetsParser(files);
        List<String> artifacts = new ArrayList<>();
        for (DotNetProject project : result.projects()) {
            Path assets = project.projectPath().getParent() == null
                    ? Path.of("obj/project.assets.json") : project.projectPath().getParent().resolve("obj/project.assets.json");
            Path absolute = repository().resolve(assets);
            if (!files.exists(absolute)) {
                artifacts.add(absolute.toString());
                continue;
            }
            var graph = parser.parse(absolute);
            dotnetGraphs.add(new NuGetProjectGraph(project.projectPath().toString(), project.projectPath(), graph));
            Path output = workspace(state).resolve("projects").resolve(safeFileName(project.projectPath().toString()))
                    .resolve("dependency-graph.json");
            writeJson(output, graph);
            artifacts.add(output.toString());
        }
        return new PipelineStageResult(artifacts, List.of(), List.of());
    }

    private PipelineStageResult importReport(WorkspaceState state) {
        Path input = "owasp".equalsIgnoreCase(configuration.reportSource())
                ? generateOwaspReport(state) : reportInput(state);
        if (!Files.isRegularFile(input)) return failure("REPORT_NOT_FOUND", "Report file not found: " + input);
        ReportDocument document = new ReportDocument(read(input), input, reportHint());
        ReportImportResult result = importer.importReport(document);
        report = result.report();
        Path output = path(state, "report.json");
        new CanonicalReportStore(files).save(output, report);
        if (!result.errors().isEmpty()) {
            return new PipelineStageResult(List.of(output.toString()), issues(result.warnings(), "REPORT"),
                    result.errors().stream().map(message -> issue("REPORT_IMPORT_FAILED", message, "REPORT")).toList());
        }
        return new PipelineStageResult(List.of(input.toString(), output.toString()),
                issues(result.warnings(), "REPORT"), List.of());
    }

    private PipelineStageResult correlate(WorkspaceState state) {
        ensureReport(state);
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return correlateDotnet(state);
        ensureTrees(state);
        correlation = correlationService.correlate(report, projectTrees, configuration.updateLevel(),
                configuration.versionMatch());
        Path output = path(state, "correlations.json");
        files.writeAtomically(output, new CorrelationJsonCodec().write(correlation));
        return new PipelineStageResult(List.of(output.toString()),
                presentedCorrelationWarnings(correlation),
                correlation.errors().stream().map(message -> issue("CORRELATION_FAILED", message, "CORRELATION")).toList());
    }

    private PipelineStageResult correlateDotnet(WorkspaceState state) {
        correlation = nugetCorrelationService.correlate(report, dotnetGraphs, configuration.updateLevel());
        Path output = path(state, "correlations.json");
        files.writeAtomically(output, new CorrelationJsonCodec().write(correlation));
        return new PipelineStageResult(List.of(output.toString()),
                presentedCorrelationWarnings(correlation),
                correlation.errors().stream().map(message -> issue("CORRELATION_FAILED", message, "CORRELATION")).toList());
    }

    private List<WorkspaceState.Issue> presentedCorrelationWarnings(CorrelationResult result) {
        return result.warnings().stream()
                .map(message -> issue("CORRELATION_WARNING", message, "CORRELATION")).toList();
    }

    private PipelineStageResult overrideReview(WorkspaceState state) {
        ensurePlanningProjects(state);
        OverrideReviewService service = overrideReviewService(state);
        Path basePlanPath = path(state, "plan.json");
        if (Files.isRegularFile(basePlanPath)) {
            plan = planCodec.read(read(basePlanPath));
        }
        if (sourceTransaction == null) sourceTransaction = new PlanningSourceTransaction(files);
        if (plan != null && !plan.items().isEmpty()) {
            // A standalone review starts with an untouched transaction and must
            // apply the persisted plan first. When PLANNING or UPDATE_ALL has
            // already changed the sources, the shared transaction contains the
            // touched POMs and only the state refresh is needed.
            if (sourceTransaction.touched().isEmpty()) {
                PlanApplyResult temporary = applyInTransaction(plan);
                if (!temporary.summary().errors().isEmpty()) {
                    return new PipelineStageResult(List.of(basePlanPath.toString()), List.of(),
                            temporary.summary().errors().stream()
                                    .map(item -> issue(item.reason(), item.message(), "OVERRIDE_REVIEW")).toList());
                }
            }
            // Always rebuild effective POMs and dependency trees from the
            // current transaction state before reviewing overrides.
            PipelineStageResult refreshed = reanalyseAfterTransaction(state);
            if (!refreshed.errors().isEmpty()) return refreshed;
        }
        PlanningVersionCatalog versionCatalog = loadPlanningVersions(state, true, service);
        reviewedOverrides = service.review(planningProjects, projectTrees, versionCatalog.versions(),
                repository(), commitSha(), versionPolicy, sourceTransaction);
        // Disabled strategies affect execution only. The generated plan must remain complete
        // so it can be reviewed and applied again with a different decision.
        PlanDocument reviewPlan = service.reviewOnly(reviewedOverrides, repository(), commitSha(), configuration.updateLevel()).plan();
        plan = plan == null ? reviewPlan : appendPlans(plan, reviewPlan);
        Path reviewOutput = path(state, "override-review-result.json");
        writeJson(reviewOutput, reviewedOverrides);
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        return new PipelineStageResult(List.of(reviewOutput.toString(), output.toString()),
                reviewPlan.warnings().stream().map(item -> issue(item.reason(), item.message(), "OVERRIDE_REVIEW")).toList(),
                reviewPlan.errors().stream().map(item -> issue(item.reason(), item.message(), "OVERRIDE_REVIEW")).toList());
    }

    /** Compacts the cumulative plan after review; source edits have already been validated by review. */
    private PipelineStageResult compacting(WorkspaceState state) {
        if (plan == null) {
            Path planPath = path(state, "plan.json");
            if (!Files.isRegularFile(planPath)) return failure("PLAN_NOT_FOUND", "Plan file not found: " + planPath);
            plan = planCodec.read(read(planPath));
        }
        plan = compactPlan(plan);
        new pl.sca.fix.core.plan.PlanDocumentValidator().validate(plan);
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        LOG.info("Compacted cumulative plan workspaceId={} items={}", state.workspaceId(), plan.items().size());
        return PipelineStageResult.completed(output.toString());
    }

    private PipelineStageResult plan(WorkspaceState state) {
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return planDotnet(state);
        ensurePlanningProjects(state);
        PlanningVersionCatalog versionCatalog = loadPlanningVersions(state, false, null);
        if (configuration.reportSource() == null) {
            return failure("REPORT_REQUIRED", "Scan requires a report unless --update-all is enabled");
        }
        ensureReport(state);
        ensureTrees(state);
        ensureCorrelation(state);
        if (sourceTransaction == null) sourceTransaction = new PlanningSourceTransaction(files);
        TransactionalPlanningService.Request request = new TransactionalPlanningService.Request(
                report, correlation, planningProjects, projectTrees, versionCatalog, repository(),
                configuration.pomsRoot(), versionPolicy, commitSha(),
                configuration.parentPropertyOverrideStrategy(), configuration.skipLibraries(), configuration.apply(),
                configuration.validateChange());
        TransactionalPlanningService.Result result = transactionalPlanner.plan(request, sourceTransaction);
        plan = new PlanDocument(1, "plan-" + state.workspaceId(), Instant.now(),
                new pl.sca.fix.core.plan.PlanRepository(repository().toString(), commitSha()),
                configuration.updateLevel(), result.items(), result.warnings(), result.errors(),
                result.errors().isEmpty() ? "PLANNED" : "FAILED");
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        return new PipelineStageResult(List.of(output.toString()),
                plan.warnings().stream().map(item -> issue(item.reason(), item.message(), "PLANNING")).toList(),
                plan.errors().stream().map(item -> issue(item.reason(), item.message(), "PLANNING")).toList());
    }

    /** Builds and validates UPDATE_ALL after the report-driven plan is complete. */
    private PipelineStageResult updateAll(WorkspaceState state) {
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) {
            return PipelineStageResult.completed();
        }
        ensurePlanningProjects(state);
        if (plan == null) {
            Path planPath = path(state, "plan.json");
            if (Files.isRegularFile(planPath)) plan = planCodec.read(read(planPath));
        }
        /*
         * UPDATE_ALL is evaluated against the source state produced by the
         * report plan.  The report plan is applied only inside the same
         * transaction; the final plan still contains both sets of PLANNED
         * items and is applied once in the APPLY stage.
         */
        if (plan != null && !plan.items().isEmpty()) {
            PlanApplyResult reportApply = applyInTransaction(plan);
            if (!reportApply.summary().errors().isEmpty()) {
                return new PipelineStageResult(List.of(path(state, "plan.json").toString()), List.of(),
                        reportApply.summary().errors().stream()
                                .map(item -> issue(item.reason(), item.message(), "UPDATE_ALL")).toList());
            }
            PipelineStageResult refreshed = reanalyseAfterTransaction(state);
            if (!refreshed.errors().isEmpty()) return refreshed;
        }
        PlanningVersionCatalog versionCatalog = loadPlanningVersions(state, false, null);
        PlanDocument updateAllPlan = buildUpdateAllPlan(state, versionCatalog.versions());
        if (!updateAllPlan.items().isEmpty()) {
            PlanApplyResult updateApply = applyInTransaction(updateAllPlan);
            if (!updateApply.summary().errors().isEmpty()) {
                return new PipelineStageResult(List.of(path(state, "plan.json").toString()), List.of(),
                        updateApply.summary().errors().stream()
                                .map(item -> issue(item.reason(), item.message(), "UPDATE_ALL")).toList());
            }
            PipelineStageResult refreshed = reanalyseAfterTransaction(state);
            if (!refreshed.errors().isEmpty()) return refreshed;
        }
        plan = plan == null ? updateAllPlan : mergePlans(plan, updateAllPlan);
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        return new PipelineStageResult(List.of(output.toString()),
                updateAllPlan.warnings().stream().map(item -> issue(item.reason(), item.message(), "UPDATE_ALL")).toList(),
                updateAllPlan.errors().stream().map(item -> issue(item.reason(), item.message(), "UPDATE_ALL")).toList());
    }

    private PlanApplyResult applyInTransaction(PlanDocument candidate) {
        if (sourceTransaction == null) sourceTransaction = new PlanningSourceTransaction(files);
        return new pl.sca.fix.core.plan.PlanApplyService(files, git).apply(
                new PlanApplyRequest(candidate, repository(), configuration.ignoreLocalChanges(), true, false,
                        configuration.disabledStrategies(), configuration.skipLibraries()), sourceTransaction);
    }

    private PipelineStageResult reanalyseAfterTransaction(WorkspaceState state) {
        versionRequirements.invalidate();
        sourcePoms.clearCache();
        effectivePoms.invalidateAll();
        return analyseMaven(state);
    }

    private PipelineStageResult planDotnet(WorkspaceState state) {
        ensureReport(state);
        DotNetDiscoveryResult discoveredProjects = dotnetDiscovery.discover(
                new DotNetDiscoveryRequest(repository(), configuration.projects()));
        DotNetProjectParser parser = new DotNetProjectParser(files);
        NuGetVersionRepositoryClient versions = new NuGetVersionRepositoryClient();
        NuGetVersionRecommendationService recommender = new NuGetVersionRecommendationService();
        DotNetPlanService planner = new DotNetPlanService();
        String baseCommitSha = commitSha();
        List<pl.sca.fix.core.plan.PlanItem> items = new ArrayList<>();
        List<pl.sca.fix.core.plan.PlanIssue> warnings = new ArrayList<>();
        Map<String, DotNetProjectModel> models = new LinkedHashMap<>();
        for (DotNetProject project : discoveredProjects.projects()) {
            models.put(project.projectPath().toString(), parser.parse(repository(), project.projectPath(), project.configurationFiles()));
        }
        for (var library : report.vulnerableLibraries()) {
            if (!"nuget".equalsIgnoreCase(library.groupId())) continue;
            NuGetVersionResult result = versions.findVersions(library.artifactId(), List.of(), Duration.ofSeconds(30));
            for (NuGetProjectGraph graph : dotnetGraphs) {
                boolean present = graph.graph().byPackage().getOrDefault(library.artifactId(), List.of()).stream()
                        .anyMatch(occurrence -> occurrence.version().equals(library.version()));
                if (!present) continue;
                DotNetProjectModel model = models.get(graph.projectPath().toString());
                if (model == null) continue;
                DotNetPackageDeclaration declaration = model.packages().stream()
                        .filter(packageDeclaration -> packageDeclaration.packageId().equalsIgnoreCase(library.artifactId())
                                && library.version().equals(packageDeclaration.version()))
                        .findFirst().orElse(null);
                if (declaration == null) {
                    warnings.add(planner.transitiveWarning(library.artifactId(), graph.projectId()));
                    continue;
                }
                NuGetVersionRecommendation recommendation = recommender.recommend(declaration.version(), result.versions(),
                        configuration.updateLevel(), declaration.targetFramework());
                if (recommendation.targetVersion() == null) {
                    warnings.add(new pl.sca.fix.core.plan.PlanIssue("NO_VERSION_RECOMMENDATION",
                            "library=" + library.artifactId() + " currentVersion=" + declaration.version()));
                    continue;
                }
                String finding = library.cve().isEmpty() ? library.artifactId() : library.cve().get(0);
                String projectPath = repository().resolve(model.projectPath()).normalize().toString();
                items.add(planner.plan(model, declaration, recommendation.targetVersion(), finding,
                        files.sha256(Path.of(projectPath)), baseCommitSha));
            }
        }
        items = new ArrayList<>(items.stream().collect(java.util.stream.Collectors.toMap(
                item -> item.project().pomPath() + "|" + item.artifact().artifactId(), item -> item,
                (left, right) -> left, LinkedHashMap::new)).values());
        plan = new PlanDocument(1, "dotnet-" + state.workspaceId(), Instant.now(),
                new pl.sca.fix.core.plan.PlanRepository(repository().toString(), commitSha()),
                configuration.updateLevel(), items, warnings, List.of(), "PLANNED");
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        return new PipelineStageResult(List.of(output.toString()),
                warnings.stream().map(item -> issue(item.reason(), item.message(), "PLANNING")).toList(), List.of());
    }

    private boolean isUpdateAll() {
        return configuration.updateAll();
    }

    private PlanDocument buildUpdateAllPlan(WorkspaceState state,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions) {
        PlanDocument updatePlan = new UpdateAllPlanner(files, projectStates).plan(planningProjects, versions, repository(), commitSha(),
                versionPolicy.normalPolicy(), configuration.skipLibraries());
        LOG.info("UPDATE_ALL planning completed workspaceId={} sourceProjects={} planned={}", state.workspaceId(),
                planningProjects.size(), updatePlan.items().size());
        return updatePlan;
    }

    private static PlanDocument mergePlans(PlanDocument first, PlanDocument second) {
        return compactPlan(appendPlans(first, second));
    }

    private static PlanDocument appendPlans(PlanDocument first, PlanDocument second) {
        List<pl.sca.fix.core.plan.PlanItem> all = new ArrayList<>(first.items());
        all.addAll(second.items());
        List<pl.sca.fix.core.plan.PlanIssue> warnings = new ArrayList<>(first.warnings());
        second.warnings().forEach(issue -> { if (!warnings.contains(issue)) warnings.add(issue); });
        List<pl.sca.fix.core.plan.PlanIssue> errors = new ArrayList<>(first.errors());
        second.errors().forEach(issue -> { if (!errors.contains(issue)) errors.add(issue); });
        String status = all.isEmpty() ? first.status() : "PLANNED";
        return compactPlan(new PlanDocument(first.schemaVersion(), first.planId(), first.createdAt(), first.repository(),
                first.updateLevel(), all, warnings, errors, status));
    }

    private static PlanDocument compactPlan(PlanDocument source) {
        List<pl.sca.fix.core.plan.PlanItem> all = new ArrayList<>(source.items());
        Map<String, List<pl.sca.fix.core.plan.PlanItem>> grouped = new LinkedHashMap<>();
        all.forEach(item -> grouped.computeIfAbsent(planChangeKey(item), ignored -> new ArrayList<>()).add(item));
        Map<String, pl.sca.fix.core.plan.PlanItem> items = new LinkedHashMap<>();
        grouped.forEach((key, group) -> items.put(key, compactItems(key, group)));
        return new PlanDocument(source.schemaVersion(), source.planId(), source.createdAt(), source.repository(),
                source.updateLevel(), List.copyOf(items.values()), source.warnings(), source.errors(), source.status());
    }

    private static pl.sca.fix.core.plan.PlanItem compactItems(String key,
            List<pl.sca.fix.core.plan.PlanItem> group) {
        if (group.size() == 1) return group.get(0);
        List<pl.sca.fix.core.plan.PlanItem> candidates = group.stream()
                .filter(item -> item.targetVersion() != null && !item.targetVersion().isBlank())
                .toList();
        // A remove followed by an accepted add/update at the same location is
        // represented by the final update. All candidates were already checked
        // against their own update/reject policies before this point.
        pl.sca.fix.core.plan.PlanItem selected = candidates.isEmpty()
                ? group.get(0)
                : candidates.stream().max((left, right) -> {
                    int versionComparison = pl.sca.fix.core.maven.MavenVersionComparator.compareVersions(
                            left.targetVersion(), right.targetVersion());
                    return versionComparison != 0
                            ? versionComparison
                            : Integer.compare(compactionPriority(left), compactionPriority(right));
                }).orElse(group.get(0));
        if (candidates.size() > 1 || (candidates.size() == 1 && group.size() > 1)) {
            LOG.info("Compacted plan items location={} candidates={} selectedTarget={}", key,
                    group.size(), selected.targetVersion());
        }
        return preserveBaselineContext(selected, group);
    }

    private static pl.sca.fix.core.plan.PlanItem preserveBaselineContext(
            pl.sca.fix.core.plan.PlanItem selected,
            List<pl.sca.fix.core.plan.PlanItem> group) {
        if (!"REMOVE_VERSION".equalsIgnoreCase(selected.strategy())) return selected;
        pl.sca.fix.core.plan.PlanItem baseline = group.stream()
                .filter(item -> !"REMOVE_VERSION".equalsIgnoreCase(item.strategy()))
                .findFirst().orElse(null);
        if (baseline == null) return selected;

        Map<String, String> details = new LinkedHashMap<>(baseline.details());
        details.putAll(selected.details());
        for (String key : List.of("sourceSection", "sourceCoordinates", "sourcePomPath",
                "versionExpression", "affectedLibraries", "affectedCves", "occurrencePaths",
                "sourceOwnership", "propertyOwnership")) {
            if (baseline.details().containsKey(key)) details.put(key, baseline.details().get(key));
        }
        List<pl.sca.fix.core.plan.PlanIssue> warnings = new ArrayList<>(baseline.warnings());
        selected.warnings().forEach(issue -> { if (!warnings.contains(issue)) warnings.add(issue); });
        return new pl.sca.fix.core.plan.PlanItem(selected.itemId(), selected.project(), selected.artifact(),
                baseline.currentVersion(), selected.targetVersion(), selected.strategy(),
                selected.finding() == null ? baseline.finding() : selected.finding(),
                baseline.pomSha256(), baseline.baseCommitSha(), selected.status(), warnings,
                selected.errors(), details, selected.errorMessage(), selected.vulnerableArtifact(),
                selected.directRoot());
    }

    static String planChangeKey(pl.sca.fix.core.plan.PlanItem item) {
        String property = item.details().getOrDefault("propertyName", "");
        String strategy = item.strategy() == null ? "" : item.strategy().toUpperCase();
        String coordinates = item.artifact().groupId() + ":" + item.artifact().artifactId();
        String scope = switch (strategy) {
            case "REMOVE_PROPERTY", "PROPERTY", "PARENT_PROPERTY_OVERRIDE" ->
                    "property:" + (property.isBlank() ? "?" : property);
            case "REMOVE_DEPENDENCY_MANAGEMENT", "DEPENDENCY_MANAGEMENT" ->
                    "dependencyManagement:" + coordinates;
            case "UPGRADE_PARENT", "UPGRADE_EXT_PARENT" ->
                    "parent:" + coordinates + ":" + item.details().getOrDefault("targetElements", "");
            case "REMOVE_VERSION", "DIRECT_DEPENDENCY", "CVE_OVERRIDE" ->
                    "dependencies:" + coordinates;
            default -> strategy + ":" + coordinates + ":"
                    + item.details().getOrDefault("targetElements", "");
        };
        return item.project().pomPath() + "|" + scope;
    }

    private static int compactionPriority(pl.sca.fix.core.plan.PlanItem item) {
        return switch (item.strategy().toUpperCase()) {
            case "REMOVE_VERSION" -> 100;
            case "REMOVE_PROPERTY", "REMOVE_DEPENDENCY_MANAGEMENT" -> 90;
            default -> 0;
        };
    }

    private static boolean isExternalParent(EffectivePom pom, EffectivePom.Dependency parent) {
        return pom.pomChain().stream().noneMatch(source -> source.local()
                && source.groupId().equals(parent.groupId())
                && source.artifactId().equals(parent.artifactId())
                && source.version().equals(parent.version()));
    }

    private OverrideReviewService overrideReviewService(WorkspaceState state) {
        return new OverrideReviewService(files, maven, workspace(state).resolve("planning"), projectStates);
    }

    private PlanningOverrideReviewResult loadOverrideReview(WorkspaceState state, OverrideReviewService service,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions) {
        if (reviewedOverrides != null) return reviewedOverrides;
        Path file = path(state, "override-review-result.json");
        if (Files.isRegularFile(file)) {
            try {
                reviewedOverrides = mapper.readValue(files.readBytes(file), PlanningOverrideReviewResult.class);
                return reviewedOverrides;
            } catch (Exception exception) {
                LOG.warn("Unable to read persisted override-review result path={} message={}", file, exception.getMessage());
            }
        }
        reviewedOverrides = service.review(planningProjects, projectTrees, versions,
                repository(), commitSha(), versionPolicy, null);
        writeJson(file, reviewedOverrides);
        return reviewedOverrides;
    }

    private PlanningVersionCatalog loadPlanningVersions(WorkspaceState state,
            boolean includeOverrideReview, OverrideReviewService overrideReviewService) {
        Set<String> keys = new java.util.TreeSet<>();
        PlanningVersionContextIndex contextIndex = PlanningVersionContextIndex.build(planningProjects);
        Set<String> localProjectKeys = planningProjects.stream()
                .map(project -> project.effectivePom().groupId() + ":" + project.effectivePom().artifactId())
                .collect(java.util.stream.Collectors.toSet());
        for (PlanningProject project : planningProjects) {
            EffectivePom pom = project.effectivePom();
            EffectivePom.Dependency parent = pom.parent();
            if (parent != null && isExternalParent(pom, parent)) keys.add(parent.groupId() + ":" + parent.artifactId());
            pom.dependencyManagement().stream().filter(item -> item.version() != null
                    && "pom".equalsIgnoreCase(item.type()) && "import".equalsIgnoreCase(item.scope())
                    && !localProjectKeys.contains(item.key()))
                    .forEach(item -> keys.add(item.key()));
            if (isUpdateAll()) {
                sourcePoms.read(project.pomPath()).dependencies().stream()
                        .filter(dependency -> dependency.version() != null && !dependency.version().isBlank())
                        .map(PomSourceModelReader.DependencyDefinition::key)
                        .filter(key -> key.contains(":") && !key.startsWith("null:"))
                        .filter(key -> !localProjectKeys.contains(key))
                        .forEach(keys::add);
            }
        }
        if (report != null) report.vulnerableLibraries().forEach(library ->
                keys.add(library.groupId() + ":" + library.artifactId()));
        addDirectTransitiveFallbackKeys(keys, localProjectKeys);
        keys.addAll(versionRequirements.directTransitiveCoordinates(correlation, projectTrees,
                planningProjects, repository()));
        if (includeOverrideReview && overrideReviewService != null)
            keys.addAll(overrideReviewService.versionKeysForReview(planningProjects, projectTrees));

        keys.addAll(versionRequirements.sharedPropertyCoordinates(report, correlation, planningProjects, repository()));
        keys.addAll(versionRequirements.importedBomCoordinates(planningProjects));
        // Imported BOM declarations inherited from an external parent are not
        // present in the selected project's source POM. Resolve the source
        // parent chain through the shared state provider so the BOM coordinate
        // is available for version recommendation without rebuilding an
        // effective POM.
        planningProjects.stream()
                .flatMap(project -> java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(project.pomPath()),
                        projectStates.parentChain(project.pomPath(), repository()).stream()))
                .filter(Objects::nonNull)
                .flatMap(pom -> projectStates.findImportedBoms(pom).stream())
                .map(PomSourceModelReader.DependencyDefinition::key)
                .filter(key -> key.contains(":") && !key.startsWith("null:"))
                .forEach(keys::add);

        VersionCacheService cache = new VersionCacheService(files, new MavenMetadataClient(),
                () -> Instant.now(Clock.systemUTC()), configuration.pomsRoot().resolveSibling("versions"),
                Duration.ofMinutes(10), proxy());
        VersionInfoTtl ttl = VersionInfoTtl.parse(configuration.versionInfoTtl());
        List<MavenRepositorySpec> repositories = List.of(new MavenRepositorySpec("central", CENTRAL, true, true));
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = new LinkedHashMap<>();
        Map<String, List<String>> unavailable = new LinkedHashMap<>();
        LOG.info("Preparing planning version cache coordinates={}", keys.size());
        int total = keys.size();
        List<String> orderedKeys = List.copyOf(keys);
        int workers = Math.max(1, Math.min(configuration.threads(), orderedKeys.size()));
        LOG.info("Planning version cache loading in parallel coordinates={} threads={}", total, workers);
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        try {
            List<Future<VersionLookupOutcome>> futures = new ArrayList<>();
            for (int index = 0; index < orderedKeys.size(); index++) {
                int position = index + 1;
                String key = orderedKeys.get(index);
                futures.add(executor.submit(() -> loadPlanningVersion(key, position, total, contextIndex,
                        cache, ttl, repositories)));
            }
            // Futures are consumed in the sorted key order, so the resulting
            // catalog remains deterministic even though lookups run in parallel.
            for (Future<VersionLookupOutcome> future : futures) {
                VersionLookupOutcome outcome = future.get();
                versions.put(outcome.key(), outcome.versions());
                if (outcome.versions().isEmpty() && !outcome.warnings().isEmpty()) {
                    unavailable.put(outcome.key(), outcome.warnings());
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Planning version cache loading was interrupted", interrupted);
        } catch (ExecutionException failure) {
            throw new IllegalStateException("Unable to load planning version metadata", failure.getCause());
        } finally {
            executor.shutdown();
        }
        return new PlanningVersionCatalog(versions, keys, unavailable, true);
    }

    /** Loads one coordinate; independent lookups are safe to execute concurrently. */
    private VersionLookupOutcome loadPlanningVersion(String key, int index, int total,
            PlanningVersionContextIndex contextIndex, VersionCacheService cache,
            VersionInfoTtl ttl, List<MavenRepositorySpec> repositories) {
        long startedAt = System.nanoTime();
        LOG.info("Planning version cache ({}/{}) loading metadata coordinate={}", index, total, key);
        String[] coordinates = key.split(":", 2);
        EffectivePom effectivePom = contextIndex.dependencyContext(key);
        List<MavenRepositorySpec> parentRepositories = contextIndex.repositoriesForExternalParent(key, repositories);
        var result = parentRepositories != null
                ? cache.findVersions(coordinates[0], coordinates[1], parentRepositories, ttl, Duration.ofSeconds(30))
                : effectivePom == null
                ? cache.findVersions(coordinates[0], coordinates[1], repositories, ttl, Duration.ofSeconds(30))
                : cache.findVersions(coordinates[0], coordinates[1], effectivePom, repositories, ttl, Duration.ofSeconds(30));
        long elapsedMs = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
        if (result.versions().isEmpty() && !result.warnings().isEmpty()) {
            LOG.warn("Planning version cache ({}/{}) unavailable coordinate={} elapsedMs={} reasons={}",
                    index, total, key, elapsedMs, result.warnings());
        } else LOG.info("Planning version cache ({}/{}) loaded coordinate={} candidates={} elapsedMs={}",
                index, total, key, result.versions().size(), elapsedMs);
        return new VersionLookupOutcome(key, result.versions(), result.warnings());
    }

    /**
     * Direct-transitive planning needs version metadata for the first direct
     * dependency in a matched occurrence, even when that dependency itself is
     * not vulnerable and therefore is absent from the report.  Without this
     * key the fallback can only retain CVE_OVERRIDE because no recommendation
     * can be calculated for the direct dependency.
     */
    private void addDirectTransitiveFallbackKeys(Set<String> keys, Set<String> localProjectKeys) {
        if (correlation == null || correlation.entries() == null) return;
        Map<String, ProjectTree> treesByProject = projectTrees.stream()
                .collect(java.util.stream.Collectors.toMap(ProjectTree::projectId, item -> item,
                        (first, ignored) -> first));
        for (CorrelationEntry entry : correlation.entries()) {
            if (entry.status() != CorrelationStatus.MATCHED) continue;
            for (var occurrence : entry.occurrences()) {
                ProjectTree projectTree = treesByProject.get(occurrence.projectId());
                DependencyTreeNode direct = projectTree == null ? null
                        : firstDependencyNode(projectTree.tree().root(), occurrence.vulnerableNodeId());
                if (direct == null) continue;
                String key = direct.coordinate().groupId() + ":" + direct.coordinate().artifactId();
                if (!localProjectKeys.contains(key)) keys.add(key);
            }
        }
    }

    private static DependencyTreeNode firstDependencyNode(DependencyTreeNode root, String nodeId) {
        if (root == null || nodeId == null || nodeId.isBlank()) return null;
        String first = nodeId.contains(".") ? nodeId.substring(0, nodeId.indexOf('.')) : nodeId;
        try {
            int index = Integer.parseInt(first);
            return index >= 0 && index < root.children().size() ? root.children().get(index) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private PipelineStageResult apply(WorkspaceState state) {
        Path planPath = configuration.plan() == null ? path(state, "plan.json") : Path.of(configuration.plan());
        if (!Files.isRegularFile(planPath)) return failure("PLAN_NOT_FOUND", "Plan file not found: " + planPath);
        try {
            prepareTargetBranch();
        } catch (RuntimeException exception) {
            return failure("BRANCH_PREPARATION_FAILED", safeMessage(exception));
        }
        plan = planCodec.read(read(planPath));
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return applyDotnet(state);
        if (sourceTransaction == null) sourceTransaction = new PlanningSourceTransaction(files);
        if (sourceTransaction != null) {
            Set<Path> temporaryChanges = sourceTransaction.changedSources();
            sourceTransaction.rollbackToInitial();
            projectStates.purgeCache(temporaryChanges);
        }
        // UPDATE_ALL items were planned after earlier temporary edits.  Their
        // semantic change is still valid, but the apply preflight must compare
        // against the original checkout hash, not the temporary one.
        plan = rebasePlanHashes(plan);
        PlanApplyResult result = new pl.sca.fix.core.plan.PlanApplyService(files, git)
                .apply(new PlanApplyRequest(plan, repository(), configuration.ignoreLocalChanges(), sourceTransaction != null, false,
                        configuration.disabledStrategies(), configuration.skipLibraries()), sourceTransaction);
        plan = result.plan();
        Path output = writeAppliedPlan(state);
        files.writeAtomically(path(state, "diff.patch"), result.summary().diff().getBytes(StandardCharsets.UTF_8));
        writeJson(path(state, "apply-summary.json"), result.summary());
        List<WorkspaceState.Issue> errors = result.summary().errors().stream()
                .map(item -> issue(item.reason(), item.message(), "APPLY")).toList();
        List<String> artifacts = new ArrayList<>(List.of(output.toString(), path(state, "diff.patch").toString(),
                path(state, "apply-summary.json").toString()));
        if (errors.isEmpty()) {
            Set<Path> changed = sourceTransaction == null ? Set.of() : sourceTransaction.changedSources();
            if (sourceTransaction != null) sourceTransaction.commit();
            projectStates.purgeCache(changed);
        } else if (sourceTransaction != null) {
            Set<Path> changed = sourceTransaction.changedSources();
            sourceTransaction.rollback();
            projectStates.purgeCache(changed);
        }
        if (!errors.isEmpty()) rollbackBranchAfterFailure();
        return new PipelineStageResult(artifacts, List.of(), errors);
    }

    private PlanDocument rebasePlanHashes(PlanDocument source) {
        if (sourceTransaction == null) return source;
        List<pl.sca.fix.core.plan.PlanItem> items = source.items().stream().map(item -> {
            Path pom = repository().resolve(Path.of(item.project().pomPath())).normalize();
            String originalHash = sourceTransaction.originalHash(pom);
            return originalHash == null ? item : new pl.sca.fix.core.plan.PlanItem(item.itemId(), item.project(),
                    item.artifact(), item.currentVersion(), item.targetVersion(), item.strategy(), item.finding(),
                    originalHash, item.baseCommitSha(), item.status(), item.warnings(), item.errors(),
                    item.details(), item.errorMessage(), item.vulnerableArtifact(), item.directRoot());
        }).toList();
        return new PlanDocument(source.schemaVersion(), source.planId(), source.createdAt(), source.repository(),
                source.updateLevel(), items, source.warnings(), source.errors(), source.status());
    }

    private PipelineStageResult applyDotnet(WorkspaceState state) {
        List<pl.sca.fix.core.plan.PlanItem> updated = new ArrayList<>();
        List<pl.sca.fix.core.plan.PlanApplyItemResult> results = new ArrayList<>();
        List<pl.sca.fix.core.plan.PlanIssue> errors = new ArrayList<>();
        DotNetProjectEditor editor = new DotNetProjectEditor(files);
        for (var item : plan.items()) {
            if (configuration.disabledStrategies().stream().anyMatch(value -> value.equalsIgnoreCase(item.strategy()))) {
                updated.add(copyDotnetItem(item, "SKIPPED", null));
                results.add(new pl.sca.fix.core.plan.PlanApplyItemResult(item.itemId(), "SKIPPED", false, "", "Strategy disabled: " + item.strategy()));
                continue;
            }
            try {
                Path source = repository().resolve(Path.of(requiredDetail(item, "sourceFile"))).normalize();
                String property = item.details().get("propertyName");
                DotNetChangeLocation location = new DotNetChangeLocation(Path.of(requiredDetail(item, "sourceFile")),
                        requiredDetail(item, "sourceElement"), "null".equals(property) ? null : property, null);
                editor.apply(new DotNetEditRequest(source, location, item.artifact().artifactId(),
                        item.currentVersion(), item.targetVersion(), null));
                updated.add(copyDotnetItem(item, "APPLIED", null));
                results.add(new pl.sca.fix.core.plan.PlanApplyItemResult(item.itemId(), "APPLIED", true, "", null));
            } catch (RuntimeException exception) {
                String message = safeMessage(exception);
                updated.add(copyDotnetItem(item, "FAILED", message));
                results.add(new pl.sca.fix.core.plan.PlanApplyItemResult(item.itemId(), "FAILED", false, "", message));
                errors.add(new pl.sca.fix.core.plan.PlanIssue("DOTNET_APPLY_FAILED", "itemId=" + item.itemId() + " " + message));
            }
        }
        String status = errors.isEmpty() ? "APPLIED" : "FAILED";
        plan = new PlanDocument(plan.schemaVersion(), plan.planId(), plan.createdAt(), plan.repository(), plan.updateLevel(),
                updated, plan.warnings(), errors, status);
        Path output = writeAppliedPlan(state);
        var summary = new pl.sca.fix.core.plan.PlanApplySummary(plan.planId(), status, plan.items().size(),
                (int) results.stream().filter(item -> "APPLIED".equals(item.status())).count(),
                (int) results.stream().filter(item -> "FAILED".equals(item.status())).count(),
                (int) results.stream().filter(item -> "SKIPPED".equals(item.status())).count(),
                configuration.ignoreLocalChanges(), false, "", results, errors);
        writeJson(path(state, "apply-summary.json"), summary);
        if (!errors.isEmpty()) rollbackBranchAfterFailure();
        return new PipelineStageResult(List.of(output.toString(), path(state, "apply-summary.json").toString()),
                List.of(), errors.stream().map(item -> issue(item.reason(), item.message(), "APPLY")).toList());
    }

    /**
     * Persists the result in the workspace and, for standalone {@code apply --plan},
     * also updates the plan file selected by the user. The latter is the source
     * rendered by the CLI and used to calculate the final result code.
     */
    private Path writeAppliedPlan(WorkspaceState state) {
        byte[] content = planCodec.write(plan);
        Path workspaceOutput = path(state, "plan.json");
        files.writeAtomically(workspaceOutput, content);
        if (configuration.plan() != null) {
            Path selectedPlan = Path.of(configuration.plan()).toAbsolutePath().normalize();
            if (!selectedPlan.equals(workspaceOutput.toAbsolutePath().normalize()))
                files.writeAtomically(selectedPlan, content);
        }
        return workspaceOutput;
    }

    private static String requiredDetail(pl.sca.fix.core.plan.PlanItem item, String key) {
        String value = item.details().get(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing PlanItem detail: " + key);
        return value;
    }

    private static pl.sca.fix.core.plan.PlanItem copyDotnetItem(pl.sca.fix.core.plan.PlanItem item, String status, String error) {
        return new pl.sca.fix.core.plan.PlanItem(item.itemId(), item.project(), item.artifact(), item.currentVersion(),
                item.targetVersion(), item.strategy(), item.finding(), item.pomSha256(), item.baseCommitSha(), status,
                item.warnings(), item.errors(), item.details(), error, item.vulnerableArtifact(), item.directRoot());
    }

    private PipelineStageResult publish(WorkspaceState state) {
        if (plan == null) {
            Path planPath = path(state, "plan.json");
            if (Files.isRegularFile(planPath)) plan = planCodec.read(read(planPath));
        }
        if (plan == null) return failure("PLAN_NOT_FOUND", "No plan available for publish");
        List<PlanTableRenderer.PlanRow> appliedRows = appliedRows(plan);
        if (appliedRows.isEmpty()) {
            finishBranch();
            return failure("NO_CHANGES_TO_PUBLISH", "The plan contains no applied items");
        }
        List<Path> poms = plan.items().stream().filter(item -> "APPLIED".equalsIgnoreCase(item.status()))
                .map(item -> repository().resolve(item.project().pomPath()).normalize())
                .distinct().toList();
        GitStatus before = git.status(repository());
        if (!poms.isEmpty()) git.add(repository(), poms);
        GitStatus after = git.status(repository());
        if (after.clean()) {
            finishBranch();
            return failure("NO_CHANGES_TO_PUBLISH", "The plan did not change any tracked files");
        }
        String commitMessage = commitMessage(state, plan, appliedRows);
        String commit = configuration.commit()
                ? git.commit(repository(), commitMessage)
                : after.commitSha();
        if (configuration.pushMode() != null) {
            String branch = configuration.branch() == null || configuration.branch().isBlank()
                    ? git.status(repository()).branch() : configuration.branch();
            git.push(repository(), branch, GitPushMode.parse(configuration.pushMode()));
        }
        files.writeAtomically(path(state, "published-commit.txt"), commit.getBytes(StandardCharsets.UTF_8));
        finishBranch();
        return PipelineStageResult.completed(path(state, "published-commit.txt").toString());
    }

    private List<PlanTableRenderer.PlanRow> appliedRows(PlanDocument plan) {
        return plan.items().stream()
                .filter(item -> "APPLIED".equalsIgnoreCase(item.status()))
                .map(item -> new PlanTableRenderer.PlanRow(
                        propertyOrArtifact(item),
                        item.currentVersion(), item.targetVersion(), item.project().artifactId(), item.strategy(),
                        item.status()))
                .toList();
    }

    /** Presents the changed property instead of one affected artifact in applied summaries. */
    private static String propertyOrArtifact(PlanItem item) {
        String property = item.details().get("propertyName");
        if (("PROPERTY".equalsIgnoreCase(item.strategy())
                || "PARENT_PROPERTY_OVERRIDE".equalsIgnoreCase(item.strategy()))
                && property != null && !property.isBlank()) return property;
        return item.artifact().groupId() + ":" + item.artifact().artifactId();
    }

    private String commitMessage(WorkspaceState state, PlanDocument plan,
                                 List<PlanTableRenderer.PlanRow> rows) {
        GitStatus status = git.status(repository());
        String currentBranch = baseBranch == null || baseBranch.isBlank() ? status.branch() : baseBranch;
        String targetBranch = configuration.branch() == null || configuration.branch().isBlank()
                ? status.branch() : configuration.branch();
        String currentCommit = baseCommitSha;
        if ((currentCommit == null || currentCommit.isBlank()) && !state.repositories().isEmpty())
            currentCommit = state.repositories().get(0).baseCommitSha();
        return CommitMessageRenderer.render(configuration.commitMessagePattern(), plan.planId(), rows,
                currentBranch, targetBranch, currentCommit, Clock.systemDefaultZone());
    }

    private void prepareTargetBranch() {
        if (configuration.branch() == null || configuration.branch().isBlank() || branchPrepared) return;
        GitStatus status = git.status(repository());
        baseBranch = status.branch();
        baseCommitSha = status.commitSha();
        baseWasClean = status.clean();
        if (baseBranch == null || baseBranch.isBlank())
            throw new IllegalStateException("Cannot manage target branch in detached HEAD state");
        if (configuration.branch().equals(baseBranch)) {
            branchPrepared = true;
            return;
        }
        if (git.localBranchExists(repository(), configuration.branch()))
            git.deleteBranch(repository(), configuration.branch());
        git.createBranch(repository(), configuration.branch());
        branchPrepared = true;
        LOG.info("Prepared target branch target={} base={}", configuration.branch(), baseBranch);
    }

    private void finishBranch() {
        if (!branchPrepared || baseBranch == null || baseBranch.isBlank()) return;
        if (!baseBranch.equals(git.status(repository()).branch())) git.checkoutBranch(repository(), baseBranch);
        LOG.info("Restored base branch base={} target={}", baseBranch, configuration.branch());
    }

    private void rollbackBranchAfterFailure() {
        if (!branchPrepared) return;
        try {
            GitStatus status = git.status(repository());
            // Only reset a checkout that was clean before branch preparation. This avoids
            // destroying user changes when --ignore-local-changes was explicitly used.
            if (baseCommitSha != null && baseWasClean) git.resetHard(repository(), baseCommitSha);
            if (baseBranch != null && !baseBranch.equals(status.branch())) git.checkoutBranch(repository(), baseBranch);
        } catch (RuntimeException rollbackError) {
            LOG.error("Unable to rollback branch operation base={} target={} message={}",
                    baseBranch, configuration.branch(), rollbackError.getMessage());
        } finally {
            branchPrepared = false;
        }
    }

    private PipelineStageResult summary(WorkspaceState state) {
        if (!configuration.apply() && configuration.command() != CliCommand.APPLY && sourceTransaction != null)
            rollbackTransaction();
        return PipelineStageResult.completed(path(state, "summary.txt").toString());
    }

    private void rollbackTransaction() {
        PlanningSourceTransaction transaction = sourceTransaction;
        if (transaction == null) return;
        try {
            if (transaction.state() == PlanningSourceTransaction.State.OPEN) transaction.rollback();
        } finally {
            sourceTransaction = null;
        }
    }

    private void rollbackTransactionSafely() {
        try {
            rollbackTransaction();
        } catch (RuntimeException exception) {
            // A failed hash check deliberately leaves the backup in place for
            // --repair rather than overwriting a user's external edit.
            LOG.error("Unable to rollback planning transaction; backup was retained message={}",
                    safeMessage(exception));
        }
    }

    private void ensureDiscovered() {
        if (discovered == null) discovered = discovery.discover(ProjectDiscoveryRequest.cli(repository(), configuration.projects(),
                configuration.folders(), configuration.skipProjects(), configuration.skipFolders()));
    }

    private void ensureTrees(WorkspaceState state) {
        if (!projectTrees.isEmpty()) return;
        Path discoveryFile = path(state, "discovery.json");
        if (Files.isRegularFile(discoveryFile)) {
            try {
                var entries = mapper.readTree(read(discoveryFile));
                for (var entry : entries) {
                    String groupId = entry.path("groupId").asText();
                    String artifactId = entry.path("artifactId").asText();
                    String version = entry.path("version").asText();
                    String pomText = entry.path("pomPath").asText();
                    ArtifactCoordinate coordinate = new ArtifactCoordinate(groupId, artifactId, version);
                    String key = coordinate.gav();
                    Path output = workspace(state).resolve("projects").resolve(safeFileName(key))
                            .resolve("dependency-tree.json");
                    if (!Files.isRegularFile(output)) continue;
                    Path pom = Path.of(pomText);
                    if (!pom.isAbsolute()) pom = repository().resolve(pom);
                    projectTrees.add(new ProjectTree(key, pom, new JsonDependencyTreeParser(mapper, files)
                            .parse(output, coordinate)));
                }
            } catch (Exception exception) {
                throw new PortException(PortException.Kind.CONFLICT,
                        "Unable to restore Maven dependency trees from workspace", exception);
            }
        }
        if (projectTrees.isEmpty()) throw new PortException(PortException.Kind.CONFLICT,
                "Maven dependency trees are not available; run Maven analysis first");
    }

    private void ensureReport(WorkspaceState state) {
        if (report != null) return;
        Path file = path(state, "report.json");
        if (Files.isRegularFile(file)) report = new CanonicalReportStore(files).load(file);
        else throw new PortException(PortException.Kind.NOT_FOUND, "Canonical report not found: " + file);
    }

    private void ensureCorrelation(WorkspaceState state) {
        if (correlation != null) return;
        Path file = path(state, "correlations.json");
        if (Files.isRegularFile(file)) correlation = new CorrelationJsonCodec().read(read(file));
        else throw new PortException(PortException.Kind.NOT_FOUND, "Correlation result not found: " + file);
    }

    private void ensurePlanningProjects(WorkspaceState state) {
        if (planningProjects.isEmpty()) {
            ensureDiscovered();
            for (ProjectModel project : discovered.projects()) {
                Path pom = repository().resolve(project.pomPath()).normalize();
                Path json = configuration.pomsRoot().resolve(project.coordinate().groupId())
                        .resolve(project.coordinate().artifactId()).resolve(project.coordinate().version()).resolve("effective-pom.json");
                if (Files.isRegularFile(json)) {
                    planningProjects.add(new PlanningProject(project.coordinate().gav(), pom,
                            new EffectivePomJsonCodec(files).read(json), true));
                }
            }
            if (planningProjects.isEmpty()) analyseMaven(state);
        }
    }

    private Path reportInput(WorkspaceState state) {
        if (configuration.reportInput() != null) return Path.of(configuration.reportInput()).toAbsolutePath().normalize();
        return path(state, "report.json");
    }

    private static String safeMessage(RuntimeException exception) {
        return exception.getMessage() == null || exception.getMessage().isBlank()
                ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private Path generateOwaspReport(WorkspaceState state) {
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) {
            return generateDotnetOwaspReport(state);
        }
        ensureDiscovered();
        Path pom = aggregatePom();
        Path outputDirectory = workspace(state).resolve("reports").resolve("owasp");
        files.createDirectories(outputDirectory);
        LOG.info("Generating OWASP report source=owasp pom={} workspace={} outputDirectory={} pluginVersion={} format={}",
                pom, workspace(state), outputDirectory, configuration.dependencyCheckVersion(), "json");
        String apiKey = configuration.nvdApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            apiKey = System.getenv("NVD_API_KEY");
            if (apiKey == null || apiKey.isBlank()) {
                LOG.warn("nvdApiKey was not supplied; NVD registry downloads may be slower or rate limited");
                apiKey = null;
            }
        }
        MavenOwaspReportRequest request = new MavenOwaspReportRequest(
                pom, outputDirectory, configuration.dependencyCheckVersion(),
                configuration.nvdApiServerId(), configuration.ossIndexServerId(), apiKey);
        maven.generateOwaspReport(request);
        LOG.info("OWASP report generated workspaceId={} output={} status=COMPLETED", state.workspaceId(), request.outputFile());
        return request.outputFile();
    }

    private Path generateDotnetOwaspReport(WorkspaceState state) {
        Path repository = repository();
        Path outputDirectory = workspace(state).resolve("reports").resolve("owasp");
        String apiKey = configuration.nvdApiKey();
        if (apiKey == null || apiKey.isBlank()) apiKey = System.getenv("NVD_API_KEY");
        Path json = new DotNetOwaspReportGenerator(processes, isWindows()).generate(repository, outputDirectory, apiKey);
        LOG.info("OWASP report generated workspaceId={} output={} status=COMPLETED", state.workspaceId(), json);
        return json;
    }

    private Path aggregatePom() {
        Path repositoryPom = repository().resolve("pom.xml").normalize();
        if (Files.isRegularFile(repositoryPom)) return repositoryPom;
        return discovered.projects().stream()
                .map(project -> repository().resolve(project.pomPath()).normalize())
                .min(java.util.Comparator.comparingInt(path -> path.getNameCount()))
                .orElseThrow(() -> new PortException(PortException.Kind.NOT_FOUND,
                        "No Maven POM available for OWASP report generation"));
    }

    String reportHint() {
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return "dotnet";
        return configuration.reportSource() == null ? null : configuration.reportSource();
    }

    private Path repository() { return Path.of(configuration.repository()).toAbsolutePath().normalize(); }
    private String commitSha() { return git.currentCommitSha(repository()); }
    private ProxySettings proxy() {
        if (configuration.proxyHost() != null) {
            return new ProxySettings(configuration.proxyHost(), configuration.proxyPort(),
                    configuration.proxyUsername(), configuration.proxyPassword());
        }
        return new MavenSettingsProxyResolver().resolve().orElse(null);
    }

    private Path workspace(WorkspaceState state) { return configuration.workspaceRoot().resolve(state.workspaceId()).toAbsolutePath().normalize(); }
    private Path path(WorkspaceState state, String name) { return workspace(state).resolve(name); }
    private byte[] read(Path path) { return files.readBytes(path); }

    private void writeJson(Path path, Object value) {
        try { files.writeAtomically(path, mapper.writeValueAsBytes(value)); }
        catch (Exception exception) { throw new PortException(PortException.Kind.IO, "Unable to write JSON: " + path, exception); }
    }

    private static String safeFileName(String value) { return value.replaceAll("[^A-Za-z0-9._-]", "_"); }
    private static boolean isWindows() { return System.getProperty("os.name", "").toLowerCase().contains("win"); }

    private PipelineStageResult failure(String code, String message) {
        return new PipelineStageResult(List.of(), List.of(), List.of(issue(code, message, null)));
    }

    private static WorkspaceState.Issue issue(String code, String message, String stage) {
        return new WorkspaceState.Issue(code, message, stage, Instant.now());
    }

    private static List<WorkspaceState.Issue> issues(List<String> messages, String stage) {
        return messages == null ? List.of() : messages.stream()
                .map(message -> issue("WARNING", message, stage)).toList();
    }

    /** Keeps one version lookup result tied to its coordinate for deterministic collection. */
    private record VersionLookupOutcome(String key,
            List<VersionCacheDocument.VersionEntry> versions, List<String> warnings) {
    }
}
