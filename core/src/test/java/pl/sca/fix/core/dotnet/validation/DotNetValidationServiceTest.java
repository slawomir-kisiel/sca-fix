package pl.sca.fix.core.dotnet.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.time.Duration;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.port.PortTestDoubles;

class DotNetValidationServiceTest {
    @Test
    void preservesBuildOutputAndStatus() {
        var process = new PortTestDoubles.StubProcessRunner(new ProcessResult(0, "build ok", "", Duration.ofSeconds(1), false));
        DotNetValidationResult result = new DotNetValidationService(process).build(Path.of("repo"), "src/App/App.csproj", false);
        assertEquals(true, result.success());
        assertEquals("build ok", result.stdout());
        assertEquals("build", result.operation());
    }
}
