package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.plan.ParentPropertyOverrideStrategy;
import pl.sca.fix.core.pipeline.BuildPlatform;

class CliConfigurationParserTest {
    private final CliConfigurationParser parser = new CliConfigurationParser();

    @TempDir Path temp;

    @Test
    void rejectsStandaloneUpdateAllCommand() {
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("update-all", "--repository", temp.toString()));

        assertEquals("UNKNOWN_COMMAND", exception.code());
    }

    @Test
    void rejectsPreviousSkipLibrariesNames() {
        CliConfigException cliException = assertThrows(CliConfigException.class,
                () -> parser.parse("apply", "--repository", temp.toString(), "--update-skip", "org.example:skip"));
        assertEquals("UNKNOWN_ARGUMENT", cliException.code());

        Path config = temp.resolve("old-skip.json");
        try {
            Files.writeString(config, "{\"updateSkipLibraries\":[\"org.example:skip\"]}");
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
        CliConfigException configException = assertThrows(CliConfigException.class,
                () -> parser.parse("apply", "--repository", temp.toString(), "--config", config.toString()));
        assertEquals("UNKNOWN_CONFIG_KEY", configException.code());
    }

    @Test
    void defaultsAmbiguousStrategyToAllAndRejectsRemovedValues() {
        CliConfiguration result = parser.parse("scan", "--repository", temp.toString(), "--update-all");
        assertEquals("ALL", result.ambiguousStrategy());

        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", temp.toString(), "--update-all",
                        "--ambiguous-strategy", "SHALLOWEST"));
        assertEquals("INVALID_VALUE", exception.code());
    }

    @Test
    void parsesProjectAdditiveAndExclusionFilters() {
        CliConfiguration result = parser.parse("scan", "--repository", temp.toString(), "--report-source", "file",
                "--report-input", "report.json",
                "--projects", "com.example:api", "--folders", "services,shared",
                "--skip-projects", "com.example:test-*", "--skip-folders", "fixtures");

        assertEquals(List.of("com.example:api"), result.projects());
        assertEquals(List.of("services", "shared"), result.folders());
        assertEquals(List.of("com.example:test-*"), result.skipProjects());
        assertEquals(List.of("fixtures"), result.skipFolders());
    }

    @Test
    void parsesProjectFiltersFromJsonConfiguration() throws Exception {
        Path config = temp.resolve("project-filters.json");
        Files.writeString(config, """
                {
                  "skipProjects": ["com.example:test-*"],
                  "folders": ["services"],
                  "skipFolders": ["fixtures"]
                }
                """);

        CliConfiguration result = parser.parse("override-review", "--repository", temp.toString(),
                "--config", config.toString());

        assertEquals(List.of("com.example:test-*"), result.skipProjects());
        assertEquals(List.of("services"), result.folders());
        assertEquals(List.of("fixtures"), result.skipFolders());
    }

    @Test
    void parsesScanDefaultsAndExplicitValues() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--projects", "com.test:a,com.test:b", "--update-level", "PATCH");

        assertEquals(CliCommand.SCAN, result.command());
        assertEquals(ScanMode.NEW, result.scanMode());
        assertEquals("checkout", result.repository());
        assertEquals(java.util.List.of("com.test:a", "com.test:b"), result.projects());
        assertEquals("PATCH", result.updateLevel().name());
        assertEquals("R1d,S10m", result.versionInfoTtl());
        assertEquals(1, result.threads());
        assertEquals(CliResultMode.SUCCESS, result.resultMode());
        assertEquals(BuildPlatform.MAVEN, result.platform());
    }

    @Test
    void defaultsRepositoryToCurrentDirectory() {
        CliConfiguration result = parser.parse("scan", "--report-source", "file", "--report-input", "report.json");

        assertEquals(".", result.repository());
    }

    @Test
    void parsesDotnetPlatformFromCli() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--platform", "DOTNET");

        assertEquals(BuildPlatform.DOTNET, result.platform());
    }

    @Test
    void parsesPlatformFromConfigFile() throws Exception {
        Path config = temp.resolve("dotnet.json");
        Files.writeString(config, "{\"platform\":\"DOTNET\"}");

        CliConfiguration result = parser.parse("override-review", "--repository", "checkout",
                "--config", config.toString());

        assertEquals(BuildPlatform.DOTNET, result.platform());
    }

    @Test
    void parsesResultModesAndRejectsInvalidValues() {
        CliConfiguration upgrade = parser.parse("scan", "--repository", "checkout", "--update-all", "--result", "upgrade");
        CliConfiguration scan = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--result=SUCCESS");
        assertEquals(CliResultMode.UPGRADE, upgrade.resultMode());
        assertEquals(CliResultMode.SUCCESS, scan.resultMode());

        for (String invalid : java.util.List.of("", "UNKNOWN")) {
            CliConfigException exception = assertThrows(CliConfigException.class,
                    () -> parser.parse("override-review", "--repository", "checkout", "--result", invalid));
            assertEquals("INVALID_VALUE", exception.code());
        }
    }

    @Test
    void rejectsUpgradeResultModeForApply() {
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("apply", "--repository", "checkout", "--plan", "plan.json", "--result", "UPGRADE"));
        assertEquals("OPTION_NOT_APPLICABLE", exception.code());
    }

    @Test
    void ignoresResultPersistedInConfigWhenApplyingWorkspacePlan() throws Exception {
        Path config = temp.resolve("scan-config.json");
        Files.writeString(config, "{\"resultMode\":\"UPGRADE\"}");

        CliConfiguration result = parser.parse("apply", "--repository", "checkout", "--plan", "plan.json",
                "--config", config.toString());

        assertEquals(CliResultMode.SUCCESS, result.resultMode());
    }

    @Test
    void ignoresResultPersistedInWorkspaceConfigWhenApplyingWorkspacePlan() throws Exception {
        Path workspaceRoot = temp.resolve("workspaces");
        Files.createDirectories(workspaceRoot.resolve("20261220.5"));
        Files.writeString(workspaceRoot.resolve("20261220.5").resolve("config.json"),
                "{\"resultMode\":\"UPGRADE\"}");

        CliConfiguration result = parser.parse("apply", "--workspace", "20261220.5",
                "--workspace-root", workspaceRoot.toString());

        assertEquals(CliResultMode.SUCCESS, result.resultMode());
    }

    @Test
    void ignoresApplyPersistedInWorkspaceConfigWhenApplyingWorkspacePlan() throws Exception {
        Path workspaceRoot = temp.resolve("workspaces-apply");
        Files.createDirectories(workspaceRoot.resolve("20261220.6"));
        Files.writeString(workspaceRoot.resolve("20261220.6").resolve("config.json"),
                "{\"apply\":true}");

        CliConfiguration result = parser.parse("apply", "--workspace", "20261220.6",
                "--workspace-root", workspaceRoot.toString());

        assertTrue(result.command() == CliCommand.APPLY);
    }

    @Test
    void parsesThreadCountAndRejectsNonPositiveValues() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--threads", "5");
        assertEquals(5, result.threads());
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                        "--report-input", "report.json", "--threads", "0"));
        assertEquals("INVALID_VALUE", exception.code());
    }

    @Test
    void parsesOwaspReportOptionsAndUsesSafeDefaults() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "owasp",
                "--nvd-api-key", "secret", "--dependency-check-version", "12.1.9");

        assertEquals("owasp", result.reportSource());
        assertEquals("secret", result.nvdApiKey());
        assertEquals("12.1.9", result.dependencyCheckVersion());
        assertEquals("nvd", result.nvdApiServerId());
        assertEquals("ossindex", result.ossIndexServerId());
        assertEquals("json", result.reportFormat());
    }

    @Test
    void rejectsRemovedGenerateReportSource() {
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", "checkout", "--report-source", "generate"));
        assertEquals("INVALID_REPORT_SOURCE", exception.code());
    }

    @Test
    void appliesWorkspaceThenConfigThenCliPrecedence() throws Exception {
        Path root = temp.resolve("workspaces");
        Path workspace = root.resolve("ws-1");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("config.json"), "{\"repository\":\"workspace\",\"update-level\":\"MAJOR\"}");
        Path config = temp.resolve("config.json");
        Files.writeString(config, "{\"repository\":\"file\",\"update-level\":\"PATCH\"}");

        CliConfiguration result = parser.parse("scan", "--continue", "ws-1", "--config", config.toString(),
                "--workspace-root", root.toString(), "--repository", "cli", "--report-source", "file",
                "--report-input", "report.json");

        assertEquals("cli", result.repository());
        assertEquals("PATCH", result.updateLevel().name());
    }

    @Test
    void mergesListValuesFromWorkspaceConfigFileAndCli() throws Exception {
        Path root = temp.resolve("workspaces-lists");
        Path workspace = root.resolve("ws-lists");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("config.json"), """
                {
                  "projects": ["com.example:workspace", "com.example:shared"],
                  "customUpdateLevels": ["org.example:one:PATCH"],
                  "managedExternalProjects": ["org.example:parent"]
                }
                """);
        Path config = temp.resolve("lists.json");
        Files.writeString(config, """
                {
                  "projects": ["com.example:config", "com.example:shared"],
                  "customUpdateLevels": ["org.example:two:MINOR"],
                  "managedExternalProjects": ["org.example:platform"]
                }
                """);

        CliConfiguration result = parser.parse("scan", "--continue", "ws-lists",
                "--workspace-root", root.toString(), "--config", config.toString(),
                "--update-all",
                "--projects", "com.example:cli, com.example:config",
                "--custom-update-level", "org.example:three:MAJOR, org.example:two:MINOR",
                "--managed-external-projects", "org.example:cli-parent,org.example:parent");

        assertEquals(List.of("com.example:workspace", "com.example:shared", "com.example:config", "com.example:cli"),
                result.projects());
        assertEquals(List.of("org.example:one:PATCH", "org.example:two:MINOR", "org.example:three:MAJOR"),
                result.customUpdateLevels());
        assertEquals(List.of("org.example:parent", "org.example:platform", "org.example:cli-parent"),
                result.managedExternalProjects());
    }

    @Test
    void replacesDefaultAllProjectsWhenExplicitProjectsAreProvided() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--update-all",
                "--projects", "com.example:service");

        assertEquals(List.of("com.example:service"), result.projects());
    }

    @Test
    void mergesRepeatedCliListOptionsAndTrimsDuplicates() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--update-all",
                "--reject-pattern", " *:*:alpha, ,*:*:beta ",
                "--reject-pattern", "*:*:alpha,*:*:gamma");

        assertEquals(List.of("*:*:alpha", "*:*:beta", "*:*:gamma"), result.rejectPatterns());
    }

    @Test
    void mergesAllListOptionFamiliesFromConfigAndCli() throws Exception {
        Path config = temp.resolve("all-lists.json");
        Files.writeString(config, """
                {
                  "disableStrategy": ["CVE_OVERRIDE"],
                  "skipLibraries": ["org.example:skip"],
                  "cveOverrideCustomUpdateLevels": ["org.example:override:PATCH"],
                  "versionPatterns": ["org.example:one:.*"],
                  "cveOverrideVersionPatterns": ["org.example:two:.*"],
                  "rejectPatterns": ["*:*:alpha"],
                  "cveOverrideRejectPatterns": ["*:*:beta"]
                }
                """);

        CliConfiguration result = parser.parse("apply", "--repository", "checkout", "--plan", "plan.json",
                "--config", config.toString(), "--disable-strategy", "DIRECT_DEPENDENCY",
                "--skip-libraries", "org.example:skip,org.example:other",
                "--cve-override-custom-update-level", "org.example:second:MINOR",
                "--version-pattern", "org.example:two:.*",
                "--cve-override-version-pattern", "org.example:three:.*",
                "--reject-pattern", "*:*:beta", "--cve-override-reject-pattern", "*:*:gamma");

        assertEquals(List.of("CVE_OVERRIDE", "DIRECT_DEPENDENCY"), result.disabledStrategies());
        assertEquals(List.of("org.example:skip", "org.example:other"), result.skipLibraries());
        assertEquals(List.of("org.example:override:PATCH", "org.example:second:MINOR"),
                result.cveOverrideCustomUpdateLevels());
        assertEquals(List.of("org.example:one:.*", "org.example:two:.*"), result.updateLevelPatterns());
        assertEquals(List.of("org.example:two:.*", "org.example:three:.*"),
                result.cveOverrideUpdateLevelPatterns());
        assertEquals(List.of("*:*:alpha", "*:*:beta"), result.rejectPatterns());
        assertEquals(List.of("*:*:beta", "*:*:gamma"), result.cveOverrideRejectPatterns());
    }

    @Test
    void acceptsCanonicalCveOverrideVersionPatternKeyWrittenToWorkspaceConfig() throws Exception {
        Path config = temp.resolve("canonical-cve-version-pattern.json");
        Files.writeString(config, """
                {
                  "cveOverrideUpdateLevelPatterns": ["org.example:library:.*-line-.*"]
                }
                """);

        CliConfiguration result = parser.parse("apply", "--repository", "checkout", "--plan", "plan.json",
                "--config", config.toString());

        assertEquals(List.of("org.example:library:.*-line-.*"),
                result.cveOverrideUpdateLevelPatterns());
    }

    @Test
    void acceptsCanonicalUpdateLevelPatternKeyWrittenToWorkspaceConfig() throws Exception {
        Path config = temp.resolve("canonical-update-level-pattern.json");
        Files.writeString(config, """
                {
                  "updateLevelPatterns": ["org.example:library:.*-line-.*"]
                }
                """);

        CliConfiguration result = parser.parse("apply", "--repository", "checkout", "--plan", "plan.json",
                "--config", config.toString());

        assertEquals(List.of("org.example:library:.*-line-.*"), result.updateLevelPatterns());
    }

    @Test
    void resolvesCveOverrideLevelWithItsDedicatedPrecedence() throws Exception {
        Path root = temp.resolve("workspaces");
        Path workspace = root.resolve("ws-cve");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("config.json"), "{\"repository\":\"workspace\",\"updateLevel\":\"MINOR\",\"cveOverrideUpdateLevel\":\"MAJOR\"}");
        Path config = temp.resolve("cve-config.json");
        Files.writeString(config, "{\"updateLevel\":\"PATCH\",\"cveOverrideUpdateLevel\":\"MINOR\"}");

        CliConfiguration fromConfig = parser.parse("scan", "--continue", "ws-cve", "--config", config.toString(),
                "--workspace-root", root.toString(), "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json");
        assertEquals("MINOR", fromConfig.cveOverrideUpdateLevel().name());

        CliConfiguration fromCliUpdate = parser.parse("scan", "--continue", "ws-cve", "--config", config.toString(),
                "--workspace-root", root.toString(), "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--update-level", "MAJOR");
        assertEquals("MINOR", fromCliUpdate.cveOverrideUpdateLevel().name());

        CliConfiguration explicit = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--update-level", "MAJOR",
                "--cve-override-update-level", "PATCH");
        assertEquals("PATCH", explicit.cveOverrideUpdateLevel().name());
    }

    @Test
    void defaultsCveOverrideLevelToPatch() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json");
        assertEquals("PATCH", result.cveOverrideUpdateLevel().name());
    }

    @Test
    void parsesParentPropertyOverrideStrategyAndDefaultsToDeepestCommonParent() {
        CliConfiguration defaults = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json");
        CliConfiguration configured = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--parent-property-override-strategy", "DEEPEST_PARENT");

        assertEquals(ParentPropertyOverrideStrategy.DEEPEST_PARENT, defaults.parentPropertyOverrideStrategy());
        assertEquals(ParentPropertyOverrideStrategy.DEEPEST_PARENT,
                configured.parentPropertyOverrideStrategy());
        CliConfigException invalid = assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                        "--report-input", "report.json", "--parent-property-override-strategy", "ROOT"));
        assertEquals("INVALID_VALUE", invalid.code());
    }

    @Test
    void validatesApplyPlanSourceAndPushRules() {
        CliConfigException missing = assertThrows(CliConfigException.class,
                () -> parser.parse("apply", "--repository", "checkout"));
        assertEquals("PLAN_SOURCE_CONFLICT", missing.code());

        CliConfigException push = assertThrows(CliConfigException.class,
                () -> parser.parse("apply", "--plan", "plan.json", "--push", "branch"));
        assertEquals("PUSH_REQUIRES_COMMIT", push.code());
    }

    @Test
    void supportsStandaloneOverrideReviewWithoutReport() {
        CliConfiguration result = parser.parse("override-review", "--repository", "checkout");
        assertEquals(CliCommand.OVERRIDE_REVIEW, result.command());
        assertFalse(result.overrideReview());
        assertTrue(result.projects().isEmpty());
    }

    @Test
    void scanOverrideReviewDoesNotRequireReport() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--override-review");
        assertEquals(CliCommand.SCAN, result.command());
        assertTrue(result.overrideReview());
        assertEquals(null, result.reportSource());
    }

    @Test
    void rejectsReportForStandaloneOverrideReview() {
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("override-review", "--report-input", "report.json"));
        assertEquals("REPORT_NOT_ALLOWED", exception.code());
    }

    @Test
    void explicitProxyParametersOverrideConfigFile() throws Exception {
        Path config = temp.resolve("proxy.json");
        Files.writeString(config, "{\"proxyHost\":\"config.proxy\",\"proxyPort\":8080}");
        CliConfiguration result = parser.parse("override-review", "--repository", "checkout",
                "--config", config.toString(), "--proxy-host", "cli.proxy", "--proxy-port", "3128");
        assertEquals("cli.proxy", result.proxyHost());
        assertEquals(3128, result.proxyPort());
    }

    @Test
    void scanCanApplyAndPublishAfterPlanning() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--apply", "--commit", "--push", "fix-branch");
        assertTrue(result.apply());
        assertTrue(result.commit());
        assertEquals("fix-branch", result.pushBranch());
    }

    @Test
    void pushModeSelectsCurrentOrExplicitBranchAndImpliesApplyAndCommit() {
        CliConfiguration current = parser.parse("scan", "--repository", "checkout",
                "--report-source", "file", "--report-input", "report.json", "--push", "force-with-lease");
        assertEquals("force-with-lease", current.pushMode());
        assertEquals(null, current.branch());
        assertTrue(current.apply());
        assertTrue(current.commit());

        CliConfiguration target = parser.parse("scan", "--repository", "checkout",
                "--report-source", "file", "--report-input", "report.json",
                "--branch", "security-fixes", "--push", "no-force");
        assertEquals("security-fixes", target.branch());
        assertEquals("no-force", target.pushMode());
    }

    @Test
    void acceptsDisabledStrategiesOnlyForApply() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--apply", "--disable-strategy", "cve_override,direct_dependency");
        assertEquals(java.util.List.of("CVE_OVERRIDE", "DIRECT_DEPENDENCY"), result.disabledStrategies());

        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                        "--report-input", "report.json", "--disable-strategy", "CVE_OVERRIDE"));
        assertEquals("DISABLE_STRATEGY_NOT_ALLOWED", exception.code());
    }

    @Test
    void parsesSkipLibraryDescriptors() {
        CliConfiguration result = parser.parse("apply", "--plan", "plan.json", "--repository", "checkout",
                "--skip-libraries", "com.google.guava,org.apache:collections4,org.wso2:test-unit:3.");

        assertEquals(java.util.List.of("com.google.guava", "org.apache:collections4", "org.wso2:test-unit:3."),
                result.skipLibraries());
    }

    @Test
    void parsesCustomUpdateLevelsFromCli() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--custom-update-level",
                "org.springframework.boot:*:PATCH,org.asm:asm:MAJOR",
                "--cve-override-custom-update-level", "org.apache:*:PATCH");

        assertEquals(java.util.List.of("org.springframework.boot:*:PATCH", "org.asm:asm:MAJOR"),
                result.customUpdateLevels());
        assertEquals(java.util.List.of("org.apache:*:PATCH"), result.cveOverrideCustomUpdateLevels());
    }

    @Test
    void parsesManagedExternalProjectsFromCliAndConfig() throws Exception {
        CliConfiguration cli = new CliConfigurationParser().parse("scan", "--repository", ".",
                "--report-source", "file", "--report-input", "report.json",
                "--managed-external-projects", "org.example:parent,org.example:*");
        assertEquals(List.of("org.example:parent", "org.example:*"), cli.managedExternalProjects());

        Path config = temp.resolve("managed-external.json");
        Files.writeString(config, "{\"managedExternalProjects\":[\"com.external:platform-*\"]}");
        CliConfiguration configured = new CliConfigurationParser().parse("scan", "--repository", ".",
                "--config", config.toString(), "--report-source", "file", "--report-input", "report.json");
        assertEquals(List.of("com.external:platform-*"), configured.managedExternalProjects());
    }

    @Test
    void parsesUpdateLevelPatternsFromCli() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--version-pattern",
                "org.example:library:.*-line-(\\d+)-.*",
                "--cve-override-version-pattern", "org.example:*:.*-line-(\\d+)-.*");

        assertEquals(java.util.List.of("org.example:library:.*-line-(\\d+)-.*"),
                result.updateLevelPatterns());
        assertEquals(java.util.List.of("org.example:*:.*-line-(\\d+)-.*"),
                result.cveOverrideUpdateLevelPatterns());
    }

    @Test
    void parsesRejectPatternsFromCliAndCamelCaseConfig() throws Exception {
        CliConfiguration cli = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--reject-pattern", "*:*:(?i)(alpha|beta|snapshot)",
                "--cve-override-reject-pattern", "org.example:*:(?i)rc");
        assertEquals(List.of("*:*:(?i)(alpha|beta|snapshot)"), cli.rejectPatterns());
        assertEquals(List.of("org.example:*:(?i)rc"), cli.cveOverrideRejectPatterns());

        Path config = temp.resolve("reject-patterns.json");
        Files.writeString(config, "{\"rejectPatterns\":[\"org.example:*:(?i)snapshot\"],"
                + "\"cveOverrideRejectPatterns\":[\"org.example:*:(?i)rc\"]}");
        CliConfiguration configured = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--config", config.toString());
        assertEquals(List.of("org.example:*:(?i)snapshot"), configured.rejectPatterns());
        assertEquals(List.of("org.example:*:(?i)rc"), configured.cveOverrideRejectPatterns());
    }

    @Test
    void rejectsMalformedUpdateLevelPattern() {
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                        "--report-input", "report.json", "--version-pattern", "org.example:library:["));
        assertEquals("INVALID_VALUE", exception.code());
    }

    @Test
    void parsesCustomUpdateLevelsAsArraysFromConfig() throws Exception {
        Path config = temp.resolve("custom-levels.json");
        Files.writeString(config, "{\"customUpdateLevels\":[\"org.springframework.boot:*:PATCH\"],"
                + "\"cveOverrideCustomUpdateLevels\":[\"org.apache:*:MAJOR\"]}");

        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                "--report-input", "report.json", "--config", config.toString());

        assertEquals(java.util.List.of("org.springframework.boot:*:PATCH"), result.customUpdateLevels());
        assertEquals(java.util.List.of("org.apache:*:MAJOR"), result.cveOverrideCustomUpdateLevels());
    }

    @Test
    void rejectsMalformedCustomUpdateLevel() {
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                        "--report-input", "report.json", "--custom-update-level", "org.example:library"));
        assertEquals("INVALID_VALUE", exception.code());
    }

    @Test
    void rejectsMalformedSkipLibraryDescriptor() {
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("apply", "--plan", "plan.json", "--repository", "checkout", "--skip-libraries", "org:a:b:c"));
        assertEquals("INVALID_VALUE", exception.code());
    }

    @Test
    void rejectsRemovedSkipOptionWithoutCompatibilityFallback() {
        CliConfigException exception = assertThrows(CliConfigException.class,
                () -> parser.parse("apply", "--plan", "plan.json", "--repository", "checkout", "--skip", "org.example:*"));
        assertEquals("UNKNOWN_ARGUMENT", exception.code());
    }

    @Test
    void readsDisabledStrategiesFromWorkspaceSnapshot() throws Exception {
        Path root = temp.resolve("workspaces");
        Path workspace = root.resolve("ws-1");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("config.json"), "{\"repository\":\"checkout\","
                + "\"reportAvailable\":true,\"apply\":true,"
                + "\"disabledStrategies\":[\"CVE_OVERRIDE\"]}");

        CliConfiguration result = parser.parse("scan", "--continue", "ws-1", "--workspace-root", root.toString());

        assertEquals(java.util.List.of("CVE_OVERRIDE"), result.disabledStrategies());
    }

    @Test
    void continuesUpgradeWorkspaceWithoutRequiringReport() throws Exception {
        Path root = temp.resolve("workspaces-upgrade");
        Path workspace = root.resolve("ws-upgrade");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("config.json"), "{\"repository\":\"checkout\","
                + "\"workspaceRoot\":\"" + root.toString().replace("\\", "\\\\") + "\","
                + "\"pomsRoot\":\"poms\",\"projects\":[\"*\"],\"updateLevel\":\"MINOR\","
                + "\"reportAvailable\":false,\"updateAll\":true}");

        CliConfiguration result = parser.parse("scan", "--continue", "ws-upgrade", "--workspace-root", root.toString());

        assertEquals(CliCommand.SCAN, result.command());
        assertEquals(ScanMode.CONTINUE, result.scanMode());
        assertTrue(result.updateAll());
        assertEquals(null, result.reportSource());
    }

    @Test
    void scanUpdateAllDoesNotRequireReport() {
        CliConfiguration result = parser.parse("scan", "--repository", "checkout", "--update-all");

        assertTrue(result.updateAll());
        assertEquals(null, result.reportSource());
    }

    @Test
    void doesNotExposeInternalUpgradeAllFlagAsCliOption() {
        for (String option : java.util.List.of("--updateAll", "--upgradeAll", "--upgrade-all")) {
            CliConfigException exception = assertThrows(CliConfigException.class,
                    () -> parser.parse("scan", "--repository", "checkout", "--report-source", "file",
                            "--report-input", "report.json", option));
            assertEquals("UNKNOWN_ARGUMENT", exception.code());
        }
    }

    @Test
    void treatsNullProxyPortInConfigAsUnset() throws Exception {
        Path config = temp.resolve("null-proxy.json");
        Files.writeString(config, "{\"proxyHost\":null,\"proxyPort\":null}");

        CliConfiguration result = parser.parse("override-review", "--repository", "checkout",
                "--config", config.toString());

        assertEquals(null, result.proxyHost());
        assertEquals(null, result.proxyPort());
    }

    @Test
    void falsePushInWorkspaceConfigDoesNotActivatePush() throws Exception {
        Path root = temp.resolve("workspaces");
        Path workspace = root.resolve("ws-push");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("config.json"), "{\"repository\":\"checkout\","
                + "\"report-source\":\"file\",\"report-input\":\"report.json\","
                + "\"overrideReview\":true,\"push\":false}");

        CliConfiguration result = parser.parse("scan", "--continue", "ws-push", "--workspace-root", root.toString());

        assertEquals(null, result.pushBranch());
    }

    @Test
    void readsExtendedConfigurationSnapshotFromWorkspace() throws Exception {
        Path root = temp.resolve("workspaces-complete");
        Path workspace = root.resolve("complete");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("config.json"), """
                {
                  "repository": "checkout",
                  "workspaceRoot": "workspaces",
                  "pomsRoot": "poms",
                  "projects": ["com.example:service"],
                  "reportAvailable": true,
                  "commit": true,
                  "reportSource": "file",
                  "reportInput": "stored-report.json",
                  "reportOutput": "canonical.json",
                  "ambiguousStrategy": "ALL",
                  "versionInfoTtl": "R2d,S20m",
                  "threads": 5,
                  "resultMode": "UPGRADE",
                  "nvdApiServerId": "nvd-private",
                  "ossIndexServerId": "oss-private",
                  "dependencyCheckVersion": "12.1.9",
                  "reportFormat": "json",
                  "pushBranch": "security-fixes"
                }
                """);

        CliConfiguration result = parser.parse("scan", "--continue", "complete",
                "--workspace-root", root.toString());

        assertEquals("ALL", result.ambiguousStrategy());
        assertEquals("R2d,S20m", result.versionInfoTtl());
        assertEquals(5, result.threads());
        assertEquals(CliResultMode.UPGRADE, result.resultMode());
        assertEquals("stored-report.json", result.reportInput());
        assertEquals("canonical.json", result.reportOutput());
        assertEquals("security-fixes", result.pushBranch());
        assertEquals("nvd-private", result.nvdApiServerId());
        assertEquals("oss-private", result.ossIndexServerId());
    }

    @Test
    void readsCommitMessagePatternFromCliAndCamelCaseConfig() throws Exception {
        Path config = temp.resolve("commit-pattern.json");
        Files.writeString(config, "{\"commitMessagePattern\":\"from-config ${plan.id}\"}");

        CliConfiguration configured = parser.parse("apply", "--plan", "plan.json", "--config", config.toString());
        assertEquals("from-config ${plan.id}", configured.commitMessagePattern());

        CliConfiguration cli = parser.parse("apply", "--plan", "plan.json", "--config", config.toString(),
                "--commit-message-pattern", "from-cli ${current.branch}");
        assertEquals("from-cli ${current.branch}", cli.commitMessagePattern());
    }

    @Test
    void rejectsUnknownCommitMessageToken() {
        CliConfigException exception = org.junit.jupiter.api.Assertions.assertThrows(CliConfigException.class,
                () -> parser.parse("apply", "--plan", "plan.json", "--commit-message-pattern", "${unknown}"));
        assertEquals("commit-message-pattern", exception.parameter());
    }

    @Test
    void defaultsVersionMatchToExactAndParsesIgnore() {
        assertEquals(pl.sca.fix.core.report.VersionMatch.EXACT,
                parser.parse("scan", "--repository", ".", "--override-review").versionMatch());
        assertEquals(pl.sca.fix.core.report.VersionMatch.IGNORE,
                parser.parse("scan", "--repository", ".", "--override-review", "--version-match", "IGNORE").versionMatch());
    }

    @Test
    void parsesVersionMatchFromCamelCaseConfiguration() throws Exception {
        Path config = temp.resolve("version-match.json");
        Files.writeString(config, "{\"versionMatch\":\"IGNORE\"}");

        assertEquals(pl.sca.fix.core.report.VersionMatch.IGNORE,
                parser.parse("scan", "--repository", ".", "--override-review", "--config", config.toString()).versionMatch());
    }

    @Test
    void rejectsUnsupportedVersionMatch() {
        CliConfigException exception = org.junit.jupiter.api.Assertions.assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", ".", "--version-match", "RELAXED"));
        assertEquals("version-match", exception.parameter());
    }

    @Test
    void defaultsValidateChangeToNeverAndParsesAlwaysAndNever() {
        assertEquals(pl.sca.fix.core.plan.ValidateChange.NEVER,
                parser.parse("scan", "--repository", ".", "--override-review").validateChange());
        assertEquals(pl.sca.fix.core.plan.ValidateChange.ALWAYS,
                parser.parse("scan", "--repository", ".", "--override-review",
                        "--validate-change", "always").validateChange());
        assertEquals(pl.sca.fix.core.plan.ValidateChange.NEVER,
                parser.parse("scan", "--repository", ".", "--override-review",
                        "--validate-change", "never").validateChange());
    }

    @Test
    void parsesValidateChangeFromCamelCaseConfiguration() throws Exception {
        Path config = temp.resolve("validate-change.json");
        Files.writeString(config, "{\"validateChange\":\"NEVER\"}");

        assertEquals(pl.sca.fix.core.plan.ValidateChange.NEVER,
                parser.parse("scan", "--repository", ".", "--override-review",
                        "--config", config.toString()).validateChange());
    }

    @Test
    void rejectsUnsupportedValidateChange() {
        CliConfigException exception = org.junit.jupiter.api.Assertions.assertThrows(CliConfigException.class,
                () -> parser.parse("scan", "--repository", ".", "--validate-change", "SOMETIMES"));
        assertEquals("validate-change", exception.parameter());
    }
}
