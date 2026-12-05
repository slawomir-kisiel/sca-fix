package pl.sca.fix.core.dotnet.evaluation;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Safe MSBuild evaluation request; no arbitrary target is accepted. */
public record DotNetEvaluationRequest(Path repositoryRoot, Path projectPath, String targetFramework,
                                      List<Path> inputFiles, Duration timeout) {
    public DotNetEvaluationRequest {
        projectPath = projectPath.normalize();
        targetFramework = targetFramework == null ? "" : targetFramework.trim();
        inputFiles = List.copyOf(inputFiles == null ? List.of(projectPath) : inputFiles);
        timeout = timeout == null ? Duration.ofMinutes(1) : timeout;
    }
}
