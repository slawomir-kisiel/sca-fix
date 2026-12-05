package pl.sca.fix.core.dotnet.evaluation;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import pl.sca.fix.core.port.FileSystemPort;

/** Evaluates projects and caches results by platform, project, TFM and input hashes. */
public final class DotNetEvaluationService {
    private final DotNetMsBuildPort msbuild;
    private final FileSystemPort files;
    private final Map<String, DotNetEvaluationResult> cache = new ConcurrentHashMap<>();

    public DotNetEvaluationService(DotNetMsBuildPort msbuild, FileSystemPort files) {
        this.msbuild = msbuild;
        this.files = files;
    }

    public DotNetEvaluationResult evaluate(DotNetEvaluationRequest request) {
        List<DotNetEvaluationResult.InputMetadata> inputs = request.inputFiles().stream()
                .map(path -> new DotNetEvaluationResult.InputMetadata(path, files.sha256(request.repositoryRoot().resolve(path)),
                        files.lastModified(request.repositoryRoot().resolve(path)))).toList();
        String key = "DOTNET|" + request.projectPath() + "|" + request.targetFramework() + "|"
                + inputs.stream().map(DotNetEvaluationResult.InputMetadata::hash).reduce("", (a, b) -> a + b);
        DotNetEvaluationResult cached = cache.get(key);
        if (cached != null) return cached;
        String output = msbuild.evaluate(request);
        DotNetEvaluationResult result = new DotNetEvaluationResult(request.projectPath(), request.targetFramework(),
                Map.of("rawOutput", output), List.of(), List.of(), Map.of(), inputs, true, null);
        cache.put(key, result);
        return result;
    }
}
