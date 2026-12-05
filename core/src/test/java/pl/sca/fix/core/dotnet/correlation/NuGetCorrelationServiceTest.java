package pl.sca.fix.core.dotnet.correlation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.dotnet.graph.NuGetDependencyGraph;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.ReportMetadata;
import pl.sca.fix.core.report.ReportStatus;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;

class NuGetCorrelationServiceTest {
    @Test
    void correlatesNugetPackageToProjectAndFramework() {
        var occurrence = new NuGetDependencyGraph.Occurrence("Fixture.Direct", "1.2.3", "net8.0", true, false,
                List.of("Fixture.Direct"));
        var graph = new NuGetDependencyGraph(Path.of("assets.json"), "hash", List.of(occurrence),
                java.util.Map.of("Fixture.Direct", List.of(occurrence)));
        var report = new CanonicalScanReport(1, ReportStatus.PARSED,
                new ReportMetadata("OWASP", null, "scan.json", null, null, null, null, null),
                List.of(new VulnerableLibrary("nuget", "Fixture.Direct", "1.2.3", List.of("CVE-1"), Severity.HIGH,
                        java.math.BigDecimal.valueOf(7.5), List.of())), List.of(), List.of(), List.of());

        var result = new NuGetCorrelationService().correlate(report,
                List.of(new NuGetProjectGraph("app", Path.of("src/App/App.csproj"), graph)), UpdateLevel.MINOR);

        assertEquals(1, result.entries().get(0).occurrences().size());
        assertEquals("app", result.entries().get(0).occurrences().get(0).projectId());
    }
}
