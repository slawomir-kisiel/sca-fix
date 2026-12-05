package pl.sca.fix.core.dotnet.evaluation;

import java.util.List;
import pl.sca.fix.core.port.ProcessRequest;
import pl.sca.fix.core.port.ProcessRunnerPort;

/** Invokes only the MSBuild evaluation diagnostic operation, never a project target. */
public final class DotNetMsBuildProcessAdapter implements DotNetMsBuildPort {
    private final ProcessRunnerPort process;

    public DotNetMsBuildProcessAdapter(ProcessRunnerPort process) { this.process = process; }

    @Override public String evaluate(DotNetEvaluationRequest request) {
        List<String> command = new java.util.ArrayList<>(List.of("dotnet", "msbuild",
                request.projectPath().toString(), "-getProperty:TargetFramework", "-getProperty:TargetFrameworks",
                "-getItem:PackageReference", "-getProperty:MSBuildProjectFullPath"));
        if (!request.targetFramework().isBlank()) command.add("-p:TargetFramework=" + request.targetFramework());
        var result = process.run(new ProcessRequest(command, request.repositoryRoot(), java.util.Map.of(), request.timeout()));
        if (!result.successful()) throw new IllegalStateException("MSBuild evaluation failed: " + result.stderr());
        return result.stdout();
    }
}
