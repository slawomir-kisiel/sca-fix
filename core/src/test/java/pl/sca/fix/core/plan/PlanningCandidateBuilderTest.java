package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.CorrelationStatus;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ReportStatus;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;

class PlanningCandidateBuilderTest {
    @TempDir
    Path repository;

    private final PlanningCandidateBuilder builder = new PlanningCandidateBuilder(new NioFileSystemAdapter());

    @Test
    void groupsEveryLibraryUsingOnePhysicalPropertyAndChoosesCommonSafeVersion() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <properties><platform.version>1.0</platform.version></properties>
                  <dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>lib-a</artifactId><version>${platform.version}</version></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>lib-b</artifactId><version>${platform.version}</version></dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = project(pom, List.of(
                dep("org.example", "lib-a", "1.0", "platform.version", 4),
                dep("org.example", "lib-b", "1.0", "platform.version", 5)));
        VulnerableLibrary vulnerable = library("org.example", "lib-a", "1.0");

        CandidateBuildResult result = builder.build(report(vulnerable), correlation(vulnerable,
                        List.of(occurrence("app", "app/0", 1, "0"))), List.of(project),
                Map.of("org.example:lib-a", versions("1.0", "1.1", "1.2"),
                        "org.example:lib-b", versions("1.0", "1.2")), repository,
                UpdateLevel.MINOR, AmbiguousStrategy.COMMON_SOURCE);

        assertEquals(1, result.candidates().size());
        PlanningCandidate candidate = result.candidates().getFirst();
        assertEquals("platform.version", candidate.source().propertyName());
        assertEquals("1.2", candidate.targetVersion());
        assertEquals(List.of("org.example:lib-a:1.0", "org.example:lib-b:1.0"), candidate.affectedLibraries());
        assertTrue(result.warnings().isEmpty());
    }

    @Test
    void warnsAndSkipsAPropertyWhenItsLibrariesHaveNoCommonSafeVersion() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <properties><platform.version>1.0</platform.version></properties>
                  <dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>lib-a</artifactId><version>${platform.version}</version></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>lib-b</artifactId><version>${platform.version}</version></dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = project(pom, List.of(
                dep("org.example", "lib-a", "1.0", "platform.version", 4),
                dep("org.example", "lib-b", "1.0", "platform.version", 5)));
        VulnerableLibrary vulnerable = library("org.example", "lib-a", "1.0");

        CandidateBuildResult result = builder.build(report(vulnerable), correlation(vulnerable,
                        List.of(occurrence("app", "app/0", 1, "0"))), List.of(project),
                Map.of("org.example:lib-a", versions("1.0", "1.1"),
                        "org.example:lib-b", versions("1.0")), repository,
                UpdateLevel.MINOR, AmbiguousStrategy.COMMON_SOURCE);

        assertTrue(result.candidates().isEmpty());
        assertEquals("NO_COMMON_SAFE_VERSION", result.warnings().getFirst().reason());
    }

    @Test
    void reportsNoUpdateAvailableWhenEveryLibraryUsingAPropertyIsAlreadyCurrent() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <properties><platform.version>1.1</platform.version></properties>
                  <dependencies><dependency><groupId>org.example</groupId><artifactId>lib-a</artifactId>
                    <version>${platform.version}</version></dependency></dependencies>
                </project>
                """);
        PlanningProject project = project(pom, List.of(
                dep("org.example", "lib-a", "1.1", "platform.version", 4)));
        VulnerableLibrary vulnerable = library("org.example", "lib-a", "1.1");

        CandidateBuildResult result = builder.build(report(vulnerable), correlation(vulnerable,
                        List.of(occurrence("app", "app/0", 1, "0"))), List.of(project),
                Map.of("org.example:lib-a", versions("1.0", "1.1")), repository,
                UpdateLevel.MINOR, AmbiguousStrategy.COMMON_SOURCE);

        assertTrue(result.candidates().isEmpty());
        assertEquals("NO_UPDATE_AVAILABLE", result.warnings().getFirst().reason());
        assertTrue(result.warnings().getFirst().message().contains("org.example:lib-a:1.1"));
    }

    @Test
    void distinguishesUnavailableSiblingMetadataFromAnEmptyCommonVersionIntersection() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <properties><platform.version>1.0</platform.version></properties>
                  <dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>lib-a</artifactId><version>${platform.version}</version></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>lib-b</artifactId><version>${platform.version}</version></dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = project(pom, List.of(
                dep("org.example", "lib-a", "1.0", "platform.version", 4),
                dep("org.example", "lib-b", "1.0", "platform.version", 5)));
        VulnerableLibrary vulnerable = library("org.example", "lib-a", "1.0");

        CandidateBuildResult result = builder.build(report(vulnerable), correlation(vulnerable,
                        List.of(occurrence("app", "app/0", 1, "0"))), List.of(project),
                new PlanningVersionCatalog(Map.of("org.example:lib-a", versions("1.0", "1.1")),
                        java.util.Set.of("org.example:lib-a"),
                        Map.of("org.example:lib-b", List.of("repository metadata request failed")), true),
                repository, UpdateLevel.MINOR, UpdateLevel.PATCH, AmbiguousStrategy.COMMON_SOURCE);

        assertTrue(result.candidates().isEmpty());
        assertEquals("VERSION_CANDIDATES_UNAVAILABLE", result.warnings().getFirst().reason());
        assertTrue(result.warnings().getFirst().message().contains("org.example:lib-b"));
        assertTrue(result.warnings().getFirst().message().contains("repository metadata request failed"));
    }

    @Test
    void directDependencySuppressesItsDuplicateTransitiveOccurrence() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <dependencies><dependency><groupId>org.example</groupId><artifactId>lib</artifactId><version>1.0</version></dependency></dependencies>
                </project>
                """);
        PlanningProject project = project(pom, List.of(dependency("org.example", "lib", "1.0", null, 0)));
        VulnerableLibrary vulnerable = library("org.example", "lib", "1.0");

        CandidateBuildResult result = builder.build(report(vulnerable), correlation(vulnerable, List.of(
                        occurrence("app", "app/direct", 1, "0"), occurrence("app", "app/transitive", 3, "1"))),
                List.of(project), Map.of("org.example:lib", versions("1.0", "1.1")), repository,
                UpdateLevel.MINOR, AmbiguousStrategy.ALL);

        assertEquals(1, result.candidates().size());
        assertEquals(List.of("app/direct"), result.candidates().getFirst().occurrences().stream()
                .map(DependencyTreeOccurrence::pathId).toList());
    }

    @Test
    void skipAmbiguousStrategyProducesAnExplicitWarning() throws Exception {
        VulnerableLibrary vulnerable = library("org.example", "lib", "1.0");
        CorrelationEntry entry = new CorrelationEntry(key(vulnerable), CorrelationStatus.AMBIGUOUS,
                List.of(occurrence("a", "a/0", 1, "0"), occurrence("b", "b/0", 1, "0")), List.of());

        CandidateBuildResult result = builder.build(report(vulnerable), new CorrelationResult(1, List.of(entry), List.of(), List.of()),
                List.of(), Map.of(), repository, UpdateLevel.MINOR, AmbiguousStrategy.SKIP);

        assertTrue(result.candidates().isEmpty());
        assertEquals("AMBIGUOUS_OCCURRENCE", result.warnings().getFirst().reason());
    }

    private PlanningProject project(Path pom, List<EffectivePom.Dependency> dependencies) {
        EffectivePom model = new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "com.example", "app", "1.0", null, dependencies, List.of(),
                List.of(new EffectivePom.PomSource("com.example", "app", "1.0", "pom.xml", "hash",
                        Instant.parse("2026-01-01T00:00:00Z"), true)));
        return new PlanningProject("app", pom, model, true);
    }

    private static EffectivePom.Dependency dep(String group, String artifact, String version,
                                               String property, int line) {
        return new EffectivePom.Dependency(group, artifact, version, null, null, null,
                new EffectivePom.VersionLocation("com.example:app:1.0", line > 0 ? line : null), property);
    }

    private static EffectivePom.Dependency dependency(String group, String artifact, String version,
                                                      String property, int line) {
        return new EffectivePom.Dependency(group, artifact, version, null, null, null,
                new EffectivePom.VersionLocation("com.example:app:1.0", line > 0 ? line : null), property);
    }

    private static CanonicalScanReport report(VulnerableLibrary... libraries) {
        return new CanonicalScanReport(1, ReportStatus.PARSED, null, List.of(libraries), List.of(), List.of(), List.of());
    }

    private static CorrelationResult correlation(VulnerableLibrary library, List<DependencyTreeOccurrence> occurrences) {
        return new CorrelationResult(1, List.of(new CorrelationEntry(key(library),
                occurrences.size() > 1 ? CorrelationStatus.AMBIGUOUS : CorrelationStatus.MATCHED,
                occurrences, List.of())), List.of(), List.of());
    }

    private static DependencyTreeOccurrence occurrence(String project, String path, int depth, String node) {
        return new DependencyTreeOccurrence(project, path, node, depth, null, "1.0", "DEPENDENCY");
    }

    private static VulnerableLibrary library(String group, String artifact, String version) {
        return new VulnerableLibrary(group, artifact, version, List.of("CVE-2026-0001"),
                Severity.HIGH, null, List.of());
    }

    private static String key(VulnerableLibrary library) {
        return library.groupId() + ":" + library.artifactId() + ":" + library.version();
    }

    private static List<VersionCacheDocument.VersionEntry> versions(String... values) {
        return java.util.Arrays.stream(values).map(value -> new VersionCacheDocument.VersionEntry(
                value, List.of("fixture"), "RELEASE")).toList();
    }
}
