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
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.DependencyTree;
import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.model.ArtifactCoordinate;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.ProcessResult;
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

class TransactionalPlanningServiceTest {
    private static final String PROJECT_ID = "com.example:app:1.0";
    private static final String COMMIT = "0123456789012345678901234567890123456789";

    @TempDir
    Path repository;

    @Test
    void createsOnePlanItemAndRemovesTemporarySnapshotAfterTechnicalValidation() throws Exception {
        Path pom = writePom("<dependencies><dependency><groupId>org.example</groupId>"
                + "<artifactId>lib</artifactId><version>1.0</version></dependency></dependencies>");
        FakeMaven maven = new FakeMaven(false, false);
        var request = request(pom, library("org.example", "lib", "1.0"),
                directTree("org.example", "lib", "1.0"), versions("1.0", "1.1"));
        assertEquals("1.1", request.versionPolicy().recommendNormal("org.example", "lib", "1.0",
                versions("1.0", "1.1")).recommendedVersion());
        TransactionalPlanningService.Result result = service(maven).plan(request);

        assertEquals(1, result.items().size(), () -> "items=" + result.items()
                + ", warnings=" + result.warnings() + ", errors=" + result.errors());
        PlanItem item = result.items().get(0);
        assertEquals("DIRECT_DEPENDENCY", item.strategy());
        assertEquals("1.0", item.currentVersion());
        assertEquals("1.1", item.targetVersion());
        assertTrue(item.details().get("scafixTmp").endsWith("pom.xml.scafix-tmp"));
        assertFalse(Files.exists(PlanningSourceTransaction.temp(pom)));
        assertTrue(maven.temporarySnapshotObserved);
        assertEquals("1.1", Files.readString(pom).contains("<version>1.1</version>") ? "1.1" : "1.0");
    }

    @Test
    void restoresTheAttemptAndDoesNotAddPlanItemWhenTechnicalValidationFails() throws Exception {
        String original = "<dependencies><dependency><groupId>org.example</groupId>"
                + "<artifactId>lib</artifactId><version>1.0</version></dependency></dependencies>";
        Path pom = writePom(original);
        FakeMaven maven = new FakeMaven(false, true);

        TransactionalPlanningService.Result result = service(maven).plan(request(pom,
                library("org.example", "lib", "1.0"), directTree("org.example", "lib", "1.0"),
                versions("1.0", "1.1")));

        assertTrue(result.items().isEmpty());
        assertTrue(Files.readString(pom).contains("<version>1.0</version>"));
        assertFalse(Files.exists(PlanningSourceTransaction.temp(pom)));
    }

    @Test
    void neverValidationKeepsAppliedChangeAndAddsPlanItemWithoutFallback() throws Exception {
        Path pom = writePom("<dependencies><dependency><groupId>org.example</groupId>"
                + "<artifactId>lib</artifactId><version>1.0</version></dependency></dependencies>");

        TransactionalPlanningService.Result result = service(new FakeMaven(false, false)).plan(request(pom,
                library("org.example", "lib", "1.0"), directTree("org.example", "lib", "1.0"),
                versions("1.0", "1.1"), true, ValidateChange.NEVER));

        assertEquals(1, result.items().size());
        assertEquals("DIRECT_DEPENDENCY", result.items().get(0).strategy());
        assertTrue(Files.readString(pom).contains("<version>1.1</version>"));
        assertFalse(Files.exists(PlanningSourceTransaction.temp(pom)));
    }

    @Test
    void doesNotCreateAPlanItemWhenThereIsNoNewerVersion() throws Exception {
        Path pom = writePom("<dependencies><dependency><groupId>org.example</groupId>"
                + "<artifactId>lib</artifactId><version>1.0</version></dependency></dependencies>");

        TransactionalPlanningService.Result result = service(new FakeMaven(false, false)).plan(request(pom,
                library("org.example", "lib", "1.0"), directTree("org.example", "lib", "1.0"),
                versions("1.0")));

        assertTrue(result.items().isEmpty());
        assertTrue(Files.readString(pom).contains("<version>1.0</version>"));
    }

    @Test
    void doesNotCreateAPlanItemWhenOccurrenceAlreadyMeetsTarget() throws Exception {
        Path pom = writePom("<dependencies><dependency><groupId>org.example</groupId>"
                + "<artifactId>lib</artifactId><version>1.1</version></dependency></dependencies>");

        TransactionalPlanningService.Result result = service(new FakeMaven(false, false)).plan(request(pom,
                library("org.example", "lib", "1.1"), directTree("org.example", "lib", "1.1"),
                versions("1.0", "1.1")));

        assertTrue(result.items().isEmpty());
        assertTrue(Files.readString(pom).contains("<version>1.1</version>"));
    }

    @Test
    void rollsBackSourcesAfterSuccessfulPlanningWhenApplyIsDisabled() throws Exception {
        Path pom = writePom("<dependencies><dependency><groupId>org.example</groupId>"
                + "<artifactId>lib</artifactId><version>1.0</version></dependency></dependencies>");

        TransactionalPlanningService.Result result = service(new FakeMaven(false, false)).plan(request(pom,
                library("org.example", "lib", "1.0"), directTree("org.example", "lib", "1.0"),
                versions("1.0", "1.1"), false));

        assertEquals(1, result.items().size());
        assertTrue(Files.readString(pom).contains("<version>1.0</version>"));
        assertFalse(Files.readString(pom).contains("<version>1.1</version>"));
        assertFalse(Files.exists(PlanningSourceTransaction.temp(pom)));
    }

    @Test
    void keepsPartialDirectRootChangeInThePlan() throws Exception {
        Path pom = writePom("<dependencies><dependency><groupId>org.example</groupId>"
                + "<artifactId>root</artifactId><version>1.0</version></dependency></dependencies>");
        FakeMaven maven = new FakeMaven(true, false);

        TransactionalPlanningService.Result result = service(maven).plan(request(pom,
                library("org.example", "lib", "1.0"), transitiveTree(),
                versions("1.0", "1.1")));

        assertEquals(List.of("DIRECT_DEPENDENCY"),
                result.items().stream().map(PlanItem::strategy).toList(),
                () -> "items=" + result.items() + ", warnings=" + result.warnings()
                        + ", errors=" + result.errors());
        assertTrue(Files.readString(pom).contains("<version>1.1</version>"));
        assertFalse(Files.exists(PlanningSourceTransaction.temp(pom)));
    }

    @Test
    void usesVulnerableTargetAfterApplyingTransitiveRootChange() throws Exception {
        Path pom = writePom("<dependencies><dependency><groupId>org.example</groupId>"
                + "<artifactId>root</artifactId><version>1.0</version></dependency></dependencies>");

        TransactionalPlanningService.Result result = service(new FakeMaven(true, false)).plan(
                requestWithVersions(pom, library("org.example", "lib", "1.0"), transitiveTree(),
                        versions("1.0", "1.1"), versions("1.0", "1.0.1")));

        assertEquals(List.of("DIRECT_DEPENDENCY", "CVE_OVERRIDE"),
                result.items().stream().map(PlanItem::strategy).toList(),
                () -> "items=" + result.items() + ", warnings=" + result.warnings()
                        + ", errors=" + result.errors());
        assertEquals("1.1", result.items().get(0).targetVersion());
        // The vulnerable occurrence must use its own target, not the root's
        // target, when the common strategy path is executed a second time.
        assertEquals("1.0.1", result.items().get(1).targetVersion());
    }

    private TransactionalPlanningService service(FakeMaven maven) {
        FileSystemPort files = new NioFileSystemAdapter();
        return new TransactionalPlanningService(TransactionalPlanningService.Dependencies.defaults(files, maven));
    }

    private TransactionalPlanningService.Request request(Path pom, VulnerableLibrary library,
            String treeMarker, List<VersionCacheDocument.VersionEntry> versions) {
        return request(pom, library, treeMarker, versions, true);
    }

    private TransactionalPlanningService.Request request(Path pom, VulnerableLibrary library,
            String treeMarker, List<VersionCacheDocument.VersionEntry> versions, boolean apply) {
        return request(pom, library, treeMarker, versions, apply, ValidateChange.ALWAYS);
    }

    private TransactionalPlanningService.Request request(Path pom, VulnerableLibrary library,
            String treeMarker, List<VersionCacheDocument.VersionEntry> versions, boolean apply,
            ValidateChange validateChange) {
        return requestWithVersions(pom, library, treeMarker, versions, versions, apply, validateChange);
    }

    private TransactionalPlanningService.Request requestWithVersions(Path pom, VulnerableLibrary library,
            String treeMarker, List<VersionCacheDocument.VersionEntry> rootVersions,
            List<VersionCacheDocument.VersionEntry> libraryVersions) {
        return requestWithVersions(pom, library, treeMarker, rootVersions, libraryVersions, true,
                ValidateChange.ALWAYS);
    }

    private TransactionalPlanningService.Request requestWithVersions(Path pom, VulnerableLibrary library,
            String treeMarker, List<VersionCacheDocument.VersionEntry> rootVersions,
            List<VersionCacheDocument.VersionEntry> libraryVersions, boolean apply,
            ValidateChange validateChange) {
        EffectivePom initial = model(List.of(), List.of());
        PlanningProject project = new PlanningProject(PROJECT_ID, pom, initial, true);
        DependencyTreeOccurrence occurrence = new DependencyTreeOccurrence(PROJECT_ID, "app/0", "0", 1,
                null, library.version(), "DEPENDENCY");
        CorrelationEntry entry = new CorrelationEntry(library.groupId() + ":" + library.artifactId() + ":"
                + library.version(), CorrelationStatus.MATCHED, List.of(occurrence), List.of());
        PipelineVersionPolicy policy = new PipelineVersionPolicy(UpdateLevel.MINOR,
                CustomUpdateLevelRules.empty(), UpdateLevelPatternRules.empty(), RejectPatternRules.empty(),
                UpdateLevel.PATCH, CustomUpdateLevelRules.empty(), UpdateLevelPatternRules.empty(),
                RejectPatternRules.empty(), new pl.sca.fix.core.maven.VersionRecommendationService());
        return new TransactionalPlanningService.Request(report(library),
                new CorrelationResult(1, List.of(entry), List.of(), List.of()), List.of(project),
                List.of(initialTree(treeMarker, pom)),
                PlanningVersionCatalog.complete(Map.of(
                        library.groupId() + ":" + library.artifactId(), libraryVersions,
                        "org.example:root", rootVersions)),
                repository, repository.resolve("target/scafix/poms"), policy, COMMIT,
                ParentPropertyOverrideStrategy.PROJECT, List.of(), apply, validateChange);
    }

    private Path writePom(String dependencies) throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, "<project>\n"
                + "  <modelVersion>4.0.0</modelVersion>\n"
                + "  <groupId>com.example</groupId>\n"
                + "  <artifactId>app</artifactId>\n"
                + "  <version>1.0</version>\n"
                + "  " + dependencies.replace("><", ">\n    <") + "\n"
                + "</project>\n");
        return pom;
    }

    private static EffectivePom model(List<EffectivePom.Dependency> dependencies,
            List<EffectivePom.Dependency> management) {
        Instant at = Instant.parse("2026-01-01T00:00:00Z");
        return new EffectivePom(new EffectivePom.Metadata("initial", at), "com.example", "app", "1.0", null,
                dependencies, management, List.of(new EffectivePom.PomSource("com.example", "app", "1.0",
                        "pom.xml", "initial", at, true)));
    }

    private static VulnerableLibrary library(String groupId, String artifactId, String version) {
        return new VulnerableLibrary(groupId, artifactId, version, List.of("CVE-2026-0001"), Severity.HIGH,
                null, List.of());
    }

    private static CanonicalScanReport report(VulnerableLibrary library) {
        return new CanonicalScanReport(1, ReportStatus.PARSED, null, List.of(library), List.of(), List.of(), List.of());
    }

    private static List<VersionCacheDocument.VersionEntry> versions(String... values) {
        return java.util.Arrays.stream(values).map(value -> new VersionCacheDocument.VersionEntry(
                value, List.of("fixture"), "RELEASE")).toList();
    }

    private static String directTree(String groupId, String artifactId, String version) {
        return "direct:" + groupId + ":" + artifactId + ":" + version;
    }

    private static String transitiveTree() {
        return "transitive";
    }

    private static ProjectTree initialTree(String marker, Path pom) {
        DependencyTreeNode library = new DependencyTreeNode("0", new ArtifactCoordinate(
                "org.example", "lib", "1.0", "jar", ""), "", false, List.of());
        DependencyTreeNode root = marker.startsWith("transitive")
                ? new DependencyTreeNode("0", new ArtifactCoordinate("org.example", "root", "1.0", "jar", ""),
                        "", false, List.of(new DependencyTreeNode("0.0", library.coordinate(), "", false,
                                List.of())))
                : library;
        DependencyTree tree = new DependencyTree(new DependencyTreeNode(null,
                new ArtifactCoordinate("com.example", "app", "1.0", "pom", ""), "", false, List.of(root)),
                Map.of());
        return new ProjectTree(PROJECT_ID, pom, tree);
    }

    private static final class FakeMaven implements MavenPort {
        private final boolean transitive;
        private final boolean failAfterWarmup;
        private final AtomicInteger treeCalls = new AtomicInteger();
        private boolean temporarySnapshotObserved;

        private FakeMaven(boolean transitive, boolean failAfterWarmup) {
            this.transitive = transitive;
            this.failAfterWarmup = failAfterWarmup;
        }

        @Override
        public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
            try {
                String source = Files.readString(request.pomFile());
                String rootVersion = source.contains("<version>1.1</version>") ? "1.1" : "1.0";
                String management = source.contains("cve-override.lib.version")
                        ? "<dependencyManagement><dependencies><dependency><groupId>org.example</groupId>"
                        + "<artifactId>lib</artifactId><version>1.1</version></dependency></dependencies>"
                        + "</dependencyManagement>" : "";
                String dependency = transitive
                        ? "<dependency><groupId>org.example</groupId><artifactId>root</artifactId>"
                        + "<version>" + rootVersion + "</version></dependency>"
                        : "<dependency><groupId>org.example</groupId><artifactId>lib</artifactId>"
                        + "<version>" + rootVersion + "</version></dependency>";
                Files.createDirectories(request.outputFile().toAbsolutePath().getParent());
                Files.writeString(request.outputFile(), "<project><groupId>com.example</groupId>"
                        + "<artifactId>app</artifactId><version>1.0</version><dependencies>"
                        + dependency + "</dependencies>" + management + "</project>");
                return success(request.outputFile());
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }

        @Override
        public MavenExecutionResult generateDependencyTree(MavenDependencyTreeRequest request) {
            temporarySnapshotObserved = Files.exists(request.pomFile().resolveSibling(
                    request.pomFile().getFileName() + ".scafix-tmp"));
            if (failAfterWarmup && treeCalls.incrementAndGet() > 1) {
                throw new PortException(PortException.Kind.PROCESS_FAILED, "fixture dependency tree failure");
            }
            try {
                String source = Files.readString(request.pomFile());
                String rootVersion = source.contains("<version>1.1</version>") ? "1.1" : "1.0";
                String vulnerableVersion = source.contains("cve-override.lib.version") ? "1.1" : "1.0";
                String json = transitive
                        ? "{\"project\":{\"groupId\":\"com.example\",\"artifactId\":\"app\",\"version\":\"1.0\"},"
                        + "\"dependencies\":[{\"groupId\":\"org.example\",\"artifactId\":\"root\","
                        + "\"version\":\"" + rootVersion + "\",\"children\":[{\"groupId\":\"org.example\","
                        + "\"artifactId\":\"lib\",\"version\":\"" + vulnerableVersion + "\"}]}]}"
                        : "{\"project\":{\"groupId\":\"com.example\",\"artifactId\":\"app\",\"version\":\"1.0\"},"
                        + "\"dependencies\":[{\"groupId\":\"org.example\",\"artifactId\":\"lib\","
                        + "\"version\":\"" + vulnerableVersion + "\"}]}";
                Files.createDirectories(request.outputFile().toAbsolutePath().getParent());
                Files.writeString(request.outputFile(), json);
                return success(request.outputFile());
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }

        private static MavenExecutionResult success(Path output) {
            return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false), output);
        }
    }
}
