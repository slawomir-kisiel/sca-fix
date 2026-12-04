package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;

class ParentChainPlanningTest {
    @TempDir
    Path repository;

    @Test
    void upgradesDirectParentWhenVulnerabilityIsDefinedByDeeperParent() throws Exception {
        Path appPom = repository.resolve("app/pom.xml");
        Path starterPom = repository.resolve("starter-parent/pom.xml");
        Path dependenciesPom = repository.resolve("dependencies-parent/pom.xml");
        write(appPom, """
                <project><modelVersion>4.0.0</modelVersion>
                  <parent><groupId>com.example</groupId><artifactId>starter-parent</artifactId><version>1.0</version>
                    <relativePath>../starter-parent/pom.xml</relativePath></parent>
                  <artifactId>app</artifactId>
                  <dependencies><dependency><groupId>org.example</groupId><artifactId>vulnerable-library</artifactId></dependency></dependencies>
                </project>
                """);
        write(starterPom, """
                <project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>
                  <artifactId>starter-parent</artifactId><version>1.0</version>
                  <parent><groupId>com.example</groupId><artifactId>dependencies-parent</artifactId><version>1.0</version>
                    <relativePath>../dependencies-parent/pom.xml</relativePath></parent>
                </project>
                """);
        write(dependenciesPom, """
                <project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>
                  <artifactId>dependencies-parent</artifactId><version>1.0</version>
                  <dependencyManagement><dependencies><dependency><groupId>org.example</groupId>
                    <artifactId>vulnerable-library</artifactId><version>1.0.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);

        PlanningProject app = project(appPom, "app", parent("com.example", "starter-parent", "1.0"),
                List.of(dependency("org.example", "vulnerable-library", "1.0.0",
                        "com.example:dependencies-parent:1.0")), List.of(
                        source("com.example", "app", "1.0", "app/pom.xml"),
                        source("com.example", "starter-parent", "1.0", "starter-parent/pom.xml"),
                        source("com.example", "dependencies-parent", "1.0", "dependencies-parent/pom.xml")));
        PlanningProject starter = project(starterPom, "starter-parent",
                parent("com.example", "dependencies-parent", "1.0"), List.of(), List.of());
        PlanningProject dependencies = project(dependenciesPom, "dependencies-parent", null,
                List.of(), List.of());
        VulnerableLibrary library = new VulnerableLibrary("org.example", "vulnerable-library", "1.0.0",
                List.of("CVE-TEST-0001"), Severity.HIGH, null, List.of());
        VersionSource source = new VersionSource("org.example:vulnerable-library", "1.0.0",
                VersionSource.SourceSection.DEPENDENCY_MANAGEMENT,
                "com.example:dependencies-parent", "com.example:dependencies-parent", dependenciesPom,
                "dependencies-parent/pom.xml", 4, "1.0.0", null, null, null, null, true,
                VersionSource.Status.RESOLVED, null);
        PlanningCandidate candidate = new PlanningCandidate(library, app, source,
                List.of(new DependencyTreeOccurrence(app.projectId(), "app/0", "0", 1, null,
                        "1.0.0", "DEPENDENCY")), "1.0.0", "1.1.0", "1.1.0", List.of());

        PlanningStrategyContext context = new PlanningStrategyContextFactory(new NioFileSystemAdapter()).create(
                candidate, List.of(app, starter, dependencies), repository,
                Map.of("com.example:starter-parent", versions("1.0", "1.1")), UpdateLevel.MINOR,
                ParentPropertyOverrideStrategy.PROJECT, true);
        StrategyResolution result = new PlanningStrategyResolver().resolve(candidate, context);

        assertNotNull(context.parentUpgrade());
        assertEquals(1, result.decisions().size());
        StrategyDecision decision = result.decisions().get(0);
        assertEquals(PlanningStrategy.UPGRADE_PARENT, decision.strategy());
        assertEquals(app, decision.targetProject());
        assertEquals("starter-parent", decision.artifact().artifactId());
        assertEquals("1.0", decision.currentVersion());
        assertEquals("1.1", decision.targetVersion());
        assertEquals(List.of("/project/parent/version"), decision.targetElements());
    }

    @Test
    void upgradesLastLocalParentWhenVersionOriginIsDefinedByExternalAncestor() throws Exception {
        Path appPom = repository.resolve("app/pom.xml");
        Path localParentPom = repository.resolve("local-parent/pom.xml");
        write(appPom, """
                <project><modelVersion>4.0.0</modelVersion>
                  <parent><groupId>com.example</groupId><artifactId>local-parent</artifactId><version>1.0</version>
                    <relativePath>../local-parent/pom.xml</relativePath></parent>
                  <artifactId>app</artifactId>
                  <dependencies><dependency><groupId>org.example</groupId><artifactId>vulnerable-library</artifactId></dependency></dependencies>
                </project>
                """);
        write(localParentPom, """
                <project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>
                  <artifactId>local-parent</artifactId><version>1.0</version>
                  <parent><groupId>com.external</groupId><artifactId>platform-parent</artifactId><version>1.0</version></parent>
                </project>
                """);

        Path mavenRepository = repository.resolve("m2");
        Path externalPom = mavenRepository.resolve("com/external/platform-parent/1.0/platform-parent-1.0.pom");
        write(externalPom, """
                <project><modelVersion>4.0.0</modelVersion><groupId>com.external</groupId>
                  <artifactId>platform-parent</artifactId><version>1.0</version>
                  <parent><groupId>com.external</groupId><artifactId>company-parent</artifactId><version>1.0</version></parent>
                </project>
                """);
        String oldMavenRepository = System.getProperty("maven.repo.local");
        System.setProperty("maven.repo.local", mavenRepository.toString());
        try {
            PlanningProject app = project(appPom, "app", parent("com.example", "local-parent", "1.0"),
                    List.of(dependency("org.example", "vulnerable-library", "1.0.0",
                            "com.external:company-parent:1.0")), List.of());
            PlanningProject localParent = project(localParentPom, "local-parent",
                    parent("com.external", "platform-parent", "1.0"), List.of(), List.of());
            VulnerableLibrary library = new VulnerableLibrary("org.example", "vulnerable-library", "1.0.0",
                    List.of("CVE-TEST-0002"), Severity.HIGH, null, List.of());
            VersionSource source = new VersionSource("org.example:vulnerable-library", "1.0.0",
                    VersionSource.SourceSection.DEPENDENCY_MANAGEMENT,
                    "com.external:company-parent", "com.external:company-parent", externalPom,
                    externalPom.toString(), 1, "1.0.0", null, null, null, null, true,
                    VersionSource.Status.RESOLVED, null);
            PlanningCandidate candidate = new PlanningCandidate(library, app, source,
                    List.of(new DependencyTreeOccurrence(app.projectId(), "app/0", "0", 1, null,
                            "1.0.0", "DEPENDENCY")), "1.0.0", "1.1.0", "1.1.0", List.of());

            PlanningStrategyContext context = new PlanningStrategyContextFactory(new NioFileSystemAdapter()).create(
                    candidate, List.of(app, localParent), repository,
                    Map.of("com.external:platform-parent", versions("1.0", "1.1")), UpdateLevel.MINOR,
                    ParentPropertyOverrideStrategy.PROJECT, true);
            StrategyDecision decision = new PlanningStrategyResolver().resolve(candidate, context).decisions().get(0);

            assertEquals(PlanningStrategy.UPGRADE_PARENT, decision.strategy());
            assertEquals(localParent, decision.targetProject());
            assertEquals("platform-parent", decision.artifact().artifactId());
            assertEquals("1.0", decision.currentVersion());
            assertEquals("1.1", decision.targetVersion());
        } finally {
            if (oldMavenRepository == null) System.clearProperty("maven.repo.local");
            else System.setProperty("maven.repo.local", oldMavenRepository);
        }
    }

    @Test
    void upgradesDirectExternalParentWhenVulnerabilityIsManagedByThatParent() throws Exception {
        Path appPom = repository.resolve("app/pom.xml");
        write(appPom, """
                <project><modelVersion>4.0.0</modelVersion>
                  <parent><groupId>com.external</groupId><artifactId>platform-parent</artifactId><version>1.0</version></parent>
                  <groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <dependencies><dependency><groupId>org.example</groupId><artifactId>vulnerable-library</artifactId></dependency></dependencies>
                </project>
                """);
        Path mavenRepository = repository.resolve("m2");
        Path externalPom = mavenRepository.resolve("com/external/platform-parent/1.0/platform-parent-1.0.pom");
        write(externalPom, """
                <project><modelVersion>4.0.0</modelVersion><groupId>com.external</groupId>
                  <artifactId>platform-parent</artifactId><version>1.0</version>
                  <dependencyManagement><dependencies><dependency><groupId>org.example</groupId>
                    <artifactId>vulnerable-library</artifactId><version>1.0.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);

        String oldMavenRepository = System.getProperty("maven.repo.local");
        System.setProperty("maven.repo.local", mavenRepository.toString());
        try {
            PlanningProject app = project(appPom, "app", parent("com.external", "platform-parent", "1.0"),
                    List.of(dependency("org.example", "vulnerable-library", "1.0.0",
                            "com.external:platform-parent:1.0")), List.of());
            VulnerableLibrary library = new VulnerableLibrary("org.example", "vulnerable-library", "1.0.0",
                    List.of("CVE-TEST-0003"), Severity.HIGH, null, List.of());
            VersionSource source = new VersionSource("org.example:vulnerable-library", "1.0.0",
                    VersionSource.SourceSection.DEPENDENCY_MANAGEMENT,
                    "com.external:platform-parent", "com.external:platform-parent", externalPom,
                    externalPom.toString(), 1, "1.0.0", null, null, null, null, true,
                    VersionSource.Status.RESOLVED, null);
            PlanningCandidate candidate = new PlanningCandidate(library, app, source,
                    List.of(new DependencyTreeOccurrence(app.projectId(), "app/0", "0", 1, null,
                            "1.0.0", "DEPENDENCY")), "1.0.0", "1.1.0", "1.1.0", List.of());

            PlanningStrategyContext context = new PlanningStrategyContextFactory(new NioFileSystemAdapter()).create(
                    candidate, List.of(app), repository,
                    Map.of("com.external:platform-parent", versions("1.0", "1.1")), UpdateLevel.MINOR,
                    ParentPropertyOverrideStrategy.PROJECT, true);
            StrategyDecision decision = new PlanningStrategyResolver().resolve(candidate, context).decisions().get(0);

            assertNotNull(context.parentUpgrade());
            assertEquals(PlanningStrategy.UPGRADE_PARENT, decision.strategy());
            assertEquals(app, decision.targetProject());
            assertEquals("platform-parent", decision.artifact().artifactId());
            assertEquals("1.0", decision.currentVersion());
            assertEquals("1.1", decision.targetVersion());
        } finally {
            if (oldMavenRepository == null) System.clearProperty("maven.repo.local");
            else System.setProperty("maven.repo.local", oldMavenRepository);
        }
    }

    @Test
    void createsInformationalExternalParentItemWhenManagedExternalParentHasNoNewerVersion() throws Exception {
        Path appPom = repository.resolve("app/pom.xml");
        write(appPom, """
                <project><modelVersion>4.0.0</modelVersion>
                  <parent><groupId>com.external</groupId><artifactId>platform-parent</artifactId><version>1.0</version></parent>
                  <groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <dependencies><dependency><groupId>org.example</groupId><artifactId>vulnerable-library</artifactId></dependency></dependencies>
                </project>
                """);
        Path mavenRepository = repository.resolve("m2");
        Path externalPom = mavenRepository.resolve("com/external/platform-parent/1.0/platform-parent-1.0.pom");
        write(externalPom, """
                <project><modelVersion>4.0.0</modelVersion><groupId>com.external</groupId>
                  <artifactId>platform-parent</artifactId><version>1.0</version>
                  <dependencyManagement><dependencies><dependency><groupId>org.example</groupId>
                    <artifactId>vulnerable-library</artifactId><version>1.0.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);

        String oldMavenRepository = System.getProperty("maven.repo.local");
        System.setProperty("maven.repo.local", mavenRepository.toString());
        try {
            PlanningProject app = project(appPom, "app", parent("com.external", "platform-parent", "1.0"),
                    List.of(dependency("org.example", "vulnerable-library", "1.0.0",
                            "com.external:platform-parent:1.0")), List.of());
            VulnerableLibrary library = new VulnerableLibrary("org.example", "vulnerable-library", "1.0.0",
                    List.of("CVE-TEST-0004"), Severity.HIGH, null, List.of());
            VersionSource source = new VersionSource("org.example:vulnerable-library", "1.0.0",
                    VersionSource.SourceSection.DEPENDENCY_MANAGEMENT,
                    "com.external:platform-parent", "com.external:platform-parent", externalPom,
                    externalPom.toString(), 1, "1.0.0", null, null, null, null, true,
                    VersionSource.Status.RESOLVED, null);
            PlanningCandidate candidate = new PlanningCandidate(library, app, source,
                    List.of(new DependencyTreeOccurrence(app.projectId(), "app/0", "0", 1, null,
                            "1.0.0", "DEPENDENCY")), "1.0.0", "1.1.0", "1.1.0", List.of());

            PlanningStrategyContext context = new PlanningStrategyContextFactory(new NioFileSystemAdapter()).create(
                    candidate, List.of(app), repository,
                    Map.of("com.external:platform-parent", versions("1.0")), UpdateLevel.MINOR,
                    ParentPropertyOverrideStrategy.PROJECT, true, null, CustomUpdateLevelRules.empty(),
                    UpdateLevelPatternRules.empty(),
                    ManagedExternalProjectRules.parse(List.of("com.external:platform-*")));
            StrategyDecision decision = new PlanningStrategyResolver().resolve(candidate, context).decisions().get(0);

            assertNotNull(context.parentUpgrade());
            assertEquals(PlanningStrategy.UPGRADE_EXT_PARENT, decision.strategy());
            assertEquals(app, decision.targetProject());
            assertEquals("platform-parent", decision.artifact().artifactId());
            assertEquals("1.0", decision.currentVersion());
            assertEquals(null, decision.targetVersion());

            PlanningCandidate withoutVulnerabilityUpgrade = candidate.withTargets(null, null, List.of());
            PlanningStrategyContext blockedContext = new PlanningStrategyContextFactory(new NioFileSystemAdapter()).create(
                    withoutVulnerabilityUpgrade, List.of(app), repository,
                    Map.of("com.external:platform-parent", versions("1.0")), UpdateLevel.MINOR,
                    ParentPropertyOverrideStrategy.PROJECT, true, null, CustomUpdateLevelRules.empty(),
                    UpdateLevelPatternRules.empty(),
                    ManagedExternalProjectRules.parse(List.of("com.external:parent-*")));
            StrategyResolution blocked = new PlanningStrategyResolver().resolve(withoutVulnerabilityUpgrade,
                    blockedContext);
            assertNull(blockedContext.parentUpgrade());
            assertTrue(blocked.decisions().isEmpty());
        } finally {
            if (oldMavenRepository == null) System.clearProperty("maven.repo.local");
            else System.setProperty("maven.repo.local", oldMavenRepository);
        }
    }

    private PlanningProject project(Path pom, String artifact, EffectivePom.Dependency parent,
                                    List<EffectivePom.Dependency> dependencies,
                                    List<EffectivePom.PomSource> chain) {
        EffectivePom model = new EffectivePom(new EffectivePom.Metadata("hash-" + artifact,
                Instant.parse("2026-01-01T00:00:00Z")), "com.example", artifact, "1.0", parent,
                dependencies, List.of(), chain);
        return new PlanningProject("com.example:" + artifact + ":1.0", pom, model, true);
    }

    private static EffectivePom.Dependency parent(String group, String artifact, String version) {
        return new EffectivePom.Dependency(group, artifact, version, null, "pom", null, null);
    }

    private static EffectivePom.Dependency dependency(String group, String artifact, String version,
                                                       String sourceCoordinates) {
        return new EffectivePom.Dependency(group, artifact, version, null, null, null,
                new EffectivePom.VersionLocation(sourceCoordinates, 4), null);
    }

    private static EffectivePom.PomSource source(String group, String artifact, String version, String path) {
        return new EffectivePom.PomSource(group, artifact, version, path, "hash-" + artifact,
                Instant.parse("2026-01-01T00:00:00Z"), true);
    }

    private static List<VersionCacheDocument.VersionEntry> versions(String... versions) {
        return java.util.Arrays.stream(versions)
                .map(version -> new VersionCacheDocument.VersionEntry(version, List.of("fixture"), "RELEASE"))
                .toList();
    }

    private static void write(Path path, String content) throws Exception {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
