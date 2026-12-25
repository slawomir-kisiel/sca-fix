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
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.VulnerableLibrary;

class UnselectedLocalParentPropertyTest {
    @TempDir Path repository;

    @Test
    void plansOverrideWhenPropertyLivesInLocalParentExcludedByProjectFilter() throws Exception {
        Path parentPom = repository.resolve("pom.xml");
        Path childPom = repository.resolve("module/pom.xml");
        Files.createDirectories(childPom.getParent());
        Files.writeString(parentPom, """
                <project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>
                  <artifactId>parent</artifactId><version>1.0</version>
                  <properties><jackson.version>2.20.1</jackson.version></properties>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>com.fasterxml.jackson.core</groupId><artifactId>jackson-databind</artifactId>
                    <version>${jackson.version}</version>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """);
        Files.writeString(childPom, """
                <project><modelVersion>4.0.0</modelVersion><parent>
                  <groupId>com.example</groupId><artifactId>parent</artifactId><version>1.0</version>
                  <relativePath>../pom.xml</relativePath></parent>
                  <artifactId>module</artifactId><dependencies><dependency>
                    <groupId>com.fasterxml.jackson.core</groupId><artifactId>jackson-databind</artifactId>
                  </dependency></dependencies></project>
                """);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        PlanningProject child = new PlanningProject("module", childPom,
                new EffectivePom(new EffectivePom.Metadata("child", now), "com.example", "module", "1.0",
                        Map.of("jackson.version", new EffectivePom.Property("jackson.version", "2.20.1",
                                new EffectivePom.VersionLocation("com.example:parent:1.0", 7))),
                        new EffectivePom.Dependency("com.example", "parent", "1.0", null, null, null, null),
                        List.of(new EffectivePom.Dependency("com.fasterxml.jackson.core", "jackson-databind",
                                "2.20.1", null, null, null,
                                new EffectivePom.VersionLocation("com.example:parent:1.0", 9), "jackson.version")),
                        List.of(), List.of(
                                new EffectivePom.PomSource("com.example", "module", "1.0", "module/pom.xml", "child", now, true),
                                new EffectivePom.PomSource("com.example", "parent", "1.0", "pom.xml", "parent", now, true)),
                        List.of()), true);
        VulnerableLibrary library = new VulnerableLibrary("com.fasterxml.jackson.core", "jackson-databind",
                "2.20.1", List.of("CVE-2026-0001"), Severity.HIGH, null, List.of());
        VersionSource source = new VersionSourceResolver(new NioFileSystemAdapter())
                .resolve(library, child, List.of(child), repository);
        PlanningCandidate candidate = new PlanningCandidate(library, child, source,
                List.of(new DependencyTreeOccurrence("module", "module/0", "0", 1, null, "2.20.1", "DEPENDENCY")),
                "2.20.1", "2.23.0", List.of("com.fasterxml.jackson.core:jackson-databind:2.20.1"));

        PlanningStrategyContext context = new PlanningStrategyContextFactory(new NioFileSystemAdapter())
                .create(candidate, List.of(child), repository, Map.of(), null,
                        ParentPropertyOverrideStrategy.PROJECT, false);
        StrategyResolution result = new PlanningStrategyResolver().resolve(candidate, context);

        assertEquals(PlanningStrategyContext.VersionSourceOwnership.UNSELECTED_LOCAL_PARENT,
                context.propertyOwnership());
        assertEquals(PlanningStrategy.PARENT_PROPERTY_OVERRIDE, result.decisions().get(0).strategy());
        assertEquals(child.pomPath(), result.decisions().get(0).targetProject().pomPath());
        assertTrue(result.warnings().isEmpty());
    }
}
