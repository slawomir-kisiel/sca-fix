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

class UpgradeAllPlannerTest {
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

        PlanDocument result = new UpgradeAllPlanner(new NioFileSystemAdapter()).plan(List.of(project), versions,
                repository, "commit-sha", UpdateLevel.MINOR);

        assertEquals(2, result.items().size());
        PlanItem property = result.items().stream().filter(item -> "PROPERTY".equals(item.strategy())).findFirst().orElseThrow();
        assertEquals("1.2.0", property.targetVersion());
        assertEquals("org.example:managed-a,org.example:managed-b", property.details().get("affectedLibraries"));
        assertEquals("UPGRADE_ALL", property.details().get("planningMode"));
        assertNull(property.finding());
        assertTrue(result.items().stream().anyMatch(item -> "DIRECT_DEPENDENCY".equals(item.strategy())
                && "1.1.0".equals(item.targetVersion())));
    }

    private static List<VersionCacheDocument.VersionEntry> entries(String... versions) {
        return java.util.Arrays.stream(versions)
                .map(version -> new VersionCacheDocument.VersionEntry(version, List.of("https://repo"), "RELEASE"))
                .toList();
    }
}
