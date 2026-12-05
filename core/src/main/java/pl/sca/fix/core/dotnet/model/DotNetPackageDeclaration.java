package pl.sca.fix.core.dotnet.model;

import java.nio.file.Path;
import java.util.Objects;

/** Package declaration and the source from which its version was obtained. */
public record DotNetPackageDeclaration(String packageId, String version, String versionExpression,
                                       String condition, String targetFramework, DotNetChangeLocation versionLocation,
                                       boolean central) {
    public DotNetPackageDeclaration {
        if (packageId == null || packageId.isBlank()) throw new IllegalArgumentException("packageId must not be blank");
        packageId = packageId.trim();
        version = version == null || version.isBlank() ? null : version.trim();
        versionExpression = versionExpression == null || versionExpression.isBlank() ? null : versionExpression.trim();
        condition = condition == null || condition.isBlank() ? null : condition.trim();
        targetFramework = targetFramework == null || targetFramework.isBlank() ? null : targetFramework.trim();
        Objects.requireNonNull(versionLocation, "versionLocation must not be null");
    }
}
