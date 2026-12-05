package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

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
}
