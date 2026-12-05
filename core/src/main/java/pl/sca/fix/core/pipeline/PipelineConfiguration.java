package pl.sca.fix.core.pipeline;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import pl.sca.fix.core.plan.ParentPropertyOverrideStrategy;
import pl.sca.fix.core.plan.CustomUpdateLevelRules;
import pl.sca.fix.core.plan.UpdateLevelPatternRules;
import pl.sca.fix.core.plan.ManagedExternalProjectRules;
import pl.sca.fix.core.report.UpdateLevel;

/** Effective, non-secret configuration persisted with a workspace. */
public record PipelineConfiguration(
        int schemaVersion,
        String repository,
        String workspaceRoot,
        String pomsRoot,
        List<String> projects,
        UpdateLevel updateLevel,
        boolean overrideReview,
        boolean reportAvailable,
        boolean apply,
        boolean commit,
        boolean push,
        boolean ignoreLocalChanges,
        String proxyHost,
        Integer proxyPort,
        String proxyUsername,
        String proxyPassword,
        List<String> disabledStrategies,
        List<String> skipLibraries,
        UpdateLevel cveOverrideUpdateLevel,
        ParentPropertyOverrideStrategy parentPropertyOverrideStrategy,
        boolean upgradeAll,
        List<String> customUpdateLevels,
        List<String> cveOverrideCustomUpdateLevels,
        List<String> updateLevelPatterns,
        List<String> cveOverrideUpdateLevelPatterns,
        List<String> managedExternalProjects,
        String reportSource,
        String reportInput,
        String reportOutput,
        String plan,
        String ambiguousStrategy,
        String versionInfoTtl,
        boolean verbose,
        int threads,
        String resultMode,
        String nvdApiKey,
        String nvdApiServerId,
        String ossIndexServerId,
        String dependencyCheckVersion,
        String reportFormat,
        String pushBranch,
        BuildPlatform platform) {

    @JsonCreator
    public PipelineConfiguration(@JsonProperty("schemaVersion") int schemaVersion,
                                 @JsonProperty("repository") String repository,
                                 @JsonProperty("workspaceRoot") String workspaceRoot,
                                 @JsonProperty("pomsRoot") String pomsRoot,
                                 @JsonProperty("projects") List<String> projects,
                                 @JsonProperty("updateLevel") UpdateLevel updateLevel,
                                 @JsonProperty("overrideReview") boolean overrideReview,
                                 @JsonProperty("reportAvailable") boolean reportAvailable,
                                 @JsonProperty("apply") boolean apply,
                                 @JsonProperty("commit") boolean commit,
                                 @JsonProperty("push") boolean push,
                                 @JsonProperty("ignoreLocalChanges") boolean ignoreLocalChanges,
                                 @JsonProperty("proxyHost") String proxyHost,
                                 @JsonProperty("proxyPort") Integer proxyPort,
                                 @JsonProperty("proxyUsername") String proxyUsername,
                                 @JsonProperty("proxyPassword") String proxyPassword,
                                 @JsonProperty("disabledStrategies") List<String> disabledStrategies,
                                 @JsonProperty("skipLibraries") List<String> skipLibraries,
                                 @JsonProperty("cveOverrideUpdateLevel") UpdateLevel cveOverrideUpdateLevel,
                                 @JsonProperty("parentPropertyOverrideStrategy") ParentPropertyOverrideStrategy parentPropertyOverrideStrategy,
                                 @JsonProperty("upgradeAll") boolean upgradeAll,
                                 @JsonProperty("customUpdateLevels") List<String> customUpdateLevels,
                                 @JsonProperty("cveOverrideCustomUpdateLevels") List<String> cveOverrideCustomUpdateLevels,
                                 @JsonProperty("updateLevelPatterns") List<String> updateLevelPatterns,
                                 @JsonProperty("cveOverrideUpdateLevelPatterns") List<String> cveOverrideUpdateLevelPatterns,
                                 @JsonProperty("managedExternalProjects") List<String> managedExternalProjects,
                                 @JsonProperty("reportSource") String reportSource,
                                 @JsonProperty("reportInput") String reportInput,
                                 @JsonProperty("reportOutput") String reportOutput,
                                 @JsonProperty("plan") String plan,
                                 @JsonProperty("ambiguousStrategy") String ambiguousStrategy,
                                 @JsonProperty("versionInfoTtl") String versionInfoTtl,
                                 @JsonProperty("verbose") boolean verbose,
                                 @JsonProperty("threads") int threads,
                                 @JsonProperty("resultMode") String resultMode,
                                 @JsonProperty("nvdApiKey") String nvdApiKey,
                                 @JsonProperty("nvdApiServerId") String nvdApiServerId,
                                 @JsonProperty("ossIndexServerId") String ossIndexServerId,
                                 @JsonProperty("dependencyCheckVersion") String dependencyCheckVersion,
                                 @JsonProperty("reportFormat") String reportFormat,
                                 @JsonProperty("pushBranch") String pushBranch,
                                 @JsonProperty("platform") BuildPlatform platform) {
        if (schemaVersion != 1) throw new IllegalArgumentException("Unsupported configuration schemaVersion: " + schemaVersion);
        this.schemaVersion = schemaVersion;
        this.repository = required(repository, "repository");
        this.workspaceRoot = required(workspaceRoot, "workspaceRoot");
        this.pomsRoot = required(pomsRoot, "pomsRoot");
        this.projects = List.copyOf(projects == null ? List.of() : projects);
        this.updateLevel = updateLevel == null ? UpdateLevel.MINOR : updateLevel;
        this.overrideReview = overrideReview;
        this.reportAvailable = reportAvailable;
        this.apply = apply;
        this.commit = commit;
        this.push = push;
        this.ignoreLocalChanges = ignoreLocalChanges;
        this.proxyHost = proxyHost;
        this.proxyPort = proxyPort;
        this.proxyUsername = proxyUsername;
        this.proxyPassword = proxyPassword;
        this.disabledStrategies = List.copyOf(disabledStrategies == null ? List.of() : disabledStrategies);
        this.skipLibraries = List.copyOf(skipLibraries == null ? List.of() : skipLibraries);
        this.cveOverrideUpdateLevel = cveOverrideUpdateLevel == null ? UpdateLevel.PATCH : cveOverrideUpdateLevel;
        this.customUpdateLevels = CustomUpdateLevelRules.parse(customUpdateLevels).descriptors();
        this.cveOverrideCustomUpdateLevels = CustomUpdateLevelRules.parse(cveOverrideCustomUpdateLevels).descriptors();
        this.updateLevelPatterns = UpdateLevelPatternRules.parse(updateLevelPatterns).descriptors();
        this.cveOverrideUpdateLevelPatterns = UpdateLevelPatternRules.parse(cveOverrideUpdateLevelPatterns).descriptors();
        this.managedExternalProjects = ManagedExternalProjectRules.parse(managedExternalProjects).descriptors();
        this.reportSource = reportSource;
        this.reportInput = reportInput;
        this.reportOutput = reportOutput;
        this.plan = plan;
        this.ambiguousStrategy = ambiguousStrategy == null || ambiguousStrategy.isBlank() ? "COMMON_SOURCE" : ambiguousStrategy.trim();
        this.versionInfoTtl = versionInfoTtl == null || versionInfoTtl.isBlank() ? "R1d,S10m" : versionInfoTtl.trim();
        this.verbose = verbose;
        this.threads = threads < 1 ? 1 : threads;
        this.resultMode = resultMode == null || resultMode.isBlank() ? "SUCCESS" : resultMode.trim();
        this.nvdApiKey = nvdApiKey;
        this.nvdApiServerId = nvdApiServerId == null || nvdApiServerId.isBlank() ? "nvd" : nvdApiServerId.trim();
        this.ossIndexServerId = ossIndexServerId == null || ossIndexServerId.isBlank() ? "ossindex" : ossIndexServerId.trim();
        this.dependencyCheckVersion = dependencyCheckVersion == null || dependencyCheckVersion.isBlank()
                ? "12.1.9" : dependencyCheckVersion.trim();
        this.reportFormat = reportFormat == null || reportFormat.isBlank() ? "json" : reportFormat.trim();
        this.pushBranch = pushBranch;
        this.platform = platform == null ? BuildPlatform.MAVEN : platform;
        this.parentPropertyOverrideStrategy = parentPropertyOverrideStrategy == null
                ? ParentPropertyOverrideStrategy.PROJECT : parentPropertyOverrideStrategy;
        this.upgradeAll = upgradeAll;
    }

    public PipelineConfiguration(int schemaVersion, String repository, String workspaceRoot, String pomsRoot,
                                 List<String> projects, UpdateLevel updateLevel, boolean overrideReview,
                                 boolean reportAvailable, boolean apply, boolean commit, boolean push,
                                 boolean ignoreLocalChanges) {
        this(schemaVersion, repository, workspaceRoot, pomsRoot, projects, updateLevel, overrideReview,
                reportAvailable, apply, commit, push, ignoreLocalChanges, null, null, null, null,
                List.of(), List.of(), UpdateLevel.PATCH, ParentPropertyOverrideStrategy.PROJECT, false,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, null, null, "COMMON_SOURCE", "R1d,S10m", false, 1, "SUCCESS",
                null, "nvd", "ossindex", "12.1.9", "json", null, BuildPlatform.MAVEN);
    }

    public static PipelineConfiguration from(PipelineRequest request) {
        return new PipelineConfiguration(1, request.repository().toString(), request.workspaceRoot().toString(),
                request.pomsRoot().toString(), request.projects(), request.updateLevel(), request.overrideReview(),
                request.reportAvailable(), request.apply(), request.commit(), request.push(), request.ignoreLocalChanges(),
                request.proxyHost(), request.proxyPort(), request.proxyUsername(), request.proxyPassword(),
                request.disabledStrategies(), request.skipLibraries(), request.cveOverrideUpdateLevel(),
                request.parentPropertyOverrideStrategy(), request.upgradeAll(), request.customUpdateLevels(),
                request.cveOverrideCustomUpdateLevels(), request.updateLevelPatterns(),
                request.cveOverrideUpdateLevelPatterns(), request.managedExternalProjects(),
                request.reportSource(), request.reportInput(), request.reportOutput(), request.plan(),
                request.ambiguousStrategy(), request.versionInfoTtl(), request.verbose(), request.threads(),
                request.resultMode(), request.nvdApiKey(), request.nvdApiServerId(), request.ossIndexServerId(),
                request.dependencyCheckVersion(), request.reportFormat(), request.pushBranch(), request.platform());
    }

    public PipelineRequest toRequest(String workspaceId, PipelineMode mode) {
        return new PipelineRequest(workspaceId, Path.of(repository), Path.of(workspaceRoot), Path.of(pomsRoot),
                projects, updateLevel, mode, overrideReview, reportAvailable, apply, commit, push, ignoreLocalChanges,
                proxyHost, proxyPort, proxyUsername, proxyPassword, disabledStrategies, skipLibraries,
                cveOverrideUpdateLevel, parentPropertyOverrideStrategy, upgradeAll, customUpdateLevels,
                cveOverrideCustomUpdateLevels, updateLevelPatterns, cveOverrideUpdateLevelPatterns,
                managedExternalProjects, reportSource, reportInput, reportOutput, plan, ambiguousStrategy,
                versionInfoTtl, verbose, threads, resultMode, nvdApiKey, nvdApiServerId, ossIndexServerId,
                dependencyCheckVersion, reportFormat, pushBranch, platform);
    }

    private static String required(String value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
        return value;
    }
}
