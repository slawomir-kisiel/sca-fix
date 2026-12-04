package pl.sca.fix.maven;

import java.io.File;
import java.nio.file.Path;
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
    @Parameter(defaultValue = "${project.baseDir}", readonly = true, required = true)
    protected File projectBaseDir;
    @Parameter(property = "scaFix.repository") protected String repository;
    @Parameter(property = "scaFix.projects") protected String projects;
    @Parameter(property = "scaFix.properties") protected String properties;
    @Parameter(property = "scaFix.workspaceRoot", defaultValue = "${project.build.directory}/scafix/workspaces")
    protected File workspaceRoot;
    @Parameter(property = "scaFix.pomsRoot", defaultValue = "${project.build.directory}/scafix/poms")
    protected File pomsRoot;
    @Parameter(property = "scaFix.config") protected File configFile;
    @Parameter(property = "scaFix.workspace") protected String workspace;
    @Parameter(property = "scaFix.continue") protected String continueWorkspace;
    @Parameter(property = "scaFix.restart") protected String restartWorkspace;
    @Parameter(property = "scaFix.plan") protected File plan;
    @Parameter(property = "scaFix.reportSource") protected String reportSource;
    @Parameter(property = "scaFix.reportInput") protected File reportInput;
    @Parameter(property = "scaFix.reportOutput") protected File reportOutput;
    @Parameter(property = "scaFix.updateLevel", defaultValue = "MINOR") protected String updateLevel;
    @Parameter(property = "scaFix.cveOverrideUpdateLevel", defaultValue = "PATCH") protected String cveOverrideUpdateLevel;
    @Parameter(property = "scaFix.customUpdateLevels") protected String customUpdateLevels;
    @Parameter(property = "scaFix.cveOverrideCustomUpdateLevels") protected String cveOverrideCustomUpdateLevels;
    @Parameter(property = "scaFix.updateLevelPatterns") protected String updateLevelPatterns;
    @Parameter(property = "scaFix.cveOverrideUpdateLevelPatterns") protected String cveOverrideUpdateLevelPatterns;
    @Parameter(property = "scaFix.managedExternalProjects") protected String managedExternalProjects;
    @Parameter(property = "scaFix.ambiguousStrategy", defaultValue = "COMMON_SOURCE") protected String ambiguousStrategy;
    @Parameter(property = "scaFix.versionInfoTtl", defaultValue = "R1d,S10m") protected String versionInfoTtl;
    @Parameter(property = "scaFix.ignoreLocalChanges", defaultValue = "false") protected boolean ignoreLocalChanges;
    @Parameter(property = "scaFix.apply", defaultValue = "false") protected boolean apply;
    @Parameter(property = "scaFix.commit", defaultValue = "false") protected boolean commit;
    @Parameter(property = "scaFix.push") protected String pushBranch;
    @Parameter(property = "scaFix.overrideReview", defaultValue = "false") protected boolean overrideReview;
    @Parameter(property = "scaFix.verbose", defaultValue = "false") protected boolean verbose;
    @Parameter(property = "scaFix.disableStrategy") protected String disableStrategy;
    @Parameter(property = "scaFix.skip") protected String skip;
    @Parameter(property = "scaFix.proxyHost") protected String proxyHost;
    @Parameter(property = "scaFix.proxyPort") protected Integer proxyPort;
    @Parameter(property = "scaFix.proxyUsername") protected String proxyUsername;
    @Parameter(property = "scaFix.proxyPassword") protected String proxyPassword;
    @Parameter(property = "scaFix.nvdApiKey") protected String nvdApiKey;
    @Parameter(property = "scaFix.nvdApiServerId", defaultValue = "nvd") protected String nvdApiServerId;
    @Parameter(property = "scaFix.ossIndexServerId", defaultValue = "ossindex") protected String ossIndexServerId;
    @Parameter(property = "scaFix.dependencyCheckVersion", defaultValue = "12.1.9") protected String dependencyCheckVersion;
    @Parameter(property = "scaFix.reportFormat", defaultValue = "json") protected String reportFormat;
    @Parameter(property = "scaFix.parentPropertyOverrideStrategy", defaultValue = "PROJECT")
    protected String parentPropertyOverrideStrategy;
    @Parameter(property = "scaFix.threads", defaultValue = "1") protected int threads;
    @Parameter(property = "scaFix.mode", defaultValue = "normal") protected String resultMode;

    protected final void execute(String command) throws MojoExecutionException, MojoFailureException {
        MavenPluginMode policy;
        try {
            policy = new MavenPluginConfigurationValidator().validateMode(resultMode);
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
        add(args, "--repository", repository == null ? projectBaseDir : repository);
        add(args, "--properties", properties == null || properties.isBlank() ? projects : properties);
        add(args, "--workspace-root", workspaceRoot);
        add(args, "--poms-root", pomsRoot);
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
        add(args, "--update-level-pattern", updateLevelPatterns);
        add(args, "--cve-override-update-level-pattern", cveOverrideUpdateLevelPatterns);
        add(args, "--managed-external-projects", managedExternalProjects);
        add(args, "--ambiguous-strategy", ambiguousStrategy);
        add(args, "--version-info-ttl", versionInfoTtl);
        add(args, "--disable-strategy", disableStrategy);
        add(args, "--skip", skip);
        add(args, "--proxy-host", proxyHost);
        add(args, "--proxy-port", proxyPort);
        add(args, "--proxy-username", proxyUsername);
        add(args, "--proxy-password", proxyPassword);
        add(args, "--parent-property-override-strategy", parentPropertyOverrideStrategy);
        add(args, "--threads", threads > 0 ? Integer.toString(threads) : null);
        if (ignoreLocalChanges) args.add("--ignore-local-changes");
        if (commit) args.add("--commit");
        add(args, "--push", pushBranch);
        if (overrideReview && CliCommand.SCAN.name().equalsIgnoreCase(command)) args.add("--override-review");
        if (apply && !command.equalsIgnoreCase("apply")) args.add("--apply");
        if (verbose) args.add("--verbose");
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
        values.put("upgradeAll", configuration.upgradeAll());
        values.put("customUpdateLevels", configuration.customUpdateLevels());
        values.put("cveOverrideCustomUpdateLevels", configuration.cveOverrideCustomUpdateLevels());
        values.put("updateLevelPatterns", configuration.updateLevelPatterns());
        values.put("cveOverrideUpdateLevelPatterns", configuration.cveOverrideUpdateLevelPatterns());
        values.put("managedExternalProjects", configuration.managedExternalProjects());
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
