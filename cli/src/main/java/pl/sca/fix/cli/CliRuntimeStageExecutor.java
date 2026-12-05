package pl.sca.fix.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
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
import pl.sca.fix.core.maven.EffectivePomCache;
import pl.sca.fix.core.maven.EffectivePomCacheRequest;
import pl.sca.fix.core.maven.EffectivePomJsonCodec;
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
import pl.sca.fix.core.model.ProjectModel;
import pl.sca.fix.core.model.ArtifactCoordinate;
import pl.sca.fix.core.plan.AmbiguousStrategy;
import pl.sca.fix.core.plan.AutomaticPlanningResult;
import pl.sca.fix.core.plan.CustomUpdateLevelRules;
import pl.sca.fix.core.plan.ManagedExternalProjectRules;
import pl.sca.fix.core.plan.UpdateLevelPatternRules;
import pl.sca.fix.core.plan.PlanningService;
import pl.sca.fix.core.plan.PlanningVersionRequirements;
import pl.sca.fix.core.plan.PlanningVersionCatalog;
import pl.sca.fix.core.plan.PlanningOverrideReviewResult;
import pl.sca.fix.core.plan.PlanApplyRequest;
import pl.sca.fix.core.plan.PlanApplyResult;
import pl.sca.fix.core.plan.PlanDocument;
import pl.sca.fix.core.plan.PlanDocumentJsonCodec;
import pl.sca.fix.core.plan.PlanningProject;
import pl.sca.fix.core.plan.PomSourceModelReader;
import pl.sca.fix.core.plan.UpgradeAllPlanner;
import pl.sca.fix.core.pipeline.PipelineStageExecutor;
import pl.sca.fix.core.pipeline.PipelineStageResult;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.GitPort;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenOwaspReportRequest;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.VersionLookupRequest.ProxySettings;
import pl.sca.fix.core.port.ProcessRunnerPort;
import pl.sca.fix.core.port.ReportDocument;
import pl.sca.fix.core.report.CanonicalReportStore;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationJsonCodec;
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
    private final EffectivePomCache effectivePoms;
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
        this.effectivePoms = new EffectivePomCache(files, maven);
        this.versionRequirements = new PlanningVersionRequirements(files);
        this.sourcePoms = new PomSourceModelReader(files, true);
    }

    @Override
    public PipelineStageResult execute(WorkspaceState.Stage stage, WorkspaceState state) {
        LOG.info("Executing runtime pipeline stage workspaceId={} stage={}", state.workspaceId(), stage);
        return switch (stage) {
            case DISCOVERY -> discover(state);
            case MAVEN_ANALYSIS -> analyseMaven(state);
            case REPORT -> importReport(state);
            case CORRELATION -> correlate(state);
            case OVERRIDE_REVIEW -> overrideReview(state);
            case PLANNING -> plan(state);
            case APPLY -> apply(state);
            case PUBLISH -> publish(state);
            case SUMMARY -> summary(state);
        };
    }

    private PipelineStageResult discover(WorkspaceState state) {
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return discoverDotnet(state);
        discovered = discovery.discover(ProjectDiscoveryRequest.cli(repository(), configuration.projects()));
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
        ExecutorService executor = Executors.newFixedThreadPool(Math.min(configuration.threads(),
                Math.max(1, projects.size())));
        try {
            List<Future<MavenAnalysisResult>> futures = new ArrayList<>();
            for (int index = 0; index < projects.size(); index++) {
                final int projectIndex = index;
                ProjectModel project = projects.get(index);
                futures.add(executor.submit(() -> analyseProject(projectIndex, projects.size(), project, workspace)));
            }
            RuntimeException firstFailure = null;
            for (Future<MavenAnalysisResult> future : futures) {
                try {
                    MavenAnalysisResult result = future.get();
                    projectTrees.add(result.projectTree());
                    planningProjects.add(result.planningProject());
                    artifacts.addAll(result.artifacts());
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Maven analysis interrupted", exception);
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause();
                    if (firstFailure == null) {
                        firstFailure = cause instanceof RuntimeException runtimeException
                                ? runtimeException : new IllegalStateException("Maven analysis failed", cause);
                    }
                }
            }
            if (firstFailure != null) throw firstFailure;
        } finally {
            executor.shutdown();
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

    private MavenAnalysisResult analyseProject(int index, int total, ProjectModel project, Path workspace) {
        String key = project.coordinate().gav();
        long startedAt = System.nanoTime();
        LOG.info("Maven analysis ({}/{}) starting project={} pom={}", index + 1, total, key, project.pomPath());
        try {
            Path pom = repository().resolve(project.pomPath()).normalize();
            Path projectOutput = workspace.resolve("projects").resolve(safeFileName(key));
            Path treeOutput = projectOutput.resolve("dependency-tree.json");
            LOG.info("Maven analysis ({}/{}) generating effective POM project={}", index + 1, total, key);
            EffectivePomCache.Loaded loaded = effectivePoms.load(new EffectivePomCacheRequest(
                    repository(), pom, configuration.pomsRoot(), false));
            LOG.info("Maven analysis ({}/{}) generating dependency tree project={}", index + 1, total, key);
            var treeResult = maven.generateDependencyTree(new MavenDependencyTreeRequest(pom, treeOutput, null, false));
            ProjectTree projectTree = new ProjectTree(key, pom, new JsonDependencyTreeParser(mapper, files)
                    .parse(treeResult.outputFile(), project.coordinate()));
            PlanningProject planningProject = new PlanningProject(key, pom, loaded.model(), true);
            LOG.info("Maven analysis ({}/{}) completed project={} elapsedMs={}", index + 1, total, key,
                    Duration.ofNanos(System.nanoTime() - startedAt).toMillis());
            return new MavenAnalysisResult(projectTree, planningProject,
                    List.of(loaded.paths().json().toString(), treeOutput.toString()));
        } catch (RuntimeException exception) {
            LOG.error("Maven analysis ({}/{}) failed project={} elapsedMs={} message={}", index + 1, total, key,
                    Duration.ofNanos(System.nanoTime() - startedAt).toMillis(), safeMessage(exception));
            throw exception;
        }
    }

    private record MavenAnalysisResult(ProjectTree projectTree, PlanningProject planningProject,
                                       List<String> artifacts) { }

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
        correlation = correlationService.correlate(report, projectTrees, configuration.updateLevel());
        Path output = path(state, "correlations.json");
        files.writeAtomically(output, new CorrelationJsonCodec().write(correlation));
        return new PipelineStageResult(List.of(output.toString()),
                correlation.warnings().stream().map(message -> issue("CORRELATION_WARNING", message, "CORRELATION")).toList(),
                correlation.errors().stream().map(message -> issue("CORRELATION_FAILED", message, "CORRELATION")).toList());
    }

    private PipelineStageResult correlateDotnet(WorkspaceState state) {
        correlation = nugetCorrelationService.correlate(report, dotnetGraphs, configuration.updateLevel());
        Path output = path(state, "correlations.json");
        files.writeAtomically(output, new CorrelationJsonCodec().write(correlation));
        return new PipelineStageResult(List.of(output.toString()),
                correlation.warnings().stream().map(message -> issue("CORRELATION_WARNING", message, "CORRELATION")).toList(),
                correlation.errors().stream().map(message -> issue("CORRELATION_FAILED", message, "CORRELATION")).toList());
    }

    private PipelineStageResult overrideReview(WorkspaceState state) {
        ensurePlanningProjects(state);
        PlanningService service = planningService(state);
        PlanningVersionCatalog versionCatalog = loadPlanningVersions(state, service, true);
        reviewedOverrides = service.reviewOverrides(planningProjects, projectTrees, versionCatalog.versions(),
                repository(), commitSha(), configuration.cveOverrideUpdateLevel(),
                UpdateLevelPatternRules.parse(configuration.cveOverrideUpdateLevelPatterns()));
        // Disabled strategies affect execution only. The generated plan must remain complete
        // so it can be reviewed and applied again with a different decision.
        plan = service.reviewOnly(reviewedOverrides, repository(), commitSha(), configuration.updateLevel()).plan();
        Path reviewOutput = path(state, "override-review-result.json");
        writeJson(reviewOutput, reviewedOverrides);
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        return new PipelineStageResult(List.of(reviewOutput.toString(), output.toString()),
                plan.warnings().stream().map(item -> issue(item.reason(), item.message(), "OVERRIDE_REVIEW")).toList(),
                plan.errors().stream().map(item -> issue(item.reason(), item.message(), "OVERRIDE_REVIEW")).toList());
    }

    private PipelineStageResult plan(WorkspaceState state) {
        if (isUpgradeAll()) return planUpgradeAll(state);
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return planDotnet(state);
        ensureReport(state);
        ensureTrees(state);
        ensureCorrelation(state);
        ensurePlanningProjects(state);
        PlanningService service = planningService(state);
        PlanningVersionCatalog versionCatalog = loadPlanningVersions(state, service,
                configuration.overrideReview());
        PlanningOverrideReviewResult review = configuration.overrideReview()
                ? loadOverrideReview(state, service, versionCatalog.versions()) : null;
        AutomaticPlanningResult result = service.plan(report, correlation, planningProjects, projectTrees,
                versionCatalog, repository(), commitSha(), configuration.updateLevel(),
                configuration.cveOverrideUpdateLevel(), AmbiguousStrategy.parse(configuration.ambiguousStrategy()),
                configuration.parentPropertyOverrideStrategy(), configuration.overrideReview(), review,
                CustomUpdateLevelRules.parse(configuration.customUpdateLevels()),
                CustomUpdateLevelRules.parse(configuration.cveOverrideCustomUpdateLevels()),
                UpdateLevelPatternRules.parse(configuration.updateLevelPatterns()),
                UpdateLevelPatternRules.parse(configuration.cveOverrideUpdateLevelPatterns()),
                ManagedExternalProjectRules.parse(configuration.managedExternalProjects()));
        plan = result.plan();
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        return new PipelineStageResult(List.of(output.toString()),
                plan.warnings().stream().map(item -> issue(item.reason(), item.message(), "PLANNING")).toList(),
                plan.errors().stream().map(item -> issue(item.reason(), item.message(), "PLANNING")).toList());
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

    private boolean isUpgradeAll() {
        return configuration.command() == CliCommand.UPGRADE || configuration.upgradeAll();
    }

    private PipelineStageResult planUpgradeAll(WorkspaceState state) {
        ensurePlanningProjects(state);
        PlanningVersionCatalog catalog = loadPlanningVersions(state, planningService(state), false);
        plan = new UpgradeAllPlanner(files).plan(planningProjects, catalog.versions(), repository(), commitSha(),
                configuration.updateLevel());
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        LOG.info("UPGRADE_ALL planning completed workspaceId={} sourceProjects={} planned={}", state.workspaceId(),
                planningProjects.size(), plan.items().size());
        return new PipelineStageResult(List.of(output.toString()),
                plan.warnings().stream().map(item -> issue(item.reason(), item.message(), "PLANNING")).toList(),
                plan.errors().stream().map(item -> issue(item.reason(), item.message(), "PLANNING")).toList());
    }

    private static boolean isExternalParent(EffectivePom pom, EffectivePom.Dependency parent) {
        return pom.pomChain().stream().noneMatch(source -> source.local()
                && source.groupId().equals(parent.groupId())
                && source.artifactId().equals(parent.artifactId())
                && source.version().equals(parent.version()));
    }

    private PlanningService planningService(WorkspaceState state) {
        return new PlanningService(files, maven, workspace(state).resolve("planning"), versionRequirements);
    }

    private PlanningOverrideReviewResult loadOverrideReview(WorkspaceState state, PlanningService service,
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
        reviewedOverrides = service.reviewOverrides(planningProjects, projectTrees, versions,
                repository(), commitSha(), configuration.cveOverrideUpdateLevel(),
                UpdateLevelPatternRules.parse(configuration.cveOverrideUpdateLevelPatterns()));
        writeJson(file, reviewedOverrides);
        return reviewedOverrides;
    }

    private PlanningVersionCatalog loadPlanningVersions(WorkspaceState state,
            PlanningService service, boolean includeOverrideReview) {
        Set<String> keys = new java.util.TreeSet<>();
        PlanningVersionContextIndex contextIndex = PlanningVersionContextIndex.build(planningProjects);
        for (PlanningProject project : planningProjects) {
            EffectivePom pom = project.effectivePom();
            EffectivePom.Dependency parent = pom.parent();
            if (parent != null && isExternalParent(pom, parent)) keys.add(parent.groupId() + ":" + parent.artifactId());
            pom.dependencyManagement().stream().filter(item -> item.version() != null
                    && "pom".equalsIgnoreCase(item.type()) && "import".equalsIgnoreCase(item.scope()))
                    .forEach(item -> keys.add(item.key()));
            if (isUpgradeAll()) {
                sourcePoms.read(project.pomPath()).dependencies().stream()
                        .filter(dependency -> dependency.version() != null && !dependency.version().isBlank())
                        .map(PomSourceModelReader.DependencyDefinition::key)
                        .filter(key -> key.contains(":") && !key.startsWith("null:"))
                        .forEach(keys::add);
            }
        }
        if (report != null) report.vulnerableLibraries().forEach(library ->
                keys.add(library.groupId() + ":" + library.artifactId()));
        if (includeOverrideReview) keys.addAll(service.overrideReviewer().versionKeysForReview(planningProjects, projectTrees));

        keys.addAll(versionRequirements.sharedPropertyCoordinates(report, correlation, planningProjects, repository()));
        keys.addAll(versionRequirements.importedBomCoordinates(planningProjects));

        VersionCacheService cache = new VersionCacheService(files, new MavenMetadataClient(),
                () -> Instant.now(Clock.systemUTC()), configuration.pomsRoot().resolveSibling("versions"),
                Duration.ofMinutes(10), proxy());
        VersionInfoTtl ttl = VersionInfoTtl.parse(configuration.versionInfoTtl());
        List<MavenRepositorySpec> repositories = List.of(new MavenRepositorySpec("central", CENTRAL, true, true));
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = new LinkedHashMap<>();
        Map<String, List<String>> unavailable = new LinkedHashMap<>();
        LOG.info("Preparing planning version cache coordinates={}", keys.size());
        int total = keys.size();
        int index = 0;
        for (String key : keys) {
            index++;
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
            versions.put(key, result.versions());
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
            if (result.versions().isEmpty() && !result.warnings().isEmpty()) {
                unavailable.put(key, result.warnings());
                LOG.warn("Planning version cache ({}/{}) unavailable coordinate={} elapsedMs={} reasons={}",
                        index, total, key, elapsedMs, result.warnings());
            } else LOG.info("Planning version cache ({}/{}) loaded coordinate={} candidates={} elapsedMs={}",
                    index, total, key, result.versions().size(), elapsedMs);
        }
        return new PlanningVersionCatalog(versions, keys, unavailable, true);
    }

    private PipelineStageResult apply(WorkspaceState state) {
        Path planPath = configuration.plan() == null ? path(state, "plan.json") : Path.of(configuration.plan());
        if (!Files.isRegularFile(planPath)) return failure("PLAN_NOT_FOUND", "Plan file not found: " + planPath);
        plan = planCodec.read(read(planPath));
        if (configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET) return applyDotnet(state);
        PlanApplyResult result = new pl.sca.fix.core.plan.PlanApplyService(files, git)
                .apply(new PlanApplyRequest(plan, repository(), configuration.ignoreLocalChanges(), false, false,
                        configuration.disabledStrategies(), configuration.skipLibraries()));
        plan = result.plan();
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        files.writeAtomically(path(state, "diff.patch"), result.summary().diff().getBytes(StandardCharsets.UTF_8));
        writeJson(path(state, "apply-summary.json"), result.summary());
        List<WorkspaceState.Issue> errors = result.summary().errors().stream()
                .map(item -> issue(item.reason(), item.message(), "APPLY")).toList();
        List<String> artifacts = new ArrayList<>(List.of(output.toString(), path(state, "diff.patch").toString(),
                path(state, "apply-summary.json").toString()));
        if (result.summary().applied() > 0) {
            try {
                artifacts.addAll(refreshAnalysisAfterApply(state, plan));
            } catch (RuntimeException exception) {
                LOG.error("Post-apply Maven analysis failed workspaceId={} message={}", state.workspaceId(),
                        exception.getMessage());
                errors = new ArrayList<>(errors);
                errors.add(issue("POST_APPLY_ANALYSIS_FAILED", safeMessage(exception), "APPLY"));
            }
        }
        return new PipelineStageResult(artifacts, List.of(), errors);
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
        Path output = path(state, "plan.json");
        files.writeAtomically(output, planCodec.write(plan));
        var summary = new pl.sca.fix.core.plan.PlanApplySummary(plan.planId(), status, plan.items().size(),
                (int) results.stream().filter(item -> "APPLIED".equals(item.status())).count(),
                (int) results.stream().filter(item -> "FAILED".equals(item.status())).count(),
                (int) results.stream().filter(item -> "SKIPPED".equals(item.status())).count(),
                configuration.ignoreLocalChanges(), false, "", results, errors);
        writeJson(path(state, "apply-summary.json"), summary);
        return new PipelineStageResult(List.of(output.toString(), path(state, "apply-summary.json").toString()),
                List.of(), errors.stream().map(item -> issue(item.reason(), item.message(), "APPLY")).toList());
    }

    private static String requiredDetail(pl.sca.fix.core.plan.PlanItem item, String key) {
        String value = item.details().get(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing PlanItem detail: " + key);
        return value;
    }

    private static pl.sca.fix.core.plan.PlanItem copyDotnetItem(pl.sca.fix.core.plan.PlanItem item, String status, String error) {
        return new pl.sca.fix.core.plan.PlanItem(item.itemId(), item.project(), item.artifact(), item.currentVersion(),
                item.targetVersion(), item.strategy(), item.finding(), item.pomSha256(), item.baseCommitSha(), status,
                item.warnings(), item.errors(), item.details(), error);
    }

    /** Refreshes Maven models after edits so follow-up planning sees the applied state. */
    private List<String> refreshAnalysisAfterApply(WorkspaceState state, PlanDocument appliedPlan) {
        List<String> artifacts = new ArrayList<>();
        Set<Path> refreshed = new java.util.LinkedHashSet<>();
        for (var item : appliedPlan.items()) {
            if (!"APPLIED".equalsIgnoreCase(item.status())) continue;
            Path pom = repository().resolve(item.project().pomPath()).normalize();
            if (!pom.startsWith(repository()) || !refreshed.add(pom)) continue;
            EffectivePomCache.Loaded loaded = effectivePoms.load(new EffectivePomCacheRequest(
                    repository(), pom, configuration.pomsRoot(), true));
            artifacts.add(loaded.paths().xml().toString());
            artifacts.add(loaded.paths().json().toString());
            replacePlanningProject(pom, loaded.model());

            String key = loaded.model().groupId() + ":" + loaded.model().artifactId() + ":"
                    + loaded.model().version();
            Path treeOutput = workspace(state).resolve("projects").resolve(safeFileName(key))
                    .resolve("dependency-tree.json");
            var treeResult = maven.generateDependencyTree(new MavenDependencyTreeRequest(pom, treeOutput, null, false));
            ProjectTree tree = new ProjectTree(key, pom, new JsonDependencyTreeParser(mapper, files)
                    .parse(treeResult.outputFile(), new ArtifactCoordinate(loaded.model().groupId(),
                            loaded.model().artifactId(), loaded.model().version())));
            projectTrees.removeIf(existing -> existing.pomPath().toAbsolutePath().normalize().equals(pom));
            projectTrees.add(tree);
            artifacts.add(treeOutput.toString());
            LOG.info("Refreshed Maven analysis after apply pom={} effectivePom={} dependencyTree={}",
                    pom, loaded.paths().json(), treeOutput);
        }
        return artifacts;
    }

    private void replacePlanningProject(Path pom, EffectivePom model) {
        for (int index = 0; index < planningProjects.size(); index++) {
            PlanningProject project = planningProjects.get(index);
            if (project.pomPath().toAbsolutePath().normalize().equals(pom)) {
                planningProjects.set(index, new PlanningProject(project.projectId(), project.pomPath(), model,
                        project.editable()));
                return;
            }
        }
    }

    private PipelineStageResult publish(WorkspaceState state) {
        if (plan == null) {
            Path planPath = path(state, "plan.json");
            if (Files.isRegularFile(planPath)) plan = planCodec.read(read(planPath));
        }
        if (plan == null) return failure("PLAN_NOT_FOUND", "No plan available for publish");
        List<Path> poms = plan.items().stream().map(item -> repository().resolve(item.project().pomPath()).normalize())
                .distinct().toList();
        git.add(repository(), poms);
        String commit = git.commit(repository(), "Apply SCA fix plan " + plan.planId());
        if (configuration.pushBranch() != null && !configuration.pushBranch().isBlank()) {
            git.push(repository(), configuration.pushBranch());
        }
        files.writeAtomically(path(state, "published-commit.txt"), commit.getBytes(StandardCharsets.UTF_8));
        return PipelineStageResult.completed(path(state, "published-commit.txt").toString());
    }

    private PipelineStageResult summary(WorkspaceState state) {
        return PipelineStageResult.completed(path(state, "summary.txt").toString());
    }

    private void ensureDiscovered() {
        if (discovered == null) discovered = discovery.discover(ProjectDiscoveryRequest.cli(repository(), configuration.projects()));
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
}
