package pl.sca.fix.core.dotnet.evaluation;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Serializable result of one controlled MSBuild evaluation. */
public record DotNetEvaluationResult(Path projectPath, String targetFramework,
                                     Map<String, String> properties, List<EvaluatedPackage> packages,
                                     List<Path> imports, Map<String, String> conditions,
                                     List<InputMetadata> inputs, boolean evaluated, String warning) {
    public DotNetEvaluationResult {
        projectPath = projectPath.normalize();
        properties = Map.copyOf(properties == null ? Map.of() : properties);
        packages = List.copyOf(packages == null ? List.of() : packages);
        imports = List.copyOf(imports == null ? List.of() : imports);
        conditions = Map.copyOf(conditions == null ? Map.of() : conditions);
        inputs = List.copyOf(inputs == null ? List.of() : inputs);
    }

    public record EvaluatedPackage(String id, String version, String condition, String sourceFile) { }
    public record InputMetadata(Path path, String hash, Instant lastModified) { }
}
