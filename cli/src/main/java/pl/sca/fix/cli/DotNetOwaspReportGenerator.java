package pl.sca.fix.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.ProcessRequest;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.port.ProcessRunnerPort;

/** Runs OWASP Dependency-Check directly for a .NET checkout. */
final class DotNetOwaspReportGenerator {
    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private final ProcessRunnerPort processes;
    private final boolean windows;

    DotNetOwaspReportGenerator(ProcessRunnerPort processes, boolean windows) {
        this.processes = processes;
        this.windows = windows;
    }

    Path generate(Path repository, Path outputDirectory, String nvdApiKey) {
        Path root = repository.toAbsolutePath().normalize();
        Path output = outputDirectory.toAbsolutePath().normalize();
        try {
            Files.createDirectories(output);
        } catch (Exception exception) {
            throw new PortException(PortException.Kind.IO, "Unable to create Dependency-Check output directory: " + output,
                    exception);
        }
        String projectName = root.getFileName() == null ? "dotnet-project" : root.getFileName().toString();
        List<String> command = new ArrayList<>(List.of(
                "dependency-check", "--project", projectName, "--scan", root.toString(),
                "--format", "JSON", "--format", "HTML", "--prettyPrint", "--out", output.toString(),
                "--exclude", "**/bin/**", "--exclude", "**/obj/**",
                "--exclude", "**/artifacts/**", "--exclude", "**/.git/**"));
        if (windows) {
            command.add(0, "/c");
            command.add(0, "cmd.exe");
        }
        if (nvdApiKey != null && !nvdApiKey.isBlank()) {
            command.add("--nvdApiKey");
            command.add(nvdApiKey.trim());
        }
        ProcessResult result = processes.run(new ProcessRequest(command, root, Map.of(), TIMEOUT));
        if (!result.successful()) {
            throw new PortException(PortException.Kind.PROCESS_FAILED,
                    "Dependency-Check failed exitCode=" + result.exitCode()
                            + " stderr=" + compact(result.stderr()));
        }
        Path json = output.resolve("dependency-check-report.json");
        if (!Files.isRegularFile(json)) {
            throw new PortException(PortException.Kind.IO,
                    "Dependency-Check did not create output file: " + json);
        }
        return json;
    }

    private static String compact(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").trim();
    }
}
