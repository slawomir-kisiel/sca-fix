package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.report.UpdateLevel;

class PlanningOverrideReviewerTest {
    @TempDir
    Path repository;

    @Test
    void removesOnlyExplicitDependencyVersionWhenEffectiveManagementProvidesIt() throws Exception {
        Path pom = write("pom.xml", """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>1.0.0</version></dependency></dependencies>
                </project>
                """);
        EffectivePom model = model("app", List.of(dep("x", "library", "1.0.0", null, null)),
                List.of(dep("x", "library", "2.0.0", null, null)), List.of(source("g", "app", "pom.xml", true)));

        PlanningOverrideReviewResult result = reviewer().review(
                List.of(new PlanningProject("g:app:1", pom, model, true)), repository, "head", UpdateLevel.MAJOR);

        assertEquals(List.of(PlanningStrategy.REMOVE_VERSION), result.decisions().stream()
                .map(StrategyDecision::strategy).toList());
        assertEquals("1.0.0", result.decisions().get(0).currentVersion());
        assertEquals("2.0.0", result.decisions().get(0).targetVersion());
        assertTrue(Files.readString(pom).contains("<version>1.0.0</version>"));
    }

    @Test
    void removesExplicitVersionWhenItAlreadyEqualsEffectiveManagementAfterPriorUpdate() throws Exception {
        Path pom = write("equal/pom.xml", """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>1.1.0</version></dependency></dependencies></dependencyManagement>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>1.1.0</version></dependency></dependencies>
                </project>
                """);
        EffectivePom model = model("app", List.of(dep("x", "library", "1.1.0", null, null)),
                List.of(dep("x", "library", "1.1.0", null, null)),
                List.of(source("g", "app", "equal/pom.xml", true)));

        PlanningOverrideReviewResult result = reviewer().review(
                List.of(new PlanningProject("g:app:1", pom, model, true)), repository, "head", UpdateLevel.MINOR);

        assertEquals(List.of(PlanningStrategy.REMOVE_VERSION), result.decisions().stream()
                .map(StrategyDecision::strategy).toList());
        assertEquals("1.1.0", result.decisions().get(0).currentVersion());
        assertEquals("1.1.0", result.decisions().get(0).targetVersion());
        assertTrue(Files.readString(pom).contains("<version>1.1.0</version>"));
    }

    @Test
    void removesPropertyOnlyWhenTheSamePropertyIsInheritedByTheSelectedProject() throws Exception {
        Path parentPom = write("parent/pom.xml", """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <properties><library.version>2.0.0</library.version></properties>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>${library.version}</version></dependency></dependencies>
                </project>
                """);
        Path childPom = write("child/pom.xml", """
                <project><groupId>g</groupId><artifactId>child</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <properties><library.version>1.0.0</library.version></properties>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>${library.version}</version></dependency></dependencies>
                </project>
                """);
        EffectivePom child = model("child", List.of(dep("x", "library", "1.0.0", "g:child:1", "library.version")),
                List.of(), List.of(source("g", "child", "child/pom.xml", true), source("g", "parent", "parent/pom.xml", true)));
        PlanningOverrideReviewResult result = reviewer().review(
                List.of(new PlanningProject("g:child:1", childPom, child, true)), repository, "head", UpdateLevel.MAJOR);

        assertEquals(1, result.decisions().size());
        assertEquals(PlanningStrategy.REMOVE_PROPERTY, result.decisions().get(0).strategy());
        assertEquals("library.version", result.decisions().get(0).propertyName());
        assertTrue(Files.readString(childPom).contains("<library.version>1.0.0</library.version>"));
        assertTrue(Files.readString(parentPom).contains("<library.version>2.0.0</library.version>"));
    }

    @Test
    void ignoresLocalPropertyWithoutMatchingInheritedSource() throws Exception {
        Path pom = write("pom.xml", """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <properties><a.version>1.0.0</a.version></properties>
                  <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>${a.version}</version></dependency></dependencies></dependencyManagement>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId></dependency></dependencies>
                </project>
                """);
        EffectivePom model = model("app",
                List.of(dep("x", "library", "1.0.0", "g:app:1", "a.version")),
                List.of(dep("x", "library", "1.0.0", "g:app:1", "a.version")),
                List.of(source("g", "app", "pom.xml", true)));
        FakeMaven maven = new FakeMaven();

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(
                new NioFileSystemAdapter(), maven, repository.resolve("probe"))
                .review(List.of(new PlanningProject("g:app:1", pom, model, true)),
                        repository, "head", UpdateLevel.MINOR);

        assertTrue(result.decisions().isEmpty());
        assertTrue(result.warnings().isEmpty());
        assertTrue(result.errors().isEmpty());
        assertEquals(0, maven.effectivePomCalls);
        assertTrue(Files.readString(pom).contains("<a.version>1.0.0</a.version>"));
    }

    @Test
    void doesNotRemovePropertyFromRootProjectWithoutDirectParent() throws Exception {
        Path pom = write("root/pom.xml", """
                <project><groupId>g</groupId><artifactId>root</artifactId><version>1</version>
                  <properties><a.version>1.0.0</a.version></properties>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>${a.version}</version></dependency></dependencies>
                </project>
                """);
        EffectivePom model = model("root",
                List.of(dep("x", "library", "1.0.0", "g:root:1", "a.version")),
                List.of(), List.of(source("g", "root", "root/pom.xml", true)));
        FakeMaven maven = new FakeMaven();

        PlanningOverrideReviewResult result = new PlanningOverrideReviewer(
                new NioFileSystemAdapter(), maven, repository.resolve("probe"))
                .review(List.of(new PlanningProject("g:root:1", pom, model, true)),
                        repository, "head", UpdateLevel.MINOR);

        assertTrue(result.decisions().isEmpty());
        assertTrue(result.warnings().isEmpty());
        assertTrue(result.errors().isEmpty());
        assertEquals(0, maven.effectivePomCalls);
        assertTrue(Files.readString(pom).contains("<a.version>1.0.0</a.version>"));
    }

    @Test
    void validatesCustomUpdateLevelEvenWhenVersionCacheIsEmpty() throws Exception {
        Path parentPom = write("parent/pom.xml", """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <properties><library.version>1.1.0</library.version></properties>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>${library.version}</version></dependency></dependencies>
                </project>
                """);
        Path childPom = write("child/pom.xml", """
                <project><groupId>g</groupId><artifactId>child</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <properties><library.version>1.0.0</library.version></properties>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>${library.version}</version></dependency></dependencies>
                </project>
                """);
        EffectivePom child = model("child", List.of(dep("x", "library", "1.0.0", "g:child:1", "library.version")),
                List.of(), List.of(source("g", "child", "child/pom.xml", true),
                        source("g", "parent", "parent/pom.xml", true)));

        PlanningOverrideReviewResult result = reviewer().review(
                List.of(new PlanningProject("g:child:1", childPom, child, true)),
                List.of(), Map.of(), repository, "head", UpdateLevel.MINOR,
                UpdateLevelPatternRules.empty(), RejectPatternRules.empty(),
                CustomUpdateLevelRules.parse(List.of("x:library:PATCH")));

        assertTrue(result.decisions().isEmpty());
        assertTrue(result.warnings().isEmpty());
        assertTrue(Files.readString(childPom).contains("<library.version>1.0.0</library.version>"));
        assertTrue(Files.readString(parentPom).contains("<library.version>1.1.0</library.version>"));
    }

    @Test
    void validatesGlobalPatchWhenVersionCacheIsEmpty() throws Exception {
        Path parentPom = write("patch-parent/pom.xml", """
                <project><groupId>g</groupId><artifactId>patch-parent</artifactId><version>1</version>
                  <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>1.1.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);
        Path childPom = write("patch-child/pom.xml", """
                <project><groupId>g</groupId><artifactId>patch-child</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>patch-parent</artifactId><version>1</version></parent>
                  <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>1.0.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);
        EffectivePom parent = model("patch-parent", List.of(),
                List.of(dep("x", "library", "1.1.0", null, null)),
                List.of(source("g", "patch-parent", "patch-parent/pom.xml", true)));
        EffectivePom child = model("patch-child", List.of(),
                List.of(dep("x", "library", "1.0.0", "g:patch-child:1", null)),
                List.of(source("g", "patch-child", "patch-child/pom.xml", true),
                        source("g", "patch-parent", "patch-parent/pom.xml", true)));

        PlanningOverrideReviewResult result = reviewer().review(List.of(
                new PlanningProject("g:patch-parent:1", parentPom, parent, true),
                new PlanningProject("g:patch-child:1", childPom, child, true)),
                List.of(), Map.of(), repository, "head", UpdateLevel.PATCH,
                UpdateLevelPatternRules.empty(), RejectPatternRules.empty(),
                CustomUpdateLevelRules.empty());

        assertTrue(result.decisions().isEmpty());
        assertTrue(result.warnings().isEmpty());
        assertTrue(Files.readString(childPom).contains("<version>1.0.0</version>"));
    }

    @Test
    void validatesGlobalMinorWhenVersionCacheIsEmpty() throws Exception {
        Path parentPom = write("minor-parent/pom.xml", """
                <project><groupId>g</groupId><artifactId>minor-parent</artifactId><version>1</version>
                  <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>2.0.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);
        Path childPom = write("minor-child/pom.xml", """
                <project><groupId>g</groupId><artifactId>minor-child</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>minor-parent</artifactId><version>1</version></parent>
                  <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>1.1.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);
        EffectivePom parent = model("minor-parent", List.of(),
                List.of(dep("x", "library", "2.0.0", null, null)),
                List.of(source("g", "minor-parent", "minor-parent/pom.xml", true)));
        EffectivePom child = model("minor-child", List.of(),
                List.of(dep("x", "library", "1.1.0", "g:minor-child:1", null)),
                List.of(source("g", "minor-child", "minor-child/pom.xml", true),
                        source("g", "minor-parent", "minor-parent/pom.xml", true)));

        PlanningOverrideReviewResult result = reviewer().review(List.of(
                new PlanningProject("g:minor-parent:1", parentPom, parent, true),
                new PlanningProject("g:minor-child:1", childPom, child, true)),
                List.of(), Map.of(), repository, "head", UpdateLevel.MINOR,
                UpdateLevelPatternRules.empty(), RejectPatternRules.empty(),
                CustomUpdateLevelRules.empty());

        assertTrue(result.decisions().isEmpty());
        assertTrue(result.warnings().isEmpty());
        assertTrue(Files.readString(childPom).contains("<version>1.1.0</version>"));
    }

    @Test
    void doesNotModifyPropertyWhoseOwnerIsOutsideSelectedProjects() throws Exception {
        Path pom = write("pom.xml", """
                <project><groupId>g</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId></dependency></dependencies>
                </project>
                """);
        EffectivePom model = model("app", List.of(dep("x", "library", "1.0.0", "external:parent:1", "library.version")),
                List.of(), List.of(source("g", "app", "pom.xml", true), source("external", "parent", "external/pom.xml", false)));

        PlanningOverrideReviewResult result = reviewer().review(
                List.of(new PlanningProject("g:app:1", pom, model, true)), repository, "head", UpdateLevel.MINOR);

        assertTrue(result.decisions().isEmpty());
        assertTrue(result.entries().isEmpty());
    }

    @Test
    void removesOnlyExplicitManagementAndMatchesParentAttributes() throws Exception {
        Path parentPom = write("parent/pom.xml", """
                <project><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>
                  <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>2.0.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);
        Path childPom = write("child/pom.xml", """
                <project><groupId>g</groupId><artifactId>child</artifactId><version>1</version>
                  <parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>1.0.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);
        EffectivePom parent = model("parent", List.of(), List.of(dep("x", "library", "2.0.0", null, null)),
                List.of(source("g", "parent", "parent/pom.xml", true)));
        EffectivePom child = model("child", List.of(), List.of(dep("x", "library", "1.0.0", "g:child:1", null)),
                List.of(source("g", "child", "child/pom.xml", true), source("g", "parent", "parent/pom.xml", true)));
        PlanningOverrideReviewResult result = reviewer().review(List.of(
                new PlanningProject("g:parent:1", parentPom, parent, true),
                new PlanningProject("g:child:1", childPom, child, true)), repository, "head", UpdateLevel.MAJOR);

        assertEquals(1, result.decisions().size());
        assertEquals(PlanningStrategy.REMOVE_DEPENDENCY_MANAGEMENT, result.decisions().get(0).strategy());
        assertTrue(Files.readString(childPom).contains("<dependencyManagement>"));
        assertTrue(Files.readString(parentPom).contains("<dependencyManagement>"));
    }

    private PlanningOverrideReviewer reviewer() {
        return new PlanningOverrideReviewer(new NioFileSystemAdapter(), new FakeMaven(), repository.resolve("probe"));
    }

    private Path write(String relative, String content) throws Exception {
        Path path = repository.resolve(relative);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
        return path;
    }

    private static EffectivePom model(String artifact, List<EffectivePom.Dependency> dependencies,
                                      List<EffectivePom.Dependency> management, List<EffectivePom.PomSource> chain) {
        Map<String, EffectivePom.Property> properties = new java.util.LinkedHashMap<>();
        java.util.stream.Stream.concat(dependencies.stream(), management.stream())
                .filter(dependency -> dependency.versionProperty() != null)
                .forEach(dependency -> properties.putIfAbsent(dependency.versionProperty(),
                        new EffectivePom.Property(dependency.versionProperty(), dependency.version(),
                                dependency.versionLocation())));
        return new EffectivePom(new EffectivePom.Metadata("hash-" + artifact, Instant.parse("2026-01-01T00:00:00Z")),
                "g", artifact, "1", properties, null, dependencies, management, chain, List.of());
    }

    private static EffectivePom.Dependency dep(String group, String artifact, String version,
                                               String source, String property) {
        return new EffectivePom.Dependency(group, artifact, version, null, null, null,
                source == null ? null : new EffectivePom.VersionLocation(source, 1), property);
    }

    private static EffectivePom.PomSource source(String group, String artifact, String path, boolean local) {
        return new EffectivePom.PomSource(group, artifact, "1", path, "hash", Instant.parse("2026-01-01T00:00:00Z"), local);
    }

    private static final class FakeMaven implements MavenPort {
        private int effectivePomCalls;

        @Override
        public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
            try {
                effectivePomCalls++;
                Files.createDirectories(request.outputFile().getParent());
                Files.writeString(request.outputFile(), """
                        <project><groupId>g</groupId><artifactId>result</artifactId><version>1</version>
                          <dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>2.0.0</version></dependency></dependencies>
                          <dependencyManagement><dependencies><dependency><groupId>x</groupId><artifactId>library</artifactId><version>2.0.0</version></dependency></dependencies></dependencyManagement>
                        </project>
                        """);
                return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false), request.outputFile());
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }

        @Override
        public MavenExecutionResult generateDependencyTree(MavenDependencyTreeRequest request) {
            throw new PortException(PortException.Kind.UNSUPPORTED, "not used by override review tests");
        }
    }
}
