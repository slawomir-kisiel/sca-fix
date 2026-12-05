package pl.sca.fix.core.dotnet.plan;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import pl.sca.fix.core.dotnet.model.DotNetPackageDeclaration;
import pl.sca.fix.core.dotnet.model.DotNetProjectModel;
import pl.sca.fix.core.plan.PlanArtifact;
import pl.sca.fix.core.plan.PlanFinding;
import pl.sca.fix.core.plan.PlanItem;
import pl.sca.fix.core.plan.PlanProject;
import pl.sca.fix.core.plan.PlanIssue;

/** Creates platform-neutral PlanItems from an unambiguous .NET version declaration. */
public final class DotNetPlanService {
    public PlanItem plan(DotNetProjectModel project, DotNetPackageDeclaration declaration, String targetVersion,
                         String findingId, String pomSha256, String baseCommitSha) {
        if (declaration.version() == null || declaration.versionLocation() == null)
            throw new IllegalArgumentException("No unambiguous version source for " + declaration.packageId());
        String strategy = declaration.central() ? "CENTRAL_PACKAGE"
                : declaration.versionLocation().propertyName() != null ? "MSBUILD_PROPERTY" : "DIRECT_PACKAGE";
        String[] parts = declaration.packageId().split(":", 2);
        String artifact = parts.length == 2 ? parts[1] : parts[0];
        String group = parts.length == 2 ? parts[0] : "nuget";
        return new PlanItem(UUID.randomUUID().toString(), new PlanProject("nuget", project.projectPath().toString(),
                null, project.projectPath().toString()), new PlanArtifact(group, artifact), declaration.version(), targetVersion,
                strategy, new PlanFinding(findingId, "OWASP", project.projectPath().toString()), pomSha256, baseCommitSha, "PLANNED",
                List.of(), List.of(), Map.of("tfm", String.valueOf(declaration.targetFramework()),
                        "sourceFile", declaration.versionLocation().file().toString(),
                        "sourceElement", String.valueOf(declaration.versionLocation().element()),
                        "propertyName", String.valueOf(declaration.versionLocation().propertyName())), null);
    }

    public PlanIssue transitiveWarning(String packageId, String projectPath) {
        return new PlanIssue("UNSUPPORTED_TRANSITIVE", "library=" + packageId + " project=" + projectPath
                + " has no editable PackageReference or central version source");
    }
}
