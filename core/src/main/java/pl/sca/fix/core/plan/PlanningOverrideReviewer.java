package pl.sca.fix.core.plan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.EffectivePomParser;
import pl.sca.fix.core.maven.MavenVersionComparator;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.report.UpdateLevel;
import pl.sca.fix.core.report.ProjectTree;

/** Reviews CVE overrides and shadowed parent properties without changing the checkout permanently. */
public final class PlanningOverrideReviewer {
    private static final Logger LOG = LoggerFactory.getLogger(PlanningOverrideReviewer.class);
    private static final Pattern DEPENDENCY_MANAGEMENT = Pattern.compile(
            "<dependencyManagement\\b[^>]*>.*?</dependencyManagement>", Pattern.DOTALL);
    private static final Pattern DEPENDENCY = Pattern.compile(
            "<dependency\\b[^>]*>.*?</dependency>", Pattern.DOTALL);
    private static final Pattern GROUP = Pattern.compile("<groupId>\\s*([^<]+?)\\s*</groupId>");
    private static final Pattern ARTIFACT = Pattern.compile("<artifactId>\\s*([^<]+?)\\s*</artifactId>");
    private static final Pattern VERSION_ELEMENT = Pattern.compile("<version>\\s*[^<]+?\\s*</version>");

    private final FileSystemPort files;
    private final MavenPort maven;
    private final EffectivePomParser parser;
    private final PomSourceModelReader sourceReader;
    private final Path probeDirectory;

    public PlanningOverrideReviewer(FileSystemPort files, MavenPort maven, Path probeDirectory) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.maven = Objects.requireNonNull(maven, "maven must not be null");
        this.parser = new EffectivePomParser(files);
        this.sourceReader = new PomSourceModelReader(files);
        this.probeDirectory = Objects.requireNonNull(probeDirectory, "probeDirectory must not be null");
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, Path repository, String commitSha,
                                               UpdateLevel updateLevel) {
        return review(projects, List.of(), Map.of(), repository, commitSha, updateLevel,
                UpdateLevelPatternRules.empty());
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, Path repository, String commitSha,
                                               UpdateLevel updateLevel, UpdateLevelPatternRules patternRules) {
        return review(projects, List.of(), Map.of(), repository, commitSha, updateLevel, patternRules);
    }

    /**
     * Reviews overrides using the already analysed dependency trees and version
     * candidates.  All direct dependencies leading to one overridden artifact
     * are selected before the probe is run, so the effective POM is generated
     * once for the combined temporary change.
     */
    public PlanningOverrideReviewResult review(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commitSha, UpdateLevel updateLevel) {
        return review(projects, trees, versions, repository, commitSha, updateLevel,
                UpdateLevelPatternRules.empty());
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commitSha, UpdateLevel updateLevel,
            UpdateLevelPatternRules patternRules) {
        return review(projects, trees, versions, repository, commitSha, updateLevel, patternRules,
                RejectPatternRules.empty());
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commitSha, UpdateLevel updateLevel,
            UpdateLevelPatternRules patternRules, RejectPatternRules rejectRules) {
        LOG.info("Starting OverrideReview repository={} projects={}", repository,
                projects == null ? 0 : projects.size());
        List<OverrideReviewEntry> entries = new ArrayList<>();
        List<PlanItem> items = new ArrayList<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        Map<Path, Path> managementBackups = new java.util.LinkedHashMap<>();
        ReviewCache cache = new ReviewCache();
        List<PlanningProject> reviewProjects = (projects == null ? List.<PlanningProject>of() : projects).stream()
                .filter(project -> project.editable() && files.exists(project.pomPath())
                        && !files.isDirectory(project.pomPath()))
                .toList();
        Map<String, List<PlanningProject>> analysedProjects = indexProjects(projects);
        ReviewProgress progress = new ReviewProgress(estimateProbes(reviewProjects, repository, cache), reviewProjects.size());
        try {
            for (int projectIndex = 0; projectIndex < reviewProjects.size(); projectIndex++) {
                PlanningProject project = reviewProjects.get(projectIndex);
                progress.project(projectIndex + 1, project.projectId());
                ManagementReview management = reviewManagementOverrides(project, repository, commitSha,
                        managementBackups, progress, cache, analysedProjects);
                entries.addAll(management.entries());
                items.addAll(management.items());
                warnings.addAll(management.warnings());
                errors.addAll(management.errors());
                for (ParentPropertyDeclaration declaration : parentPropertyDeclarations(project, repository,
                        management.effective(), management.backups(), cache)) {
                    try {
                        ParentPropertyReview result = reviewParentProperty(project, declaration,
                                repository, commitSha, management.effective(), progress);
                        entries.addAll(result.entries());
                        items.addAll(result.items());
                        warnings.addAll(result.warnings());
                        errors.addAll(result.errors());
                    } catch (RuntimeException exception) {
                        errors.add(new PlanIssue("OVERRIDE_REVIEW_FAILED",
                                "projectId=" + project.projectId() + " property=" + declaration.propertyName()
                                        + " message=" + exception.getMessage()));
                    }
                }
            }
        } finally {
            restoreManagementBackups(managementBackups);
        }
        Map<String, PlanItem> uniqueItems = new java.util.LinkedHashMap<>();
        items.forEach(item -> uniqueItems.putIfAbsent(item.itemId(), item));
        items = new ArrayList<>(uniqueItems.values());
        items.sort(Comparator.comparing(PlanItem::itemId));
        LOG.info("Finished OverrideReview overrides={} redundant={} probes={}/{} warnings={} errors={}", entries.size(),
                items.size(), progress.completed(), progress.total(), warnings.size(), errors.size());
        List<StrategyDecision> decisions = items.stream().map(item -> decision(item, projects, repository)).toList();
        return new PlanningOverrideReviewResult(entries, decisions,
                List.copyOf(new LinkedHashSet<>(warnings)), List.copyOf(new LinkedHashSet<>(errors)));
    }

    private int estimateProbes(List<PlanningProject> projects, Path repository, ReviewCache cache) {
        int total = 0;
        for (PlanningProject project : projects) {
            Set<String> management = new LinkedHashSet<>();
            Path sourcePom = project.pomPath().toAbsolutePath().normalize();
            if (files.exists(sourcePom) && !files.isDirectory(sourcePom)
                    && hasPotentialInheritedManagement(project, sourcePom, cache)) {
                for (PomSourceModelReader.DependencyDefinition definition : readSourceModel(sourcePom, cache).dependencies()) {
                    if (definition.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                            && definition.groupId() != null && definition.artifactId() != null) {
                        management.add(sourcePom + "|" + definition.key());
                    }
                }
            }
            total += management.size();
            try {
                total += parentPropertyDeclarations(project, repository, project.effectivePom(), Map.of(), cache).stream()
                        .mapToInt(declaration -> declaration.sources().size()).sum();
            } catch (RuntimeException exception) {
                LOG.debug("Unable to estimate OverrideReview property probes projectId={}",
                        project.projectId(), exception);
            }
        }
        return total;
    }

    private final class ReviewProgress {
        private final int projectTotal;
        private int completed;
        private int total;

        private ReviewProgress(int total, int projectTotal) {
            this.total = total;
            this.projectTotal = projectTotal;
        }

        private void project(int index, String projectId) {
            LOG.info("OverrideReview project={}/{} projectId={} probesRemaining={}", index, projectTotal,
                    projectId, Math.max(total - completed, 0));
        }

        private void probe(String operation, String projectId, String target) {
            completed++;
            if (completed > total) total = completed;
            LOG.info("OverrideReview probe={}/{} remaining={} operation={} projectId={} target={}",
                    completed, total, Math.max(total - completed, 0), operation, projectId, target);
        }

        private int completed() {
            return completed;
        }

        private int total() {
            return total;
        }
    }

    private ManagementReview reviewManagementOverrides(PlanningProject project, Path repository,
            String commitSha, Map<Path, Path> backups, ReviewProgress progress, ReviewCache cache,
            Map<String, List<PlanningProject>> analysedProjects) {
        List<OverrideReviewEntry> entries = new ArrayList<>();
        List<PlanItem> items = new ArrayList<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        EffectivePom current = project.effectivePom();
        Set<String> reviewed = new LinkedHashSet<>();
        Path sourcePom = project.pomPath().toAbsolutePath().normalize();
        if (!files.exists(sourcePom) || files.isDirectory(sourcePom)
                || !hasPotentialInheritedManagement(project, sourcePom, cache)) {
            return new ManagementReview(entries, items, warnings, errors, current, Map.copyOf(backups));
        }
        PomSourceModelReader.Model source = readSourceModel(sourcePom, cache);
        for (PomSourceModelReader.DependencyDefinition definition : source.dependencies()) {
                if (definition.section() != VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                        || definition.groupId() == null || definition.artifactId() == null) continue;
                String key = definition.key();
                if (!reviewed.add(sourcePom.toAbsolutePath().normalize() + "|" + key)) continue;
                EffectivePom.Dependency effective = current.dependencyManagement().stream()
                        .filter(item -> item.key().equals(key))
                        .findFirst().orElse(null);
                // The effective POM provenance points to the local declaration
                // while the override is still present.  Therefore provenance
                // cannot be used to decide whether this declaration shadows a
                // parent/BOM.  The sandbox probe below is the authoritative
                // check: after removing the local entry Maven must restore the
                // same management entry from an inherited source.
                if (effective == null || effective.version() == null) continue;

                EffectivePom.Dependency inheritedFromAnalysedPom = inheritedManagementFromAnalysedPom(
                        project, definition, analysedProjects);
                if (inheritedFromAnalysedPom != null
                        && inheritedFromAnalysedPom.version() != null
                        && MavenVersionComparator.compareVersions(inheritedFromAnalysedPom.version(), effective.version()) >= 0) {
                    progress.probe("REMOVE_DEPENDENCY_MANAGEMENT", project.projectId(), key + " (cached-parent)");
                    String pomPath = repository.toAbsolutePath().normalize()
                            .relativize(sourcePom.toAbsolutePath().normalize()).toString().replace('\\', '/');
                    PlanItem item = managementRemovalItem(project, repository, sourcePom, definition, effective,
                            inheritedFromAnalysedPom, pomPath, commitSha);
                    items.add(item);
                    entries.add(new OverrideReviewEntry(project.projectId(), sourcePom.toString(),
                            definition.groupId(), definition.artifactId(), propertyName(definition.version()),
                            effective.version(), effective.version(), inheritedFromAnalysedPom.version(),
                            OverrideReviewStatus.REDUNDANT,
                            new PlanIssue("DEPENDENCY_MANAGEMENT_REDUNDANT", "projectId=" + project.projectId()
                                    + " library=" + key + " versionBefore=" + effective.version()
                                    + " versionAfter=" + inheritedFromAnalysedPom.version()), List.of(key)));
                    current = withoutManagement(current, key, inheritedFromAnalysedPom);
                    continue;
                }

                String original = files.readText(sourcePom, StandardCharsets.UTF_8);
                String originalHash = files.sha256(sourcePom);
                String without = removeManagementDependency(original, definition);
                if (original.equals(without)) continue;
                String beforeVersion = effective.version();
                String previousContent = original;
                Path output = probeDirectory.resolve("effective-pom-management-" + UUID.randomUUID() + ".xml");
                try {
                    progress.probe("REMOVE_DEPENDENCY_MANAGEMENT", project.projectId(), key);
                    files.createDirectories(probeDirectory);
                    if (!backups.containsKey(sourcePom)) {
                        Path backup = sourcePom.resolveSibling(sourcePom.getFileName() + ".scafix-management-" + UUID.randomUUID());
                        files.move(sourcePom, backup);
                        backups.put(sourcePom, backup);
                    }
                    files.writeBytes(sourcePom, without.getBytes(StandardCharsets.UTF_8));
                    var result = maven.generateEffectivePom(new MavenEffectivePomRequest(project.pomPath(), output));
                    if (!result.successful()) throw new PortException(PortException.Kind.PROCESS_FAILED,
                            "Maven failed to generate effective POM: " + result.processResult().stderr());
                    EffectivePom after = parser.parseModel(output, current.metadata(), current.pomChain());
                    EffectivePom.Dependency inherited = after.dependencyManagement().stream()
                            .filter(item -> item.key().equals(key)).findFirst().orElse(null);
                    if (inherited == null || inherited.version() == null
                            || MavenVersionComparator.compareVersions(inherited.version(), beforeVersion) < 0) {
                        files.writeBytes(sourcePom, previousContent.getBytes(StandardCharsets.UTF_8));
                        warnings.add(new PlanIssue("DEPENDENCY_MANAGEMENT_NOT_REDUNDANT",
                                "projectId=" + project.projectId() + " library=" + key
                                        + " versionBefore=" + beforeVersion
                                        + " versionAfter=" + (inherited == null ? null : inherited.version())));
                        continue;
                    }
                    String pomPath = repository.toAbsolutePath().normalize()
                            .relativize(sourcePom.toAbsolutePath().normalize()).toString().replace('\\', '/');
                    PlanItem item = managementRemovalItem(project, repository, sourcePom, definition, effective,
                            inherited, pomPath, commitSha);
                    items.add(item);
                    entries.add(new OverrideReviewEntry(project.projectId(), sourcePom.toString(),
                            definition.groupId(), definition.artifactId(), propertyName(definition.version()),
                            beforeVersion, beforeVersion, inherited.version(), OverrideReviewStatus.REDUNDANT,
                            new PlanIssue("DEPENDENCY_MANAGEMENT_REDUNDANT", "projectId=" + project.projectId()
                                    + " library=" + key + " versionBefore=" + beforeVersion
                                    + " versionAfter=" + inherited.version()), List.of(key)));
                    current = after;
                } catch (RuntimeException exception) {
                    files.writeBytes(sourcePom, previousContent.getBytes(StandardCharsets.UTF_8));
                    warnings.add(new PlanIssue("DEPENDENCY_MANAGEMENT_REVIEW_FAILED",
                            "projectId=" + project.projectId() + " library=" + key
                                    + " message=" + exception.getMessage()));
                } finally {
                    files.deleteIfExists(output);
                }
        }
        return new ManagementReview(entries, items, warnings, errors, current, Map.copyOf(backups));
    }

    private Map<String, List<PlanningProject>> indexProjects(List<PlanningProject> projects) {
        Map<String, List<PlanningProject>> result = new HashMap<>();
        if (projects == null) return result;
        for (PlanningProject project : projects) {
            result.computeIfAbsent(project.effectivePom().groupId() + ":" + project.effectivePom().artifactId(),
                    ignored -> new ArrayList<>()).add(project);
        }
        return result;
    }

    private EffectivePom.Dependency inheritedManagementFromAnalysedPom(PlanningProject project,
            PomSourceModelReader.DependencyDefinition definition, Map<String, List<PlanningProject>> projects) {
        List<String> coordinates = new ArrayList<>();
        if (project.effectivePom().parent() != null) coordinates.add(project.effectivePom().parent().key());
        if (definition.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                && "import".equalsIgnoreCase(definition.scope())
                && (definition.type() == null || "pom".equalsIgnoreCase(definition.type()))) {
            coordinates.add(definition.key());
        }
        for (String coordinate : coordinates) {
            for (PlanningProject candidate : projects.getOrDefault(coordinate, List.of())) {
                EffectivePom.Dependency inherited = candidate.effectivePom().dependencyManagement().stream()
                        .filter(item -> item.key().equals(definition.key()))
                        .findFirst().orElse(null);
                if (inherited != null && inherited.version() != null) return inherited;
            }
        }
        return null;
    }

    private PlanItem managementRemovalItem(PlanningProject project, Path repository, Path sourcePom,
            PomSourceModelReader.DependencyDefinition definition, EffectivePom.Dependency current,
            EffectivePom.Dependency inherited, String pomPath, String commitSha) {
        Map<String, String> details = new java.util.LinkedHashMap<>();
        details.put("operation", "REMOVE");
        if (inherited.versionLocation() != null && inherited.versionLocation().artifact() != null)
            details.put("sourceCoordinates", inherited.versionLocation().artifact());
        if (definition.version() != null && definition.version().startsWith("${"))
            details.put("propertyName", propertyName(definition.version()));
        EffectivePom.PomSource source = sourcePomCoordinates(sourcePom, project, repository);
        return new PlanItem(hash(pomPath + "|" + definition.key() + "|REMOVE_DEPENDENCY_MANAGEMENT").substring(0, 16),
                new PlanProject(source.groupId(), source.artifactId(), source.version(), pomPath),
                new PlanArtifact(definition.groupId(), definition.artifactId()), current.version(),
                inherited.version(), "REMOVE_DEPENDENCY_MANAGEMENT", null,
                files.sha256(sourcePom), commitSha, "PLANNED", List.of(), List.of(), details);
    }

    private EffectivePom withoutManagement(EffectivePom model, String key, EffectivePom.Dependency inherited) {
        List<EffectivePom.Dependency> management = new ArrayList<>();
        boolean replaced = false;
        for (EffectivePom.Dependency dependency : model.dependencyManagement()) {
            if (dependency.key().equals(key)) {
                if (!replaced) management.add(inherited);
                replaced = true;
            } else {
                management.add(dependency);
            }
        }
        return new EffectivePom(model.metadata(), model.groupId(), model.artifactId(), model.version(), model.parent(),
                model.dependencies(), management, model.pomChain(), model.repositories());
    }

    private boolean hasPotentialInheritedManagement(PlanningProject project, Path sourcePom, ReviewCache cache) {
        if (project.effectivePom().parent() != null) return true;
        return readSourceModel(sourcePom, cache).dependencies().stream()
                .anyMatch(definition -> definition.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                        && "import".equalsIgnoreCase(definition.scope())
                        && (definition.type() == null || "pom".equalsIgnoreCase(definition.type())));
    }

    private EffectivePom.PomSource sourcePomCoordinates(Path sourcePom, PlanningProject project, Path repository) {
        Path normalized = sourcePom.toAbsolutePath().normalize();
        return project.effectivePom().pomChain().stream()
                .filter(source -> {
                    Path path = resolveLocalPom(repository.toAbsolutePath().normalize(), source.pomPath());
                    return path != null && path.toAbsolutePath().normalize().equals(normalized);
                })
                .findFirst()
                .orElse(new EffectivePom.PomSource(project.effectivePom().groupId(),
                        project.effectivePom().artifactId(), project.effectivePom().version(),
                        repository.toAbsolutePath().normalize().relativize(normalized).toString(),
                        files.sha256(normalized), files.lastModified(normalized), true));
    }

    private void restoreManagementBackups(Map<Path, Path> backups) {
        List<Map.Entry<Path, Path>> moved = new ArrayList<>(backups.entrySet());
        java.util.Collections.reverse(moved);
        for (Map.Entry<Path, Path> entry : moved) {
            try {
                files.deleteIfExists(entry.getKey());
                files.move(entry.getValue(), entry.getKey());
            } catch (RuntimeException exception) {
                LOG.error("Unable to restore POM after dependency management review path={}", entry.getKey(), exception);
            }
        }
    }

    /**
     * Returns only direct dependencies that lead through the analysed trees to
     * an application-owned CVE override.  This set is used to populate the
     * version cache before review; unrelated transitive and managed entries
     * must not trigger repository lookups.
     */
    public Set<String> versionKeysForReview(List<PlanningProject> projects, List<ProjectTree> trees) {
        // Override review no longer performs direct-dependency probing. Version
        // metadata is collected by the normal planning pipeline; this method
        // remains as a compatibility hook for callers that build the catalog.
        return Set.of();
    }

    private static StrategyDecision decision(PlanItem item, List<PlanningProject> projects, Path repository) {
        PlanningStrategy strategy = PlanningStrategy.valueOf(item.strategy());
        Path absolutePom = repository.resolve(item.project().pomPath()).toAbsolutePath().normalize();
        PlanningProject target = (projects == null ? List.<PlanningProject>of() : projects).stream()
                .filter(project -> project.pomPath().toAbsolutePath().normalize().equals(absolutePom))
                .findFirst().orElseGet(() -> new PlanningProject(item.project().groupId() + ":"
                        + item.project().artifactId(), absolutePom,
                        new EffectivePom(new EffectivePom.Metadata(item.pomSha256() == null ? "unknown" : item.pomSha256(),
                                Instant.EPOCH), item.project().groupId(), item.project().artifactId(),
                                item.project().version(), null, List.of(), List.of(), List.of()), true));
        String propertyName = item.details().get("propertyName");
        if (strategy == PlanningStrategy.CVE_OVERRIDE) {
            propertyName = item.details().getOrDefault("propertyName",
                    "cve-override." + item.artifact().artifactId() + ".version");
        }
        List<String> targetElements = switch (strategy) {
            case DIRECT_DEPENDENCY -> List.of("/project/dependencies/dependency/version");
            case DEPENDENCY_MANAGEMENT -> List.of("/project/dependencyManagement/dependencies/dependency/version");
            case REMOVE_DEPENDENCY_MANAGEMENT -> List.of("/project/dependencyManagement/dependencies/dependency");
            case PROPERTY, PARENT_PROPERTY_OVERRIDE, REMOVE_PROPERTY ->
                    List.of("/project/properties/" + propertyName);
            case CVE_OVERRIDE -> List.of(
                    "/project/dependencyManagement/dependencies/dependency",
                    "/project/properties/" + propertyName);
            case UPGRADE_PARENT -> List.of("/project/parent/version");
            case UPGRADE_EXT_PARENT -> List.of("/project/parent/version");
        };
        List<String> libraries = item.details().containsKey("affectedDependencies")
                ? java.util.Arrays.stream(item.details().get("affectedDependencies").split(","))
                        .filter(value -> !value.isBlank()).map(value -> value + ":" + item.currentVersion()).toList()
                : List.of(item.artifact().groupId() + ":" + item.artifact().artifactId() + ":" + item.currentVersion());
        List<String> cves = item.details().containsKey("affectedCves")
                ? java.util.Arrays.stream(item.details().get("affectedCves").split(","))
                        .filter(value -> !value.isBlank()).toList() : List.of();
        return new StrategyDecision(strategy, target, item.artifact(), item.currentVersion(), item.targetVersion(),
                targetElements, propertyName, section(strategy, target.effectivePom(), item.artifact()),
                libraries, cves, List.of(), item.details(), item.warnings());
    }

    private static VersionSource.SourceSection section(PlanningStrategy strategy, EffectivePom pom,
                                                       PlanArtifact artifact) {
        return switch (strategy) {
            case DIRECT_DEPENDENCY -> VersionSource.SourceSection.DEPENDENCIES;
            case DEPENDENCY_MANAGEMENT, REMOVE_DEPENDENCY_MANAGEMENT, CVE_OVERRIDE ->
                    VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
            case UPGRADE_PARENT -> VersionSource.SourceSection.UNKNOWN;
            case UPGRADE_EXT_PARENT -> VersionSource.SourceSection.UNKNOWN;
            case PROPERTY, PARENT_PROPERTY_OVERRIDE, REMOVE_PROPERTY ->
                    pom.dependencies().stream().anyMatch(item -> item.key().equals(artifact.groupId() + ":"
                            + artifact.artifactId())) ? VersionSource.SourceSection.DEPENDENCIES
                            : VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
        };
    }

    private PlanItem parentPropertyRemovalItem(ParentPropertyDeclaration declaration,
                                               PropertySource source, String currentVersion, String targetVersion,
                                               String pomSha256, Path repository, String commitSha) {
        Path repositoryRoot = repository.toAbsolutePath().normalize();
        Path absolutePom = source.pomPath().toAbsolutePath().normalize();
        String pomPath = repositoryRoot.relativize(absolutePom).toString().replace('\\', '/');
        EffectivePom.Dependency affected = declaration.dependencies().get(0);
        Map<String, String> details = new java.util.LinkedHashMap<>();
        details.put("propertyName", declaration.propertyName());
        details.put("operation", "REMOVE");
        details.put("localPropertyValue", source.localValue());
        details.put("affectedDependencies", declaration.dependencies().stream()
                .map(EffectivePom.Dependency::key).distinct().sorted()
                .collect(java.util.stream.Collectors.joining(",")));
        return new PlanItem(hash(pomPath + "|" + declaration.propertyName() + "|REMOVE_PROPERTY")
                        .substring(0, 16),
                new PlanProject(source.coordinates().groupId(), source.coordinates().artifactId(),
                        source.coordinates().version(), pomPath),
                new PlanArtifact(affected.groupId(), affected.artifactId()), currentVersion, targetVersion,
                "REMOVE_PROPERTY", null, pomSha256, commitSha,
                "PLANNED", List.of(), List.of(), details);
    }

    /**
     * Tries removing matching local property declarations from the project down
     * its editable parent chain. A successful removal remains active during the
     * next probe, so each level is checked against the value inherited from the
     * level immediately above it.
     */
    private ParentPropertyReview reviewParentProperty(PlanningProject project,
                                                       ParentPropertyDeclaration declaration,
                                                       Path repository, String commitSha,
                                                       EffectivePom initialModel,
                                                       ReviewProgress progress) {
        List<OverrideReviewEntry> entries = new ArrayList<>();
        List<PlanItem> items = new ArrayList<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        Map<Path, Path> backups = new java.util.LinkedHashMap<>();
        Map<Path, String> originalHashes = new java.util.HashMap<>();
        List<Path> outputs = new ArrayList<>();
        EffectivePom currentModel = initialModel == null ? project.effectivePom() : initialModel;
        try {
            files.createDirectories(probeDirectory);
            for (PropertySource source : declaration.sources()) {
                Map<String, String> beforeVersions = resolvedVersions(currentModel, declaration.dependencies());
                if (beforeVersions.values().stream().anyMatch(Objects::isNull)) {
                    recordPropertyReview(declaration, source, OverrideReviewStatus.INCONCLUSIVE,
                            null, null, entries, warnings, errors);
                    break;
                }

                String original = files.readText(source.pomPath(), StandardCharsets.UTF_8);
                originalHashes.putIfAbsent(source.pomPath(), files.sha256(source.pomPath()));
                String withoutProperty = removeLocalProperty(original, declaration.propertyName());
                if (original.equals(withoutProperty)) {
                    recordPropertyReview(declaration, source, OverrideReviewStatus.INCONCLUSIVE,
                            firstVersion(beforeVersions), null, entries, warnings, errors);
                    break;
                }
                if (!backups.containsKey(source.pomPath())) {
                    Path backup = source.pomPath().resolveSibling(source.pomPath().getFileName()
                            + ".scafix-property-" + UUID.randomUUID());
                    files.move(source.pomPath(), backup);
                    backups.put(source.pomPath(), backup);
                }
                files.writeBytes(source.pomPath(), withoutProperty.getBytes(StandardCharsets.UTF_8));

                Path output = probeDirectory.resolve("effective-pom-property-" + UUID.randomUUID() + ".xml");
                outputs.add(output);
                EffectivePom effectiveAfter;
                try {
                    progress.probe("REMOVE_PROPERTY", project.projectId(), declaration.propertyName());
                    var effectiveResult = maven.generateEffectivePom(
                            new MavenEffectivePomRequest(project.pomPath(), output));
                    if (!effectiveResult.successful()) throw new PortException(PortException.Kind.PROCESS_FAILED,
                            "Maven failed to generate effective POM: " + effectiveResult.processResult().stderr());
                    effectiveAfter = parser.parseModel(output, project.effectivePom().metadata(),
                            project.effectivePom().pomChain());
                } catch (PortException exception) {
                    if (exception.kind() != PortException.Kind.PROCESS_FAILED) throw exception;
                    recordUnresolvedParentProperty(declaration, source, firstVersion(beforeVersions),
                            exception.kind().name(), entries, warnings);
                    break;
                }
                Map<String, String> afterVersions = resolvedVersions(effectiveAfter, declaration.dependencies());
                if (afterVersions.values().stream().anyMatch(Objects::isNull)) {
                    recordPropertyReview(declaration, source, OverrideReviewStatus.INCONCLUSIVE,
                            firstVersion(beforeVersions), firstVersion(afterVersions), entries, warnings, errors);
                    break;
                }

                boolean downgrade = beforeVersions.entrySet().stream().anyMatch(entry ->
                        MavenVersionComparator.compareVersions(afterVersions.get(entry.getKey()), entry.getValue()) < 0);
                if (downgrade) {
                    recordPropertyReview(declaration, source, OverrideReviewStatus.KEEP,
                            firstVersion(beforeVersions), firstVersion(afterVersions), entries, warnings, errors);
                    break;
                }

                String currentVersion = firstVersion(beforeVersions);
                String targetVersion = firstVersion(afterVersions);
                items.add(parentPropertyRemovalItem(declaration, source, currentVersion,
                        targetVersion, originalHashes.get(source.pomPath()), repository, commitSha));
                recordPropertyReview(declaration, source, OverrideReviewStatus.REDUNDANT,
                        currentVersion, targetVersion, entries, warnings, errors);
                currentModel = effectiveAfter;
            }
        } catch (PortException exception) {
            errors.add(new PlanIssue("PARENT_PROPERTY_REVIEW_FAILED",
                    "projectId=" + project.projectId() + " property=" + declaration.propertyName()
                            + " message=" + exception.getMessage()));
        } finally {
            try {
                List<Map.Entry<Path, Path>> moved = new ArrayList<>(backups.entrySet());
                java.util.Collections.reverse(moved);
                for (Map.Entry<Path, Path> backup : moved) {
                    files.deleteIfExists(backup.getKey());
                    files.move(backup.getValue(), backup.getKey());
                }
                outputs.forEach(files::deleteIfExists);
            } catch (RuntimeException restoreFailure) {
                throw new PortException(PortException.Kind.IO,
                        "Unable to restore POM after parent property review: " + project.pomPath(), restoreFailure);
            }
        }
        return new ParentPropertyReview(entries, items, warnings, errors);
    }

    private static Map<String, String> resolvedVersions(EffectivePom pom,
                                                        List<EffectivePom.Dependency> dependencies) {
        Map<String, String> result = new java.util.LinkedHashMap<>();
        dependencies.stream().map(EffectivePom.Dependency::key).distinct().sorted()
                .forEach(key -> result.put(key, resolvedVersion(pom, key)));
        return result;
    }

    private static String firstVersion(Map<String, String> versions) {
        return versions.values().stream().filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static void recordPropertyReview(ParentPropertyDeclaration declaration,
                                            PropertySource source, OverrideReviewStatus status,
                                            String before, String after, List<OverrideReviewEntry> entries,
                                            List<PlanIssue> warnings, List<PlanIssue> errors) {
        EffectivePom.Dependency affected = declaration.dependencies().get(0);
        String ownerId = source.coordinates().groupId() + ":" + source.coordinates().artifactId()
                + ":" + source.coordinates().version();
        String reason = status == OverrideReviewStatus.INCONCLUSIVE ? "PARENT_PROPERTY_VALUE_UNRESOLVED"
                : status == OverrideReviewStatus.REDUNDANT ? "PARENT_PROPERTY_OVERRIDE_REDUNDANT"
                : "PARENT_PROPERTY_OVERRIDE_NEWER";
        PlanIssue issue = new PlanIssue(reason, "projectId=" + ownerId + " property="
                + declaration.propertyName() + " versionBefore=" + before + " versionAfter=" + after
                + (status == OverrideReviewStatus.REDUNDANT ? " strategy=REMOVE_PROPERTY" : ""));
        entries.add(new OverrideReviewEntry(ownerId, source.pomPath().toString(), affected.groupId(),
                affected.artifactId(), declaration.propertyName(), before, before, after, status, issue,
                declaration.dependencies().stream().map(EffectivePom.Dependency::key).toList()));
        if (status == OverrideReviewStatus.INCONCLUSIVE) errors.add(issue);
        else warnings.add(issue);
    }

    private static void recordUnresolvedParentProperty(ParentPropertyDeclaration declaration,
            PropertySource source, String before, String cause, List<OverrideReviewEntry> entries,
            List<PlanIssue> warnings) {
        EffectivePom.Dependency affected = declaration.dependencies().get(0);
        String ownerId = source.coordinates().groupId() + ":" + source.coordinates().artifactId()
                + ":" + source.coordinates().version();
        String message = "projectId=" + ownerId + " property=" + declaration.propertyName()
                + " sourcePom=" + source.pomPath()
                + " could not resolve effective POM after temporary property removal; property is kept"
                + (cause == null || cause.isBlank() ? "" : " failureKind=" + cause);
        PlanIssue issue = new PlanIssue("PARENT_PROPERTY_VALUE_UNRESOLVED", message);
        entries.add(new OverrideReviewEntry(ownerId, source.pomPath().toString(), affected.groupId(),
                affected.artifactId(), declaration.propertyName(), before, before, null,
                OverrideReviewStatus.INCONCLUSIVE, issue,
                declaration.dependencies().stream().map(EffectivePom.Dependency::key).toList()));
        warnings.add(issue);
    }

    private static String removeLocalProperty(String xml, String propertyName) {
        Matcher section = Pattern.compile("<properties\\b[^>]*>(.*?)</properties>", Pattern.DOTALL).matcher(xml);
        if (!section.find()) return xml;
        String body = section.group(1);
        Pattern property = Pattern.compile("(<" + Pattern.quote(propertyName)
                + "\\b[^>]*>\\s*)[^<]*(\\s*</" + Pattern.quote(propertyName) + "\\s*>)", Pattern.DOTALL);
        Matcher match = property.matcher(body);
        if (!match.find()) return xml;
        String updatedBody = match.replaceFirst("");
        return xml.substring(0, section.start(1)) + updatedBody + xml.substring(section.end(1));
    }

    private static String removeManagementDependency(String xml,
            PomSourceModelReader.DependencyDefinition definition) {
        Matcher management = DEPENDENCY_MANAGEMENT.matcher(xml);
        StringBuffer result = new StringBuffer();
        boolean removed = false;
        while (management.find()) {
            String section = management.group();
            Matcher dependency = DEPENDENCY.matcher(section);
            StringBuffer changedSection = new StringBuffer();
            boolean changed = false;
            while (dependency.find()) {
                String block = dependency.group();
                if (!changed && matchesDefinition(block, definition)) {
                    dependency.appendReplacement(changedSection, "");
                    changed = true;
                    removed = true;
                } else {
                    dependency.appendReplacement(changedSection, Matcher.quoteReplacement(block));
                }
            }
            dependency.appendTail(changedSection);
            management.appendReplacement(result, Matcher.quoteReplacement(changed ? changedSection.toString() : section));
        }
        management.appendTail(result);
        return removed ? result.toString() : xml;
    }

    private static boolean matchesDefinition(String block, PomSourceModelReader.DependencyDefinition definition) {
        return definition.key().equals(coordinate(block))
                && Objects.equals(definition.version(), optionalValue(block, "version"))
                && Objects.equals(blankToNull(definition.scope()), optionalValue(block, "scope"))
                && Objects.equals(blankToNull(definition.type()), optionalValue(block, "type"))
                && Objects.equals(blankToNull(definition.classifier()), optionalValue(block, "classifier"));
    }

    private static String coordinate(String block) {
        Matcher group = GROUP.matcher(block);
        Matcher artifact = ARTIFACT.matcher(block);
        return group.find() && artifact.find() ? group.group(1).trim() + ":" + artifact.group(1).trim() : "";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String optionalValue(String block, String element) {
        Matcher matcher = Pattern.compile("<" + element + "\\b[^>]*>\\s*([^<]+?)\\s*</" + element + "\\s*>")
                .matcher(block);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private record ParentPropertyDeclaration(String propertyName, List<EffectivePom.Dependency> dependencies,
                                             List<PropertySource> sources) { }

    private record PropertySource(EffectivePom.PomSource coordinates, Path pomPath, String localValue) { }

    private record ParentPropertyReview(List<OverrideReviewEntry> entries, List<PlanItem> items,
                                       List<PlanIssue> warnings, List<PlanIssue> errors) {
        private ParentPropertyReview {
            entries = List.copyOf(entries);
            items = List.copyOf(items);
            warnings = List.copyOf(warnings);
            errors = List.copyOf(errors);
        }
    }

    private record ManagementReview(List<OverrideReviewEntry> entries, List<PlanItem> items,
                                    List<PlanIssue> warnings, List<PlanIssue> errors,
                                    EffectivePom effective, Map<Path, Path> backups) {
        private ManagementReview {
            entries = List.copyOf(entries);
            items = List.copyOf(items);
            warnings = List.copyOf(warnings);
            errors = List.copyOf(errors);
        }
    }

    private static String resolvedVersion(EffectivePom pom, String key) {
        return java.util.stream.Stream.concat(pom.dependencies().stream(), pom.dependencyManagement().stream())
                .filter(item -> item.key().equals(key))
                .map(EffectivePom.Dependency::version).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private List<ParentPropertyDeclaration> parentPropertyDeclarations(PlanningProject project, Path repository,
                                                                        EffectivePom reviewedModel,
                                                                        Map<Path, Path> managementBackups,
                                                                        ReviewCache cache) {
        EffectivePom pom = reviewedModel == null ? project.effectivePom() : reviewedModel;
        String cacheKey = declarationCacheKey(project, repository, pom, managementBackups);
        List<ParentPropertyDeclaration> cached = cache.declarations.get(cacheKey);
        if (cached != null) return cached;
        Map<String, List<EffectivePom.Dependency>> dependencies = new java.util.LinkedHashMap<>();
        Map<String, EffectivePom.Dependency> effectiveDependencies = new java.util.LinkedHashMap<>();
        Map<String, List<PropertySource>> propertySources = new java.util.LinkedHashMap<>();
        Set<String> localPropertyNames = new LinkedHashSet<>();
        for (Path sourcePom : localSourcePoms(project, repository)) {
            if (!files.exists(sourcePom) || files.isDirectory(sourcePom)) continue;
            // Only declarations from the source POM are candidates for
            // REMOVE_PROPERTY.  The effective POM is used for provenance and
            // resolved values, never for discovering editable declarations.
            localPropertyNames.addAll(readSourceModel(sourcePom, cache).properties().keySet());
        }
        localPropertyNames.forEach(property -> propertySources.put(property,
                propertySources(project, repository, property, cache).stream().distinct().toList()));
        if (propertySources.isEmpty()) {
            cache.declarations.put(cacheKey, List.of());
            return List.of();
        }
        java.util.stream.Stream.concat(pom.dependencies().stream(), pom.dependencyManagement().stream())
                .forEach(dependency -> {
                    effectiveDependencies.putIfAbsent(dependency.key(), dependency);
                    if (dependency.versionProperty() != null
                            && propertySources.containsKey(dependency.versionProperty())
                            && hasVersionProvenance(dependency, propertySources.get(dependency.versionProperty())))
                        dependencies.computeIfAbsent(dependency.versionProperty(), ignored -> new ArrayList<>())
                                .add(dependency);
                });
        for (Path sourcePom : localSourcePoms(project, repository)) {
            if (!files.exists(sourcePom)) continue;
            Path sourceForDefinitions = managementBackups.getOrDefault(sourcePom, sourcePom);
            for (PomSourceModelReader.DependencyDefinition definition : readSourceModel(sourceForDefinitions, cache).dependencies()) {
                String property = propertyName(definition.version());
                EffectivePom.Dependency effective = effectiveDependencies.get(definition.key());
                if (property != null && propertySources.containsKey(property) && effective != null
                        && hasVersionProvenance(effective, propertySources.get(property)))
                    dependencies.computeIfAbsent(property, ignored -> new ArrayList<>()).add(effective);
            }
        }
        List<ParentPropertyDeclaration> result = new ArrayList<>();
        for (Map.Entry<String, List<EffectivePom.Dependency>> entry : dependencies.entrySet()) {
            String property = entry.getKey();
            if (!propertySources.containsKey(property)) continue;
            List<EffectivePom.Dependency> affected = entry.getValue().stream().distinct()
                    .sorted(Comparator.comparing(EffectivePom.Dependency::key)).toList();
            List<PropertySource> sources = propertySources.getOrDefault(property, List.of()).stream()
                    .distinct().toList();
            if (sources.isEmpty()) continue;
            result.add(new ParentPropertyDeclaration(property, affected, sources));
        }
        result.sort(Comparator.comparing(ParentPropertyDeclaration::propertyName));
        List<ParentPropertyDeclaration> declarations = List.copyOf(result);
        cache.declarations.put(cacheKey, declarations);
        return declarations;
    }

    private static boolean hasVersionProvenance(EffectivePom.Dependency dependency,
                                                 List<PropertySource> sources) {
        // Maven's verbose effective POM is the authoritative indication that
        // the dependency's resolved version has a source outside the local
        // declaration. Without it, a local property alone is not evidence of
        // a shadowed parent/BOM property and must not trigger a second probe.
        return dependency.versionLocation() != null || sources.size() > 1;
    }

    private List<Path> localSourcePoms(PlanningProject project, Path repository) {
        Path root = repository.toAbsolutePath().normalize();
        LinkedHashSet<Path> result = new LinkedHashSet<>();
        for (EffectivePom.PomSource source : project.effectivePom().pomChain()) {
            if (!source.local() || source.pomPath() == null) continue;
            Path path = resolveLocalPom(root, source.pomPath());
            if (path != null) result.add(path);
        }
        Path own = project.pomPath().toAbsolutePath().normalize();
        if (own.startsWith(root)) result.add(own);
        return List.copyOf(result);
    }

    private static String propertyName(String expression) {
        if (expression == null) return null;
        Matcher matcher = Pattern.compile("^\\$\\{([^{}]+)}$").matcher(expression.trim());
        return matcher.matches() ? matcher.group(1).trim() : null;
    }

    private List<PropertySource> propertySources(PlanningProject project, Path repository, String propertyName,
                                                 ReviewCache cache) {
        Path repositoryRoot = repository.toAbsolutePath().normalize();
        Path projectPom = project.pomPath().toAbsolutePath().normalize();
        List<PropertySource> result = new ArrayList<>();
        Set<Path> seen = new java.util.HashSet<>();
        for (EffectivePom.PomSource source : project.effectivePom().pomChain()) {
            if (!source.local() || source.pomPath() == null) continue;
            Path sourcePom = resolveLocalPom(repositoryRoot, source.pomPath());
            if (sourcePom == null || !seen.add(sourcePom) || !files.exists(sourcePom)) continue;
            PomSourceModelReader.Model sourceModel = readSourceModel(sourcePom, cache);
            PomSourceModelReader.PropertyDefinition property = sourceModel.properties().get(propertyName);
            if (property != null)
                result.add(new PropertySource(source, sourcePom, property.value()));
        }
        if (!seen.contains(projectPom) && files.exists(projectPom)
                && readSourceModel(projectPom, cache).properties().containsKey(propertyName)
                && projectPom.startsWith(repositoryRoot)) {
            String relative = repositoryRoot.relativize(projectPom).toString().replace('\\', '/');
            EffectivePom.PomSource source = new EffectivePom.PomSource(project.effectivePom().groupId(),
                    project.effectivePom().artifactId(), project.effectivePom().version(), relative,
                    files.sha256(projectPom), files.lastModified(projectPom), true);
            result.add(0, new PropertySource(source, projectPom,
                    readSourceModel(projectPom, cache).properties().get(propertyName).value()));
        }
        if (result.size() > 1 && !result.get(0).pomPath().equals(projectPom)) {
            PropertySource current = result.stream().filter(source -> source.pomPath().equals(projectPom))
                    .findFirst().orElse(null);
            if (current != null) {
                result.remove(current);
                result.add(0, current);
            }
        }
        return List.copyOf(result);
    }

    private static Path resolveLocalPom(Path repositoryRoot, String value) {
        try {
            Path path = Path.of(value);
            Path absolute = (path.isAbsolute() ? path : repositoryRoot.resolve(path)).toAbsolutePath().normalize();
            return absolute.startsWith(repositoryRoot) ? absolute : null;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private PomSourceModelReader.Model readSourceModel(Path pom, ReviewCache cache) {
        String key = fileCacheKey(pom);
        PomSourceModelReader.Model cached = cache.sourceModels.get(key);
        if (cached != null) return cached;
        PomSourceModelReader.Model model = sourceReader.read(pom);
        cache.sourceModels.put(key, model);
        return model;
    }

    private Map<String, String> localProperties(Path pom, ReviewCache cache) {
        String key = fileCacheKey(pom);
        Map<String, String> cached = cache.properties.get(key);
        if (cached != null) return cached;
        try {
            String xml = files.readText(pom, StandardCharsets.UTF_8);
            Matcher properties = Pattern.compile("<properties\\b[^>]*>(.*?)</properties>", Pattern.DOTALL).matcher(xml);
            if (!properties.find()) {
                cache.properties.put(key, Map.of());
                return Map.of();
            }
            Map<String, String> result = new java.util.LinkedHashMap<>();
            Matcher property = Pattern.compile("<([A-Za-z_][A-Za-z0-9_.-]*)>\\s*([^<]*?)\\s*</\\1>")
                    .matcher(properties.group(1));
            while (property.find()) result.put(property.group(1), property.group(2).trim());
            Map<String, String> immutable = Map.copyOf(result);
            cache.properties.put(key, immutable);
            return immutable;
        } catch (Exception exception) {
            cache.properties.put(key, Map.of());
            return Map.of();
        }
    }

    private String declarationCacheKey(PlanningProject project, Path repository,
                                       EffectivePom reviewedModel, Map<Path, Path> backups) {
        StringBuilder key = new StringBuilder(project.pomPath().toAbsolutePath().normalize().toString())
                .append('|').append(reviewedModel == null ? "" : reviewedModel.metadata().hash());
        for (Path sourcePom : localSourcePoms(project, repository)) {
            Path snapshot = sourcePom;
            if (!files.exists(snapshot)) snapshot = backups.getOrDefault(sourcePom, sourcePom);
            key.append('|').append(fileCacheKey(snapshot));
        }
        return key.toString();
    }

    private String fileCacheKey(Path pom) {
        Path normalized = pom.toAbsolutePath().normalize();
        if (!files.exists(normalized) || files.isDirectory(normalized)) return normalized + "|missing";
        return normalized + "|" + files.sha256(normalized);
    }

    private static final class ReviewCache {
        private final Map<String, PomSourceModelReader.Model> sourceModels = new java.util.HashMap<>();
        private final Map<String, Map<String, String>> properties = new java.util.HashMap<>();
        private final Map<String, List<ParentPropertyDeclaration>> declarations = new java.util.HashMap<>();
    }

    private static String hash(String value) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }

}
