package pl.sca.fix.core.dotnet.restore;

import java.nio.file.Path;

/** Restores one project with an explicit, controlled assets output. */
public interface DotNetRestorePort {
    void restore(Path repositoryRoot, Path projectPath);
}
