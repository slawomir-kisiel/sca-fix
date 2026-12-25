package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import pl.sca.fix.core.report.UpdateLevel;

class UpdateAllPlannerTest {
    @TempDir Path repository;

    @Test
    void plansSourceLiteralAndSharedPropertyWithoutCreatingCveData() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <properties><platform.version>1.0.0</platform.version></properties>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>managed-a</artifactId><version>${platform.version}</version></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>managed-b</artifactId><version>${platform.version}</version></dependency>
                  </dependencies></dependencyManagement>
                  <dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>direct</artifactId><version>1.0.0</version></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>managed-a</artifactId></dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = new PlanningProject("app", pom,
                new EffectivePom(new EffectivePom.Metadata("source-hash", Instant.parse("2026-01-01T00:00:00Z")),
                        "com.example", "app", "1.0", null, List.of(), List.of(), List.of()), true);
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = Map.of(
                "org.example:managed-a", entries("1.0.0", "1.2.0"),
                "org.example:managed-b", entries("1.0.0", "1.1.0", "1.2.0"),
                "org.example:direct", entries("1.0.0", "1.1.0"));

        PlanDocument result = new UpdateAllPlanner(new NioFileSystemAdapter()).plan(List.of(project), versions,
                repository, "commit-sha", UpdateLevel.MINOR);

        assertEquals(2, result.items().size());
        PlanItem property = result.items().stream().filter(item -> "PROPERTY".equals(item.strategy())).findFirst().orElseThrow();
        assertEquals("1.2.0", property.targetVersion());
        assertEquals("org.example:managed-a,org.example:managed-b", property.details().get("affectedLibraries"));
        assertEquals("UPDATE_ALL", property.details().get("planningMode"));
        assertNull(property.finding());
        assertTrue(result.items().stream().anyMatch(item -> "DIRECT_DEPENDENCY".equals(item.strategy())
                && "1.1.0".equals(item.targetVersion())));
    }

    @Test
    void plansExternalParentAndImportedBomButSkipsLocalProjectDependency() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <parent><groupId>org.example</groupId><artifactId>external-parent</artifactId><version>1.0.0</version></parent>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>external-bom</artifactId><version>1.0.0</version><type>pom</type><scope>import</scope></dependency>
                  </dependencies></dependencyManagement>
                  <dependencies>
                    <dependency><groupId>com.example</groupId><artifactId>local-module</artifactId><version>1.0.0</version></dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = new PlanningProject("app", pom,
                new EffectivePom(new EffectivePom.Metadata("source-hash", Instant.parse("2026-01-01T00:00:00Z")),
                        "com.example", "app", "1.0", new EffectivePom.Dependency("org.example", "external-parent",
                                "1.0.0", null, "pom", null, null), List.of(), List.of(), List.of()), true);
        PlanningProject local = new PlanningProject("local", repository.resolve("local.xml"),
                new EffectivePom(new EffectivePom.Metadata("local-hash", Instant.parse("2026-01-01T00:00:00Z")),
                        "com.example", "local-module", "1.0.0", null, List.of(), List.of(), List.of()), true);
        Files.writeString(repository.resolve("local.xml"), "<project><groupId>com.example</groupId><artifactId>local-module</artifactId><version>1.0.0</version></project>");
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = Map.of(
                "org.example:external-parent", entries("1.0.0", "1.1.0"),
                "org.example:external-bom", entries("1.0.0", "1.1.0"),
                "com.example:local-module", entries("1.0.0", "1.1.0"));

        PlanDocument result = new UpdateAllPlanner(new NioFileSystemAdapter()).plan(List.of(project, local), versions,
                repository, "commit-sha", UpdateLevel.MINOR);

        assertEquals(2, result.items().size());
        assertTrue(result.items().stream().anyMatch(item -> "UPGRADE_PARENT".equals(item.strategy())
                && "PARENT".equals(item.details().get("editKind"))));
        assertTrue(result.items().stream().anyMatch(item -> "UPGRADE_PARENT".equals(item.strategy())
                && "BOM".equals(item.details().get("editKind"))));
        assertTrue(result.warnings().stream().noneMatch(item -> item.reason().equals("NO_UPDATE_AVAILABLE")));
    }

    @Test
    void appliesCustomUpdateLevelToDirectDependencyParentAndBom() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <parent><groupId>org.apache</groupId><artifactId>parent</artifactId><version>1.0.0</version></parent>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.apache</groupId><artifactId>bom</artifactId><version>1.0.0</version><type>pom</type><scope>import</scope></dependency>
                  </dependencies></dependencyManagement>
                  <dependencies>
                    <dependency><groupId>org.apache</groupId><artifactId>direct</artifactId><version>1.0.0</version></dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = new PlanningProject("app", pom,
                new EffectivePom(new EffectivePom.Metadata("source-hash", Instant.parse("2026-01-01T00:00:00Z")),
                        "com.example", "app", "1.0", new EffectivePom.Dependency("org.apache", "parent",
                                "1.0.0", null, "pom", null, null), List.of(), List.of(), List.of()), true);
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = Map.of(
                "org.apache:parent", entries("1.0.0", "1.0.1", "1.1.0"),
                "org.apache:bom", entries("1.0.0", "1.0.1", "1.1.0"),
                "org.apache:direct", entries("1.0.0", "1.0.1", "1.1.0"));

        PlanDocument result = new UpdateAllPlanner(new NioFileSystemAdapter()).plan(List.of(project), versions,
                repository, "commit-sha", UpdateLevel.MINOR, List.of(),
                CustomUpdateLevelRules.parse(List.of("org.apache:*:PATCH")),
                UpdateLevelPatternRules.empty());

        assertEquals(3, result.items().size());
        assertTrue(result.items().stream().allMatch(item -> "1.0.1".equals(item.targetVersion())));
        assertTrue(result.errors().isEmpty());
    }

    @Test
    void appliesCustomUpdateLevelToEachLibraryInSharedPropertyGroup() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <properties><shared.version>1.0.0</shared.version></properties>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.apache</groupId><artifactId>one</artifactId><version>${shared.version}</version></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>two</artifactId><version>${shared.version}</version></dependency>
                  </dependencies></dependencyManagement>
                </project>
                """);
        PlanningProject project = new PlanningProject("app", pom,
                new EffectivePom(new EffectivePom.Metadata("source-hash", Instant.parse("2026-01-01T00:00:00Z")),
                        "com.example", "app", "1.0", null, List.of(), List.of(), List.of()), true);
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = Map.of(
                "org.apache:one", entries("1.0.0", "1.0.1", "1.1.0"),
                "org.example:two", entries("1.0.0", "1.0.1", "1.1.0"));

        PlanDocument result = new UpdateAllPlanner(new NioFileSystemAdapter()).plan(List.of(project), versions,
                repository, "commit-sha", UpdateLevel.MINOR, List.of(),
                CustomUpdateLevelRules.parse(List.of("org.apache:*:PATCH")),
                UpdateLevelPatternRules.empty());

        assertEquals(1, result.items().size());
        assertEquals("1.0.1", result.items().get(0).targetVersion());
        assertEquals("PROPERTY", result.items().get(0).strategy());
        assertTrue(result.errors().isEmpty());
    }

    @Test
    void keepsSkippedLibraryInPlanWithSkippedStatus() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <dependencies>
                    <dependency><groupId>ch.qos.logback</groupId><artifactId>logback-classic</artifactId>
                      <version>1.2.13</version></dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = new PlanningProject("app", pom,
                new EffectivePom(new EffectivePom.Metadata("source-hash", Instant.parse("2026-01-01T00:00:00Z")),
                        "com.example", "app", "1.0", null, List.of(), List.of(), List.of()), true);
        PlanDocument result = new UpdateAllPlanner(new NioFileSystemAdapter()).plan(List.of(project),
                Map.of("ch.qos.logback:logback-classic", entries("1.2.13", "1.6.10")),
                repository, "commit-sha", UpdateLevel.MINOR, List.of("ch.qos.logback:*"));

        assertEquals(1, result.items().size());
        assertEquals("SKIPPED", result.items().get(0).status());
        assertEquals("Library excluded by skip rule", result.items().get(0).errorMessage());
    }

    private static List<VersionCacheDocument.VersionEntry> entries(String... versions) {
        return java.util.Arrays.stream(versions)
                .map(version -> new VersionCacheDocument.VersionEntry(version, List.of("https://repo"), "RELEASE"))
                .toList();
    }
}

