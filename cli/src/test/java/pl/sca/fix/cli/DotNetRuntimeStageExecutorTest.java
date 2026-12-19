package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.plan.PlanArtifact;
import pl.sca.fix.core.plan.PlanItem;
import pl.sca.fix.core.plan.PlanProject;

class DotNetRuntimeStageExecutorTest {
    @Test
    void dotnetPlatformIsAcceptedByCliConfiguration() {
        CliConfiguration configuration = new CliConfigurationParser().parse("scan", "--platform", "DOTNET",
                "--repository", Path.of("checkout").toString(), "--report-source", "file", "--report-input", "report.json");
        assertTrue(configuration.platform() == pl.sca.fix.core.pipeline.BuildPlatform.DOTNET);
    }

    @Test
    void usesDotNetReportHintForExistingOwaspFile() {
        CliConfiguration configuration = new CliConfigurationParser().parse("scan", "--platform", "DOTNET",
                "--repository", Path.of("checkout").toString(), "--report-source", "file",
                "--report-input", "report.json");

        assertTrue(new CliRuntimeStageExecutor(configuration, request -> {
            throw new AssertionError("process must not be executed");
        }).reportHint().equals("dotnet"));
    }

    @Test
    void usesOnePhysicalDependencyKeyRegardlessOfPropertyMetadata() {
        PlanProject project = new PlanProject("g", "app", "1", "core/dax-api/pom.xml");
        PlanArtifact artifact = new PlanArtifact("org.springframework", "spring-beans");
        PlanItem direct = new PlanItem("direct", project, artifact, "6.0", "6.1", "DIRECT_DEPENDENCY",
                null, "hash", "commit", "PLANNED", List.of(), List.of(),
                Map.of("propertyName", "spring.version"));
        PlanItem cve = new PlanItem("cve", project, artifact, "6.0", "6.2", "CVE_OVERRIDE",
                null, "hash", "commit", "PLANNED", List.of(), List.of(),
                Map.of("propertyName", "other.version"));

        assertTrue(CliRuntimeStageExecutor.planChangeKey(direct)
                .equals(CliRuntimeStageExecutor.planChangeKey(cve)));
    }
}
