package pl.sca.fix.uibackend.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pl.sca.fix.core.discovery.ProjectDiscoveryService;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.maven.DependencyTree;
import pl.sca.fix.core.model.ArtifactCoordinate;
import pl.sca.fix.core.port.GitPort;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.report.CanonicalReportJsonCodec;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationJsonCodec;
import pl.sca.fix.core.report.CorrelationService;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.ReportStatus;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;
import pl.sca.fix.core.maven.JsonDependencyTreeParser;
import pl.sca.fix.uibackend.config.WorkspaceConfiguration;
import pl.sca.fix.uibackend.config.WorkspaceConfigurationService;

@ExtendWith(MockitoExtension.class)
class AutomaticPlanningServiceTest {
    private static final String CENTRAL = "https://repo.maven.apache.org/maven2";
    @TempDir Path repository;
    @Mock WorkspaceRepository workspaces;
    @Mock WorkspaceConfigurationService configurations;
    @Mock GitPort git;

    @Test
    void uiPlanningUsesSharedCorePlannerAndWritesItsPlanContract() throws Exception {
        UUID workspaceId = UUID.randomUUID();
        WorkspaceEntity workspace = new WorkspaceEntity(workspaceId, repository.toString(), "READY",
                Instant.now(), Instant.now());
        when(workspaces.findById(workspaceId)).thenReturn(java.util.Optional.of(workspace));
        when(configurations.get(workspaceId)).thenReturn(WorkspaceConfiguration.defaults());
        when(git.trackedFiles(repository.toAbsolutePath().normalize())).thenReturn(List.of(Path.of("pom.xml")));
        when(git.currentCommitSha(repository.toAbsolutePath().normalize()))
                .thenReturn("0123456789012345678901234567890123456789");

        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, "<project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>"
                + "<artifactId>app</artifactId><version>1.0.0</version><dependencies><dependency>"
                + "<groupId>org.example</groupId><artifactId>lib</artifactId><version>1.0.0</version>"
                + "</dependency></dependencies></project>");
        VulnerableLibrary library = new VulnerableLibrary("org.example", "lib", "1.0.0",
                List.of("CVE-2026-0001"), Severity.HIGH, null, List.of("1.1.0"));
        CanonicalScanReport report = new CanonicalScanReport(1, ReportStatus.PARSED,
                null, List.of(library), List.of(), List.of(), List.of());
        Path reports = repository.resolve("target/scafix/reports");
        Files.createDirectories(reports);
        Files.write(reports.resolve("canonical-report.json"), new CanonicalReportJsonCodec().write(report));

        Path treeFile = repository.resolve("target/scafix/ui-analysis/app/dependency-tree.json");
        Files.createDirectories(treeFile.getParent());
        Files.writeString(treeFile, """
                {"project":{"groupId":"com.example","artifactId":"app","version":"1.0.0"},
                 "dependencies":[{"groupId":"org.example","artifactId":"lib","version":"1.0.0",
                                  "scope":"compile","children":[]}]}
                """);
        DependencyTree tree = new JsonDependencyTreeParser().parse(treeFile,
                new ArtifactCoordinate("com.example", "app", "1.0.0"));
        var correlation = new CorrelationService().correlate(report,
                List.of(new ProjectTree("com.example:app:1.0.0", pom, tree)), UpdateLevel.MINOR);
        Files.write(reports.resolve("correlation.json"), new CorrelationJsonCodec().write(correlation));
        cacheVersions("org.example", "lib", List.of("1.0.0", "1.1.0"));

        MavenPort maven = new MavenPort() {
            @Override public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
                try {
                    Files.createDirectories(request.outputFile().getParent());
                    Files.writeString(request.outputFile(), """
                            <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0.0</version>
                              <dependencies><dependency><!-- com.example:app:1.0.0, line 1 -->
                                <groupId>org.example</groupId><artifactId>lib</artifactId><version>1.0.0</version>
                              </dependency></dependencies>
                            </project>
                            """);
                    return success(request.outputFile());
                } catch (Exception exception) {
                    throw new RuntimeException(exception);
                }
            }
            @Override public MavenExecutionResult generateDependencyTree(
                    pl.sca.fix.core.port.MavenDependencyTreeRequest request) {
                throw new AssertionError("Dependency tree should be read from the completed UI analysis");
            }
        };
        ProjectDiscoveryService discovery = new ProjectDiscoveryService(git, new NioFileSystemAdapter());
        AutomaticPlanningService service = new AutomaticPlanningService(workspaces, discovery, configurations, maven, git);

        PlanningJob queued = service.start(workspaceId, List.of());
        assertEquals("QUEUED", queued.status());
        PlanningJob completed = await(service, queued.jobId());
        assertEquals("PLANNED", completed.status(), completed.errorMessage());
        assertEquals(1, completed.planned());
        assertNotNull(completed.outputPath());
        var plan = new pl.sca.fix.core.plan.PlanDocumentJsonCodec().read(Files.readAllBytes(Path.of(completed.outputPath())));
        assertEquals(1, plan.schemaVersion());
        assertEquals("DIRECT_DEPENDENCY", plan.items().getFirst().strategy());
        assertEquals("1.1.0", plan.items().getFirst().targetVersion());
    }

    private void cacheVersions(String groupId, String artifactId, List<String> versions) throws Exception {
        Instant now = Instant.now();
        var state = new pl.sca.fix.core.maven.VersionCacheDocument.RepositoryState(CENTRAL, "AVAILABLE", now,
                now.plus(Duration.ofDays(1)), now.plus(Duration.ofMinutes(10)), null, versions, null);
        var document = new pl.sca.fix.core.maven.VersionCacheDocument(1, groupId, artifactId, List.of(state));
        Path file = repository.resolve("target/scafix/versions").resolve(groupId).resolve(artifactId).resolve("versions.json");
        Files.createDirectories(file.getParent());
        Files.write(file, new ObjectMapper().findAndRegisterModules().writeValueAsBytes(document));
    }

    private static MavenExecutionResult success(Path output) {
        return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false), output);
    }

    private static PlanningJob await(AutomaticPlanningService service, UUID jobId) throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(10);
        PlanningJob current;
        do {
            current = service.get(jobId);
            if ("PLANNED".equals(current.status()) || "FAILED".equals(current.status())) return current;
            Thread.sleep(10);
        } while (Instant.now().isBefore(deadline));
        return current;
    }
}
