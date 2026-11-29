package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.DependencyTree;
import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.model.ArtifactCoordinate;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.UpdateLevel;

class PlanningOverrideReviewerTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void createsRemovalItemAndRestoresPomAfterRedundantReview() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        String original = """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>g</groupId><artifactId>a</artifactId>
                    <version>${cve-override.a.version}</version>
                  </dependency></dependencies></dependencyManagement>
                  <properties><cve-override.a.version>1.0.0</cve-override.a.version></properties>
                </project>
                """;
        Files.writeString(pom, original);
        EffectivePom baseline = effective("1.0.0");
        PlanningProject project = new PlanningProject("g:app:${revision}", pom, baseline, true);

        FakeMaven maven = new FakeMaven("2.0.0");
        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(),
                maven, temporaryDirectory.resolve("probe"))
                .review(List.of(project), temporaryDirectory, "commit", null);

        assertEquals(OverrideReviewStatus.REDUNDANT, result.entries().get(0).status());
        assertEquals(PlanningStrategy.REMOVE_CVE_OVERRIDE, result.decisions().get(0).strategy());
        assertEquals(original, Files.readString(pom));
        assertFalse(maven.effectivePomOutput.toString().contains("${revision}"));
        assertTrue(Files.list(temporaryDirectory)
                .noneMatch(path -> path.getFileName().toString().contains("scafix-override-")));
    }

    @Test
    void ignoresDependencyManagementVersionsThatDoNotUseCveOverrideProperty() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        String original = """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>g</groupId><artifactId>a</artifactId>
                    <version>${not-cve-override.a.version}</version>
                  </dependency></dependencies></dependencyManagement>
                  <properties><not-cve-override.a.version>1.0.0</not-cve-override.a.version></properties>
                </project>
                """;
        Files.writeString(pom, original);
        PlanningProject project = new PlanningProject("g:app:1", pom, effective("1.0.0"), true);
        FakeMaven maven = new FakeMaven("2.0.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(),
                maven, temporaryDirectory.resolve("probe"))
                .review(List.of(project), temporaryDirectory, "commit", null);

        assertTrue(result.entries().isEmpty());
        assertTrue(result.decisions().isEmpty());
        assertTrue(result.warnings().isEmpty());
        assertTrue(result.errors().isEmpty());
        assertNull(maven.effectivePomOutput);
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void reportsMavenFailureAndRestoresPomDuringOverrideReview() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        String original = """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>g</groupId><artifactId>a</artifactId><version>${cve-override.a.version}</version>
                  </dependency></dependencies></dependencyManagement>
                  <properties><cve-override.a.version>1.0.0</cve-override.a.version></properties>
                </project>
                """;
        Files.writeString(pom, original);
        PlanningProject project = new PlanningProject("g:app:1", pom, effective("1.0.0"), true);

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(),
                new FakeMaven(true, "2.0.0"), temporaryDirectory.resolve("probe"))
                .review(List.of(project), temporaryDirectory, "commit", null);

        assertEquals(OverrideReviewStatus.INCONCLUSIVE, result.entries().getFirst().status());
        assertTrue(result.errors().stream().anyMatch(issue -> issue.reason().equals("MAVEN_ANALYSIS_FAILED")));
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void appliesAllAvailableDirectUpdatesBeforeOneEffectivePomProbe() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        String original = """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencies>
                    <dependency><groupId>x</groupId><artifactId>b</artifactId><version>1.0.0</version></dependency>
                    <dependency><groupId>x</groupId><artifactId>e</artifactId><version>1.0.0</version></dependency>
                  </dependencies>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>g</groupId><artifactId>d</artifactId>
                    <version>${cve-override.d.version}</version>
                  </dependency></dependencies></dependencyManagement>
                  <properties><cve-override.d.version>2.0.0</cve-override.d.version></properties>
                </project>
                """;
        Files.writeString(pom, original);
        EffectivePom baseline = new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "g", "app", "1", null,
                List.of(new EffectivePom.Dependency("x", "b", "1.0.0", null, null, null, null),
                        new EffectivePom.Dependency("x", "e", "1.0.0", null, null, null, null)),
                List.of(new EffectivePom.Dependency("g", "d", "2.0.0", null, null, null, null)), List.of());
        PlanningProject project = new PlanningProject("g:app:1", pom, baseline, true);
        DependencyTreeNode root = new DependencyTreeNode(null, new ArtifactCoordinate("g", "app", "1"), "", false,
                List.of(new DependencyTreeNode("0", new ArtifactCoordinate("x", "b", "1.0.0"), "compile", false,
                                List.of(new DependencyTreeNode("0.0", new ArtifactCoordinate("g", "d", "2.0.0"), "compile", false, List.of()))),
                        new DependencyTreeNode("1", new ArtifactCoordinate("x", "e", "1.0.0"), "compile", false,
                                List.of(new DependencyTreeNode("1.0", new ArtifactCoordinate("g", "d", "2.0.0"), "compile", false, List.of())))));
        ProjectTree tree = new ProjectTree("g:app:1", pom, new DependencyTree(root, Map.of()));
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = Map.of(
                "x:b", List.of(new VersionCacheDocument.VersionEntry("1.1.0", List.of(), "release")),
                "x:e", List.of(new VersionCacheDocument.VersionEntry("1.2.0", List.of(), "release")));
        FakeMaven maven = new FakeMaven("2.0.0");

        PlanningOverrideReviewer service = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe"));
        assertEquals(Set.of("x:b", "x:e"), service.versionKeysForReview(List.of(project), List.of(tree)));
        PlanningOverrideReviewResult result = service.review(List.of(project), List.of(tree), versions,
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(OverrideReviewStatus.REDUNDANT, result.entries().get(0).status());
        assertEquals(3, result.decisions().size());
        assertTrue(result.decisions().stream().anyMatch(item -> item.artifact().artifactId().equals("b")
                && item.targetVersion().equals("1.1.0")));
        assertTrue(result.decisions().stream().anyMatch(item -> item.artifact().artifactId().equals("e")
                && item.targetVersion().equals("1.2.0")));
        assertTrue(maven.probePom.contains("<artifactId>b</artifactId><version>1.1.0</version>"));
        assertTrue(maven.probePom.contains("<artifactId>e</artifactId><version>1.2.0</version>"));
        assertEquals(1, maven.effectivePomCalls);
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void appliesOneCommonTargetWhenSeveralPathDependenciesShareAProperty() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        String original = """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <properties><shared.version>1.0.0</shared.version><cve-override.d.version>2.0.0</cve-override.d.version></properties>
                  <dependencies>
                    <dependency><groupId>x</groupId><artifactId>b</artifactId><version>${shared.version}</version></dependency>
                    <dependency><groupId>x</groupId><artifactId>e</artifactId><version>${shared.version}</version></dependency>
                  </dependencies>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>g</groupId><artifactId>d</artifactId><version>${cve-override.d.version}</version>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """;
        Files.writeString(pom, original);
        EffectivePom baseline = new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "g", "app", "1", null,
                List.of(new EffectivePom.Dependency("x", "b", "1.0.0", null, null, null, null, "shared.version"),
                        new EffectivePom.Dependency("x", "e", "1.0.0", null, null, null, null, "shared.version")),
                List.of(new EffectivePom.Dependency("g", "d", "2.0.0", null, null, null, null,
                        "cve-override.d.version")), List.of());
        PlanningProject project = new PlanningProject("g:app:1", pom, baseline, true);
        DependencyTreeNode root = new DependencyTreeNode(null, new ArtifactCoordinate("g", "app", "1"), "", false,
                List.of(new DependencyTreeNode("0", new ArtifactCoordinate("x", "b", "1.0.0"), "compile", false,
                                List.of(new DependencyTreeNode("0.0", new ArtifactCoordinate("g", "d", "2.0.0"), "compile", false, List.of()))),
                        new DependencyTreeNode("1", new ArtifactCoordinate("x", "e", "1.0.0"), "compile", false,
                                List.of(new DependencyTreeNode("1.0", new ArtifactCoordinate("g", "d", "2.0.0"), "compile", false, List.of())))));
        ProjectTree tree = new ProjectTree("g:app:1", pom, new DependencyTree(root, Map.of()));
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = Map.of(
                "x:b", List.of(new VersionCacheDocument.VersionEntry("1.1.0", List.of(), "release"),
                        new VersionCacheDocument.VersionEntry("1.2.0", List.of(), "release")),
                "x:e", List.of(new VersionCacheDocument.VersionEntry("1.1.0", List.of(), "release"),
                        new VersionCacheDocument.VersionEntry("1.3.0", List.of(), "release")));
        FakeMaven maven = new FakeMaven("2.0.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(tree), versions,
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        List<StrategyDecision> propertyUpdates = result.decisions().stream()
                .filter(item -> item.strategy() == PlanningStrategy.PROPERTY).toList();
        assertEquals(2, propertyUpdates.size());
        assertTrue(propertyUpdates.stream().allMatch(item -> item.targetVersion().equals("1.1.0")));
        assertTrue(maven.probePom.contains("<shared.version>1.1.0</shared.version>"));
        assertEquals(1, maven.effectivePomCalls);
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void suggestsRemovingLocalParentPropertyWhenParentValueIsNotOlder() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        String original = """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2.0.0</version></parent>
                  <properties><shared.version>1.0.0</shared.version></properties>
                </project>
                """;
        Files.writeString(pom, original);
        PlanningProject project = new PlanningProject("g:app:1", pom, parentEffective("1.0.0"), true);
        FakeMaven maven = new FakeMaven("1.1.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(1, result.entries().size());
        assertEquals(OverrideReviewStatus.REDUNDANT, result.entries().get(0).status());
        assertEquals("shared.version", result.entries().get(0).propertyName());
        assertEquals(PlanningStrategy.REMOVE_PROPERTY, result.decisions().get(0).strategy());
        assertEquals("REMOVE", result.decisions().get(0).details().get("operation"));
        assertEquals("1.1.0", result.decisions().get(0).targetVersion());
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void keepsLocalParentPropertyWhenItIsNewer() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2.0.0</version></parent>
                  <properties><shared.version>2.0.0</shared.version></properties>
                </project>
                """);
        PlanningProject project = new PlanningProject("g:app:1", pom, parentEffective("2.0.0"), true);

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), new FakeMaven("1.1.0"),
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(OverrideReviewStatus.KEEP, result.entries().get(0).status());
        assertTrue(result.decisions().isEmpty());
        assertTrue(result.warnings().stream().anyMatch(item -> item.reason().equals("PARENT_PROPERTY_OVERRIDE_NEWER")));
    }

    @Test
    void reportsAnErrorAndKeepsRepeatedPropertyWhenEffectiveVersionIsUnresolved() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        String original = """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2.0.0</version></parent>
                  <properties><shared.version>1.0.0</shared.version></properties>
                </project>
                """;
        Files.writeString(pom, original);
        EffectivePom unresolved = new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "g", "app", "1",
                new EffectivePom.Dependency("org.example", "platform", "2.0.0", null, null, null, null),
                List.of(new EffectivePom.Dependency("x", "library", null, null, null, null,
                        new EffectivePom.VersionLocation("org.example:platform:2.0.0", 10), "shared.version")),
                List.of(), List.of(
                        new EffectivePom.PomSource("g", "app", "1", "pom.xml", "hash",
                                Instant.parse("2026-01-01T00:00:00Z"), true),
                        new EffectivePom.PomSource("org.example", "platform", "2.0.0", null, "external",
                                Instant.parse("2026-01-01T00:00:00Z"), false)));
        PlanningProject project = new PlanningProject("g:app:1", pom, unresolved, true);
        FakeMaven maven = new FakeMaven("1.1.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(OverrideReviewStatus.INCONCLUSIVE, result.entries().getFirst().status());
        assertTrue(result.errors().stream().anyMatch(issue -> issue.reason().equals("PARENT_PROPERTY_VALUE_UNRESOLVED")));
        assertTrue(result.decisions().isEmpty());
        assertEquals(0, maven.effectivePomCalls);
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void removesSamePropertyFromProjectAndLocalParentSequentiallyUntilExternalParent() throws Exception {
        Path parentPom = temporaryDirectory.resolve("parent/pom.xml");
        Path projectPom = temporaryDirectory.resolve("module/pom.xml");
        Files.createDirectories(parentPom.getParent());
        Files.createDirectories(projectPom.getParent());
        String parentOriginal = """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>3</version></parent>
                  <properties><shared.version>2.0.0</shared.version></properties>
                </project>
                """;
        String projectOriginal = """
                <project><groupId>g</groupId><artifactId>module</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <properties><shared.version>2.0.0</shared.version></properties>
                </project>
                """;
        Files.writeString(parentPom, parentOriginal);
        Files.writeString(projectPom, projectOriginal);
        EffectivePom baseline = inheritedPropertyEffective("2.0.0");
        PlanningProject project = new PlanningProject("g:module:1", projectPom, baseline, true);
        FakeMaven maven = new FakeMaven(parentPom, "2.0.0", "2.0.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(2, maven.effectivePomCalls);
        assertFalse(maven.probePoms.get(0).contains("<shared.version>2.0.0</shared.version>"));
        assertFalse(maven.probePoms.get(1).contains("<shared.version>2.0.0</shared.version>"));
        assertTrue(maven.parentProbePoms.get(0).contains("<shared.version>2.0.0</shared.version>"));
        assertFalse(maven.parentProbePoms.get(1).contains("<shared.version>2.0.0</shared.version>"));
        assertEquals(2, result.decisions().size());
        assertTrue(result.decisions().stream().allMatch(item -> item.strategy() == PlanningStrategy.REMOVE_PROPERTY));
        assertEquals(Set.of("module/pom.xml", "parent/pom.xml"), result.decisions().stream()
                .map(item -> temporaryDirectory.relativize(item.targetProject().pomPath()).toString().replace('\\', '/'))
                .collect(java.util.stream.Collectors.toSet()));
        assertEquals(projectOriginal, Files.readString(projectPom));
        assertEquals(parentOriginal, Files.readString(parentPom));
    }

    @Test
    void stopsParentPropertyRemovalWhenInheritedVersionWouldDrop() throws Exception {
        Path parentPom = temporaryDirectory.resolve("parent/pom.xml");
        Path projectPom = temporaryDirectory.resolve("module/pom.xml");
        Files.createDirectories(parentPom.getParent());
        Files.createDirectories(projectPom.getParent());
        Files.writeString(parentPom, """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <properties><shared.version>1.9.0</shared.version></properties>
                </project>
                """);
        String projectOriginal = """
                <project><groupId>g</groupId><artifactId>module</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <properties><shared.version>2.0.0</shared.version></properties>
                </project>
                """;
        Files.writeString(projectPom, projectOriginal);
        PlanningProject project = new PlanningProject("g:module:1", projectPom,
                inheritedPropertyEffective("2.0.0"), true);
        FakeMaven maven = new FakeMaven(parentPom, "1.9.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(1, maven.effectivePomCalls);
        assertTrue(result.decisions().isEmpty());
        assertEquals(OverrideReviewStatus.KEEP, result.entries().get(0).status());
        assertEquals(projectOriginal, Files.readString(projectPom));
    }

    @Test
    void keepsAcceptedChildRemovalWhenRemovingParentPropertyWouldLowerVersion() throws Exception {
        Path parentPom = temporaryDirectory.resolve("parent/pom.xml");
        Path projectPom = temporaryDirectory.resolve("module/pom.xml");
        Files.createDirectories(parentPom.getParent());
        Files.createDirectories(projectPom.getParent());
        String parentOriginal = """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <properties><shared.version>2.0.0</shared.version></properties>
                </project>
                """;
        String projectOriginal = """
                <project><groupId>g</groupId><artifactId>module</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <properties><shared.version>2.0.0</shared.version></properties>
                </project>
                """;
        Files.writeString(parentPom, parentOriginal);
        Files.writeString(projectPom, projectOriginal);
        PlanningProject project = new PlanningProject("g:module:1", projectPom,
                inheritedPropertyEffective("2.0.0"), true);
        FakeMaven maven = new FakeMaven(parentPom, "2.0.0", "1.9.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(2, maven.effectivePomCalls);
        assertEquals(1, result.decisions().size());
        assertEquals(projectPom, result.decisions().get(0).targetProject().pomPath());
        assertEquals(OverrideReviewStatus.REDUNDANT, result.entries().get(0).status());
        assertEquals(OverrideReviewStatus.KEEP, result.entries().get(1).status());
        assertEquals(projectOriginal, Files.readString(projectPom));
        assertEquals(parentOriginal, Files.readString(parentPom));
    }

    @Test
    void keepsAcceptedChildRemovalWhenMavenCannotResolveAfterParentPropertyRemoval() throws Exception {
        Path parentPom = temporaryDirectory.resolve("parent/pom.xml");
        Path projectPom = temporaryDirectory.resolve("module/pom.xml");
        Files.createDirectories(parentPom.getParent());
        Files.createDirectories(projectPom.getParent());
        String parentOriginal = """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <properties><shared.version>2.0.0</shared.version></properties>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>x</groupId><artifactId>library</artifactId><version>${shared.version}</version>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """;
        String projectOriginal = """
                <project><groupId>g</groupId><artifactId>module</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <properties><shared.version>2.0.0</shared.version></properties>
                </project>
                """;
        Files.writeString(parentPom, parentOriginal);
        Files.writeString(projectPom, projectOriginal);
        PlanningProject project = new PlanningProject("g:module:1", projectPom,
                inheritedPropertyEffective("2.0.0"), true);
        FakeMaven maven = new FakeMaven(parentPom, "2.0.0", "2.0.0").failOnEffectivePomCall(2);

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(2, maven.effectivePomCalls);
        assertEquals(1, result.decisions().size());
        assertEquals(projectPom, result.decisions().getFirst().targetProject().pomPath());
        assertEquals(OverrideReviewStatus.REDUNDANT, result.entries().get(0).status());
        assertEquals(OverrideReviewStatus.INCONCLUSIVE, result.entries().get(1).status());
        assertTrue(result.warnings().stream().anyMatch(issue ->
                issue.reason().equals("PARENT_PROPERTY_VALUE_UNRESOLVED")));
        assertTrue(result.errors().isEmpty());
        assertEquals(projectOriginal, Files.readString(projectPom));
        assertEquals(parentOriginal, Files.readString(parentPom));
    }

    private static EffectivePom effective(String version) {
        return new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "g", "app", "1", null, List.of(),
                List.of(new EffectivePom.Dependency("g", "a", version, null, null, null, null)), List.of());
    }

    private static EffectivePom parentEffective(String version) {
        return new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "g", "app", "1",
                new EffectivePom.Dependency("org.example", "platform", "2.0.0", null, null, null, null),
                List.of(new EffectivePom.Dependency("g", "a", version, null, null, null,
                        new EffectivePom.VersionLocation("org.example:platform:2.0.0", 10), "shared.version")),
                List.of(), List.of(
                        new EffectivePom.PomSource("g", "app", "1", "pom.xml", "hash",
                                Instant.parse("2026-01-01T00:00:00Z"), true),
                        new EffectivePom.PomSource("org.example", "platform", "2.0.0", null, "external",
                                Instant.parse("2026-01-01T00:00:00Z"), false)));
    }

    private EffectivePom inheritedPropertyEffective(String version) {
        return new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "g", "module", "1", new EffectivePom.Dependency("g", "parent", "1", null, null, null, null),
                List.of(), List.of(new EffectivePom.Dependency("x", "library", version, null, null, null,
                        new EffectivePom.VersionLocation("g:parent:1", 10), "shared.version")),
                List.of(
                        new EffectivePom.PomSource("g", "module", "1", "module/pom.xml", "hash",
                                Instant.parse("2026-01-01T00:00:00Z"), true),
                        new EffectivePom.PomSource("g", "parent", "1", "parent/pom.xml", "hash",
                                Instant.parse("2026-01-01T00:00:00Z"), true),
                        new EffectivePom.PomSource("org.example", "platform", "3", null, "external",
                                Instant.parse("2026-01-01T00:00:00Z"), false)));
    }

    private static final class FakeMaven implements MavenPort {
        private final List<String> versions;
        private final Path observedParentPom;
        private final boolean fail;
        private int failOnEffectivePomCall = -1;
        private Path effectivePomOutput;
        private String probePom;
        private int effectivePomCalls;
        private final List<String> probePoms = new java.util.ArrayList<>();
        private final List<String> parentProbePoms = new java.util.ArrayList<>();

        private FakeMaven(String... versions) { this(null, false, versions); }

        private FakeMaven(boolean fail, String... versions) { this(null, fail, versions); }

        private FakeMaven(Path observedParentPom, String... versions) { this(observedParentPom, false, versions); }

        private FakeMaven(Path observedParentPom, boolean fail, String... versions) {
            this.observedParentPom = observedParentPom;
            this.fail = fail;
            this.versions = List.of(versions);
        }

        private FakeMaven failOnEffectivePomCall(int call) {
            this.failOnEffectivePomCall = call;
            return this;
        }

        @Override public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
            effectivePomOutput = request.outputFile();
            String version = versions.get(Math.min(effectivePomCalls, versions.size() - 1));
            effectivePomCalls++;
            try {
                probePom = Files.readString(request.pomFile());
                probePoms.add(probePom);
                if (observedParentPom != null) parentProbePoms.add(Files.readString(observedParentPom));
            }
            catch (Exception exception) { throw new IllegalStateException(exception); }
            if (fail || effectivePomCalls == failOnEffectivePomCall)
                throw new PortException(PortException.Kind.PROCESS_FAILED, "simulated Maven failure");
            String xml = """
                    <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                      <dependencyManagement><dependencies><dependency>
                        <groupId>g</groupId><artifactId>a</artifactId><version>%s</version>
                      </dependency><dependency>
                        <groupId>g</groupId><artifactId>d</artifactId><version>%s</version>
                      </dependency><dependency>
                        <groupId>x</groupId><artifactId>library</artifactId><version>%s</version>
                      </dependency></dependencies></dependencyManagement>
                    </project>
                    """.formatted(version, version, version);
            Filesystem.write(request.outputFile(), xml);
            return result(request.outputFile());
        }

        @Override public MavenExecutionResult generateDependencyTree(MavenDependencyTreeRequest request) {
            return result(request.outputFile());
        }

        private static MavenExecutionResult result(Path output) {
            return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false), output);
        }

        private static final class Filesystem {
            private static void write(Path path, String value) {
                try { Files.createDirectories(path.getParent()); Files.writeString(path, value); }
                catch (Exception exception) { throw new IllegalStateException(exception); }
            }
        }
    }
}
