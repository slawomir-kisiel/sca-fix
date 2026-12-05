package pl.sca.fix.core.dotnet.apply;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.dotnet.graph.NuGetAssetsParser;
import pl.sca.fix.core.port.PortTestDoubles;

class DotNetRestoreVerificationServiceTest {
    @TempDir Path temp;

    @Test
    void verifiesResolvedTargetAfterRestore() throws Exception {
        Path assets = temp.resolve("assets.json");
        Files.writeString(assets, "{\"project\":{\"frameworks\":{\"net8.0\":{\"dependencies\":{\"Fixture\":\"[2.0.0, )\"}}}},\"targets\":{\"net8.0\":{\"Fixture/2.0.0\":{}}},\"libraries\":{\"Fixture/2.0.0\":{}}}");
        var service = new DotNetRestoreVerificationService((root, project) -> { }, new NuGetAssetsParser(new PortTestDoubles.TempFileSystem()));
        assertTrue(service.verify(temp, List.of(new DotNetRestoreVerificationService.Change(Path.of("App.csproj"), Path.of("assets.json"), "Fixture", "2.0.0")), DotNetLockMode.VALIDATE).success());
    }
}
