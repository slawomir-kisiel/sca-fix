package pl.sca.fix.core.dotnet.nuget;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class NuGetVersionRepositoryClientTest {
    @Test
    void reportsUnavailableFeedWithoutThrowing() {
        NuGetVersionResult result = new NuGetVersionRepositoryClient().findVersions("Fixture.Direct",
                List.of("http://127.0.0.1:1/flat"), Duration.ofMillis(50));
        assertTrue(result.versions().isEmpty());
        assertTrue(result.warnings().get(0).contains("NuGet feed unavailable"));
    }
}
