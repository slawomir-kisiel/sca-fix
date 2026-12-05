package pl.sca.fix.core.dotnet.restore;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import pl.sca.fix.core.port.ProcessRequest;
import pl.sca.fix.core.port.ProcessRunnerPort;

public final class DotNetRestoreProcessAdapter implements DotNetRestorePort {
    private final ProcessRunnerPort process;
    public DotNetRestoreProcessAdapter(ProcessRunnerPort process) { this.process = process; }
    @Override public void restore(Path repositoryRoot, Path projectPath) {
        var result = process.run(new ProcessRequest(List.of("dotnet", "restore", projectPath.toString(), "--locked-mode"),
                repositoryRoot, java.util.Map.of(), Duration.ofMinutes(10)));
        if (!result.successful()) throw new IllegalStateException("dotnet restore failed: " + result.stderr());
    }
}
