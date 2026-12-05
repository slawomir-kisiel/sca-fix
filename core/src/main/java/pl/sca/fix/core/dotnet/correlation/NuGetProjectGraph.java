package pl.sca.fix.core.dotnet.correlation;

import java.nio.file.Path;
import pl.sca.fix.core.dotnet.graph.NuGetDependencyGraph;

public record NuGetProjectGraph(String projectId, Path projectPath, NuGetDependencyGraph graph) { }
