package pl.sca.fix.core.dotnet.evaluation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.port.PortTestDoubles;

class DotNetEvaluationServiceTest {
    @TempDir Path repository;

    @Test
    void cachesByProjectFrameworkAndInputHash() throws Exception {
        Files.writeString(repository.resolve("Directory.Build.props"), "<Project />");
        AtomicInteger calls = new AtomicInteger();
        DotNetMsBuildPort port = request -> { calls.incrementAndGet(); return "evaluation"; };
        DotNetEvaluationService service = new DotNetEvaluationService(port, new PortTestDoubles.TempFileSystem());
        DotNetEvaluationRequest request = new DotNetEvaluationRequest(repository, Path.of("src/App/App.csproj"),
                "net8.0", List.of(Path.of("Directory.Build.props")), Duration.ofSeconds(10));

        service.evaluate(request);
        service.evaluate(request);
        assertEquals(1, calls.get());
        Files.writeString(repository.resolve("Directory.Build.props"), "<Project><PropertyGroup /></Project>");
        service.evaluate(request);
        assertEquals(2, calls.get());
    }
}
