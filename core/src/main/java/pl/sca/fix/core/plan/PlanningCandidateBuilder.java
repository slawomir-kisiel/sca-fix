package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionRecommendation;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.CorrelationStatus;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.VulnerableLibrary;
import pl.sca.fix.core.port.FileSystemPort;

/** Builds source-aware update candidates before any strategy is selected. */
public final class PlanningCandidateBuilder {
    private static final Logger LOG = LoggerFactory.getLogger(PlanningCandidateBuilder.class);
    private final VersionSourceResolver sources;
    private final PlanningVersionRequirements versionRequirements;

    public PlanningCandidateBuilder(FileSystemPort files) {
        this(files, new PlanningVersionRequirements(files));
    }

    PlanningCandidateBuilder(FileSystemPort files, PlanningVersionRequirements versionRequirements) {
        this.sources = versionRequirements.sourceResolver();
        this.versionRequirements = versionRequirements;
    }

    public CandidateBuildResult build(CanonicalScanReport report, CorrelationResult correlation,
                                      List<PlanningProject> projects,
                                      Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                                      Path repository, UpdateLevel updateLevel,
                                      AmbiguousStrategy ambiguousStrategy) {
        return build(report, correlation, projects, versions, repository, updateLevel, updateLevel, ambiguousStrategy);
    }

    public CandidateBuildResult build(CanonicalScanReport report, CorrelationResult correlation,
                                      List<PlanningProject> projects,
                                      Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                                      Path repository, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
                                      AmbiguousStrategy ambiguousStrategy) {
        return build(report, correlation, projects, PlanningVersionCatalog.complete(versions), repository,
                updateLevel, cveOverrideUpdateLevel, ambiguousStrategy);
    }

    public CandidateBuildResult build(CanonicalScanReport report, CorrelationResult correlation,
                                      List<PlanningProject> projects, PlanningVersionCatalog versionCatalog,
                                      Path repository, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
                                      AmbiguousStrategy ambiguousStrategy) {
        return build(report, correlation, projects, versionCatalog, repository, updateLevel,
                cveOverrideUpdateLevel, ambiguousStrategy, CustomUpdateLevelRules.empty(),
                CustomUpdateLevelRules.empty(), UpdateLevelPatternRules.empty(),
                UpdateLevelPatternRules.empty(), RejectPatternRules.empty(), RejectPatternRules.empty());
    }

    public CandidateBuildResult build(CanonicalScanReport report, CorrelationResult correlation,
                                      List<PlanningProject> projects, PlanningVersionCatalog versionCatalog,
                                      Path repository, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
                                      AmbiguousStrategy ambiguousStrategy, CustomUpdateLevelRules customRules,
                                      CustomUpdateLevelRules cveOverrideCustomRules) {
        return build(report, correlation, projects, versionCatalog, repository, updateLevel,
                cveOverrideUpdateLevel, ambiguousStrategy, customRules, cveOverrideCustomRules,
                UpdateLevelPatternRules.empty(), UpdateLevelPatternRules.empty(),
                RejectPatternRules.empty(), RejectPatternRules.empty());
    }

    public CandidateBuildResult build(CanonicalScanReport report, CorrelationResult correlation,
                                      List<PlanningProject> projects, PlanningVersionCatalog versionCatalog,
                                      Path repository, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
                                      AmbiguousStrategy ambiguousStrategy, CustomUpdateLevelRules customRules,
                                      CustomUpdateLevelRules cveOverrideCustomRules,
                                      UpdateLevelPatternRules patternRules,
                                      UpdateLevelPatternRules cveOverridePatternRules) {
        return build(report, correlation, projects, versionCatalog, repository, updateLevel, cveOverrideUpdateLevel,
                ambiguousStrategy, customRules, cveOverrideCustomRules, patternRules, cveOverridePatternRules,
                RejectPatternRules.empty(), RejectPatternRules.empty());
    }

    public CandidateBuildResult build(CanonicalScanReport report, CorrelationResult correlation,
                                      List<PlanningProject> projects, PlanningVersionCatalog versionCatalog,
                                      Path repository, UpdateLevel updateLevel, UpdateLevel cveOverrideUpdateLevel,
                                      AmbiguousStrategy ambiguousStrategy, CustomUpdateLevelRules customRules,
                                      CustomUpdateLevelRules cveOverrideCustomRules,
                                      UpdateLevelPatternRules patternRules,
                                      UpdateLevelPatternRules cveOverridePatternRules,
                                      RejectPatternRules rejectRules,
                                      RejectPatternRules cveOverrideRejectRules) {
        long started = System.nanoTime();
        Map<String, List<VersionCacheDocument.VersionEntry>> versions = versionCatalog.versions();
        List<PlanningProject> projectList = projects == null ? List.of() : projects;
        Map<String, PlanningProject> byId = new LinkedHashMap<>();
        projectList.forEach(project -> byId.put(project.projectId(), project));
        Map<String, CorrelationEntry> correlationByLibrary = new HashMap<>();
        if (correlation != null) correlation.entries().forEach(entry -> correlationByLibrary.put(entry.libraryKey(), entry));
        List<PlanningCandidate> raw = new ArrayList<>();
        Map<String, VersionSource> sourceByCandidate = new HashMap<>();
        List<PlanIssue> warnings = new ArrayList<>();
        UpdateLevel level = updateLevel == null ? UpdateLevel.MINOR : updateLevel;
        UpdateLevel cveLevel = cveOverrideUpdateLevel == null ? UpdateLevel.PATCH : cveOverrideUpdateLevel;
        CustomUpdateLevelRules rules = customRules == null ? CustomUpdateLevelRules.empty() : customRules;
        CustomUpdateLevelRules cveRules = (cveOverrideCustomRules == null
                ? CustomUpdateLevelRules.empty() : cveOverrideCustomRules).withFallback(rules);
        VersionUpdatePolicy updatePolicy = new DefaultVersionUpdatePolicy(level, rules, patternRules, rejectRules);
        VersionUpdatePolicy cveOverridePolicy = new DefaultVersionUpdatePolicy(cveLevel, cveRules,
                cveOverridePatternRules, patternRules,
                (rejectRules == null ? RejectPatternRules.empty() : rejectRules)
                        .plus(cveOverrideRejectRules));
        AmbiguousStrategy strategy = ambiguousStrategy == null ? AmbiguousStrategy.ALL : ambiguousStrategy;

        for (VulnerableLibrary library : report == null ? List.<VulnerableLibrary>of() : report.vulnerableLibraries()) {
            String findingKey = findingKey(library);
            CorrelationEntry entry = correlationByLibrary.get(findingKey);
            if (entry == null) {
                warnings.add(issue("MISSING_CORRELATION", "library=" + findingKey + " no correlation entry was found"));
                continue;
            }
            List<DependencyTreeOccurrence> selected = select(entry, strategy);
            if (selected.isEmpty()) {
                // A version-filtered entry is an intentional non-match, not an orphan.
                // It must not produce a second user-facing correlation warning.
                if (entry.warnings().isEmpty()) {
                    if (entry.status() != CorrelationStatus.VERSION_FILTERED)
                        warnings.add(selectionIssue(entry, findingKey, strategy));
                }
                continue;
            }
            selected = suppressRedundantTransitiveOccurrences(library, selected, byId);
            Map<String, List<DependencyTreeOccurrence>> occurrenceGroups = new LinkedHashMap<>();
            for (DependencyTreeOccurrence occurrence : selected) {
                PlanningProject project = byId.get(occurrence.projectId());
                if (project == null) {
                    warnings.add(issue("SOURCE_PROJECT_NOT_FOUND", "projectId=" + occurrence.projectId()
                            + " library=" + findingKey + " occurrencePath=" + occurrence.pathId()));
                    continue;
                }
                VersionSource source = sources.resolve(library, project, projectList, repository);
                boolean expectedTransitive = source.status() == VersionSource.Status.UNRESOLVED
                        && source.section() == VersionSource.SourceSection.TRANSITIVE;
                if (!source.resolved() && !expectedTransitive) {
                    warnings.add(issue("VERSION_SOURCE_UNRESOLVED", "projectId=" + project.projectId()
                            + " library=" + findingKey + " reason=" + source.issue()));
                    continue;
                }
                PlanningProject sourceProject = sourceOwner(source, project, byId);
                String current = source.effectiveVersion() == null || source.effectiveVersion().isBlank()
                        ? occurrence.resolvedVersion() : source.effectiveVersion();
                String physical = physicalKey(source, project, findingKey);
                String candidateKey = sourceProject.projectId() + "|" + findingKey + "|" + physical;
                sourceByCandidate.putIfAbsent(candidateKey, source);
                occurrenceGroups.computeIfAbsent(candidateKey, ignored -> new ArrayList<>()).add(occurrence);
            }
            for (Map.Entry<String, List<DependencyTreeOccurrence>> occurrenceGroup : occurrenceGroups.entrySet()) {
                List<DependencyTreeOccurrence> occurrences = occurrenceGroup.getValue();
                DependencyTreeOccurrence occurrence = occurrences.get(0);
                PlanningProject project = byId.get(occurrence.projectId());
                VersionSource source = sourceByCandidate.get(occurrenceGroup.getKey());
                PlanningProject sourceProject = sourceOwner(source, project, byId);
                String current = source.effectiveVersion() == null || source.effectiveVersion().isBlank()
                        ? occurrence.resolvedVersion() : source.effectiveVersion();
                raw.add(new PlanningCandidate(library, sourceProject, source, occurrences, current, null, List.of()));
            }
        }

        Map<String, List<PlanningCandidate>> propertyGroups = new LinkedHashMap<>();
        List<PlanningCandidate> resolved = new ArrayList<>();
        for (PlanningCandidate candidate : raw) {
            // project.version is the Maven project's own version, not a
            // library version that the planner can safely recommend or share.
            // Do not create update candidates or NO_COMMON_SAFE_VERSION for it.
            if ("project.version".equals(candidate.source().propertyName())) {
                continue;
            }
            if (candidate.source().propertyName() == null) {
                UpdateLevel effectiveLevel = updatePolicy.getUpdateLevelForArtifact(candidate.library().groupId(),
                        candidate.library().artifactId());
                UpdateLevel effectiveCveLevel = cveOverridePolicy.getUpdateLevelForArtifact(
                        candidate.library().groupId(), candidate.library().artifactId());
                String customRule = rules.matchingDescriptor(candidate.library().groupId(), candidate.library().artifactId());
                String cveCustomRule = cveRules.matchingDescriptor(candidate.library().groupId(), candidate.library().artifactId());
                if (customRule != null || cveCustomRule != null) {
                    LOG.info("Custom update level applied library={}:{} regularLevel={} regularRule={} "
                                    + "cveLevel={} cveRule={}", candidate.library().groupId(),
                            candidate.library().artifactId(), effectiveLevel, customRule, effectiveCveLevel, cveCustomRule);
                }
                VersionRecommendation recommendation = updatePolicy.recommend(candidate.library().groupId(),
                        candidate.library().artifactId(), candidate.currentVersion(),
                        versionEntries(versions, candidate.library().groupId() + ":"
                                + candidate.library().artifactId()));
                VersionRecommendation cveRecommendation = cveOverridePolicy.recommend(
                        candidate.library().groupId(), candidate.library().artifactId(),
                        candidate.currentVersion(), versionEntries(versions, candidate.library().groupId() + ":"
                                + candidate.library().artifactId()));
                if (recommendation.recommendedVersion() == null && cveRecommendation.recommendedVersion() == null) {
                    warnings.add(issue("NO_VERSION_RECOMMENDATION", "library=" + candidate.library().groupId()
                            + ":" + candidate.library().artifactId() + " currentVersion=" + candidate.currentVersion()
                            + " updateLevel=" + effectiveLevel));
                    continue;
                }
                resolved.add(candidate.withTargets(recommendation.recommendedVersion(),
                        cveRecommendation.recommendedVersion(), List.of(libraryCoordinate(candidate.library()))));
            } else {
                propertyGroups.computeIfAbsent(physicalPropertyKey(candidate.source()), ignored -> new ArrayList<>())
                        .add(candidate);
            }
        }

        for (List<PlanningCandidate> group : propertyGroups.values()) {
            PlanningCandidate representative = group.get(0);
            List<LibraryVersion> affected = affectedLibraries(representative.source(), projectList, repository);
            if (affected.stream().noneMatch(item -> item.key().equals(representative.source().libraryKey()))) {
                affected = new ArrayList<>(affected);
                affected.add(new LibraryVersion(representative.source().libraryKey(), representative.currentVersion()));
            }
            List<String> unavailable = affected.stream().map(LibraryVersion::key)
                    .filter(key -> !versionCatalog.available(key)).distinct().sorted().toList();
            if (!unavailable.isEmpty()) {
                warnings.add(issue("VERSION_CANDIDATES_UNAVAILABLE", "property="
                        + representative.source().propertyName() + " source=" + propertyDisplay(representative.source())
                        + " coordinates=" + unavailable.stream().map(key -> key + " ("
                        + String.join(",", versionCatalog.failureReasons(key)) + ")").toList()));
                continue;
            }
            CommonVersion common = highestCommonVersion(affected, versions, updatePolicy);
            CommonVersion cveCommon = highestCommonVersion(affected, versions, cveOverridePolicy);
            if (common.version() == null && cveCommon.version() == null) {
                boolean anyLibraryHasUpdate = common.anyIndividualRecommendation()
                        || cveCommon.anyIndividualRecommendation();
                warnings.add(issue(anyLibraryHasUpdate ? "NO_COMMON_SAFE_VERSION" : "NO_UPDATE_AVAILABLE",
                        "property=" + representative.source().propertyName()
                                + " source=" + propertyDisplay(representative.source())
                                + " affectedLibraries=" + affected.stream().map(LibraryVersion::display).sorted().toList()));
                continue;
            }
            if (common.version() == null) warnings.add(issue("NO_COMMON_SAFE_VERSION", "property="
                    + representative.source().propertyName() + " updateLevel=" + level
                    + " affectedLibraries=" + affected.stream().map(LibraryVersion::display).sorted().toList()));
            Set<String> affectedKeys = affected.stream().map(LibraryVersion::display)
                    .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
            if (common.version() != null && common.limiting()) warnings.add(issue("SHARED_PROPERTY_LIMITS_UPDATE",
                    "property=" + representative.source().propertyName() + " targetVersion=" + common.version()
                            + " affectedLibraries=" + String.join(",", affectedKeys)));
            for (PlanningCandidate candidate : group)
                resolved.add(candidate.withTargets(common.version(), cveCommon.version(), List.copyOf(affectedKeys)));
        }
        resolved.sort(Comparator.comparing((PlanningCandidate item) -> item.project().pomPath().toString())
                .thenComparing(item -> item.library().groupId()).thenComparing(item -> item.library().artifactId())
                .thenComparing(item -> item.occurrences().get(0).pathId()));
        List<PlanIssue> distinctWarnings = warnings.stream().distinct().toList();
        LOG.info("Planning candidate build projects={} libraries={} candidates={} propertyGroups={} warnings={} elapsedMs={}",
                projectList.size(), report == null ? 0 : report.vulnerableLibraries().size(), resolved.size(),
                propertyGroups.size(), distinctWarnings.size(), Duration.ofNanos(System.nanoTime() - started).toMillis());
        return new CandidateBuildResult(resolved, distinctWarnings);
    }

    private List<LibraryVersion> affectedLibraries(VersionSource propertySource,
                                                   List<PlanningProject> projects, Path repository) {
        return versionRequirements.librariesFor(propertySource, projects, repository).stream()
                .map(item -> new LibraryVersion(item.key(), item.currentVersion()))
                .sorted(Comparator.comparing(LibraryVersion::display)).toList();
    }

    private CommonVersion highestCommonVersion(List<LibraryVersion> affected,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            VersionUpdatePolicy updatePolicy) {
        Set<String> common = null;
        List<String> individualRecommendations = new ArrayList<>();
        boolean anyIndividualRecommendation = false;
        for (LibraryVersion library : affected) {
            List<VersionCacheDocument.VersionEntry> candidates = versions == null ? List.of()
                    : versions.getOrDefault(library.key(), List.of());
            VersionRecommendation recommendation;
            try { recommendation = updatePolicy.recommend(group(library.key()), artifact(library.key()),
                    library.currentVersion(), candidates); }
            catch (RuntimeException exception) { return new CommonVersion(null, false, true); }
            if (recommendation.recommendedVersion() != null)
                individualRecommendations.add(recommendation.recommendedVersion());
            anyIndividualRecommendation |= recommendation.recommendedVersion() != null;
            Set<String> eligible = new LinkedHashSet<>(recommendation.eligibleVersions());
            if (library.currentVersion() != null && !library.currentVersion().isBlank())
                eligible.add(library.currentVersion());
            if (common == null) common = eligible;
            else common.retainAll(eligible);
            if (common.isEmpty()) return new CommonVersion(null, false, anyIndividualRecommendation);
        }
        if (common == null || common.isEmpty())
            return new CommonVersion(null, false, anyIndividualRecommendation);
        String selectedTarget = common.stream().max(pl.sca.fix.core.maven.MavenVersionComparator::compareVersions).orElse(null);
        final String target = selectedTarget != null
                && affected.stream().allMatch(item -> selectedTarget.equals(item.currentVersion()))
                ? null : selectedTarget;
        boolean limiting = target != null && individualRecommendations.stream()
                .anyMatch(individual -> !target.equals(individual));
        return new CommonVersion(target, limiting,
                anyIndividualRecommendation);
    }

    private static String group(String key) { return key.substring(0, key.indexOf(':')); }
    private static String artifact(String key) { return key.substring(key.indexOf(':') + 1); }

    private static List<VersionCacheDocument.VersionEntry> versionEntries(
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, String key) {
        return versions == null ? List.of() : versions.getOrDefault(key, List.of());
    }

    private static List<DependencyTreeOccurrence> suppressRedundantTransitiveOccurrences(VulnerableLibrary library,
            List<DependencyTreeOccurrence> occurrences, Map<String, PlanningProject> projects) {
        Map<String, List<DependencyTreeOccurrence>> byProject = new LinkedHashMap<>();
        occurrences.forEach(item -> byProject.computeIfAbsent(item.projectId(), ignored -> new ArrayList<>()).add(item));
        List<DependencyTreeOccurrence> result = new ArrayList<>();
        for (Map.Entry<String, List<DependencyTreeOccurrence>> entry : byProject.entrySet()) {
            PlanningProject project = projects.get(entry.getKey());
            boolean direct = project != null && project.effectivePom().dependencies().stream()
                    .anyMatch(item -> item.key().equals(library.groupId() + ":" + library.artifactId()));
            if (!direct || entry.getValue().size() == 1) result.addAll(entry.getValue());
            else entry.getValue().stream().min(Comparator.comparingInt(DependencyTreeOccurrence::depth)
                    .thenComparing(DependencyTreeOccurrence::pathId)).ifPresent(result::add);
        }
        return List.copyOf(result);
    }

    /**
     * Returns the local project that owns the physical version declaration.
     *
     * <p>An effective dependency may be visible in several child projects, but
     * an inherited declaration must produce one candidate at the source POM,
     * not one candidate per consumer. If the source cannot be mapped to a
     * selected local project, the analyzed project remains the safe fallback.</p>
     */
    private static PlanningProject sourceOwner(VersionSource source, PlanningProject analyzed,
            Map<String, PlanningProject> projects) {
        if (source == null || source.sourcePomPath() == null) return analyzed;
        String sourcePath = source.sourcePomPath().toAbsolutePath().normalize().toString();
        return projects.values().stream()
                .filter(project -> project.pomPath().toAbsolutePath().normalize().toString().equals(sourcePath))
                .findFirst()
                .orElse(analyzed);
    }

    private static List<DependencyTreeOccurrence> select(CorrelationEntry entry, AmbiguousStrategy policy) {
        if (entry.status() != CorrelationStatus.AMBIGUOUS) return entry.occurrences();
        if (policy == AmbiguousStrategy.SKIP) return List.of();
        if (policy == AmbiguousStrategy.ALL) return entry.occurrences();
        if (policy == AmbiguousStrategy.COMMON_SOURCE) {
            return entry.occurrences().stream().collect(java.util.stream.Collectors.groupingBy(
                    item -> item.projectId() + "|" + item.previousNodeId(), LinkedHashMap::new,
                    java.util.stream.Collectors.toList())).values().stream()
                    .filter(group -> group.size() == entry.occurrences().size()).findFirst().orElse(List.of());
        }
        return List.of();
    }

    private static PlanIssue selectionIssue(CorrelationEntry entry, String libraryKey, AmbiguousStrategy policy) {
        if (entry.status() == CorrelationStatus.ORPHAN)
            return issue("ORPHAN_DEPENDENCY", "library=" + libraryKey
                    + " no matching dependency node was found in the analyzed project trees");
        return issue("AMBIGUOUS_OCCURRENCE", "library=" + libraryKey + " occurrences=" + entry.occurrences().size()
                + " ambiguousStrategy=" + policy + " no common editable change source was resolved");
    }

    private static String physicalKey(VersionSource source, PlanningProject project, String libraryKey) {
        return source.propertyName() == null ? source.sourcePomRelativePath() == null
                ? "transitive:" + libraryKey : source.sourcePomRelativePath() + "|" + source.section()
                : physicalPropertyKey(source);
    }

    private static String physicalPropertyKey(VersionSource source) {
        return source.physicalPropertyKey();
    }

    private static String propertyDisplay(VersionSource source) {
        return source.sourcePomRelativePath() == null ? String.valueOf(source.sourceCoordinates())
                : source.sourcePomRelativePath();
    }

    private static String findingKey(VulnerableLibrary library) {
        return library.groupId() + ":" + library.artifactId() + ":" + library.version();
    }

    private static String libraryCoordinate(VulnerableLibrary library) {
        return library.groupId() + ":" + library.artifactId() + ":" + library.version();
    }

    private static PlanIssue issue(String reason, String message) { return new PlanIssue(reason, message); }

    private record LibraryVersion(String key, String currentVersion) {
        String display() { return key + ":" + currentVersion; }
    }
    private record CommonVersion(String version, boolean limiting, boolean anyIndividualRecommendation) { }
}
