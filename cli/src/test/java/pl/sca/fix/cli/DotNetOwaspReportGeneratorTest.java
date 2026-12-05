package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.port.ProcessRequest;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.port.ProcessRunnerPort;

class DotNetOwaspReportGeneratorTest {
    @Test
    void runsDependencyCheckWithDotNetScanAndBothReportFormats() throws Exception {
        Path root = Files.createTempDirectory("dotnet-repository");
        Path output = root.resolve("workspace").resolve("reports").resolve("owasp");
        CapturingRunner runner = new CapturingRunner(output);

        Path report = new DotNetOwaspReportGenerator(runner, false).generate(root, output, "secret");

        assertEquals(output.resolve("dependency-check-report.json"), report);
        assertEquals("dependency-check", runner.request.command().get(0));
        assertTrue(runner.request.command().containsAll(List.of("--project", root.getFileName().toString(),
                "--scan", root.toAbsolutePath().normalize().toString(), "--format", "JSON", "HTML",
                "--prettyPrint", "--nvdApiKey", "secret")));
        assertEquals(Duration.ofMinutes(30), runner.request.timeout());
    }

    private static final class CapturingRunner implements ProcessRunnerPort {
        private final Path output;
        private ProcessRequest request;

        private CapturingRunner(Path output) { this.output = output; }

        @Override
        public ProcessResult run(ProcessRequest request) {
            this.request = request;
            try {
                Files.createDirectories(output);
                Files.writeString(output.resolve("dependency-check-report.json"), "{}");
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
            return new ProcessResult(0, "", "", Duration.ZERO, false);
        }
    }
}
