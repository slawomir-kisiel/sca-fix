package pl.sca.fix.core.dotnet.model;

import java.nio.file.Path;
import java.util.List;

/** Parsed .NET project declarations used by planning. */
public record DotNetProjectModel(Path projectPath, List<DotNetPackageDeclaration> packages,
                                 List<DotNetChangeLocation> properties) {
    public DotNetProjectModel {
        projectPath = projectPath.normalize();
        packages = List.copyOf(packages == null ? List.of() : packages);
        properties = List.copyOf(properties == null ? List.of() : properties);
    }
}
