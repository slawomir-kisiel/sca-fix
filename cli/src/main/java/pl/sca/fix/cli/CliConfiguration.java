package pl.sca.fix.cli;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import pl.sca.fix.core.plan.CustomUpdateLevelRules;
import pl.sca.fix.core.plan.UpdateLevelPatternRules;
import pl.sca.fix.core.plan.ParentPropertyOverrideStrategy;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VersionMatch;
import pl.sca.fix.core.plan.ValidateChange;
import pl.sca.fix.core.pipeline.BuildPlatform;

/** Immutable, validated CLI input. It contains no backend or Spring types. */
public record CliConfiguration(
        CliCommand command,
        ScanMode scanMode,
        String workspaceId,
        String repository,
        List<String> projects,
        String reportSource,
        String reportInput,
        String reportOutput,
        String plan,
        UpdateLevel updateLevel,
        String ambiguousStrategy,
        String versionInfoTtl,
        boolean ignoreLocalChanges,
        boolean commit,
        String pushBranch,
        boolean overrideReview,
        String configFile,
        Path workspaceRoot,
        Path pomsRoot,
        boolean verbose,
        String proxyHost,
        Integer proxyPort,
        String proxyUsername,
        String proxyPassword,
        boolean apply,
        List<String> disabledStrategies,
        List<String> skipLibraries,
        UpdateLevel cveOverrideUpdateLevel,
        String nvdApiKey,
        String nvdApiServerId,
        String ossIndexServerId,
        String dependencyCheckVersion,
        String reportFormat,
        ParentPropertyOverrideStrategy parentPropertyOverrideStrategy,
        int threads,
        CliResultMode resultMode,
        boolean updateAll,
        List<String> customUpdateLevels,
        List<String> cveOverrideCustomUpdateLevels,
        List<String> updateLevelPatterns,
        List<String> cveOverrideUpdateLevelPatterns,
        List<String> managedExternalProjects,
        BuildPlatform platform,
        List<String> rejectPatterns,
        List<String> cveOverrideRejectPatterns,
        String branch,
        String pushMode,
        String commitMessagePattern,
        boolean repair,
        VersionMatch versionMatch,
        ValidateChange validateChange,
        List<String> skipProjects,
        List<String> folders,
        List<String> skipFolders) {
    public CliConfiguration(CliCommand command, ScanMode scanMode, String workspaceId, String repository,
                            List<String> projects, String reportSource, String reportInput, String reportOutput,
                            String plan, UpdateLevel updateLevel, String ambiguousStrategy, String versionInfoTtl,
                            boolean ignoreLocalChanges, boolean commit, String pushBranch, boolean overrideReview,
                            String configFile, Path workspaceRoot, Path pomsRoot, boolean verbose,
                            String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                            boolean apply, List<String> disabledStrategies, List<String> skipLibraries,
                            UpdateLevel cveOverrideUpdateLevel, String nvdApiKey, String nvdApiServerId,
                            String ossIndexServerId, String dependencyCheckVersion, String reportFormat,
                            ParentPropertyOverrideStrategy parentPropertyOverrideStrategy, int threads,
                            CliResultMode resultMode, boolean updateAll) {
        this(command, scanMode, workspaceId, repository, projects, reportSource, reportInput, reportOutput, plan,
                updateLevel, ambiguousStrategy, versionInfoTtl, ignoreLocalChanges, commit, pushBranch,
                overrideReview, configFile, workspaceRoot, pomsRoot, verbose, proxyHost, proxyPort, proxyUsername,
                proxyPassword, apply, disabledStrategies, skipLibraries, cveOverrideUpdateLevel, nvdApiKey,
                nvdApiServerId, ossIndexServerId, dependencyCheckVersion, reportFormat,
                parentPropertyOverrideStrategy, threads, resultMode, updateAll, List.of(), List.of(), List.of(), List.of(), List.of(), BuildPlatform.MAVEN,
                List.of(), List.of(), null, null, null, false, VersionMatch.EXACT, ValidateChange.NEVER,
                List.of(), List.of(), List.of());
    }

    public CliConfiguration(CliCommand command, ScanMode scanMode, String workspaceId, String repository,
                            List<String> projects, String reportSource, String reportInput, String reportOutput,
                            String plan, UpdateLevel updateLevel, String ambiguousStrategy, String versionInfoTtl,
                            boolean ignoreLocalChanges, boolean commit, String pushBranch, boolean overrideReview,
                            String configFile, Path workspaceRoot, Path pomsRoot, boolean verbose,
                            String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                            boolean apply, List<String> disabledStrategies, List<String> skipLibraries,
                            UpdateLevel cveOverrideUpdateLevel, String nvdApiKey, String nvdApiServerId,
                            String ossIndexServerId, String dependencyCheckVersion, String reportFormat,
                            ParentPropertyOverrideStrategy parentPropertyOverrideStrategy) {
        this(command, scanMode, workspaceId, repository, projects, reportSource, reportInput, reportOutput,
                plan, updateLevel, ambiguousStrategy, versionInfoTtl, ignoreLocalChanges, commit, pushBranch,
                overrideReview, configFile, workspaceRoot, pomsRoot, verbose, proxyHost, proxyPort,
                proxyUsername, proxyPassword, apply, disabledStrategies, skipLibraries, cveOverrideUpdateLevel,
                nvdApiKey, nvdApiServerId, ossIndexServerId, dependencyCheckVersion, reportFormat,
                parentPropertyOverrideStrategy, 1, CliResultMode.SUCCESS, false,
                List.of(), List.of(), List.of(), List.of(), List.of(), BuildPlatform.MAVEN, List.of(), List.of(), null, null, null, false,
                VersionMatch.EXACT, ValidateChange.NEVER, List.of(), List.of(), List.of());
    }

    public CliConfiguration(CliCommand command, ScanMode scanMode, String workspaceId, String repository,
                            List<String> projects, String reportSource, String reportInput, String reportOutput,
                            String plan, UpdateLevel updateLevel, String ambiguousStrategy, String versionInfoTtl,
                            boolean ignoreLocalChanges, boolean commit, String pushBranch, boolean overrideReview,
                            String configFile, Path workspaceRoot, Path pomsRoot, boolean verbose,
                            String proxyHost, Integer proxyPort, String proxyUsername, String proxyPassword,
                            boolean apply, List<String> disabledStrategies, List<String> skipLibraries,
                            UpdateLevel cveOverrideUpdateLevel, String nvdApiKey, String nvdApiServerId,
                            String ossIndexServerId, String dependencyCheckVersion, String reportFormat,
                            ParentPropertyOverrideStrategy parentPropertyOverrideStrategy, int threads) {
        this(command, scanMode, workspaceId, repository, projects, reportSource, reportInput, reportOutput,
                plan, updateLevel, ambiguousStrategy, versionInfoTtl, ignoreLocalChanges, commit, pushBranch,
                overrideReview, configFile, workspaceRoot, pomsRoot, verbose, proxyHost, proxyPort,
                proxyUsername, proxyPassword, apply, disabledStrategies, skipLibraries, cveOverrideUpdateLevel,
                nvdApiKey, nvdApiServerId, ossIndexServerId, dependencyCheckVersion, reportFormat,
                parentPropertyOverrideStrategy, threads, CliResultMode.SUCCESS, false,
                List.of(), List.of(), List.of(), List.of(), List.of(), BuildPlatform.MAVEN, List.of(), List.of(), null, null, null, false,
                VersionMatch.EXACT, ValidateChange.NEVER, List.of(), List.of(), List.of());
    }

    public CliConfiguration(CliCommand command, ScanMode scanMode, String workspaceId, String repository,
                            List<String> projects, String reportSource, String reportInput, String reportOutput,
                            String plan, UpdateLevel updateLevel, String ambiguousStrategy, String versionInfoTtl,
                            boolean ignoreLocalChanges, boolean commit, String pushBranch, boolean overrideReview,
                            String configFile, Path workspaceRoot, Path pomsRoot, boolean verbose) {
        this(command, scanMode, workspaceId, repository, projects, reportSource, reportInput, reportOutput, plan,
                updateLevel, ambiguousStrategy, versionInfoTtl, ignoreLocalChanges, commit, pushBranch,
                overrideReview, configFile, workspaceRoot, pomsRoot, verbose, null, null, null, null, false, List.of(), List.of(), UpdateLevel.PATCH,
                null, "nvd", "ossindex", "12.1.9", "json", ParentPropertyOverrideStrategy.DEEPEST_PARENT, 1,
                CliResultMode.SUCCESS, false, List.of(), List.of(), List.of(), List.of(), List.of(),
                BuildPlatform.MAVEN, List.of(), List.of(), null, null, null, false, VersionMatch.EXACT,
                ValidateChange.NEVER, List.of(), List.of(), List.of());
    }

    public CliConfiguration {
        command = Objects.requireNonNull(command);
        scanMode = scanMode == null ? ScanMode.NEW : scanMode;
        projects = List.copyOf(projects == null ? List.of("*") : projects);
        updateLevel = updateLevel == null ? UpdateLevel.MINOR : updateLevel;
        ambiguousStrategy = ambiguousStrategy == null ? "ALL" : ambiguousStrategy;
        versionInfoTtl = versionInfoTtl == null ? "R1d,S10m" : versionInfoTtl;
        workspaceRoot = workspaceRoot == null ? Path.of("target", "scafix", "workspaces") : workspaceRoot;
        pomsRoot = pomsRoot == null ? Path.of("target", "scafix", "poms") : pomsRoot;
        disabledStrategies = disabledStrategies == null ? List.of() : disabledStrategies.stream()
                .filter(value -> value != null && !value.isBlank()).map(String::trim).map(String::toUpperCase).distinct().toList();
        skipLibraries = skipLibraries == null ? List.of() : skipLibraries.stream()
                .filter(value -> value != null && !value.isBlank()).map(String::trim).distinct().toList();
        cveOverrideUpdateLevel = cveOverrideUpdateLevel == null ? UpdateLevel.PATCH : cveOverrideUpdateLevel;
        customUpdateLevels = CustomUpdateLevelRules.parse(customUpdateLevels).descriptors();
        cveOverrideCustomUpdateLevels = CustomUpdateLevelRules.parse(cveOverrideCustomUpdateLevels).descriptors();
        updateLevelPatterns = UpdateLevelPatternRules.parse(updateLevelPatterns).descriptors();
        cveOverrideUpdateLevelPatterns = UpdateLevelPatternRules.parse(cveOverrideUpdateLevelPatterns).descriptors();
        managedExternalProjects = pl.sca.fix.core.plan.ManagedExternalProjectRules.parse(managedExternalProjects).descriptors();
        rejectPatterns = pl.sca.fix.core.plan.RejectPatternRules.parse(rejectPatterns).descriptors();
        cveOverrideRejectPatterns = pl.sca.fix.core.plan.RejectPatternRules.parse(cveOverrideRejectPatterns).descriptors();
        branch = branch == null || branch.isBlank() ? null : branch.trim();
        pushMode = pushMode == null || pushMode.isBlank() ? null : pushMode.trim().toLowerCase();
        commitMessagePattern = commitMessagePattern == null || commitMessagePattern.isBlank()
                ? null : commitMessagePattern;
        if (pushMode != null && !List.of("no-force", "force", "force-with-lease").contains(pushMode))
            throw new IllegalArgumentException("Unsupported push mode: " + pushMode);
        platform = platform == null ? BuildPlatform.MAVEN : platform;
        nvdApiServerId = nvdApiServerId == null || nvdApiServerId.isBlank() ? "nvd" : nvdApiServerId.trim();
        ossIndexServerId = ossIndexServerId == null || ossIndexServerId.isBlank() ? "ossindex" : ossIndexServerId.trim();
        dependencyCheckVersion = dependencyCheckVersion == null || dependencyCheckVersion.isBlank() ? "12.1.9" : dependencyCheckVersion.trim();
        reportFormat = reportFormat == null || reportFormat.isBlank() ? "json" : reportFormat.trim();
        parentPropertyOverrideStrategy = parentPropertyOverrideStrategy == null
                ? ParentPropertyOverrideStrategy.DEEPEST_PARENT : parentPropertyOverrideStrategy;
        versionMatch = versionMatch == null ? VersionMatch.EXACT : versionMatch;
        validateChange = validateChange == null ? ValidateChange.NEVER : validateChange;
        skipProjects = cleanList(skipProjects);
        folders = cleanList(folders);
        skipFolders = cleanList(skipFolders);
        resultMode = resultMode == null ? CliResultMode.SUCCESS : resultMode;
        if (threads < 1) throw new IllegalArgumentException("threads must be at least 1");
    }

    private static List<String> cleanList(List<String> values) {
        return values == null ? List.of() : values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim).distinct().toList();
    }
}
