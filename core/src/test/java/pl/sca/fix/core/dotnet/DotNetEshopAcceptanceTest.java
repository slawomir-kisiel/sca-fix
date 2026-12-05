package pl.sca.fix.core.dotnet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.dotnet.correlation.NuGetCorrelationService;
import pl.sca.fix.core.dotnet.correlation.NuGetProjectGraph;
import pl.sca.fix.core.dotnet.graph.NuGetAssetsParser;
import pl.sca.fix.core.dotnet.parser.DotNetProjectParser;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.ReportDocument;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.OwaspDependencyCheckAdapter;
import pl.sca.fix.core.report.UpdateLevel;

/** Offline acceptance slice for the same project.assets/csproj/report flow used by eShop. */
class DotNetEshopAcceptanceTest {
    private final FileSystemPort files = new NioFileSystemAdapter();
    private final Path root = Path.of("src/test/resources/dotnet-fixture/repository");

    @Test
    void importsNugetReportAndCorrelatesAssetsWithDirectAndCentralDeclarations() throws Exception {
        var report = new OwaspDependencyCheckAdapter().adapt(new ObjectMapper().readTree("""
                {"projectInfo":{"name":"fixture"},"dependencies":[
                  {"packages":[{"id":"pkg:nuget/Fixture.Direct@1.2.3"}],"vulnerabilities":[{"name":"CVE-DOTNET-1","severity":"HIGH","cvssv3":{"baseScore":7.5}}]},
                  {"packages":[{"id":"pkg:nuget/Fixture.Managed@3.1.0"}],"vulnerabilities":[{"name":"CVE-DOTNET-2","severity":"MEDIUM","cvssv3":{"baseScore":5.0}}]},
                  {"packages":[{"id":"pkg:npm/frontend@1.0.0"}],"vulnerabilities":[{"name":"CVE-JS-1","severity":"HIGH","cvssv3":{"baseScore":8.0}}]}
                ]}
                """), new ReportDocument(new byte[0], Path.of("dependency-check-report.json"), "dotnet"));

        var graph = new NuGetAssetsParser(files).parse(root.resolve("src/App/obj/project.assets.json"));
        var result = new NuGetCorrelationService().correlate(report,
                List.of(new NuGetProjectGraph("src/App/App.csproj", Path.of("src/App/App.csproj"), graph)),
                UpdateLevel.MINOR);

        assertEquals(2, report.vulnerableLibraries().size(), "non-NuGet JavaScript must be ignored");
        assertFalse(result.entries().isEmpty());
        assertEquals(2, result.entries().stream().filter(entry -> !entry.occurrences().isEmpty()).count());

        var model = new DotNetProjectParser(files).parse(root, Path.of("src/App/App.csproj"),
                List.of(Path.of("Directory.Build.props"), Path.of("Directory.Packages.props")));
        assertEquals(2, model.packages().stream().filter(packageDeclaration -> packageDeclaration.version() != null).count());
    }
}
