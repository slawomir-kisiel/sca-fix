package pl.sca.fix.core.dotnet.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.dotnet.model.DotNetChangeLocation;
import pl.sca.fix.core.dotnet.model.DotNetPackageDeclaration;
import pl.sca.fix.core.dotnet.model.DotNetProjectModel;

class DotNetPlanServiceTest {
    @Test
    void createsCentralPackagePlanWithTfmAndSource() {
        var declaration = new DotNetPackageDeclaration("Fixture.Managed", "1.0.0", "1.0.0", null, "net8.0",
                new DotNetChangeLocation(Path.of("Directory.Packages.props"), "PackageVersion", null, null), true);
        var item = new DotNetPlanService().plan(new DotNetProjectModel(Path.of("src/App/App.csproj"), List.of(declaration), List.of()),
                declaration, "1.1.0", "CVE-1", "pom-hash", "commit-sha");
        assertEquals("CENTRAL_PACKAGE", item.strategy());
        assertEquals("1.1.0", item.targetVersion());
        assertEquals("net8.0", item.details().get("tfm"));
        assertEquals("pom-hash", item.pomSha256());
        assertEquals("commit-sha", item.baseCommitSha());
    }
}
