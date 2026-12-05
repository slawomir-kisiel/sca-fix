package pl.sca.fix.core.dotnet.discovery;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Portable description of a discovered .NET project. */
public record DotNetProject(Path projectPath, String projectName, String assemblyName,
                            List<String> targetFrameworks, List<Path> projectReferences,
                            List<Path> configurationFiles, boolean supported) {
    public DotNetProject {
        projectPath = relative(projectPath, "projectPath");
        projectName = required(projectName, "projectName");
        assemblyName = assemblyName == null || assemblyName.isBlank() ? projectName : assemblyName.trim();
        targetFrameworks = targetFrameworks == null ? List.of() : List.copyOf(targetFrameworks);
        projectReferences = relativeList(projectReferences, "projectReference");
        configurationFiles = relativeList(configurationFiles, "configurationFile");
    }

    private static List<Path> relativeList(List<Path> values, String field) {
        return (values == null ? List.<Path>of() : values).stream().map(value -> relative(value, field)).toList();
    }

    private static Path relative(Path value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        Path normalized = value.normalize();
        if (normalized.isAbsolute() || normalized.startsWith("..")) {
            throw new IllegalArgumentException(field + " must be repository-relative");
        }
        return normalized;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }
}
