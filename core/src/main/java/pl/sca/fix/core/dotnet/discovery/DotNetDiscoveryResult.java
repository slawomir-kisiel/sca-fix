package pl.sca.fix.core.dotnet.discovery;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Deterministic output of .NET project discovery. */
public record DotNetDiscoveryResult(List<DotNetProject> projects, List<Path> configurationFiles,
                                    List<Path> unsupportedProjects) {
    public DotNetDiscoveryResult {
        projects = List.copyOf(Objects.requireNonNull(projects, "projects must not be null"));
        configurationFiles = List.copyOf(Objects.requireNonNull(configurationFiles, "configurationFiles must not be null"));
        unsupportedProjects = List.copyOf(Objects.requireNonNull(unsupportedProjects, "unsupportedProjects must not be null"));
    }
}
