package pl.sca.fix.core.dotnet.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.dotnet.model.DotNetChangeLocation;
import pl.sca.fix.core.port.PortTestDoubles;

class DotNetProjectEditorTest {
    @TempDir Path temp;

    @Test
    void changesOnlyTheSelectedCentralPackageVersion() throws Exception {
        Path file = temp.resolve("Directory.Packages.props");
        Files.writeString(file, "<Project>\n  <PackageVersion Include=\"Fixture\" Version=\"1.0.0\" />\n</Project>\n");
        var fs = new PortTestDoubles.TempFileSystem();
        new DotNetProjectEditor(fs).apply(new DotNetEditRequest(file,
                new DotNetChangeLocation(Path.of("Directory.Packages.props"), "PackageVersion", null, null),
                "Fixture", "1.0.0", "2.0.0", fs.sha256(file)));
        assertEquals("<Project>\n  <PackageVersion Include=\"Fixture\" Version=\"2.0.0\" />\n</Project>\n",
                Files.readString(file, StandardCharsets.UTF_8));
    }
}
