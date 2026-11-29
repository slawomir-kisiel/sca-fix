package pl.sca.fix.uibackend.workspace;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Service;
import pl.sca.fix.core.discovery.ProjectDiscoveryRequest;
import pl.sca.fix.core.discovery.ProjectDiscoveryService;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.EffectivePomCache;
import pl.sca.fix.core.maven.EffectivePomCacheRequest;
import pl.sca.fix.core.maven.JsonDependencyTreeParser;
import pl.sca.fix.core.maven.MavenMetadataClient;
import pl.sca.fix.core.maven.MavenRepositorySpec;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionCacheService;
import pl.sca.fix.core.maven.VersionInfoTtl;
import pl.sca.fix.core.model.ProjectModel;
import pl.sca.fix.core.plan.AmbiguousStrategy;
import pl.sca.fix.core.plan.AutomaticPlanningResult;
import pl.sca.fix.core.plan.PlanningProject;
import pl.sca.fix.core.plan.PlanningService;
import pl.sca.fix.core.plan.VersionSource;
import pl.sca.fix.core.plan.VersionSourceResolver;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.GitPort;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.VersionLookupRequest;
import pl.sca.fix.core.report.CanonicalReportJsonCodec;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationJsonCodec;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;
import pl.sca.fix.uibackend.config.WorkspaceConfiguration;
import pl.sca.fix.uibackend.config.WorkspaceConfigurationService;

/** UI job adapter around the same source-aware planner used by the CLI. */
@Service
public class AutomaticPlanningService {
    private static final String CENTRAL = "https://repo.maven.apache.org/maven2";
    private final WorkspaceRepository workspaces;
    private final ProjectDiscoveryService discovery;
    private final WorkspaceConfigurationService configurations;
    private final MavenPort maven;
    private final GitPort git;
    private final FileSystemPort files = new NioFileSystemAdapter();
    private final ConcurrentMap<UUID, PlanningJob> jobs = new ConcurrentHashMap<>();

    public AutomaticPlanningService(WorkspaceRepository workspaces, ProjectDiscoveryService discovery,
                                    WorkspaceConfigurationService configurations, MavenPort maven, GitPort git) {
        this.workspaces = workspaces;
        this.discovery = discovery;
        this.configurations = configurations;
        this.maven = maven;
        this.git = git;
    }

    public PlanningJob start(UUID workspaceId, List<String> libraries) {
        WorkspaceEntity workspace = workspace(workspaceId);
        UUID id = UUID.randomUUID();
        PlanningJob job = new PlanningJob(id, workspaceId, "QUEUED", 0, 0, null, null, Instant.now(), null);
        jobs.put(id, job);
        CompletableFuture.runAsync(() -> execute(id, workspace, libraries));
        return job;
    }

    public PlanningJob get(UUID id) {
        PlanningJob job = jobs.get(id);
        if (job == null) throw new WorkspaceException("PLANNING_JOB_NOT_FOUND", "Planning job not found: " + id);
        return job;
    }

    private void execute(UUID id, WorkspaceEntity workspace, List<String> requestedLibraries) {
        jobs.computeIfPresent(id, (key, job) -> job.running());
        try {
            Path repository = Path.of(workspace.getRepositoryPath()).toAbsolutePath().normalize();
            WorkspaceConfiguration config = configurations.get(workspace.getId());
            Path reports = repository.resolve("target/scafix/reports");
            CanonicalScanReport report = new CanonicalReportJsonCodec().read(
                    Files.readAllBytes(reports.resolve("canonical-report.json")));
            CorrelationResult correlation = new CorrelationJsonCodec().read(
                    Files.readAllBytes(reports.resolve("correlation.json")));
            if (requestedLibraries != null && !requestedLibraries.isEmpty()) {
                Set<String> requested = Set.copyOf(requestedLibraries);
                List<VulnerableLibrary> selected = report.vulnerableLibraries().stream()
                        .filter(library -> requested.contains(key(library))).toList();
                Set<String> selectedKeys = selected.stream().map(AutomaticPlanningService::key)
                        .collect(java.util.stream.Collectors.toSet());
                report = new CanonicalScanReport(report.schemaVersion(), report.status(), report.metadata(), selected,
                        report.cves(), report.warnings(), report.errors());
                correlation = new CorrelationResult(correlation.schemaVersion(), correlation.entries().stream()
                        .filter(entry -> selectedKeys.contains(entry.libraryKey())).toList(),
                        correlation.warnings(), correlation.errors());
            }

            List<ProjectModel> discoveredProjects = discovery.discover(
                    ProjectDiscoveryRequest.cli(repository, List.of("*"))).projects();
            List<PlanningProject> planningProjects = loadPlanningProjects(repository, discoveredProjects, config);
            List<ProjectTree> trees = loadTrees(repository, discoveredProjects, config);
            Map<String, List<VersionCacheDocument.VersionEntry>> versions = loadVersions(repository, config,
                    report, correlation, planningProjects, trees);
            String commitSha = git.currentCommitSha(repository);
            PlanningService planner = new PlanningService(files, maven,
                    repository.resolve("target/scafix/ui-planning-probes"));
            AutomaticPlanningResult result = planner.plan(report, correlation, planningProjects, trees, versions,
                    repository, commitSha, UpdateLevel.parse(config.updateLevel()),
                    UpdateLevel.parse(config.cveOverrideUpdateLevel()), AmbiguousStrategy.parse(config.ambiguousStrategy()),
                    config.parentPropertyOverrideStrategy(), false, null);
            Path output = reports.resolve("plan.json");
            Files.write(output, new pl.sca.fix.core.plan.PlanDocumentJsonCodec().write(result.plan()));
            jobs.computeIfPresent(id, (key, job) -> job.completed(result.summary().plannedItems(),
                    result.summary().skippedItems(), output.toString(), Instant.now()));
        } catch (Exception exception) {
            jobs.computeIfPresent(id, (key, job) -> job.failed(exception.getMessage(), Instant.now()));
        }
    }

    private List<PlanningProject> loadPlanningProjects(Path repository, List<ProjectModel> projects,
                                                       WorkspaceConfiguration config) {
        EffectivePomCache cache = new EffectivePomCache(files, maven);
        Path cacheRoot = repository.resolve("target/scafix/ui-planning-poms");
        Set<String> editable = Set.copyOf(config.editableProjects());
        List<PlanningProject> result = new ArrayList<>();
        for (ProjectModel project : projects) {
            Path pom = repository.resolve(project.pomPath()).toAbsolutePath().normalize();
            EffectivePom effective = cache.load(new EffectivePomCacheRequest(repository, pom, cacheRoot, false)).model();
            String coordinate = project.coordinate().groupId() + ":" + project.coordinate().artifactId();
            boolean canEdit = editable.contains("*") || editable.contains(coordinate);
            result.add(new PlanningProject(project.coordinate().gav(), pom, effective, canEdit));
        }
        return List.copyOf(result);
    }

    private List<ProjectTree> loadTrees(Path repository, List<ProjectModel> projects, WorkspaceConfiguration config)
            throws java.io.IOException {
        Path analysisRoot = repository.resolve("target/scafix/ui-analysis");
        if (!Files.isDirectory(analysisRoot))
            throw new WorkspaceException("MAVEN_ANALYSIS_REQUIRED", "Run Maven analysis before planning");
        Set<String> selectedProjects = Set.copyOf(config.analysisProjects());
        Map<String, ProjectModel> byId = projects.stream().collect(java.util.stream.Collectors.toMap(
                project -> project.coordinate().gav(), project -> project, (left, right) -> left));
        JsonDependencyTreeParser parser = new JsonDependencyTreeParser();
        List<ProjectTree> result = new ArrayList<>();
        try (var paths = Files.walk(analysisRoot)) {
            for (Path path : paths.filter(item -> item.getFileName().toString().equals("dependency-tree.json")).sorted().toList()) {
                var tree = parser.parse(path);
                String id = tree.root().coordinate().gav();
                ProjectModel project = byId.get(id);
                if (project == null) continue;
                String coordinate = project.coordinate().groupId() + ":" + project.coordinate().artifactId();
                if (!selectedProjects.contains("*") && !selectedProjects.contains(coordinate)) continue;
                result.add(new ProjectTree(id, repository.resolve(project.pomPath()).normalize(), tree));
            }
        }
        if (result.isEmpty()) throw new WorkspaceException("MAVEN_ANALYSIS_REQUIRED", "Run Maven analysis before planning");
        return List.copyOf(result);
    }

    private Map<String, List<VersionCacheDocument.VersionEntry>> loadVersions(Path repository,
            WorkspaceConfiguration config, CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, List<ProjectTree> trees) {
        Set<String> keys = new java.util.TreeSet<>();
        Map<String, EffectivePom> metadataSources = new LinkedHashMap<>();
        for (PlanningProject project : projects) {
            EffectivePom pom = project.effectivePom();
            EffectivePom.Dependency parent = pom.parent();
            if (parent != null && pom.pomChain().stream().noneMatch(source -> source.local()
                    && source.groupId().equals(parent.groupId()) && source.artifactId().equals(parent.artifactId())
                    && source.version().equals(parent.version()))) keys.add(parent.key());
            java.util.stream.Stream.concat(pom.dependencies().stream(), pom.dependencyManagement().stream())
                    .forEach(dependency -> metadataSources.putIfAbsent(dependency.key(), pom));
            pom.dependencyManagement().stream().filter(dependency -> "pom".equalsIgnoreCase(dependency.type())
                    && "import".equalsIgnoreCase(dependency.scope())).forEach(dependency -> keys.add(dependency.key()));
        }
        report.vulnerableLibraries().forEach(library -> keys.add(library.groupId() + ":" + library.artifactId()));
        VersionSourceResolver sources = new VersionSourceResolver(files);
        Set<String> properties = new LinkedHashSet<>();
        Map<String, PlanningProject> projectsById = projects.stream().collect(java.util.stream.Collectors.toMap(
                PlanningProject::projectId, project -> project, (left, right) -> left));
        Map<String, ProjectTree> treesById = trees.stream().collect(java.util.stream.Collectors.toMap(
                ProjectTree::projectId, tree -> tree, (left, right) -> left));
        Map<String, pl.sca.fix.core.report.CorrelationEntry> correlationByLibrary = correlation.entries().stream()
                .collect(java.util.stream.Collectors.toMap(pl.sca.fix.core.report.CorrelationEntry::libraryKey,
                        entry -> entry, (left, right) -> left));
        for (VulnerableLibrary library : report.vulnerableLibraries()) {
            String libraryKey = key(library);
            var entry = correlationByLibrary.get(libraryKey);
            if (entry == null) continue;
            for (DependencyTreeOccurrence occurrence : entry.occurrences()) {
                PlanningProject project = projectsById.get(occurrence.projectId());
                if (project == null || !treesById.containsKey(occurrence.projectId())) continue;
                VersionSource source = sources.resolve(library, project, projects, repository);
                if (source.propertyName() != null) properties.add(source.propertyName());
            }
        }
        for (PlanningProject project : projects) {
            java.util.stream.Stream.concat(project.effectivePom().dependencies().stream(),
                            project.effectivePom().dependencyManagement().stream())
                    .filter(dependency -> properties.contains(dependency.versionProperty()))
                    .forEach(dependency -> keys.add(dependency.key()));
        }

        List<MavenRepositorySpec> repositories = repositories(config);
        VersionLookupRequest.ProxySettings proxy = config.proxyHost() == null || config.proxyPort() == null ? null
                : new VersionLookupRequest.ProxySettings(config.proxyHost(), config.proxyPort(), null, null);
        VersionCacheService cache = new VersionCacheService(files, new MavenMetadataClient(),
                () -> Instant.now(Clock.systemUTC()), repository.resolve("target/scafix/versions"),
                Duration.ofMinutes(10), proxy);
        VersionInfoTtl ttl = VersionInfoTtl.defaults();
        Map<String, List<VersionCacheDocument.VersionEntry>> result = new LinkedHashMap<>();
        for (String key : keys) {
            String[] coordinates = key.split(":", 2);
            var versions = metadataSources.containsKey(key)
                    ? cache.findVersions(coordinates[0], coordinates[1], metadataSources.get(key), repositories,
                            ttl, Duration.ofSeconds(30))
                    : cache.findVersions(coordinates[0], coordinates[1], repositories, ttl, Duration.ofSeconds(30));
            result.put(key, versions.versions());
        }
        return Map.copyOf(result);
    }

    private static List<MavenRepositorySpec> repositories(WorkspaceConfiguration config) {
        if (config.mavenRepositories().isEmpty())
            return List.of(new MavenRepositorySpec("central", CENTRAL, true, true));
        return config.mavenRepositories().stream().filter(value -> value != null && !value.isBlank()).map(value -> {
            int separator = value.indexOf('=');
            String id = separator > 0 ? value.substring(0, separator).trim() : value;
            String url = separator > 0 ? value.substring(separator + 1).trim() : value;
            return new MavenRepositorySpec(id, url, true, true);
        }).toList();
    }

    private static String key(VulnerableLibrary library) {
        return library.groupId() + ":" + library.artifactId() + ":" + library.version();
    }

    private WorkspaceEntity workspace(UUID id) {
        return workspaces.findById(id).orElseThrow(() ->
                new WorkspaceException("WORKSPACE_NOT_FOUND", "Workspace not found: " + id));
    }
}
