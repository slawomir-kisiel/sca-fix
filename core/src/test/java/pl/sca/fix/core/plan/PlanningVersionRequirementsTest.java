package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.CorrelationStatus;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ReportStatus;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.VulnerableLibrary;

class PlanningVersionRequirementsTest {
    @TempDir
    Path repository;

    @Test
    void includesImportedBomCoordinatesFromSourcePomRatherThanExpandedEffectiveModel() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>
                  <artifactId>app</artifactId><version>1.0</version>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>io.opentelemetry</groupId><artifactId>opentelemetry-bom</artifactId>
                    <version>${io.opentelemetry.version}</version><type>pom</type><scope>import</scope>
                  </dependency></dependencies></dependencyManagement>
                </project>
                """);
        EffectivePom effectivePom = new EffectivePom(new EffectivePom.Metadata("hash",
                Instant.parse("2026-01-01T00:00:00Z")), "com.example", "app", "1.0", null,
                List.of(), List.of(new EffectivePom.Dependency("io.opentelemetry", "opentelemetry-api",
                        "1.34.1", null, null, null, new EffectivePom.VersionLocation(
                                "io.opentelemetry:opentelemetry-bom:1.34.1", 48))),
                List.of(new EffectivePom.PomSource("com.example", "app", "1.0", "pom.xml", "hash",
                        Instant.parse("2026-01-01T00:00:00Z"), true)));
        PlanningProject project = new PlanningProject("com.example:app:1.0", pom, effectivePom, true);

        assertEquals(List.of("io.opentelemetry:opentelemetry-bom"),
                new PlanningVersionRequirements(new NioFileSystemAdapter())
                        .importedBomCoordinates(List.of(project)).stream().sorted().toList());
    }

    @Test
    void includesAllDependenciesControlledByPropertyEvenWhenEffectivePomExpandedIt() throws Exception {
        List<String> artifacts = List.of("jackson-databind", "jackson-dataformat-yaml",
                "jackson-datatype-jsr310", "jackson-jr-objects");
        List<String> pomLines = new ArrayList<>(List.of(
                "<project>", "  <groupId>com.example</groupId>", "  <artifactId>app</artifactId>",
                "  <version>1.0</version>", "  <properties>", "    <jackson.version>2.20.1</jackson.version>",
                "  </properties>", "  <dependencyManagement>", "    <dependencies>"));
        List<Integer> versionLines = new ArrayList<>();
        for (String artifact : artifacts) {
            pomLines.add("      <dependency>");
            pomLines.add("        <groupId>" + group(artifact) + "</groupId>");
            pomLines.add("        <artifactId>" + artifact + "</artifactId>");
            pomLines.add("        <version>${jackson.version}</version>");
            versionLines.add(pomLines.size());
            pomLines.add("      </dependency>");
        }
        pomLines.addAll(List.of("    </dependencies>", "  </dependencyManagement>", "</project>"));
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, String.join("\n", pomLines));

        List<EffectivePom.Dependency> effectiveDependencies = new ArrayList<>();
        for (int i = 0; i < artifacts.size(); i++) {
            String artifact = artifacts.get(i);
            effectiveDependencies.add(new EffectivePom.Dependency(group(artifact), artifact, "2.20.1",
                    null, null, null, new EffectivePom.VersionLocation("com.example:app:1.0", versionLines.get(i)), null));
        }
        EffectivePom effectivePom = new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "com.example", "app", "1.0", null, List.of(), effectiveDependencies,
                List.of(new EffectivePom.PomSource("com.example", "app", "1.0", "pom.xml", "hash",
                        Instant.parse("2026-01-01T00:00:00Z"), true)));
        PlanningProject project = new PlanningProject("com.example:app:1.0", pom, effectivePom, true);
        VulnerableLibrary vulnerable = new VulnerableLibrary("com.fasterxml.jackson.core", "jackson-databind",
                "2.20.1", List.of("CVE-2026-1234"), Severity.HIGH, null, List.of());
        CanonicalScanReport report = new CanonicalScanReport(1, ReportStatus.PARSED, null,
                List.of(vulnerable), List.of(), List.of(), List.of());
        CorrelationResult correlation = new CorrelationResult(1, List.of(new CorrelationEntry(
                "com.fasterxml.jackson.core:jackson-databind:2.20.1", CorrelationStatus.MATCHED,
                List.of(new DependencyTreeOccurrence(project.projectId(), "app/0", "0", 1,
                        null, "2.20.1", "DEPENDENCY")), List.of())), List.of(), List.of());

        var requirements = new PlanningVersionRequirements(new NioFileSystemAdapter());

        assertEquals(List.of(
                "com.fasterxml.jackson.core:jackson-databind",
                "com.fasterxml.jackson.dataformat:jackson-dataformat-yaml",
                "com.fasterxml.jackson.datatype:jackson-datatype-jsr310",
                "com.fasterxml.jackson.jr:jackson-jr-objects"),
                requirements.sharedPropertyCoordinates(report, correlation, List.of(project), repository).stream().sorted().toList());
    }

    @Test
    void groupsLibrariesByPhysicalPropertyDefinitionRatherThanPropertyName() throws Exception {
        PlanningProject app = project("app", "com.example", "app", "one.version", "org.one", "library-one");
        PlanningProject other = project("other", "com.example", "other", "one.version", "org.two", "library-two");
        var requirements = new PlanningVersionRequirements(new NioFileSystemAdapter());
        var source = new VersionSourceResolver(new NioFileSystemAdapter()).resolve(
                library("org.one", "library-one"), app, List.of(app, other), repository);

        assertEquals(List.of("org.one:library-one"), requirements.librariesFor(source,
                List.of(app, other), repository).stream().map(PlanningVersionRequirements.SharedPropertyLibrary::key).toList());
    }

    @Test
    void reusesIndexForEquivalentPlanningProjectInstances() throws Exception {
        PlanningProject app = project("app", "com.example", "app", "one.version", "org.one", "library-one");
        PlanningProject equivalent = new PlanningProject(app.projectId(), app.pomPath(), app.effectivePom(), true);
        var requirements = new PlanningVersionRequirements(new NioFileSystemAdapter());
        var source = new VersionSourceResolver(new NioFileSystemAdapter()).resolve(
                library("org.one", "library-one"), app, List.of(app), repository);

        requirements.librariesFor(source, List.of(app), repository);
        requirements.librariesFor(source, List.of(equivalent), repository);

        assertEquals(1, requirements.indexBuildCount());
    }

    @Test
    void rebuildsIndexAfterExplicitInvalidation() throws Exception {
        PlanningProject app = project("app", "com.example", "app", "one.version", "org.one", "library-one");
        var requirements = new PlanningVersionRequirements(new NioFileSystemAdapter());
        var source = new VersionSourceResolver(new NioFileSystemAdapter()).resolve(
                library("org.one", "library-one"), app, List.of(app), repository);

        requirements.librariesFor(source, List.of(app), repository);
        requirements.invalidate();
        requirements.librariesFor(source, List.of(app), repository);

        assertEquals(2, requirements.indexBuildCount());
    }

    private PlanningProject project(String directory, String group, String artifact, String property,
                                    String dependencyGroup, String dependencyArtifact) throws Exception {
        Path dir = Files.createDirectories(repository.resolve(directory));
        Path pom = dir.resolve("pom.xml");
        String xml = "<project>\n  <groupId>" + group + "</groupId>\n  <artifactId>" + artifact
                + "</artifactId>\n  <version>1.0</version>\n  <properties>\n    <one.version>1.0</one.version>\n"
                + "  </properties>\n  <dependencies>\n    <dependency>\n      <groupId>" + dependencyGroup
                + "</groupId>\n      <artifactId>" + dependencyArtifact + "</artifactId>\n      <version>${"
                + property + "}</version>\n    </dependency>\n  </dependencies>\n</project>";
        Files.writeString(pom, xml);
        int versionLine = (int) xml.substring(0, xml.indexOf("<version>${" )).chars().filter(ch -> ch == '\n').count() + 1;
        EffectivePom.Dependency dependency = new EffectivePom.Dependency(dependencyGroup, dependencyArtifact, "1.0",
                null, null, null, new EffectivePom.VersionLocation(group + ":" + artifact + ":1.0", versionLine), null);
        EffectivePom model = new EffectivePom(new EffectivePom.Metadata("hash-" + artifact,
                Instant.parse("2026-01-01T00:00:00Z")), group, artifact, "1.0", null,
                List.of(dependency), List.of(), List.of(new EffectivePom.PomSource(group, artifact, "1.0",
                directory + "/pom.xml", "hash-" + artifact, Instant.parse("2026-01-01T00:00:00Z"), true)));
        return new PlanningProject(group + ":" + artifact + ":1.0", pom, model, true);
    }

    private static VulnerableLibrary library(String group, String artifact) {
        return new VulnerableLibrary(group, artifact, "1.0", List.of(), null, null, List.of());
    }

    private static String group(String artifact) {
        if (artifact.equals("jackson-databind")) return "com.fasterxml.jackson.core";
        if (artifact.equals("jackson-dataformat-yaml")) return "com.fasterxml.jackson.dataformat";
        if (artifact.equals("jackson-datatype-jsr310")) return "com.fasterxml.jackson.datatype";
        return "com.fasterxml.jackson.jr";
    }
}
