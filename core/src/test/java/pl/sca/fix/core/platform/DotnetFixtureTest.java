package pl.sca.fix.core.platform;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class DotnetFixtureTest {
    private static final String ROOT = "/dotnet-fixture/repository/";

    @Test
    void fixtureContainsPortableDotnetProjectInputs() throws IOException {
        List<String> files = List.of("global.json", "NuGet.config", "Directory.Build.props",
                "Directory.Packages.props", "src/App/App.csproj", "src/Worker/Worker.csproj",
                "tests/App.Tests/App.Tests.csproj", "src/App/packages.lock.json", "src/App/obj/project.assets.json");

        for (String file : files) {
            var resource = getClass().getResource(ROOT + file);
            assertNotNull(resource, "Missing fixture resource: " + file);
            assertFalse(readResource(ROOT + file).contains("C:\\workspace"),
                    "Fixture content must not contain machine paths");
        }
        String app = readResource(ROOT + "src/App/App.csproj");
        String packages = readResource(ROOT + "Directory.Packages.props");
        assertTrue(app.contains("PackageReference Include=\"Fixture.Managed\""));
        assertTrue(app.contains("ProjectReference"));
        assertTrue(packages.contains("PackageVersion Include=\"Fixture.Managed\""));
    }

    private String readResource(String path) throws IOException {
        try (var stream = getClass().getResourceAsStream(path)) {
            assertNotNull(stream, "Missing fixture resource: " + path);
            return new String(stream.readAllBytes());
        }
    }
}
