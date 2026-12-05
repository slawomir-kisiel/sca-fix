package pl.sca.fix.core.dotnet.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.dotnet.model.DotNetPackageDeclaration;
import pl.sca.fix.core.dotnet.model.DotNetProjectModel;
import pl.sca.fix.core.port.PortTestDoubles;

class DotNetProjectParserTest {
    @TempDir Path repository;

    @Test
    void parsesDirectCentralAndPropertyVersionsWithLocations() throws Exception {
        write("Directory.Build.props", "<Project><PropertyGroup><FixturePackageVersion>2.4.0</FixturePackageVersion></PropertyGroup></Project>");
        write("Directory.Packages.props", "<Project><PropertyGroup><ManagePackageVersionsCentrally>true</ManagePackageVersionsCentrally></PropertyGroup>"
                + "<ItemGroup><PackageVersion Include=\"Fixture.Managed\" Version=\"3.1.0\"/>"
                + "<PackageVersion Include=\"Fixture.Tools\" Version=\"$(FixturePackageVersion)\"/></ItemGroup></Project>");
        write("src/App/App.csproj", "<Project><PropertyGroup><TargetFramework>net8.0</TargetFramework></PropertyGroup>"
                + "<ItemGroup><PackageReference Include=\"Fixture.Direct\" Version=\"1.2.3\"/>"
                + "<PackageReference Include=\"Fixture.Managed\"/>"
                + "<PackageReference Include=\"Fixture.Tools\"/></ItemGroup></Project>");

        DotNetProjectModel model = parser().parse(repository, Path.of("src/App/App.csproj"),
                List.of(Path.of("Directory.Build.props"), Path.of("Directory.Packages.props")));

        DotNetPackageDeclaration direct = packageOf(model, "Fixture.Direct");
        DotNetPackageDeclaration managed = packageOf(model, "Fixture.Managed");
        DotNetPackageDeclaration property = packageOf(model, "Fixture.Tools");
        assertEquals("1.2.3", direct.version());
        assertEquals(Path.of("src/App/App.csproj"), direct.versionLocation().file());
        assertEquals("3.1.0", managed.version());
        assertEquals(Path.of("Directory.Packages.props"), managed.versionLocation().file());
        assertEquals("2.4.0", property.version());
        assertEquals("FixturePackageVersion", property.versionLocation().propertyName());
        assertEquals(Path.of("Directory.Build.props"), property.versionLocation().file());
    }

    @Test
    void reportsMissingVersionWithoutInventingAChangeLocation() throws Exception {
        write("src/App/App.csproj", "<Project><ItemGroup><PackageReference Include=\"Fixture.Unknown\"/></ItemGroup></Project>");

        DotNetPackageDeclaration declaration = parser().parse(repository, Path.of("src/App/App.csproj"), List.of())
                .packages().get(0);

        assertNull(declaration.version());
        assertNull(declaration.versionExpression());
        assertEquals(Path.of("src/App/App.csproj"), declaration.versionLocation().file());
    }

    private DotNetProjectParser parser() {
        return new DotNetProjectParser(new PortTestDoubles.TempFileSystem());
    }

    private DotNetPackageDeclaration packageOf(DotNetProjectModel model, String id) {
        return model.packages().stream().filter(item -> item.packageId().equals(id)).findFirst().orElseThrow();
    }

    private void write(String relative, String content) throws Exception {
        Path path = repository.resolve(relative);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
