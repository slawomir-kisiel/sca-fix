package pl.sca.fix.maven;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Parameter;
import pl.sca.fix.cli.CliCommand;
import pl.sca.fix.cli.CliConfiguration;
import pl.sca.fix.cli.CliConfigurationParser;
import pl.sca.fix.cli.CliPipelineFactory;
import pl.sca.fix.cli.CliPipelineRunner;
import pl.sca.fix.core.plan.PlanDocument;
import pl.sca.fix.core.plan.PlanDocumentJsonCodec;
import pl.sca.fix.core.workspace.WorkspaceState;

/** Common Maven-to-CLI configuration bridge and build-result policy. */
abstract class AbstractScaFixMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project.basedir}", readonly = true, required = true)
    protected File projectBaseDir;
    @Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
    protected File buildDirectory;
    @Parameter(property = "scaFix.repository") protected String repository;
    @Parameter(property = "scaFix.projects") protected String projects;
    @Parameter(property = "scaFix.skipProjects") protected String skipProjects;
    @Parameter(property = "scaFix.folders") protected String folders;
    @Parameter(property = "scaFix.skipFolders") protected String skipFolders;
    @Parameter(property = "scaFix.workspaceRoot")
    protected File workspaceRoot;
    @Parameter(property = "scaFix.pomsRoot")
    protected File pomsRoot;
    @Parameter(property = "scaFix.config") protected File configFile;
    @Parameter(property = "scaFix.workspace") protected String workspace;
    @Parameter(property = "scaFix.continue") protected String continueWorkspace;
    @Parameter(property = "scaFix.restart") protected String restartWorkspace;
    @Parameter(property = "scaFix.plan") protected File plan;
    @Parameter(property = "scaFix.reportSource") protected String reportSource;
    @Parameter(property = "scaFix.reportInput") protected File reportInput;
    @Parameter(property = "scaFix.reportOutput") protected File reportOutput;
    @Parameter(property = "scaFix.updateLevel") protected String updateLevel;
    @Parameter(property = "scaFix.cveOverrideUpdateLevel") protected String cveOverrideUpdateLevel;
    @Parameter(property = "scaFix.customUpdateLevels") protected String customUpdateLevels;
    @Parameter(property = "scaFix.cveOverrideCustomUpdateLevels") protected String cveOverrideCustomUpdateLevels;
    @Parameter(property = "scaFix.versionPatterns") protected String updateLevelPatterns;
    @Parameter(property = "scaFix.cveOverrideVersionPatterns") protected String cveOverrideUpdateLevelPatterns;
    @Parameter(property = "scaFix.rejectPatterns") protected String rejectPatterns;
    @Parameter(property = "scaFix.cveOverrideRejectPatterns") protected String cveOverrideRejectPatterns;
    @Parameter(property = "scaFix.managedExternalProjects") protected String managedExternalProjects;
    @Parameter(property = "scaFix.ambiguousStrategy") protected String ambiguousStrategy;
    @Parameter(property = "scaFix.versionInfoTtl") protected String versionInfoTtl;
    @Parameter(property = "scaFix.ignoreLocalChanges") protected Boolean ignoreLocalChanges;
    @Parameter(property = "scaFix.apply") protected Boolean apply;
    @Parameter(property = "scaFix.commit") protected Boolean commit;
    @Parameter(property = "scaFix.branch") protected String branch;
    @Parameter(property = "scaFix.push") protected String pushMode;
    @Parameter(property = "scaFix.commitMessagePattern") protected String commitMessagePattern;
    @Parameter(property = "scaFix.overrideReview") protected Boolean overrideReview;
    @Parameter(property = "scaFix.verbose") protected Boolean verbose;
    @Parameter(property = "scaFix.disableStrategy") protected String disableStrategy;
    @Parameter(property = "scaFix.skipLibraries") protected String skipLibraries;
    @Parameter(property = "scaFix.proxyHost") protected String proxyHost;
    @Parameter(property = "scaFix.proxyPort") protected Integer proxyPort;
    @Parameter(property = "scaFix.proxyUsername") protected String proxyUsername;
    @Parameter(property = "scaFix.proxyPassword") protected String proxyPassword;
    @Parameter(property = "scaFix.nvdApiKey") protected String nvdApiKey;
    @Parameter(property = "scaFix.nvdApiServerId") protected String nvdApiServerId;
    @Parameter(property = "scaFix.ossIndexServerId") protected String ossIndexServerId;
    @Parameter(property = "scaFix.dependencyCheckVersion") protected String dependencyCheckVersion;
    @Parameter(property = "scaFix.reportFormat") protected String reportFormat;
    @Parameter(property = "scaFix.parentPropertyOverrideStrategy")
    protected String parentPropertyOverrideStrategy;
    @Parameter(property = "scaFix.threads") protected Integer threads;
    @Parameter(property = "scaFix.mode") protected String resultMode;
    @Parameter(property = "scaFix.updateAll") protected Boolean updateAll;

    private final ObjectMapper configMapper = new ObjectMapper();

    protected final void execute(String command) throws MojoExecutionException, MojoFailureException {
        MavenPluginMode policy;
        try {
            policy = new MavenPluginConfigurationValidator().validateMode(
                    resultMode == null || resultMode.isBlank() ? "normal" : resultMode);
        } catch (IllegalArgumentException exception) {
            throw new MojoExecutionException("SCA_FIX_INVALID_MODE: " + exception.getMessage(), exception);
        }

        CliConfiguration configuration;
        try {
            configuration = new CliConfigurationParser().parse(arguments(command).toArray(String[]::new));
        } catch (RuntimeException exception) {
            throw new MojoExecutionException("SCA_FIX_INVALID_CONFIGURATION: " + safeMessage(exception), exception);
        }
        getLog().info("SCA-fix resolved parameters " + resolvedConfiguration(configuration));
        getLog().info("SCA-fix goal=" + command + " mode=" + policy.name().toLowerCase().replace('_', '-')
                + " repository=" + configuration.repository() + " projects=" + configuration.projects());
        try {
            MavenPluginConfiguration pluginConfiguration = new MavenPluginConfiguration(configuration, policy);
            CliPipelineRunner.CliRunResult result = CliPipelineFactory.create(pluginConfiguration.cli(), getLog()::info)
                    .run(configuration);
            handleResult(command, pluginConfiguration, result.state());
        } catch (MojoFailureException | MojoExecutionException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            if (policy == MavenPluginMode.QUIET) {
                getLog().error("SCA-fix quiet mode recorded an execution error: " + safeMessage(exception), exception);
                return;
            }
            throw new MojoExecutionException("SCA_FIX_EXECUTION_FAILED: " + safeMessage(exception), exception);
        }
    }

    private void handleResult(String command, MavenPluginConfiguration configuration,
                              WorkspaceState state) throws MojoFailureException, MojoExecutionException {
        MavenPluginMode policy = configuration.mode();
        MavenPluginResultEvaluator evaluator = new MavenPluginResultEvaluator();
        if (policy == MavenPluginMode.QUIET) {
            getLog().info("SCA-fix completed goal=" + command + " workspace=" + state.workspaceId()
                    + " status=" + state.status() + " warnings=" + state.warnings().size()
                    + " errors=" + state.errors().size());
            return;
        }
        if (state.status() == WorkspaceState.Status.FAILED || !state.errors().isEmpty()) {
            MavenPluginResultEvaluator.Outcome outcome = evaluator.evaluate(policy, state, 0);
            String message = state.errors().isEmpty() ? "Pipeline failed at " + state.currentStage()
                    : state.errors().get(0).reason() + ": " + state.errors().get(0).message();
            if (outcome == MavenPluginResultEvaluator.Outcome.EXECUTION_ERROR) {
                throw new MojoExecutionException("SCA_FIX_PIPELINE_FAILED: " + message);
            }
            throw new MojoFailureException("SCA_FIX_ERROR: " + message);
        }
        int planned = policy == MavenPluginMode.UP_TO_DATE ? countPlanned(configuration.cli(), state) : 0;
        getLog().info("SCA-fix completed goal=" + command + " workspace=" + state.workspaceId()
                + " status=" + state.status() + " warnings=" + state.warnings().size()
                + " errors=" + state.errors().size() + " planned=" + planned);
        if (evaluator.evaluate(policy, state, planned) == MavenPluginResultEvaluator.Outcome.NOT_UP_TO_DATE) {
            throw new MojoFailureException("SCA_FIX_NOT_UP_TO_DATE: " + planned
                    + " planned update(s) remain; apply them or update the project POMs");
        }
    }

    private int countPlanned(CliConfiguration configuration, WorkspaceState state) throws MojoExecutionException {
        Path planPath;
        if (configuration.command() != null && configuration.command().name().equals("APPLY"))
            planPath = configuration.workspaceRoot().resolve(state.workspaceId()).resolve("plan.json");
        else if (configuration.plan() != null) planPath = Path.of(configuration.plan());
        else if (state.artifacts().plan() != null) planPath = Path.of(state.artifacts().plan());
        else planPath = configuration.workspaceRoot().resolve(state.workspaceId()).resolve("plan.json");
        if (!java.nio.file.Files.isRegularFile(planPath)) {
            if (state.status() == WorkspaceState.Status.FAILED) return 0;
            throw new MojoExecutionException("SCA_FIX_PLAN_NOT_FOUND: " + planPath);
        }
        try {
            PlanDocument planDocument = new PlanDocumentJsonCodec().read(java.nio.file.Files.readAllBytes(planPath));
            return (int) planDocument.items().stream().filter(item -> "PLANNED".equalsIgnoreCase(item.status())).count();
        } catch (Exception exception) {
            throw new MojoExecutionException("SCA_FIX_PLAN_UNREADABLE: " + planPath, exception);
        }
    }

    final List<String> arguments(String command) {
        List<String> args = new ArrayList<>();
        args.add(command);
        add(args, "--config", configFile);
        if (repository != null) add(args, "--repository", repository);
        else if (!configured("repository")) add(args, "--repository", projectBaseDir);
        add(args, "--projects", projects);
        add(args, "--skip-projects", skipProjects);
        add(args, "--folders", folders);
        add(args, "--skip-folders", skipFolders);
        if (workspaceRoot != null) add(args, "--workspace-root", workspaceRoot);
        else if (!configured("workspace-root")) add(args, "--workspace-root", defaultWorkspaceRoot());
        if (pomsRoot != null) add(args, "--poms-root", pomsRoot);
        else if (!configured("poms-root")) add(args, "--poms-root", defaultPomsRoot());
        if (command.equalsIgnoreCase("scan")) {
            add(args, "--report-source", reportSource);
            add(args, "--report-input", reportInput);
            add(args, "--report-output", reportOutput);
            add(args, "--nvd-api-key", nonBlank(nvdApiKey) == null ? System.getenv("NVD_API_KEY") : nvdApiKey);
            add(args, "--nvd-api-server-id", nvdApiServerId);
            add(args, "--oss-index-server-id", ossIndexServerId);
            add(args, "--dependency-check-version", dependencyCheckVersion);
            add(args, "--report-format", reportFormat);
        }
        add(args, "--plan", plan);
        add(args, "--update-level", updateLevel);
        add(args, "--cve-override-update-level", cveOverrideUpdateLevel);
        add(args, "--custom-update-level", customUpdateLevels);
        add(args, "--cve-override-custom-update-level", cveOverrideCustomUpdateLevels);
        add(args, "--version-pattern", updateLevelPatterns);
        add(args, "--cve-override-version-pattern", cveOverrideUpdateLevelPatterns);
        add(args, "--reject-pattern", rejectPatterns);
        add(args, "--cve-override-reject-pattern", cveOverrideRejectPatterns);
        add(args, "--commit-message-pattern", commitMessagePattern);
        add(args, "--managed-external-projects", managedExternalProjects);
        add(args, "--ambiguous-strategy", ambiguousStrategy);
        add(args, "--version-info-ttl", versionInfoTtl);
        add(args, "--disable-strategy", disableStrategy);
        add(args, "--skip-libraries", skipLibraries);
        add(args, "--proxy-host", proxyHost);
        add(args, "--proxy-port", proxyPort);
        add(args, "--proxy-username", proxyUsername);
        add(args, "--proxy-password", proxyPassword);
        add(args, "--parent-property-override-strategy", parentPropertyOverrideStrategy);
        add(args, "--threads", threads != null ? Integer.toString(threads) : null);
        addBoolean(args, "--ignore-local-changes", ignoreLocalChanges);
        addBoolean(args, "--commit", commit);
        add(args, "--branch", branch);
        if (pushMode != null && !pushMode.isBlank()) add(args, "--push", pushMode);
        if (CliCommand.SCAN.name().equalsIgnoreCase(command))
            addBoolean(args, "--override-review", overrideReview);
        if (!command.equalsIgnoreCase("apply")) addBoolean(args, "--apply", apply);
        addBoolean(args, "--verbose", verbose);
        addBoolean(args, "--update-all", updateAll);
        if (continueWorkspace != null && !continueWorkspace.isBlank()) add(args, "--continue", continueWorkspace);
        if (restartWorkspace != null && !restartWorkspace.isBlank()) add(args, "--restart", restartWorkspace);
        if (command.equalsIgnoreCase("apply")) add(args, "--workspace", workspace);
        return args;
    }

    private static void add(List<String> args, String option, Object value) {
        if (value == null) return;
        String text = value instanceof File file ? file.getPath() : String.valueOf(value);
        if (text.isBlank()) return;
        args.add(option);
        args.add(text);
    }

    private static void addBoolean(List<String> args, String option, Boolean value) {
        if (value != null) args.add(option + "=" + value);
    }

    private File defaultWorkspaceRoot() {
        return new File(buildDirectory == null ? new File(projectBaseDir, "target") : buildDirectory,
                "scafix/workspaces");
    }

    private File defaultPomsRoot() {
        return new File(buildDirectory == null ? new File(projectBaseDir, "target") : buildDirectory,
                "scafix/poms");
    }

    /**
     * Checks whether a lower-priority configuration already supplies a key.
     * Maven-specific fallbacks must not be emitted as CLI arguments in that case.
     */
    private boolean configured(String key) {
        if (containsKey(configFile, key)) return true;
        String workspaceId = continueWorkspace != null ? continueWorkspace
                : restartWorkspace != null ? restartWorkspace : workspace;
        if (workspaceId == null || workspaceId.isBlank()) return false;
        File root = workspaceRoot == null ? defaultWorkspaceRoot() : workspaceRoot;
        return containsKey(root.toPath().resolve(workspaceId).resolve("config.json").toFile(), key);
    }

    private boolean containsKey(File file, String key) {
        if (file == null || !file.isFile()) return false;
        try {
            JsonNode root = configMapper.readTree(Files.readString(file.toPath()));
            if (root == null || !root.isObject()) return false;
            if (key == null) return true;
            return root.has(key) || root.has(camelCase(key));
        } catch (IOException ignored) {
            // The CLI parser remains responsible for reporting invalid config files.
            return false;
        }
    }

    private static String camelCase(String key) {
        StringBuilder result = new StringBuilder();
        boolean upper = false;
        for (char character : key.toCharArray()) {
            if (character == '-') { upper = true; continue; }
            result.append(upper ? Character.toUpperCase(character) : character);
            upper = false;
        }
        return result.toString();
    }

    private static String nonBlank(String value) { return value == null || value.isBlank() ? null : value; }

    private static Map<String, Object> resolvedConfiguration(CliConfiguration configuration) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("command", configuration.command());
        values.put("scanMode", configuration.scanMode());
        values.put("workspaceId", configuration.workspaceId());
        values.put("repository", configuration.repository());
        values.put("projects", configuration.projects());
        values.put("reportSource", configuration.reportSource());
        values.put("reportInput", configuration.reportInput());
        values.put("reportOutput", configuration.reportOutput());
        values.put("plan", configuration.plan());
        values.put("updateLevel", configuration.updateLevel());
        values.put("ambiguousStrategy", configuration.ambiguousStrategy());
        values.put("versionInfoTtl", configuration.versionInfoTtl());
        values.put("ignoreLocalChanges", configuration.ignoreLocalChanges());
        values.put("commit", configuration.commit());
        values.put("pushBranch", configuration.pushBranch());
        values.put("branch", configuration.branch());
        values.put("push", configuration.pushMode());
        values.put("overrideReview", configuration.overrideReview());
        values.put("configFile", configuration.configFile());
        values.put("workspaceRoot", configuration.workspaceRoot());
        values.put("pomsRoot", configuration.pomsRoot());
        values.put("verbose", configuration.verbose());
        values.put("proxyHost", configuration.proxyHost());
        values.put("proxyPort", configuration.proxyPort());
        values.put("proxyUsername", configuration.proxyUsername());
        values.put("proxyPassword", mask(configuration.proxyPassword()));
        values.put("apply", configuration.apply());
        values.put("disabledStrategies", configuration.disabledStrategies());
        values.put("skipLibraries", configuration.skipLibraries());
        values.put("cveOverrideUpdateLevel", configuration.cveOverrideUpdateLevel());
        values.put("nvdApiKey", mask(configuration.nvdApiKey()));
        values.put("nvdApiServerId", configuration.nvdApiServerId());
        values.put("ossIndexServerId", configuration.ossIndexServerId());
        values.put("dependencyCheckVersion", configuration.dependencyCheckVersion());
        values.put("reportFormat", configuration.reportFormat());
        values.put("parentPropertyOverrideStrategy", configuration.parentPropertyOverrideStrategy());
        values.put("threads", configuration.threads());
        values.put("resultMode", configuration.resultMode());
        values.put("updateAll", configuration.updateAll());
        values.put("customUpdateLevels", configuration.customUpdateLevels());
        values.put("cveOverrideCustomUpdateLevels", configuration.cveOverrideCustomUpdateLevels());
        values.put("versionPatterns", configuration.updateLevelPatterns());
        values.put("cveOverrideVersionPatterns", configuration.cveOverrideUpdateLevelPatterns());
        values.put("managedExternalProjects", configuration.managedExternalProjects());
        values.put("rejectPatterns", configuration.rejectPatterns());
        values.put("cveOverrideRejectPatterns", configuration.cveOverrideRejectPatterns());
        values.put("commitMessagePattern", configuration.commitMessagePattern());
        return values;
    }

    private static String mask(String value) {
        return value == null || value.isBlank() ? value : "***";
    }

    private static String safeMessage(Throwable exception) {
        return exception.getMessage() == null || exception.getMessage().isBlank()
                ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}
