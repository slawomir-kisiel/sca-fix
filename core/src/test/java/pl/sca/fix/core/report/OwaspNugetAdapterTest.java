package pl.sca.fix.core.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.port.ReportDocument;

class OwaspNugetAdapterTest {
    @Test
    void importsNugetPurlWhenDotnetFormatIsSelected() throws Exception {
        var root = new ObjectMapper().readTree("""
                {"projectInfo":{"name":"fixture"},"dependencies":[{"packages":[{"id":"pkg:nuget/Fixture.Direct@1.2.3"}],
                "vulnerabilities":[{"name":"CVE-TEST-1","severity":"HIGH","cvssv3":{"baseScore":7.5}}]}]}
                """);
        CanonicalScanReport report = new OwaspDependencyCheckAdapter().adapt(root,
                new ReportDocument(new byte[0], Path.of("scan.json"), "dotnet"));

        assertEquals("nuget", report.vulnerableLibraries().get(0).groupId());
        assertEquals("Fixture.Direct", report.vulnerableLibraries().get(0).artifactId());
        assertEquals("1.2.3", report.vulnerableLibraries().get(0).version());
    }
}
