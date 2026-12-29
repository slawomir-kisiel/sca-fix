package pl.sca.fix.cli;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.pipeline.PipelineMode;
import pl.sca.fix.core.pipeline.PipelineRequest;
import pl.sca.fix.core.pipeline.ScaFixPipeline;
import pl.sca.fix.core.plan.PlanDocument;
import pl.sca.fix.core.plan.PlanDocumentJsonCodec;
import pl.sca.fix.core.plan.PlanItem;
import pl.sca.fix.core.workspace.WorkspaceState;

/** CLI orchestration facade. It maps parser output to the backend-independent core pipeline. */
public final class CliPipelineRunner {
    private static final Logger LOG = LoggerFactory.getLogger(CliPipelineRunner.class);
    private final ScaFixPipeline pipeline;
    private final Consumer<String> output;

    public CliPipelineRunner(ScaFixPipeline pipeline) {
        this(pipeline, System.out::println);
    }

    public CliPipelineRunner(ScaFixPipeline pipeline, Consumer<String> output) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline must not be null");
        this.output = Objects.requireNonNull(output, "output must not be null");
    }

    public CliRunResult run(CliConfiguration configuration) {
        Objects.requireNonNull(configuration, "configuration must not be null");
        long startedAt = System.nanoTime();
        if (configuration.repository() == null || configuration.repository().isBlank()) {
            throw new CliConfigException("REPOSITORY_REQUIRED", "repository",
                    "A repository is required to execute the pipeline");
        }
        PipelineMode mode = switch (configuration.scanMode()) {
            case NEW -> PipelineMode.NEW;
            case CONTINUE -> PipelineMode.CONTINUE;
            case RESTART -> PipelineMode.RESTART;
        };
        boolean standaloneOverrideReview = configuration.command() == CliCommand.OVERRIDE_REVIEW;
        boolean standaloneApply = configuration.command() == CliCommand.APPLY;
        boolean apply = standaloneApply || configuration.apply();
        // A standalone apply consumes an existing plan. Scan-only settings
        // persisted in workspace/config.json must not re-enable analysis.
        boolean updateAll = !standaloneApply && configuration.updateAll();
        boolean reportAvailable = !standaloneApply && configuration.reportSource() != null;
        PipelineRequest request = new PipelineRequest(configuration.workspaceId(),
                Path.of(configuration.repository()), configuration.workspaceRoot(), configuration.pomsRoot(),
                configuration.projects(), configuration.updateLevel(), mode,
                !standaloneApply && (configuration.overrideReview() || standaloneOverrideReview), reportAvailable, apply,
                configuration.commit(), configuration.pushMode() != null, configuration.ignoreLocalChanges(),
                configuration.proxyHost(), configuration.proxyPort(), configuration.proxyUsername(), configuration.proxyPassword(),
                configuration.disabledStrategies(), configuration.skipLibraries(), configuration.cveOverrideUpdateLevel(),
                configuration.parentPropertyOverrideStrategy(), updateAll, configuration.customUpdateLevels(),
                configuration.cveOverrideCustomUpdateLevels(), configuration.updateLevelPatterns(),
                configuration.cveOverrideUpdateLevelPatterns(), configuration.managedExternalProjects(),
                configuration.reportSource(), configuration.reportInput(), configuration.reportOutput(), configuration.plan(),
                configuration.ambiguousStrategy(), configuration.versionInfoTtl(), configuration.verbose(), configuration.threads(),
                configuration.resultMode().name(), configuration.nvdApiKey(), configuration.nvdApiServerId(),
                configuration.ossIndexServerId(), configuration.dependencyCheckVersion(), configuration.reportFormat(),
                configuration.pushBranch(), configuration.platform(), configuration.rejectPatterns(),
                configuration.cveOverrideRejectPatterns(), configuration.branch(), configuration.pushMode(),
                configuration.commitMessagePattern(), configuration.validateChange(), configuration.skipProjects(),
                configuration.folders(), configuration.skipFolders());

        LOG.info("Resolved CLI configuration {}", resolvedConfiguration(configuration));
        LOG.info("Starting CLI pipeline command={} mode={} workspaceId={}", configuration.command(), mode,
                configuration.workspaceId());
        output.accept("Starting " + configuration.command().name().toLowerCase() + " pipeline");
        WorkspaceState state = pipeline.run(request, progress ->
                output.accept(PlanTableRenderer.renderStageHeader(progress)));
        Path planPath = configuration.plan() == null
                ? configuration.workspaceRoot().resolve(state.workspaceId()).resolve("plan.json")
                : Path.of(configuration.plan());
        int resultCode = new CliResultCodeResolver().resolve(configuration.resultMode(), state,
                planPath, configuration.verbose());
        CliPipelineSummary summary = CliPipelineSummary.from(state, configuration.resultMode(), resultCode);
        output.accept(render(summary));
        renderPlan(configuration, summary.workspaceId());
        String warnings = new PlanTableRenderer().renderWarnings(state.warnings());
        if (!warnings.isBlank()) output.accept(warnings);
        String errors = new PlanTableRenderer().renderErrors(state.errors());
        if (!errors.isBlank()) output.accept(errors);
        output.accept("Completed in: " + formatDuration(System.nanoTime() - startedAt));
        LOG.info("Finished CLI pipeline workspaceId={} status={} resultMode={} exitCode={}", summary.workspaceId(),
                summary.status(), summary.resultMode(), summary.exitCode());
        return new CliRunResult(state, summary);
    }

    private void renderPlan(CliConfiguration configuration, String workspaceId) {
        Path plan = configuration.plan() == null
                ? configuration.workspaceRoot().resolve(workspaceId).resolve("plan.json")
                : Path.of(configuration.plan());
        if (!Files.isRegularFile(plan)) return;
        try {
            PlanDocument document = new PlanDocumentJsonCodec().read(Files.readAllBytes(plan));
            List<PlanTableRenderer.PlanRow> rows = document.items().stream().map(this::row).toList();
            if (!rows.isEmpty()) output.accept(new PlanTableRenderer().render(rows));
        } catch (RuntimeException | java.io.IOException exception) {
            LOG.warn("Unable to render plan summary path={} message={}", plan, exception.getMessage());
            if (configuration.verbose()) exception.printStackTrace(System.err);
        }
    }

    private PlanTableRenderer.PlanRow row(PlanItem item) {
        // The table presents the dependency/root affected by the plan item.
        // vulnerableArtifact is retained for correlation and skip rules.
        String dependency = isPropertyStrategy(item.strategy())
                && item.details().get("propertyName") != null
                && !item.details().get("propertyName").isBlank()
                ? item.details().get("propertyName")
                : item.artifact().groupId() + ":" + item.artifact().artifactId();
        return new PlanTableRenderer.PlanRow(dependency,
                item.currentVersion(), item.targetVersion(), item.project().artifactId(), item.strategy(), item.status());
    }

    /** Uses the property name for strategies whose physical change is a property override. */
    private static boolean isPropertyStrategy(String strategy) {
        return "PROPERTY".equalsIgnoreCase(strategy)
                || "PARENT_PROPERTY_OVERRIDE".equalsIgnoreCase(strategy);
    }

    private static String render(CliPipelineSummary summary) {
        return "Workspace " + summary.workspaceId() + " | status=" + summary.status()
                + " | resultMode=" + summary.resultMode() + " | exitCode=" + summary.exitCode()
                + " | stage=" + summary.stage() + " | completed=" + summary.completedStages()
                + " | failed=" + summary.failedStages() + " | warnings=" + summary.warningCount()
                + " | errors=" + summary.errorCount();
    }

    private static Map<String, Object> resolvedConfiguration(CliConfiguration configuration) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("command", configuration.command());
        values.put("platform", configuration.platform());
        values.put("scanMode", configuration.scanMode());
        values.put("workspaceId", configuration.workspaceId());
        values.put("repository", configuration.repository());
        values.put("projects", configuration.projects());
        values.put("skipProjects", configuration.skipProjects());
        values.put("folders", configuration.folders());
        values.put("skipFolders", configuration.skipFolders());
        values.put("reportSource", configuration.reportSource());
        values.put("reportInput", configuration.reportInput());
        values.put("reportOutput", configuration.reportOutput());
        values.put("plan", configuration.plan());
        values.put("updateLevel", configuration.updateLevel());
        values.put("ambiguousStrategy", configuration.ambiguousStrategy());
        values.put("versionMatch", configuration.versionMatch());
        values.put("validateChange", configuration.validateChange());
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
        values.put("repair", configuration.repair());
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

    static String formatDuration(long elapsedNanos) {
        long seconds = Math.max(0, elapsedNanos / 1_000_000_000L);
        long minutes = seconds / 60;
        long remainder = seconds % 60;
        if (minutes > 0) return minutes + " min " + remainder + " sec";
        return remainder + " sec";
    }

    public record CliRunResult(WorkspaceState state, CliPipelineSummary summary) { }
}
