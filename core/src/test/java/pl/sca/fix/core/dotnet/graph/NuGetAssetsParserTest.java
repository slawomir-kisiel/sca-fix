package pl.sca.fix.core.dotnet.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.port.PortTestDoubles;

class NuGetAssetsParserTest {
    @TempDir Path temp;

    @Test
    void indexesDirectAndTransitivePackagesByFramework() throws Exception {
        Path assets = temp.resolve("project.assets.json");
        Files.writeString(assets, """
                {"project":{"frameworks":{"net8.0":{"dependencies":{"Fixture.Direct":"[1.2.3, )"}}}},
                 "targets":{"net8.0":{"Fixture.Direct/1.2.3":{"dependencies":{"Fixture.Transitive":"[4.5.6, )"}},"Fixture.Transitive/4.5.6":{}}},
                 "libraries":{"Fixture.Direct/1.2.3":{"type":"package"},"Fixture.Transitive/4.5.6":{"type":"package"}}}
                """);
        NuGetDependencyGraph graph = new NuGetAssetsParser(new PortTestDoubles.TempFileSystem()).parse(assets);

        assertEquals(1, graph.byPackage().get("Fixture.Direct").size());
        assertEquals(1, graph.byPackage().get("Fixture.Transitive").size());
        assertEquals(true, graph.byPackage().get("Fixture.Direct").get(0).direct());
        assertEquals(java.util.List.of("Fixture.Direct", "Fixture.Transitive"),
                graph.byPackage().get("Fixture.Transitive").get(0).dependencyPath());
    }
}
