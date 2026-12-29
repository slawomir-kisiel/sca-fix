package pl.sca.fix.core.pipeline;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import pl.sca.fix.core.plan.ParentPropertyOverrideStrategy;
import pl.sca.fix.core.plan.ValidateChange;
import pl.sca.fix.core.plan.CustomUpdateLevelRules;
import pl.sca.fix.core.plan.UpdateLevelPatternRules;
import pl.sca.fix.core.plan.ManagedExternalProjectRules;
import pl.sca.fix.core.plan.RejectPatternRules;
import pl.sca.fix.core.report.UpdateLevel;

public record PipelineRequest(String workspaceId, Path repository, Path workspaceRoot, Path pomsRoot,
                              List<String> projects, UpdateLevel updateLevel, PipelineMode mode,
                              boolean overrideReview, boolean reportAvailable, boolean apply,
                              boolean commit, boolean push, boolean ignoreLocalChanges,
                              String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                              List<String> disabledStrategies, List<String> skipLibraries,
                              UpdateLevel cveOverrideUpdateLevel,
                              ParentPropertyOverrideStrategy parentPropertyOverrideStrategy,
                              boolean updateAll,
                              List<String> customUpdateLevels,
                              List<String> cveOverrideCustomUpdateLevels,
                              List<String> updateLevelPatterns,
                              List<String> cveOverrideUpdateLevelPatterns,
                              List<String> managedExternalProjects,
                              String reportSource, String reportInput, String reportOutput, String plan,
                              String ambiguousStrategy, String versionInfoTtl, boolean verbose, int threads,
                              String resultMode, String nvdApiKey, String nvdApiServerId, String ossIndexServerId,
                              String dependencyCheckVersion, String reportFormat, String pushBranch,
                              BuildPlatform platform,
                              List<String> rejectPatterns, List<String> cveOverrideRejectPatterns,
                              String branch, String pushMode, String commitMessagePattern,
                              ValidateChange validateChange,
                              List<String> skipProjects, List<String> folders, List<String> skipFolders) {
    /** Compatibility overload for callers compiled before branch publication settings existed. */
    public PipelineRequest(String workspaceId, Path repository, Path workspaceRoot, Path pomsRoot,
                           List<String> projects, UpdateLevel updateLevel, PipelineMode mode,
                           boolean overrideReview, boolean reportAvailable, boolean apply,
                           boolean commit, boolean push, boolean ignoreLocalChanges,
                           String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                           List<String> disabledStrategies, List<String> skipLibraries,
                           UpdateLevel cveOverrideUpdateLevel,
                           ParentPropertyOverrideStrategy parentPropertyOverrideStrategy,
                           boolean updateAll, List<String> customUpdateLevels,
                           List<String> cveOverrideCustomUpdateLevels, List<String> updateLevelPatterns,
                           List<String> cveOverrideUpdateLevelPatterns, List<String> managedExternalProjects,
                           String reportSource, String reportInput, String reportOutput, String plan,
                           String ambiguousStrategy, String versionInfoTtl, boolean verbose, int threads,
                           String resultMode, String nvdApiKey, String nvdApiServerId, String ossIndexServerId,
                           String dependencyCheckVersion, String reportFormat, String pushBranch,
                           BuildPlatform platform, List<String> rejectPatterns,
                           List<String> cveOverrideRejectPatterns) {
        this(workspaceId, repository, workspaceRoot, pomsRoot, projects, updateLevel, mode, overrideReview,
                reportAvailable, apply, commit, push, ignoreLocalChanges, proxyHost, proxyPort, proxyUsername,
                proxyPassword, disabledStrategies, skipLibraries, cveOverrideUpdateLevel,
                parentPropertyOverrideStrategy, updateAll, customUpdateLevels, cveOverrideCustomUpdateLevels,
                updateLevelPatterns, cveOverrideUpdateLevelPatterns, managedExternalProjects, reportSource,
                reportInput, reportOutput, plan, ambiguousStrategy, versionInfoTtl, verbose, threads, resultMode,
                nvdApiKey, nvdApiServerId, ossIndexServerId, dependencyCheckVersion, reportFormat, pushBranch,
                platform, rejectPatterns, cveOverrideRejectPatterns, null, null, null, ValidateChange.NEVER,
                List.of(), List.of(), List.of());
    }
    public PipelineRequest(String workspaceId, Path repository, Path workspaceRoot, Path pomsRoot,
                           List<String> projects, UpdateLevel updateLevel, PipelineMode mode,
                           boolean overrideReview, boolean reportAvailable, boolean apply,
                           boolean commit, boolean push, boolean ignoreLocalChanges,
                           String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                           List<String> disabledStrategies, List<String> skipLibraries,
                           UpdateLevel cveOverrideUpdateLevel,
                           ParentPropertyOverrideStrategy parentPropertyOverrideStrategy,
                           boolean updateAll) {
        this(workspaceId, repository, workspaceRoot, pomsRoot, projects, updateLevel, mode, overrideReview,
                reportAvailable, apply, commit, push, ignoreLocalChanges, proxyHost, proxyPort, proxyUsername,
                proxyPassword, disabledStrategies, skipLibraries, cveOverrideUpdateLevel,
                parentPropertyOverrideStrategy, updateAll, List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, null, null, "ALL", "R1d,S10m", false, 1, "SUCCESS",
                null, "nvd", "ossindex", "12.1.9", "json", null, BuildPlatform.MAVEN, List.of(), List.of(), null, null, null,
                ValidateChange.NEVER, List.of(), List.of(), List.of());
    }

    public PipelineRequest(String workspaceId, Path repository, Path workspaceRoot, Path pomsRoot,
                           List<String> projects, UpdateLevel updateLevel, PipelineMode mode,
                           boolean overrideReview, boolean reportAvailable, boolean apply,
                           boolean commit, boolean push, boolean ignoreLocalChanges) {
        this(workspaceId, repository, workspaceRoot, pomsRoot, projects, updateLevel, mode,
                overrideReview, reportAvailable, apply, commit, push, ignoreLocalChanges, null, null, null, null,
                List.of(), List.of(), UpdateLevel.PATCH, ParentPropertyOverrideStrategy.DEEPEST_PARENT, false,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, null, null, "ALL", "R1d,S10m", false, 1, "SUCCESS",
                null, "nvd", "ossindex", "12.1.9", "json", null, BuildPlatform.MAVEN, List.of(), List.of(), null, null, null,
                ValidateChange.NEVER, List.of(), List.of(), List.of());
    }
    public PipelineRequest(String workspaceId, Path repository, Path workspaceRoot, Path pomsRoot,
                           List<String> projects, UpdateLevel updateLevel, PipelineMode mode,
                           boolean overrideReview, boolean reportAvailable, boolean apply,
                           boolean commit, boolean push, boolean ignoreLocalChanges,
                           String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                           List<String> disabledStrategies, List<String> skipLibraries) {
        this(workspaceId, repository, workspaceRoot, pomsRoot, projects, updateLevel, mode,
                overrideReview, reportAvailable, apply, commit, push, ignoreLocalChanges,
                proxyHost, proxyPort, proxyUsername, proxyPassword, disabledStrategies, skipLibraries,
                UpdateLevel.PATCH, ParentPropertyOverrideStrategy.DEEPEST_PARENT, false,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, null, null, "ALL", "R1d,S10m", false, 1, "SUCCESS",
                null, "nvd", "ossindex", "12.1.9", "json", null, BuildPlatform.MAVEN, List.of(), List.of(), null, null, null,
                ValidateChange.NEVER, List.of(), List.of(), List.of());
    }
    public PipelineRequest(String workspaceId, Path repository, Path workspaceRoot, Path pomsRoot,
                           List<String> projects, UpdateLevel updateLevel, PipelineMode mode,
                           boolean overrideReview, boolean reportAvailable, boolean apply,
                           boolean commit, boolean push, boolean ignoreLocalChanges,
                           String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                           List<String> disabledStrategies, List<String> skipLibraries,
                           UpdateLevel cveOverrideUpdateLevel) {
        this(workspaceId, repository, workspaceRoot, pomsRoot, projects, updateLevel, mode, overrideReview,
                reportAvailable, apply, commit, push, ignoreLocalChanges, proxyHost, proxyPort, proxyUsername,
                proxyPassword, disabledStrategies, skipLibraries, cveOverrideUpdateLevel,
                ParentPropertyOverrideStrategy.DEEPEST_PARENT, false,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, null, null, "ALL", "R1d,S10m", false, 1, "SUCCESS",
                null, "nvd", "ossindex", "12.1.9", "json", null, BuildPlatform.MAVEN, List.of(), List.of(), null, null, null,
                ValidateChange.NEVER, List.of(), List.of(), List.of());
    }
    public PipelineRequest(String workspaceId, Path repository, Path workspaceRoot, Path pomsRoot,
                           List<String> projects, UpdateLevel updateLevel, PipelineMode mode,
                           boolean overrideReview, boolean reportAvailable, boolean apply,
                           boolean commit, boolean push, boolean ignoreLocalChanges,
                           String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                           List<String> disabledStrategies, List<String> skipLibraries,
                           UpdateLevel cveOverrideUpdateLevel,
                           ParentPropertyOverrideStrategy parentPropertyOverrideStrategy) {
        this(workspaceId, repository, workspaceRoot, pomsRoot, projects, updateLevel, mode, overrideReview,
                reportAvailable, apply, commit, push, ignoreLocalChanges, proxyHost, proxyPort, proxyUsername,
                proxyPassword, disabledStrategies, skipLibraries, cveOverrideUpdateLevel,
                parentPropertyOverrideStrategy, false,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, null, null, "ALL", "R1d,S10m", false, 1, "SUCCESS",
                null, "nvd", "ossindex", "12.1.9", "json", null, BuildPlatform.MAVEN, List.of(), List.of(), null, null, null,
                ValidateChange.NEVER, List.of(), List.of(), List.of());
    }
    public PipelineRequest {
        if (mode == PipelineMode.CONTINUE && repository == null && workspaceRoot == null && pomsRoot == null) {
            // The effective values are loaded from the workspace config snapshot by the pipeline.
        } else {
            repository = Objects.requireNonNull(repository, "repository must not be null").toAbsolutePath().normalize();
            workspaceRoot = Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null").toAbsolutePath().normalize();
            pomsRoot = Objects.requireNonNull(pomsRoot, "pomsRoot must not be null").toAbsolutePath().normalize();
        }
        projects = List.copyOf(projects == null ? List.of() : projects);
        disabledStrategies = disabledStrategies == null ? List.of() : disabledStrategies.stream()
                .filter(value -> value != null && !value.isBlank()).map(String::trim).map(String::toUpperCase).distinct().toList();
        skipLibraries = skipLibraries == null ? List.of() : skipLibraries.stream()
                .filter(value -> value != null && !value.isBlank()).map(String::trim).distinct().toList();
        cveOverrideUpdateLevel = cveOverrideUpdateLevel == null ? UpdateLevel.PATCH : cveOverrideUpdateLevel;
        customUpdateLevels = CustomUpdateLevelRules.parse(customUpdateLevels).descriptors();
        cveOverrideCustomUpdateLevels = CustomUpdateLevelRules.parse(cveOverrideCustomUpdateLevels).descriptors();
        updateLevelPatterns = UpdateLevelPatternRules.parse(updateLevelPatterns).descriptors();
        cveOverrideUpdateLevelPatterns = UpdateLevelPatternRules.parse(cveOverrideUpdateLevelPatterns).descriptors();
        managedExternalProjects = ManagedExternalProjectRules.parse(managedExternalProjects).descriptors();
        rejectPatterns = RejectPatternRules.parse(rejectPatterns).descriptors();
        cveOverrideRejectPatterns = RejectPatternRules.parse(cveOverrideRejectPatterns).descriptors();
        commitMessagePattern = commitMessagePattern == null || commitMessagePattern.isBlank()
                ? null : commitMessagePattern;
        branch = branch == null || branch.isBlank() ? null : branch.trim();
        pushMode = pushMode == null || pushMode.isBlank() ? null : pushMode.trim().toLowerCase();
        if (pushMode != null && !List.of("no-force", "force", "force-with-lease").contains(pushMode))
            throw new IllegalArgumentException("Unsupported push mode: " + pushMode);
        ambiguousStrategy = ambiguousStrategy == null || ambiguousStrategy.isBlank() ? "ALL" : ambiguousStrategy.trim();
        versionInfoTtl = versionInfoTtl == null || versionInfoTtl.isBlank() ? "R1d,S10m" : versionInfoTtl.trim();
        threads = threads < 1 ? 1 : threads;
        resultMode = resultMode == null || resultMode.isBlank() ? "SUCCESS" : resultMode.trim();
        nvdApiServerId = nvdApiServerId == null || nvdApiServerId.isBlank() ? "nvd" : nvdApiServerId.trim();
        ossIndexServerId = ossIndexServerId == null || ossIndexServerId.isBlank() ? "ossindex" : ossIndexServerId.trim();
        dependencyCheckVersion = dependencyCheckVersion == null || dependencyCheckVersion.isBlank()
                ? "12.1.9" : dependencyCheckVersion.trim();
        reportFormat = reportFormat == null || reportFormat.isBlank() ? "json" : reportFormat.trim();
        platform = platform == null ? BuildPlatform.MAVEN : platform;
        parentPropertyOverrideStrategy = parentPropertyOverrideStrategy == null
                ? ParentPropertyOverrideStrategy.DEEPEST_PARENT : parentPropertyOverrideStrategy;
        validateChange = validateChange == null ? ValidateChange.NEVER : validateChange;
        skipProjects = cleanList(skipProjects);
        folders = cleanList(folders);
        skipFolders = cleanList(skipFolders);
        updateLevel = updateLevel == null ? UpdateLevel.MINOR : updateLevel;
        mode = mode == null ? PipelineMode.NEW : mode;
        if (mode != PipelineMode.NEW && (workspaceId == null || workspaceId.isBlank()))
            throw new IllegalArgumentException("workspaceId is required for continue/restart");
        if (mode != PipelineMode.CONTINUE && !reportAvailable && !overrideReview && !apply && !updateAll)
            throw new IllegalArgumentException("Report is required unless overrideReview is enabled");
        if (push && !commit) throw new IllegalArgumentException("push requires commit");
        if (push && ignoreLocalChanges) throw new IllegalArgumentException("push is blocked with ignoreLocalChanges");
    }

    private static List<String> cleanList(List<String> values) {
        return values == null ? List.of() : values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim).distinct().toList();
    }
}
