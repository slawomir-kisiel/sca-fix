package pl.sca.fix.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import pl.sca.fix.cli.CliConfiguration;
import pl.sca.fix.cli.CliConfigurationParser;

class MavenCliConfigurationBridgeTest {
    @Test
    void mapsMavenParametersThroughTheSameCliParser() {
        TestMojo mojo = new TestMojo();
        mojo.projectBaseDir = Path.of("checkout").toFile();
        mojo.workspaceRoot = Path.of("target", "workspaces").toFile();
        mojo.pomsRoot = Path.of("target", "poms").toFile();
        mojo.projects = "com.example:service,com.example:worker";
        mojo.reportSource = "file";
        mojo.reportInput = Path.of("security-report.json").toFile();
        mojo.updateLevel = "MINOR";
        mojo.threads = 4;
        mojo.proxyHost = "proxy.example";
        mojo.proxyPort = 8080;
        mojo.nvdApiKey = "test-key";

        CliConfiguration result = new CliConfigurationParser().parse(
                mojo.arguments("scan").toArray(String[]::new));

        assertEquals(Path.of("checkout").toString(), result.repository());
        assertEquals(2, result.projects().size());
        assertEquals("file", result.reportSource());
        assertEquals(Path.of("security-report.json").toString(), result.reportInput());
        assertEquals(4, result.threads());
        assertEquals("proxy.example", result.proxyHost());
        assertEquals(8080, result.proxyPort());
        assertEquals("test-key", result.nvdApiKey());
    }

    @Test
    void explicitApplyGoalUsesCliWorkspaceOrPlanValidation() {
        TestMojo mojo = new TestMojo();
        mojo.projectBaseDir = Path.of("checkout").toFile();
        mojo.workspaceRoot = Path.of("target", "workspaces").toFile();
        mojo.pomsRoot = Path.of("target", "poms").toFile();
        mojo.plan = Path.of("plan.json").toFile();
        CliConfiguration result = new CliConfigurationParser().parse(
                mojo.arguments("apply").toArray(String[]::new));

        assertEquals("plan.json", result.plan());
        assertTrue(result.command().name().equals("APPLY"));
    }

    private static final class TestMojo extends AbstractScaFixMojo {
        @Override public void execute() { }
    }
}
