package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.report.DependencyTreeOccurrence;

class ParentUpgradeSimulatorTest {
    @TempDir
    Path repository;

    @Test
    void appliesParentAndBomChangesTogetherReplansOncePerProjectAndRestoresPoms() throws Exception {
        Path sharedPom = repository.resolve("group/pom.xml");
        Path appPom = repository.resolve("app/pom.xml");
        Path workerPom = repository.resolve("worker/pom.xml");
        String originalShared = """
                <project><groupId>com.example</groupId><artifactId>group</artifactId><version>1.0</version>
                  <parent><groupId>org.example</groupId><artifactId>base-parent</artifactId><version>1.0</version></parent>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>org.example</groupId><artifactId>platform-bom</artifactId><version>1.0</version>
                    <type>pom</type><scope>import</scope>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """;
        String originalApp = pom("app");
        String originalWorker = pom("worker");
        write(sharedPom, originalShared);
        write(appPom, originalApp);
        write(workerPom, originalWorker);
        PlanningProject group = project("group", sharedPom);
        PlanningProject app = project("app", appPom);
        PlanningProject worker = project("worker", workerPom);
        List<StrategyDecision> proposals = List.of(
                upgrade(group, "org.example", "base-parent", "1.0", "2.0", "/project/parent/version"),
                upgrade(group, "org.example", "platform-bom", "1.0", "3.0",
                        "/project/dependencyManagement/dependencies/dependency/version"));
        RecordingMaven maven = new RecordingMaven(sharedPom, false);
        ParentUpgradeSimulator simulator = new ParentUpgradeSimulator(new NioFileSystemAdapter(), maven);

        ParentUpgradeSimulationResult result = simulator.simulate(
                new ParentUpgradeSimulationRequest(proposals, List.of(group, app, worker), repository,
                        repository.resolve("target/probes")), updatedProjects -> {
                    assertTrue(read(sharedPom).contains("<version>2.0</version>"));
                    assertTrue(read(sharedPom).contains("<version>3.0</version>"));
                    assertEquals(List.of("group", "app", "worker"),
                            updatedProjects.stream().map(PlanningProject::projectId).toList());
                    assertEquals("app", updatedProjects.get(1).effectivePom().artifactId());
                    return new StrategyResolution(List.of(fallback(app)),
                            List.of(new PlanIssue("REPLAN_WARNING", "sample")), List.of());
                });

        assertTrue(result.successful(), result.errors().toString());
        assertEquals(2, result.effectivePomCount());
        assertEquals(2, maven.calls);
        assertEquals(3, result.decisions().size());
        assertEquals(2, result.decisions().stream().filter(item -> item.strategy() == PlanningStrategy.UPGRADE_PARENT).count());
        assertTrue(result.decisions().stream().anyMatch(item -> item.strategy() == PlanningStrategy.CVE_OVERRIDE));
        assertEquals("REPLAN_WARNING", result.warnings().getFirst().reason());
        assertEquals(originalShared, Files.readString(sharedPom));
        assertEquals(originalApp, Files.readString(appPom));
        assertEquals(originalWorker, Files.readString(workerPom));
        try (var paths = Files.list(repository.resolve("target/probes"))) {
            assertEquals(0, paths.count());
        }
    }

    @Test
    void restoresAllChangedPomsAndReturnsNoPartialDecisionsWhenMavenFails() throws Exception {
        Path sharedPom = repository.resolve("pom.xml");
        String original = """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <parent><groupId>org.example</groupId><artifactId>base-parent</artifactId><version>1.0</version></parent>
                </project>
                """;
        write(sharedPom, original);
        PlanningProject app = project("app", sharedPom);
        RecordingMaven maven = new RecordingMaven(sharedPom, true);

        ParentUpgradeSimulationResult result = new ParentUpgradeSimulator(new NioFileSystemAdapter(), maven).simulate(
                new ParentUpgradeSimulationRequest(List.of(upgrade(app, "org.example", "base-parent", "1.0", "2.0",
                        "/project/parent/version", List.of(occurrence("app")))),
                        List.of(app), repository, repository.resolve("probe")),
                ignored -> new StrategyResolution(List.of(fallback(app)), List.of(), List.of()));

        assertFalse(result.successful());
        assertTrue(result.decisions().isEmpty());
        assertEquals("PARENT_REPLAN_MAVEN_FAILED", result.errors().getFirst().reason());
        assertEquals(original, Files.readString(sharedPom));
    }

    @Test
    void rejectsIncompatibleBomUpgradeAndReplansWithExistingBomVersion() throws Exception {
        Path pom = repository.resolve("pom.xml");
        String original = """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>org.example</groupId><artifactId>platform-bom</artifactId><version>1.0</version>
                    <type>pom</type><scope>import</scope>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """;
        write(pom, original);
        PlanningProject app = project("app", pom);
        StrategyDecision bomUpgrade = new StrategyDecision(PlanningStrategy.UPGRADE_PARENT, app,
                new PlanArtifact("org.example", "platform-bom"), "1.0", "2.0",
                List.of("/project/dependencyManagement/dependencies/dependency/version"), null,
                VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, List.of("org.vulnerable:lib:1.0"),
                List.of("CVE-2026-0001"), List.of(occurrence("app")), Map.of("editKind", "BOM"), List.of());
        BomRejectingMaven maven = new BomRejectingMaven(pom);
        int[] replans = {0};

        ParentUpgradeSimulationResult result = new ParentUpgradeSimulator(new NioFileSystemAdapter(), maven).simulate(
                new ParentUpgradeSimulationRequest(List.of(bomUpgrade), List.of(app), repository,
                        repository.resolve("probe")), unchangedProjects -> {
                    replans[0]++;
                    assertEquals(List.of("app"), unchangedProjects.stream().map(PlanningProject::projectId).toList());
                    assertEquals(original, read(pom));
                    return new StrategyResolution(List.of(fallback(app)), List.of(), List.of());
                });

        assertTrue(result.successful(), result.errors().toString());
        assertEquals(1, maven.calls);
        assertEquals(1, replans[0]);
        assertEquals(1, result.decisions().size());
        assertEquals(PlanningStrategy.CVE_OVERRIDE, result.decisions().getFirst().strategy());
        assertEquals("BOM_UPGRADE_REJECTED", result.warnings().getFirst().reason());
        assertTrue(result.warnings().getFirst().message().contains("org.example:platform-bom"));
        assertTrue(result.warnings().getFirst().message().contains("projectId=app"));
        assertTrue(result.warnings().getFirst().message().contains("opentelemetry-exporter-jaeger"));
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void rejectsConflictingUpdatesBeforeTouchingAnyPom() throws Exception {
        Path pom = repository.resolve("pom.xml");
        String original = "<project><groupId>com.example</groupId><artifactId>app</artifactId><version>1</version></project>";
        write(pom, original);
        PlanningProject app = project("app", pom);
        List<StrategyDecision> changes = List.of(
                upgrade(app, "org.example", "parent", "1.0", "2.0", "/project/parent/version"),
                upgrade(app, "org.example", "parent", "1.0", "3.0", "/project/parent/version"));
        RecordingMaven maven = new RecordingMaven(pom, false);

        ParentUpgradeSimulationResult result = new ParentUpgradeSimulator(new NioFileSystemAdapter(), maven).simulate(
                new ParentUpgradeSimulationRequest(changes, List.of(app), repository, repository.resolve("probe")),
                ignored -> new StrategyResolution(List.of(), List.of(), List.of()));

        assertFalse(result.successful());
        assertEquals("PARENT_UPGRADE_CONFLICT", result.errors().getFirst().reason());
        assertEquals(0, maven.calls);
        assertEquals(original, Files.readString(pom));
    }

    private StrategyDecision upgrade(PlanningProject editProject, String groupId, String artifactId,
                                     String current, String target, String element) {
        return upgrade(editProject, groupId, artifactId, current, target, element,
                List.of(occurrence("app"), occurrence("worker")));
    }

    private StrategyDecision upgrade(PlanningProject editProject, String groupId, String artifactId,
                                     String current, String target, String element,
                                     List<DependencyTreeOccurrence> occurrences) {
        return new StrategyDecision(PlanningStrategy.UPGRADE_PARENT, editProject,
                new PlanArtifact(groupId, artifactId), current, target, List.of(element), null,
                VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, List.of("org.vulnerable:lib:1.0"),
                List.of("CVE-2026-0001"), occurrences, Map.of(), List.of());
    }

    private StrategyDecision fallback(PlanningProject project) {
        return new StrategyDecision(PlanningStrategy.CVE_OVERRIDE, project,
                new PlanArtifact("org.vulnerable", "lib"), "1.0", "2.0",
                List.of("/project/dependencyManagement/dependencies/dependency",
                        "/project/properties/cve-override.org.vulnerable.lib"),
                "cve-override.org.vulnerable.lib", VersionSource.SourceSection.TRANSITIVE,
                List.of("org.vulnerable:lib:1.0"), List.of("CVE-2026-0001"), List.of(occurrence("app")),
                Map.of(), List.of());
    }

    private static DependencyTreeOccurrence occurrence(String projectId) {
        return new DependencyTreeOccurrence(projectId, projectId + "/0", "0", 1, null, "1.0", "DEPENDENCY");
    }

    private PlanningProject project(String artifact, Path pom) {
        EffectivePom effective = new EffectivePom(new EffectivePom.Metadata("hash-" + artifact,
                Instant.parse("2026-01-01T00:00:00Z")), "com.example", artifact, "1.0", null,
                List.of(), List.of(), List.of());
        return new PlanningProject(artifact, pom, effective, true);
    }

    private static String pom(String artifact) {
        return "<project><groupId>com.example</groupId><artifactId>" + artifact
                + "</artifactId><version>1.0</version></project>";
    }

    private static void write(Path path, String content) throws Exception {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private static String read(Path path) {
        try { return Files.readString(path); }
        catch (Exception exception) { throw new AssertionError(exception); }
    }

    private static final class RecordingMaven implements MavenPort {
        private final Path sharedPom;
        private final boolean fail;
        private int calls;

        private RecordingMaven(Path sharedPom, boolean fail) {
            this.sharedPom = sharedPom;
            this.fail = fail;
        }

        @Override
        public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
            calls++;
            try {
                String changed = Files.readString(sharedPom);
                if (!changed.contains("<version>2.0</version>")) throw new AssertionError("parent edit not present");
                if (changed.contains("platform-bom") && !changed.contains("<version>3.0</version>"))
                    throw new AssertionError("BOM edit not present");
                if (fail) throw new PortException(PortException.Kind.PROCESS_FAILED, "simulated Maven failure");
                String artifact = request.pomFile().getParent().getFileName().toString();
                Files.writeString(request.outputFile(), pom(artifact));
                return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false), request.outputFile());
            } catch (PortException exception) {
                throw exception;
            } catch (Exception exception) {
                throw new PortException(PortException.Kind.IO, "test Maven failed", exception);
            }
        }

        @Override
        public MavenExecutionResult generateDependencyTree(MavenDependencyTreeRequest request) {
            throw new UnsupportedOperationException("not used");
        }
    }

    private static final class BomRejectingMaven implements MavenPort {
        private final Path pom;
        private int calls;

        private BomRejectingMaven(Path pom) { this.pom = pom; }

        @Override
        public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
            calls++;
            try {
                if (Files.readString(pom).contains("<version>2.0</version>"))
                    throw new IllegalStateException("'dependencies.dependency.version' for "
                            + "io.opentelemetry:opentelemetry-exporter-jaeger is missing");
                Files.writeString(request.outputFile(), pom("app"));
                return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false),
                        request.outputFile());
            } catch (RuntimeException exception) {
                throw exception;
            } catch (Exception exception) {
                throw new IllegalStateException("test Maven failed", exception);
            }
        }

        @Override
        public MavenExecutionResult generateDependencyTree(MavenDependencyTreeRequest request) {
            throw new UnsupportedOperationException("not used");
        }
    }
}
