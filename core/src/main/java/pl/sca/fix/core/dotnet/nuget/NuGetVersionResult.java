package pl.sca.fix.core.dotnet.nuget;

import java.util.List;

public record NuGetVersionResult(List<Version> versions, List<String> warnings) {
    public NuGetVersionResult {
        versions = List.copyOf(versions == null ? List.of() : versions);
        warnings = List.copyOf(warnings == null ? List.of() : warnings);
    }
    public record Version(String value, String feed, boolean listed, boolean prerelease) { }
}
