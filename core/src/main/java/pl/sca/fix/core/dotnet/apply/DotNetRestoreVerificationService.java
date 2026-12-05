package pl.sca.fix.core.dotnet.apply;

import java.nio.file.Path;
import java.util.List;
import pl.sca.fix.core.dotnet.graph.NuGetAssetsParser;
import pl.sca.fix.core.dotnet.restore.DotNetRestorePort;

/** Restores affected projects and verifies that requested package versions are resolved. */
public final class DotNetRestoreVerificationService {
    private final DotNetRestorePort restore;
    private final NuGetAssetsParser parser;

    public DotNetRestoreVerificationService(DotNetRestorePort restore, NuGetAssetsParser parser) {
        this.restore = restore; this.parser = parser;
    }

    public DotNetApplyVerification verify(Path repositoryRoot, List<Change> changes, DotNetLockMode lockMode) {
        for (Change change : changes) {
            restore.restore(repositoryRoot, change.projectPath());
            var graph = parser.parse(repositoryRoot.resolve(change.assetsPath()));
            boolean resolved = graph.byPackage().getOrDefault(change.packageId(), List.of()).stream()
                    .anyMatch(item -> item.version().equals(change.targetVersion()));
            if (!resolved) return new DotNetApplyVerification(false, "TARGET_VERSION_NOT_RESOLVED: " + change.packageId(),
                    changes.stream().map(item -> item.projectPath().toString()).toList());
        }
        return new DotNetApplyVerification(true, lockMode == DotNetLockMode.IGNORE ? "LOCK_FILE_IGNORED" : null,
                changes.stream().map(item -> item.projectPath().toString()).toList());
    }

    public record Change(Path projectPath, Path assetsPath, String packageId, String targetVersion) { }
}
