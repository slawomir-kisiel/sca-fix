package pl.sca.fix.core.dotnet.validation;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import pl.sca.fix.core.port.ProcessRequest;
import pl.sca.fix.core.port.ProcessRunnerPort;

/** Executes only the configured build/test validation commands and keeps their output separate. */
public final class DotNetValidationService {
    private final ProcessRunnerPort process;
    public DotNetValidationService(ProcessRunnerPort process) { this.process = process; }

    public DotNetValidationResult build(Path root, String project, boolean runTests) {
        return execute(root, project, "build", List.of("dotnet", "build", project));
    }

    public DotNetValidationResult test(Path root, String project) {
        return execute(root, project, "test", List.of("dotnet", "test", project, "--no-restore"));
    }

    private DotNetValidationResult execute(Path root, String project, String operation, List<String> command) {
        var result = process.run(new ProcessRequest(command, root, java.util.Map.of(), Duration.ofMinutes(15)));
        return new DotNetValidationResult(project, operation, result.successful(), result.exitCode(),
                result.stdout(), result.stderr(), result.duration());
    }
}
