package pl.sca.fix.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.cli.CliConfiguration;
import pl.sca.fix.cli.CliConfigurationParser;

class MavenCliConfigurationBridgeTest {
    @TempDir Path temp;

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
        mojo.commitMessagePattern = "SCA ${plan.id}";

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
        assertEquals("SCA ${plan.id}", result.commitMessagePattern());
    }

    @Test
    void defaultsToDeepestParentStrategy() {
        TestMojo mojo = new TestMojo();
        mojo.projectBaseDir = Path.of("checkout").toFile();
        mojo.workspaceRoot = Path.of("target", "workspaces").toFile();
        mojo.pomsRoot = Path.of("target", "poms").toFile();
        mojo.plan = Path.of("plan.json").toFile();

        CliConfiguration result = new CliConfigurationParser().parse(
                mojo.arguments("apply").toArray(String[]::new));

        assertEquals(pl.sca.fix.core.plan.ParentPropertyOverrideStrategy.DEEPEST_PARENT,
                result.parentPropertyOverrideStrategy());
    }

    @Test
    void configValuesAreNotOverwrittenByMavenPluginDefaults() throws Exception {
        Path config = temp.resolve("config.json");
        Files.writeString(config, "{"
                + "\"updateLevel\":\"PATCH\","
                + "\"cveOverrideUpdateLevel\":\"MINOR\","
                + "\"parentPropertyOverrideStrategy\":\"PROJECT\","
                + "\"ambiguousStrategy\":\"ALL\","
                + "\"workspaceRoot\":\"configured-workspaces\","
                + "\"pomsRoot\":\"configured-poms\""
                + "}");

        TestMojo mojo = new TestMojo();
        mojo.projectBaseDir = Path.of("checkout").toFile();
        mojo.configFile = config.toFile();
        mojo.reportSource = "file";
        mojo.reportInput = Path.of("report.json").toFile();

        CliConfiguration result = new CliConfigurationParser().parse(
                mojo.arguments("scan").toArray(String[]::new));

        assertEquals("PATCH", result.updateLevel().name());
        assertEquals("MINOR", result.cveOverrideUpdateLevel().name());
        assertEquals(pl.sca.fix.core.plan.ParentPropertyOverrideStrategy.PROJECT,
                result.parentPropertyOverrideStrategy());
        assertEquals(Path.of("configured-workspaces"), result.workspaceRoot());
        assertEquals(Path.of("configured-poms"), result.pomsRoot());
    }

    @Test
    void explicitMavenValuesOverrideConfigValues() throws Exception {
        Path config = temp.resolve("config.json");
        Files.writeString(config, "{"
                + "\"cveOverrideUpdateLevel\":\"MINOR\","
                + "\"parentPropertyOverrideStrategy\":\"PROJECT\","
                + "\"commit\":true,"
                + "\"verbose\":true"
                + "}");

        TestMojo mojo = new TestMojo();
        mojo.projectBaseDir = Path.of("checkout").toFile();
        mojo.configFile = config.toFile();
        mojo.cveOverrideUpdateLevel = "PATCH";
        mojo.parentPropertyOverrideStrategy = "DEEPEST_PARENT";
        mojo.commit = false;
        mojo.verbose = false;
        mojo.reportSource = "file";
        mojo.reportInput = Path.of("report.json").toFile();

        CliConfiguration result = new CliConfigurationParser().parse(
                mojo.arguments("scan").toArray(String[]::new));

        assertEquals("PATCH", result.cveOverrideUpdateLevel().name());
        assertEquals(pl.sca.fix.core.plan.ParentPropertyOverrideStrategy.DEEPEST_PARENT,
                result.parentPropertyOverrideStrategy());
        org.junit.jupiter.api.Assertions.assertFalse(result.commit());
        org.junit.jupiter.api.Assertions.assertFalse(result.verbose());
    }

    @Test
    void appendsMavenListPropertiesToValuesLoadedFromConfig() throws Exception {
        Path config = temp.resolve("config.json");
        Files.writeString(config, "{\"projects\":[\"com.example:configured\"],"
                + "\"customUpdateLevels\":[\"org.example:configured:PATCH\"]}");

        TestMojo mojo = new TestMojo();
        mojo.projectBaseDir = Path.of("checkout").toFile();
        mojo.workspaceRoot = Path.of("target", "workspaces").toFile();
        mojo.pomsRoot = Path.of("target", "poms").toFile();
        mojo.configFile = config.toFile();
        mojo.projects = "com.example:cli,com.example:configured";
        mojo.customUpdateLevels = "org.example:cli:MINOR,org.example:configured:PATCH";
        mojo.reportSource = "file";
        mojo.reportInput = Path.of("report.json").toFile();

        CliConfiguration result = new CliConfigurationParser().parse(
                mojo.arguments("scan").toArray(String[]::new));

        assertEquals(java.util.List.of("com.example:configured", "com.example:cli"), result.projects());
        assertEquals(java.util.List.of("org.example:configured:PATCH", "org.example:cli:MINOR"),
                result.customUpdateLevels());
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
