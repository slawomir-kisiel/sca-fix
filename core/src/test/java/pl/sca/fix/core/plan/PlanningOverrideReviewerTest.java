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
    void removesLocalManagementWhenParentProvidesAnEqualOrNewerVersion() throws Exception {
        Path pom = temporaryDirectory.resolve("pom.xml");
        String original = """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2</version></parent>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>g</groupId><artifactId>a</artifactId><version>1.0.0</version>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """;
        Files.writeString(pom, original);
        EffectivePom baseline = new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "g", "app", "1",
                new EffectivePom.Dependency("org.example", "platform", "2", null, null, null, null), List.of(),
                List.of(new EffectivePom.Dependency("g", "a", "1.0.0", null, null, null,
                        null)),
                List.of(new EffectivePom.PomSource("g", "app", "1", "pom.xml", "hash",
                                Instant.parse("2026-01-01T00:00:00Z"), true),
                        new EffectivePom.PomSource("org.example", "platform", "2", "", "external",
                                Instant.parse("2026-01-01T00:00:00Z"), false)));
        PlanningProject project = new PlanningProject("g:app:1", pom, baseline, true);

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(),
                new FakeMaven("2.0.0"), temporaryDirectory.resolve("probe"))
                .review(List.of(project), temporaryDirectory, "commit", null);

        assertTrue(result.decisions().stream().anyMatch(item ->
                item.strategy() == PlanningStrategy.REMOVE_DEPENDENCY_MANAGEMENT));
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void doesNotProbeLocalOverrideWithoutInheritedReplacement() throws Exception {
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

        assertTrue(result.entries().isEmpty());
        assertTrue(result.errors().isEmpty());
        assertEquals(original, Files.readString(pom));
    }

    @Test
    void reviewsOnlyChildPomManagementAndReusesAnalysedParentEffectivePom() throws Exception {
        Path parentPom = temporaryDirectory.resolve("parent/pom.xml");
        Path childPom = temporaryDirectory.resolve("child/pom.xml");
        Files.createDirectories(parentPom.getParent());
        Files.createDirectories(childPom.getParent());
        Files.writeString(parentPom, """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>g</groupId><artifactId>a</artifactId><version>2.0.0</version>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """);
        String childOriginal = """
                <project><groupId>g</groupId><artifactId>child</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>g</groupId><artifactId>a</artifactId><version>1.0.0</version>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """;
        Files.writeString(childPom, childOriginal);

        EffectivePom.Dependency inherited = new EffectivePom.Dependency("g", "a", "2.0.0", null,
                null, null, new EffectivePom.VersionLocation("g:parent:1", 4));
        EffectivePom parent = new EffectivePom(new EffectivePom.Metadata("parent-hash",
                Instant.parse("2026-01-01T00:00:00Z")), "g", "parent", "1", null, List.of(),
                List.of(inherited), List.of(new EffectivePom.PomSource("g", "parent", "1",
                        "parent/pom.xml", "parent-hash", Instant.parse("2026-01-01T00:00:00Z"), true)));
        EffectivePom child = new EffectivePom(new EffectivePom.Metadata("child-hash",
                Instant.parse("2026-01-01T00:00:00Z")), "g", "child", "1",
                new EffectivePom.Dependency("g", "parent", "1", null, null, null, null), List.of(),
                List.of(new EffectivePom.Dependency("g", "a", "1.0.0", null, null, null,
                        null)), List.of(new EffectivePom.PomSource("g", "child", "1", "child/pom.xml",
                        "child-hash", Instant.parse("2026-01-01T00:00:00Z"), true)));
        PlanningProject parentProject = new PlanningProject("g:parent:1", parentPom, parent, true);
        PlanningProject childProject = new PlanningProject("g:child:1", childPom, child, true);
        FakeMaven maven = new FakeMaven("3.0.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(parentProject, childProject),
                temporaryDirectory, "commit", null);

        assertEquals(1, result.decisions().size());
        assertEquals(PlanningStrategy.REMOVE_DEPENDENCY_MANAGEMENT, result.decisions().get(0).strategy());
        assertEquals(childPom, result.decisions().get(0).targetProject().pomPath());
        assertEquals(0, maven.effectivePomCalls);
        assertEquals(childOriginal, Files.readString(childPom));
        assertEquals(1, result.entries().size());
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
    void removesLocalPropertyWhenDependencyVersionComesFromInheritedDependencyManagement() throws Exception {
        Path parentPom = temporaryDirectory.resolve("parent/pom.xml");
        Path projectPom = temporaryDirectory.resolve("module/pom.xml");
        Files.createDirectories(parentPom.getParent());
        Files.createDirectories(projectPom.getParent());
        String parentOriginal = """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <properties><x.version>2.1.0</x.version></properties>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>x</groupId><artifactId>library</artifactId><version>${x.version}</version>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """;
        String projectOriginal = """
                <project><groupId>g</groupId><artifactId>module</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <properties><x.version>2.0.0</x.version></properties>
                  <dependencies><dependency>
                    <groupId>x</groupId><artifactId>library</artifactId>
                  </dependency></dependencies>
                </project>
                """;
        Files.writeString(parentPom, parentOriginal);
        Files.writeString(projectPom, projectOriginal);
        EffectivePom baseline = new EffectivePom(new EffectivePom.Metadata("hash",
                Instant.parse("2026-01-01T00:00:00Z")), "g", "module", "1",
                new EffectivePom.Dependency("g", "parent", "1", null, null, null, null),
                List.of(new EffectivePom.Dependency("x", "library", "2.0.0", null, null, null,
                        new EffectivePom.VersionLocation("g:parent:1", 7), "x.version")),
                List.of(new EffectivePom.Dependency("x", "library", "2.0.0", null, null, null,
                        new EffectivePom.VersionLocation("g:parent:1", 7), "x.version")),
                List.of(
                        new EffectivePom.PomSource("g", "module", "1", "module/pom.xml", "hash",
                                Instant.parse("2026-01-01T00:00:00Z"), true),
                        new EffectivePom.PomSource("g", "parent", "1", null, "parent-hash",
                                Instant.parse("2026-01-01T00:00:00Z"), false)));
        PlanningProject project = new PlanningProject("g:module:1", projectPom, baseline, true);
        FakeMaven maven = new FakeMaven("2.1.0");

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(1, result.decisions().size());
        assertEquals(PlanningStrategy.REMOVE_PROPERTY, result.decisions().get(0).strategy());
        assertEquals(projectPom, result.decisions().get(0).targetProject().pomPath());
        assertEquals("x.version", result.decisions().get(0).details().get("propertyName"));
        assertEquals(1, maven.effectivePomCalls);
        assertEquals(projectOriginal, Files.readString(projectPom));
        assertEquals(parentOriginal, Files.readString(parentPom));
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

        assertEquals(OverrideReviewStatus.INCONCLUSIVE, result.entries().get(0).status());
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
                inheritedPropertyDependencyEffective("2.0.0"), true);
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
                inheritedPropertyDependencyEffective("2.0.0"), true);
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
                inheritedPropertyDependencyEffective("2.0.0"), true);
        FakeMaven maven = new FakeMaven(parentPom, "2.0.0", "2.0.0").failOnEffectivePomCall(2);

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(new NioFileSystemAdapter(), maven,
                temporaryDirectory.resolve("probe")).review(List.of(project), List.of(), Map.of(),
                temporaryDirectory, "commit", UpdateLevel.MINOR);

        assertEquals(2, maven.effectivePomCalls);
        assertEquals(1, result.decisions().size());
        assertEquals(projectPom, result.decisions().get(0).targetProject().pomPath());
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

    private static EffectivePom inheritedPropertyDependencyEffective(String version) {
        return new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "g", "module", "1", new EffectivePom.Dependency("g", "parent", "1", null, null, null, null),
                List.of(new EffectivePom.Dependency("x", "library", version, null, null, null,
                        new EffectivePom.VersionLocation("g:parent:1", 10), "shared.version")), List.of(),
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
