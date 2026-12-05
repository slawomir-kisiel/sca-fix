package pl.sca.fix.core.dotnet.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.port.PortTestDoubles;

class DotNetProjectDiscoveryServiceTest {
    @TempDir Path repository;

    @Test
    void discoversTrackedProjectsAndNearestConfigurationFiles() throws Exception {
        copyFixture();
        PortTestDoubles.StubGitPort git = git("global.json", "NuGet.config", "Directory.Build.props",
                "Directory.Packages.props", "src/App/App.csproj", "src/App/packages.lock.json",
                "src/Worker/Worker.csproj", "tests/App.Tests/App.Tests.csproj", "src/App/obj/project.assets.json");

        DotNetDiscoveryResult result = service(git).discover(new DotNetDiscoveryRequest(repository, List.of("*")));

        assertEquals(List.of(Path.of("src/App/App.csproj"), Path.of("src/Worker/Worker.csproj"),
                Path.of("tests/App.Tests/App.Tests.csproj")), result.projects().stream()
                .map(DotNetProject::projectPath).toList());
        DotNetProject app = result.projects().get(0);
        assertEquals(List.of("net8.0", "net8.0-windows"), app.targetFrameworks());
        assertEquals(List.of(Path.of("src/Worker/Worker.csproj")), app.projectReferences());
        assertTrue(app.configurationFiles().contains(Path.of("Directory.Packages.props")));
        assertEquals(4, result.configurationFiles().size());
    }

    @Test
    void selectsOneProjectByRepositoryRelativePathAndIgnoresUntrackedProjects() throws Exception {
        copyFixture();
        PortTestDoubles.StubGitPort git = git("src/App/App.csproj", "src/Worker/Worker.csproj",
                "Directory.Packages.props", "Directory.Build.props");

        DotNetDiscoveryResult result = service(git).discover(
                new DotNetDiscoveryRequest(repository, List.of("src/App/App.csproj")));

        assertEquals(List.of(Path.of("src/App/App.csproj"), Path.of("src/Worker/Worker.csproj")), result.projects().stream()
                .map(DotNetProject::projectPath).toList());
        assertTrue(result.configurationFiles().contains(Path.of("Directory.Packages.props")));
    }

    @Test
    void recordsUnsupportedTrackedProjectExtensions() throws Exception {
        Files.createDirectories(repository.resolve("src/Legacy"));
        Files.writeString(repository.resolve("src/Legacy/Legacy.fsproj"), "<Project />");
        DotNetDiscoveryResult result = service(git("src/Legacy/Legacy.fsproj"))
                .discover(new DotNetDiscoveryRequest(repository, List.of("*")));

        assertEquals(List.of(Path.of("src/Legacy/Legacy.fsproj")), result.unsupportedProjects());
        assertTrue(result.projects().isEmpty());
    }

    private DotNetProjectDiscoveryService service(PortTestDoubles.StubGitPort git) {
        return new DotNetProjectDiscoveryService(git, new PortTestDoubles.TempFileSystem());
    }

    private PortTestDoubles.StubGitPort git(String... files) {
        PortTestDoubles.StubGitPort git = new PortTestDoubles.StubGitPort();
        git.trackedFiles(List.of(files).stream().map(Path::of).toList());
        return git;
    }

    private void copyFixture() throws Exception {
        List<String> files = List.of("global.json", "NuGet.config", "Directory.Build.props",
                "Directory.Packages.props", "src/App/App.csproj", "src/Worker/Worker.csproj",
                "tests/App.Tests/App.Tests.csproj");
        for (String file : files) {
            Path target = repository.resolve(file);
            Files.createDirectories(target.getParent());
            try (var stream = getClass().getResourceAsStream("/dotnet-fixture/repository/" + file)) {
                target.toFile().getParentFile().mkdirs();
                Files.write(target, stream.readAllBytes());
            }
        }
    }
}
