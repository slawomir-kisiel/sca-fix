package pl.sca.fix.core.dotnet.apply;

import java.util.List;

public record DotNetApplyVerification(boolean success, String reason, List<String> changedProjects) {
    public DotNetApplyVerification { changedProjects = List.copyOf(changedProjects == null ? List.of() : changedProjects); }
}
