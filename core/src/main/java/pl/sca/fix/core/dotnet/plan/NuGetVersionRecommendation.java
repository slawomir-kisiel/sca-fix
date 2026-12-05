package pl.sca.fix.core.dotnet.plan;

import java.util.List;
import pl.sca.fix.core.report.UpdateLevel;

public record NuGetVersionRecommendation(String currentVersion, String targetVersion, UpdateLevel level,
                                          String targetFramework, List<RejectedVersion> rejected) {
    public NuGetVersionRecommendation {
        rejected = List.copyOf(rejected == null ? List.of() : rejected);
    }
    public record RejectedVersion(String version, String reason) { }
}
