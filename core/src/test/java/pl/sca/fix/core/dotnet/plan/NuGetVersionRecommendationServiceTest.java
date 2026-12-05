package pl.sca.fix.core.dotnet.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.dotnet.nuget.NuGetVersionResult;
import pl.sca.fix.core.report.UpdateLevel;

class NuGetVersionRecommendationServiceTest {
    @Test
    void selectsHighestVersionWithinMinorAndRejectsMajor() {
        var candidates = List.of(new NuGetVersionResult.Version("1.2.4", "fixture", true, false),
                new NuGetVersionResult.Version("1.3.0", "fixture", true, false),
                new NuGetVersionResult.Version("2.0.0", "fixture", true, false));
        var result = new NuGetVersionRecommendationService().recommend("1.2.3", candidates, UpdateLevel.MINOR, "net8.0");
        assertEquals("1.3.0", result.targetVersion());
        assertEquals("2.0.0", result.rejected().get(0).version());
    }

    @Test
    void rejectsPrereleaseWhenCurrentIsStable() {
        var result = new NuGetVersionRecommendationService().recommend("1.2.3",
                List.of(new NuGetVersionResult.Version("1.3.0-beta", "fixture", true, true)), UpdateLevel.MINOR, "net8.0");
        assertEquals(null, result.targetVersion());
        assertEquals("PRERELEASE_NOT_ALLOWED", result.rejected().get(0).reason());
    }
}
