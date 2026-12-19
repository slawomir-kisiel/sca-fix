package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.CorrelationStatus;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ReportStatus;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;

class PlanningServiceTest {
    private static final String COMMIT = "0123456789012345678901234567890123456789";
    @TempDir Path repository;

    @Test
    void emitsStablePublicPlanForMultipleDirectDependencies() throws Exception {
        VulnerableLibrary zeta = library("org.example", "zeta", "1.0", "CVE-2026-0002");
        VulnerableLibrary alpha = library("org.example", "alpha", "1.0", "CVE-2026-0001");
        PlanningProject project = directProject(List.of(zeta, alpha));
        CorrelationResult correlation = new CorrelationResult(1, List.of(
                entry(zeta, occurrence(project.projectId(), "app/zeta", 1, "0")),
                entry(alpha, occurrence(project.projectId(), "app/alpha", 1, "1"))), List.of(), List.of());
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = Map.of(
                "org.example:zeta", versions("1.0", "1.1"),
                "org.example:alpha", versions("1.0", "1.2"));
        PlanningService planner = planner();

        AutomaticPlanningResult first = planner.plan(report(zeta, alpha), correlation, List.of(project), List.of(),
                versions, repository, COMMIT, UpdateLevel.MINOR, UpdateLevel.PATCH,
                AmbiguousStrategy.COMMON_SOURCE, ParentPropertyOverrideStrategy.PROJECT, false, null);
        AutomaticPlanningResult second = planner.plan(report(zeta, alpha), correlation, List.of(project), List.of(),
                versions, repository, COMMIT, UpdateLevel.MINOR, UpdateLevel.PATCH,
                AmbiguousStrategy.COMMON_SOURCE, ParentPropertyOverrideStrategy.PROJECT, false, null);

        assertEquals(1, first.plan().schemaVersion());
        assertEquals(List.of("alpha", "zeta"), first.plan().items().stream()
                .map(item -> item.artifact().artifactId()).toList());
        assertEquals("DIRECT_DEPENDENCY", first.plan().items().get(0).strategy());
        assertEquals("1.2", first.plan().items().get(0).targetVersion());
        assertEquals(first.plan().planId(), second.plan().planId());
        assertEquals(first.plan().items().stream().map(PlanItem::itemId).toList(),
                second.plan().items().stream().map(PlanItem::itemId).toList());
        PlanDocument roundTrip = new PlanDocumentJsonCodec().read(new PlanDocumentJsonCodec().write(first.plan()));
        assertEquals(first.plan().items(), roundTrip.items());
        assertEquals("CVE-2026-0001", roundTrip.items().get(0).finding().identifier());
    }

    @Test
    void appliesCustomUpdateLevelPerLibraryDuringPlanning() throws Exception {
        VulnerableLibrary library = library("org.example", "library", "1.0", "CVE-2026-0099");
        PlanningProject project = directProject(List.of(library));
        CorrelationResult correlation = new CorrelationResult(1,
                List.of(entry(library, occurrence(project.projectId(), "app/library", 1, "0"))), List.of(), List.of());

        AutomaticPlanningResult result = planner().plan(report(library), correlation, List.of(project), List.of(),
                PlanningVersionCatalog.complete(Map.of("org.example:library", versions("1.0", "1.1", "2.0"))), repository, COMMIT,
                UpdateLevel.MINOR, UpdateLevel.PATCH, AmbiguousStrategy.COMMON_SOURCE,
                ParentPropertyOverrideStrategy.PROJECT, false, null,
                CustomUpdateLevelRules.parse(List.of("org.example:library:MAJOR")),
                CustomUpdateLevelRules.empty());

        assertEquals("2.0", result.plan().items().get(0).targetVersion());
    }

    @Test
    void preservesDetailedAmbiguityWarningAndReviewErrorsInPlan() {
        VulnerableLibrary library = library("org.example", "lib", "1.0", "CVE-2026-0001");
        CorrelationResult correlation = new CorrelationResult(1, List.of(new CorrelationEntry(key(library),
                CorrelationStatus.AMBIGUOUS, List.of(
                        occurrence("one", "one/0", 1, "0"), occurrence("two", "two/0", 1, "0")), List.of())),
                List.of(), List.of());
        PlanningService planner = planner();

        AutomaticPlanningResult planned = planner.plan(report(library), correlation, List.of(), List.of(), Map.of(),
                repository, COMMIT, UpdateLevel.MINOR, UpdateLevel.PATCH, AmbiguousStrategy.COMMON_SOURCE,
                ParentPropertyOverrideStrategy.PROJECT, false, null);
        PlanningOverrideReviewResult review = new PlanningOverrideReviewResult(List.of(), List.of(),
                List.of(new PlanIssue("REVIEW_WARNING", "warning detail")),
                List.of(new PlanIssue("REVIEW_FAILED", "failure detail")));
        AutomaticPlanningResult reviewed = planner.reviewOnly(review, repository, COMMIT, UpdateLevel.MINOR);

        assertEquals("AMBIGUOUS_OCCURRENCE", planned.plan().warnings().get(0).reason());
        assertTrue(planned.plan().warnings().get(0).message().contains("occurrences=2"));
        assertEquals("REVIEW_WARNING", reviewed.plan().warnings().get(0).reason());
        assertEquals("REVIEW_FAILED", reviewed.plan().errors().get(0).reason());
    }

    @Test
    void turnsUnresolvedTransitiveFindingIntoCveOverrideAndMergesReviewedDecisions() throws Exception {
        VulnerableLibrary transitive = library("org.example", "transitive", "1.0", "CVE-2026-0003");
        Path pom = writePom("<dependencies></dependencies>");
        EffectivePom model = model("app", List.of(), List.of());
        PlanningProject project = new PlanningProject("com.example:app:1.0", pom, model, true);
        StrategyDecision reviewed = new StrategyDecision(PlanningStrategy.REMOVE_PROPERTY, project,
                new PlanArtifact("org.example", "old-lib"), "1.0", null,
                List.of("/project/properties/old.version"), "old.version", VersionSource.SourceSection.DEPENDENCIES,
                List.of("org.example:old-lib:1.0"), List.of("CVE-2026-0004"), List.of(), Map.of(), List.of());
        PlanningOverrideReviewResult review = new PlanningOverrideReviewResult(List.of(), List.of(reviewed), List.of(), List.of());

        AutomaticPlanningResult result = planner().plan(report(transitive),
                new CorrelationResult(1, List.of(entry(transitive,
                        occurrence(project.projectId(), "app/transitive", 3, "4"))), List.of(), List.of()),
                List.of(project), List.of(), Map.of("org.example:transitive", versions("1.0", "1.0.1", "1.1")),
                repository, COMMIT, UpdateLevel.MAJOR, UpdateLevel.PATCH, AmbiguousStrategy.COMMON_SOURCE,
                ParentPropertyOverrideStrategy.PROJECT, true, review);

        assertEquals(List.of("REMOVE_PROPERTY", "CVE_OVERRIDE"), result.plan().items().stream()
                .map(PlanItem::strategy).toList());
        PlanItem override = result.plan().items().stream().filter(item -> item.strategy().equals("CVE_OVERRIDE"))
                .findFirst().orElseThrow();
        assertEquals("1.0.1", override.targetVersion());
        assertEquals("CVE-2026-0003", override.finding().identifier());
        assertFalse(result.plan().errors().stream().anyMatch(issue -> issue.reason().equals("INVALID_STRATEGY_DECISION")));
    }

    @Test
    void assemblerSkipsConflictingTargetsAndReportsWarningForOnePhysicalProperty() throws Exception {
        PlanningProject project = directProject(List.of(library("org.example", "lib", "1.0", "CVE-2026-0001")));
        StrategyDecision first = propertyDecision(project, "1.1");
        StrategyDecision second = propertyDecision(project, "1.2");

        PlanDocument plan = new PlanningPlanAssembler().assemble(List.of(first, second), List.of(), List.of(),
                repository, COMMIT, UpdateLevel.MINOR, 1, 1, 1, 0).plan();

        assertTrue(plan.items().isEmpty());
        assertTrue(plan.errors().isEmpty());
        assertEquals(1, plan.warnings().stream()
                .filter(issue -> issue.reason().equals("PLAN_CHANGE_CONFLICT")).count());
        String warning = plan.warnings().stream()
                .filter(issue -> issue.reason().equals("PLAN_CHANGE_CONFLICT"))
                .findFirst().orElseThrow().message();
        assertTrue(warning.contains("library=org.example:lib"));
        assertTrue(warning.contains("pomPaths=[pom.xml]"));
        assertTrue(warning.contains("currentVersions=[1.0]"));
        assertTrue(warning.contains("targetVersions=[1.1,1.2]"));
        assertTrue(warning.contains("strategies=[PROPERTY]"));
    }

    private PlanningService planner() {
        MavenPort unused = new MavenPort() {
            @Override public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
                throw new AssertionError("Maven must not run for this fixture");
            }
            @Override public MavenExecutionResult generateDependencyTree(MavenDependencyTreeRequest request) {
                throw new AssertionError("Maven must not run for this fixture");
            }
        };
        return new PlanningService(new NioFileSystemAdapter(), unused, repository.resolve("probes"));
    }

    private PlanningProject directProject(List<VulnerableLibrary> libraries) throws Exception {
        StringBuilder dependencies = new StringBuilder("<dependencies>");
        List<EffectivePom.Dependency> effective = new java.util.ArrayList<>();
        int line = 1;
        for (VulnerableLibrary library : libraries) {
            dependencies.append("<dependency><groupId>").append(library.groupId()).append("</groupId><artifactId>")
                    .append(library.artifactId()).append("</artifactId><version>").append(library.version())
                    .append("</version></dependency>");
            effective.add(new EffectivePom.Dependency(library.groupId(), library.artifactId(), library.version(),
                    null, null, null, new EffectivePom.VersionLocation("com.example:app:1.0", line++), null));
        }
        dependencies.append("</dependencies>");
        Path pom = writePom(dependencies.toString());
        return new PlanningProject("com.example:app:1.0", pom, model("app", effective, List.of()), true);
    }

    private Path writePom(String dependencies) throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, "<project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>"
                + "<artifactId>app</artifactId><version>1.0</version>" + dependencies + "</project>");
        return pom;
    }

    private EffectivePom model(String artifact, List<EffectivePom.Dependency> dependencies,
                               List<EffectivePom.Dependency> managed) {
        Instant at = Instant.parse("2026-01-01T00:00:00Z");
        return new EffectivePom(new EffectivePom.Metadata("hash", at), "com.example", artifact, "1.0", null,
                dependencies, managed, List.of(new EffectivePom.PomSource("com.example", artifact, "1.0",
                        "pom.xml", "hash", at, true)));
    }

    private static StrategyDecision propertyDecision(PlanningProject project, String target) {
        return new StrategyDecision(PlanningStrategy.PROPERTY, project, new PlanArtifact("org.example", "lib"),
                "1.0", target, List.of("/project/properties/lib.version"), "lib.version",
                VersionSource.SourceSection.DEPENDENCIES, List.of("org.example:lib:1.0"),
                List.of("CVE-2026-0001"), List.of(), Map.of(), List.of());
    }

    private static CorrelationEntry entry(VulnerableLibrary library, DependencyTreeOccurrence occurrence) {
        return new CorrelationEntry(key(library), CorrelationStatus.MATCHED, List.of(occurrence), List.of());
    }

    private static DependencyTreeOccurrence occurrence(String project, String path, int depth, String node) {
        return new DependencyTreeOccurrence(project, path, node, depth, null, "1.0", "DEPENDENCY");
    }

    private static CanonicalScanReport report(VulnerableLibrary... libraries) {
        return new CanonicalScanReport(1, ReportStatus.PARSED, null, List.of(libraries), List.of(), List.of(), List.of());
    }

    private static VulnerableLibrary library(String group, String artifact, String version, String cve) {
        return new VulnerableLibrary(group, artifact, version, List.of(cve), Severity.HIGH, null, List.of());
    }

    private static String key(VulnerableLibrary library) {
        return library.groupId() + ":" + library.artifactId() + ":" + library.version();
    }

    private static List<VersionCacheDocument.VersionEntry> versions(String... values) {
        return java.util.Arrays.stream(values).map(value -> new VersionCacheDocument.VersionEntry(
                value, List.of("fixture"), "RELEASE")).toList();
    }
}
