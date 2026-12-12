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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.DependencyTree;
import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.model.ArtifactCoordinate;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.VulnerableLibrary;

class DirectDependencySimulatorTest {
    @TempDir
    Path repository;

    @Test
    void restoresPomAndReportsResolvedVulnerabilityAfterDirectUpgrade() throws Exception {
        Path pom = repository.resolve("pom.xml");
        String original = pomXml("1.0");
        Files.writeString(pom, original);
        DirectDependencySimulationResult result = simulator(true).simulate(List.of(directDecision(pom)),
                project(pom), tree("1.0"), vulnerable(), "1.1", repository, repository.resolve("probes"));

        assertTrue(result.successful(), result.errors().toString());
        assertTrue(result.vulnerabilityResolved());
        assertEquals(original, Files.readString(pom));
        try (var paths = Files.list(repository)) {
            assertEquals(0, paths.filter(path -> path.getFileName().toString().contains("scafix-direct")).count());
        }
    }

    @Test
    void keepsSuccessfulDirectProposalEligibleForCveOverrideWhenVulnerabilityRemains() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, pomXml("1.0"));
        DirectDependencySimulationResult result = simulator(false).simulate(List.of(directDecision(pom)),
                project(pom), tree("1.0"), vulnerable(), "1.1", repository, repository.resolve("probes"));

        assertTrue(result.successful());
        assertFalse(result.vulnerabilityResolved());
        assertEquals("DIRECT_DEPENDENCY_DID_NOT_RESOLVE", result.warnings().get(0).reason());
        assertEquals(pomXml("1.0"), Files.readString(pom));
    }

    private DirectDependencySimulator simulator(boolean resolves) {
        return new DirectDependencySimulator(new NioFileSystemAdapter(), new FakeMaven(resolves));
    }

    private static StrategyDecision directDecision(Path pom) {
        return new StrategyDecision(PlanningStrategy.DIRECT_DEPENDENCY, project(pom),
                new PlanArtifact("com.example", "direct"), "1.0", "1.1",
                List.of("/project/dependencies/dependency/version"), null,
                VersionSource.SourceSection.DEPENDENCIES, List.of("com.example:vulnerable:1.0"),
                List.of("CVE-1"), List.of(new DependencyTreeOccurrence("app", "app/0.0", "0.0", 2,
                        "0", "1.0", "DEPENDENCY")), Map.of(), List.of());
    }

    private static PlanningProject project(Path pom) {
        return new PlanningProject("app", pom, new EffectivePom(new EffectivePom.Metadata("hash",
                Instant.parse("2026-01-01T00:00:00Z")), "com.example", "app", "1.0", null,
                List.of(new EffectivePom.Dependency("com.example", "direct", "1.0", null, null, null,
                        new EffectivePom.VersionLocation("com.example:app:1.0", 4))), List.of(), List.of()), true);
    }

    private static ProjectTree tree(String vulnerableVersion) {
        DependencyTreeNode vulnerable = new DependencyTreeNode("0.0",
                new ArtifactCoordinate("com.example", "vulnerable", vulnerableVersion), "compile", false, List.of());
        DependencyTreeNode direct = new DependencyTreeNode("0",
                new ArtifactCoordinate("com.example", "direct", "1.0"), "compile", false, List.of(vulnerable));
        DependencyTreeNode root = new DependencyTreeNode(null,
                new ArtifactCoordinate("com.example", "app", "1.0"), "", false, List.of(direct));
        return new ProjectTree("app", Path.of("pom.xml"), new DependencyTree(root, Map.of(
                "com.example:vulnerable", List.of("0.0"))));
    }

    private static VulnerableLibrary vulnerable() {
        return new VulnerableLibrary("com.example", "vulnerable", "1.0", List.of("CVE-1"),
                Severity.HIGH, null, List.of());
    }

    private static String pomXml(String directVersion) {
        return "<project>\n"
                + "  <modelVersion>4.0.0</modelVersion>\n"
                + "  <groupId>com.example</groupId>\n"
                + "  <artifactId>app</artifactId>\n"
                + "  <version>1.0</version>\n"
                + "  <dependencies>\n"
                + "    <dependency>\n"
                + "      <groupId>com.example</groupId>\n"
                + "      <artifactId>direct</artifactId>\n"
                + "      <version>" + directVersion + "</version>\n"
                + "    </dependency>\n"
                + "  </dependencies>\n"
                + "</project>\n";
    }

    private static final class FakeMaven implements MavenPort {
        private final boolean resolves;

        private FakeMaven(boolean resolves) { this.resolves = resolves; }

        @Override
        public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
            try {
                Files.writeString(request.outputFile(), pomXml("1.1"));
                return success(request.outputFile());
            } catch (Exception exception) { throw new IllegalStateException(exception); }
        }

        @Override
        public MavenExecutionResult generateDependencyTree(MavenDependencyTreeRequest request) {
            try {
                String version = resolves ? "1.1" : "1.0";
                Files.writeString(request.outputFile(), "{\"project\":{\"groupId\":\"com.example\","
                        + "\"artifactId\":\"app\",\"version\":\"1.0\"},\"dependencies\":[{"
                        + "\"groupId\":\"com.example\",\"artifactId\":\"direct\",\"version\":\"1.1\","
                        + "\"children\":[{\"groupId\":\"com.example\",\"artifactId\":\"vulnerable\","
                        + "\"version\":\"" + version + "\"}]}]}");
                return success(request.outputFile());
            } catch (Exception exception) { throw new IllegalStateException(exception); }
        }

        private static MavenExecutionResult success(Path output) {
            return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false), output);
        }
    }
}
