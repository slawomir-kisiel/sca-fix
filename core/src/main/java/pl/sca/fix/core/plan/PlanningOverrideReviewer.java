package pl.sca.fix.core.plan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.EffectivePomParser;
import pl.sca.fix.core.maven.MavenVersionComparator;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.maven.MavenProjectStateProvider;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.UpdateLevel;

/**
 * Reviews source POM declarations in a cumulative sandbox.
 *
 * <p>The effective POM is used for provenance and validation. Candidates are
 * taken from source POMs, so only explicitly declared properties and
 * dependency-management entries can be removed.</p>
 */
public final class PlanningOverrideReviewer {
    private static final Logger LOG = LoggerFactory.getLogger(PlanningOverrideReviewer.class);

    private final FileSystemPort files;
    private final MavenPort maven;
    private final EffectivePomParser parser;
    private final PomSourceModelReader reader;
    private final MavenProjectStateProvider projectStates;
    private final PomEditor editor;
    private final Path probe;
    private PlanningSourceTransaction activeTransaction;

    /** Creates a reviewer using the filesystem, Maven adapter and sandbox directory. */
    public PlanningOverrideReviewer(FileSystemPort files, MavenPort maven, Path probe) {
        this(files, maven, probe, null);
    }

    public PlanningOverrideReviewer(FileSystemPort files, MavenPort maven, Path probe,
            MavenProjectStateProvider projectStates) {
        this.files = Objects.requireNonNull(files);
        this.maven = Objects.requireNonNull(maven);
        this.probe = Objects.requireNonNull(probe);
        this.parser = new EffectivePomParser(files);
        this.reader = new PomSourceModelReader(files, true);
        this.projectStates = projectStates;
        this.editor = new PomEditor(files);
    }

    private PomSourceModelReader.Model sourceModel(Path path) {
        return projectStates == null ? reader.read(path) : projectStates.sourceModel(path);
    }

    /** Reviews overrides with default pattern and rejection rules. */
    public PlanningOverrideReviewResult review(
            List<PlanningProject> projects, Path repository, String commit, UpdateLevel level) {
        return review(projects, List.of(), Map.of(), repository, commit, level,
                UpdateLevelPatternRules.empty(), RejectPatternRules.empty());
    }

    /** Reviews overrides with caller-provided version pattern rules. */
    public PlanningOverrideReviewResult review(
            List<PlanningProject> projects, Path repository, String commit,
            UpdateLevel level, UpdateLevelPatternRules patterns) {
        return review(projects, List.of(), Map.of(), repository, commit, level,
                patterns, RejectPatternRules.empty());
    }

    /** Reviews overrides using cached versions and project dependency trees. */
    public PlanningOverrideReviewResult review(
            List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commit, UpdateLevel level) {
        return review(projects, trees, versions, repository, commit, level,
                UpdateLevelPatternRules.empty(), RejectPatternRules.empty());
    }

    /** Reviews overrides with cached versions and version pattern rules. */
    public PlanningOverrideReviewResult review(
            List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commit, UpdateLevel level,
            UpdateLevelPatternRules patterns) {
        return review(projects, trees, versions, repository, commit, level,
                patterns, RejectPatternRules.empty());
    }

    /** Reviews overrides with version and rejection filters. */
    public PlanningOverrideReviewResult review(
            List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commit, UpdateLevel level,
            UpdateLevelPatternRules patterns, RejectPatternRules rejects) {
        return review(projects, trees, versions, repository, commit, level,
                patterns, rejects, CustomUpdateLevelRules.empty());
    }

    /** Executes the complete cumulative override-review workflow. */
    public PlanningOverrideReviewResult review(
            List<PlanningProject> input, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commit, UpdateLevel level,
            UpdateLevelPatternRules patterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules) {
        return review(input, trees, versions, repository, commit, level, patterns, rejects, customRules, null);
    }

    /**
     * Executes review while retaining accepted source edits in the supplied
     * transaction for the following planning stage. The caller owns the
     * final commit or rollback of that transaction.
     */
    public PlanningOverrideReviewResult review(
            List<PlanningProject> input, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            Path repository, String commit, UpdateLevel level,
            UpdateLevelPatternRules patterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules, PlanningSourceTransaction transaction) {
        List<PlanningProject> projects = selectProjects(input);
        Map<String, PlanningProject> byId = indexProjects(projects);
        Map<Path, EffectivePom> models = indexModels(projects);
        Map<Path, String> backups = new LinkedHashMap<>();
        List<StrategyDecision> decisions = new ArrayList<>();
        List<OverrideReviewEntry> entries = new ArrayList<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();

        PlanningSourceTransaction previousTransaction = activeTransaction;
        activeTransaction = transaction;
        try {
            LOG.info("OverrideReview stage=REMOVE_VERSION projects={}", projects.size());
            removeVersions(projects, repository, commit, models, versions, level, patterns,
                    rejects, customRules, backups, decisions, entries, warnings);

            LOG.info("OverrideReview stage=REMOVE_PROPERTY projects={}", projects.size());
            removeProperties(projects, byId, repository, commit, models, versions, level,
                    patterns, rejects, customRules, backups, decisions, entries, warnings);

            LOG.info("OverrideReview stage=REMOVE_DEPENDENCY_MANAGEMENT projects={}", projects.size());
            removeManagement(projects, byId, repository, commit, models, versions, level,
                    patterns, rejects, customRules, backups, decisions, entries, warnings);
        } catch (RuntimeException exception) {
            errors.add(new PlanIssue("OVERRIDE_REVIEW_FAILED", safe(exception)));
        } finally {
            if (transaction == null) restore(backups, errors);
            try {
                files.deleteIfExists(probe);
            } catch (RuntimeException ignored) {
                // Cleanup must not hide the review result.
            }
            activeTransaction = previousTransaction;
        }

        Map<String, StrategyDecision> unique = new LinkedHashMap<>();
        decisions.forEach(decision -> unique.putIfAbsent(decisionKey(decision), decision));
        LOG.info("OverrideReview finished decisions={} warnings={} errors={}",
                unique.size(), warnings.size(), errors.size());
        return new PlanningOverrideReviewResult(
                entries,
                List.copyOf(unique.values()),
                List.copyOf(new LinkedHashSet<>(warnings)),
                List.copyOf(new LinkedHashSet<>(errors)));
    }

    /** Reviews using the shared CVE policy assembled for the whole pipeline. */
    public PlanningOverrideReviewResult review(List<PlanningProject> input, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, Path repository, String commit,
            PipelineVersionPolicy policy, PlanningSourceTransaction transaction) {
        Objects.requireNonNull(policy, "policy must not be null");
        PipelineVersionPolicy.ReviewPolicy review = policy.cveReviewPolicy();
        return review(input, trees, versions, repository, commit, review.updateLevel(),
                review.patterns(), review.rejects(), review.customRules(), transaction);
    }

    /** Returns dependency coordinates whose effective version comes from a property. */
    public Set<String> versionKeysForReview(List<PlanningProject> projects, List<ProjectTree> trees) {
        Set<String> keys = new LinkedHashSet<>();
        for (PlanningProject project : projects == null ? List.<PlanningProject>of() : projects) {
            project.effectivePom().dependencies().stream()
                    .filter(dependency -> dependency.versionProperty() != null)
                    .forEach(dependency -> keys.add(dependency.key()));
            project.effectivePom().dependencyManagement().stream()
                    .filter(dependency -> dependency.versionProperty() != null)
                    .forEach(dependency -> keys.add(dependency.key()));
        }
        return keys;
    }

    /** Keeps editable existing projects and processes the deepest local projects first. */
    private List<PlanningProject> selectProjects(List<PlanningProject> input) {
        return (input == null ? List.<PlanningProject>of() : input).stream()
                .filter(project -> project.editable() && exists(project.pomPath()))
                .sorted(Comparator.comparingInt(this::localDepth).reversed()
                        .thenComparing(project -> project.pomPath().toString()))
                .toList();
    }

    /** Builds a project index keyed by groupId and artifactId. */
    private Map<String, PlanningProject> indexProjects(List<PlanningProject> projects) {
        Map<String, PlanningProject> result = new LinkedHashMap<>();
        projects.forEach(project -> result.put(coords(project.effectivePom()), project));
        return result;
    }

    /** Builds the mutable effective-POM model used during cumulative probing. */
    private Map<Path, EffectivePom> indexModels(List<PlanningProject> projects) {
        Map<Path, EffectivePom> result = new LinkedHashMap<>();
        projects.forEach(project -> result.put(norm(project.pomPath()), project.effectivePom()));
        return result;
    }

    /** Finds removable explicit dependency versions and validates each removal in Maven. */
    private void removeVersions(
            List<PlanningProject> projects, Path repository, String commit,
            Map<Path, EffectivePom> models,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel level, UpdateLevelPatternRules patterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules, Map<Path, String> backups,
            List<StrategyDecision> decisions, List<OverrideReviewEntry> entries,
            List<PlanIssue> warnings) {
        for (PlanningProject project : projects) {
            EffectivePom model = models.get(norm(project.pomPath()));
            for (PomSourceModelReader.DependencyDefinition declaration
                    : sourceModel(project.pomPath()).dependencies()) {
                if (declaration.section() != VersionSource.SourceSection.DEPENDENCIES
                        || blank(declaration.version())) {
                    continue;
                }

                EffectivePom.Dependency dependency = find(model.dependencies(), declaration);
                EffectivePom.Dependency management = find(model.dependencyManagement(), declaration);
                if (dependency == null || management == null
                        || !validate(declaration.groupId(), declaration.artifactId(),
                        dependency.version(), management.version(), versions, level,
                        patterns, rejects, customRules, true).allowed()) {
                    continue;
                }

                String changed;
                try {
                    changed = editor.prepare(newRequest(project.pomPath(), "REMOVE_VERSION",
                            declaration.groupId(), declaration.artifactId(),
                            declaration.version(), null, requestDetails(declaration, Map.of())))
                            .changedContent();
                } catch (RuntimeException exception) {
                    warnings.add(issue("REMOVE_VERSION_FAILED", project, declaration.key(), exception));
                    continue;
                }

                if (!probe(project, changed, project.pomPath(), "REMOVE_VERSION", backups,
                        models, management.version(), declaration.key(), warnings)) {
                    continue;
                }
                decisions.add(decision(PlanningStrategy.REMOVE_VERSION, project,
                        declaration.groupId(), declaration.artifactId(), declaration.version(),
                        management.version(), null, null, rel(repository, project.pomPath()), commit));
                entries.add(entry(project, declaration, declaration.version(),
                        management.version(), "REMOVE_VERSION"));
            }
        }
    }

    /** Groups property usages and evaluates each explicitly declared property once. */
    private void removeProperties(
            List<PlanningProject> projects, Map<String, PlanningProject> byId,
            Path repository, String commit, Map<Path, EffectivePom> models,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel level, UpdateLevelPatternRules patterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules, Map<Path, String> backups,
            List<StrategyDecision> decisions, List<OverrideReviewEntry> entries,
            List<PlanIssue> warnings) {
        Map<String, List<Usage>> usages = new LinkedHashMap<>();
        if (projectStates != null) {
            Map<Path, PlanningProject> byPath = projects.stream()
                    .collect(java.util.stream.Collectors.toMap(project -> norm(project.pomPath()),
                            project -> project, (left, right) -> left, LinkedHashMap::new));
            for (PlanningProject owner : projects) {
                PomSourceModelReader.Model source = sourceModel(owner.pomPath());
                if (source == null) continue;
                for (String property : source.properties().keySet()) {
                    for (MavenProjectStateProvider.PropertyUsage usage
                            : projectStates.findPropertyUsagesInProjectSubtree(owner.pomPath(), property)) {
                        PlanningProject usageProject = byPath.get(norm(usage.pomFile()));
                        if (usageProject == null) continue;
                        EffectivePom usageModel = models.get(norm(usage.pomFile()));
                        String current = usageModel == null ? null
                                : effectiveVersion(usageModel, usage.key());
                        if (current == null) continue;
                        usages.computeIfAbsent(norm(owner.pomPath()) + "|" + property,
                                ignored -> new ArrayList<>())
                                .add(new Usage(norm(owner.pomPath()), property, usage.key(),
                                        current, usageProject));
                    }
                }
            }
        } else {
            for (PlanningProject project : projects) {
                EffectivePom model = models.get(norm(project.pomPath()));
                collectUsages(project, sourceModel(project.pomPath()).dependencies(), model, usages);
            }
        }
        for (List<Usage> propertyUsages : usages.values()) {
            reviewProperty(propertyUsages, byId, repository, commit, models, versions, level,
                    patterns, rejects, customRules, backups, decisions, entries, warnings);
        }
    }

    /** Probes removal of one property and verifies every dependency using that property. */
    private void reviewProperty(
            List<Usage> usages, Map<String, PlanningProject> byId, Path repository, String commit,
            Map<Path, EffectivePom> models,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel level, UpdateLevelPatternRules patterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules, Map<Path, String> backups,
            List<StrategyDecision> decisions, List<OverrideReviewEntry> entries,
            List<PlanIssue> warnings) {
        Usage first = usages.get(0);
        PlanningProject owner = projectByPath(byId, first.owner());
        if (owner == null) {
            return;
        }

        PomSourceModelReader.Model source = sourceModel(first.owner());
        PomSourceModelReader.PropertyDefinition property = source.properties().get(first.property());
        if (property == null) {
            return;
        }

        if (!hasMatchingInheritedPropertySource(first, usages, byId, models, repository)) {
            return;
        }

        String beforeProbe = read(first.owner());
        String changed = removeProperty(beforeProbe, first.property());
        if (changed.equals(beforeProbe)) {
            return;
        }

        EffectivePom previous = models.get(norm(first.owner()));
        if (!probe(owner, changed, first.owner(), "REMOVE_PROPERTY", backups, models,
                null, first.artifact(), warnings)) {
            return;
        }

        Map<String, String> inheritedVersions = new LinkedHashMap<>();
        List<UsageFailure> failures = new ArrayList<>();
        for (Usage usage : usages) {
            String inherited = inheritedPropertyValue(first.owner(), first.property(), models,
                    repository);
            if (inherited == null) {
                inherited = effectiveVersion(models.get(norm(usage.project().pomPath())), usage.artifact());
            }
            if (inherited != null) {
                inheritedVersions.put(usage.artifact(), inherited);
            }
            Coordinate coordinates = Coordinate.parse(usage.artifact());
            VersionPolicyValidation validation = inherited == null
                    ? VersionPolicyValidation.rejected("INHERITED_VERSION_NOT_FOUND", null,
                            customRules.resolve(coordinates.groupId(), coordinates.artifactId(), level))
                    : validate(coordinates.groupId(), coordinates.artifactId(), usage.current(), inherited,
                            versions, level, patterns, rejects, customRules);
            if (!validation.allowed()) {
                failures.add(new UsageFailure(usage, inherited, validation));
            }
        }
        if (!failures.isEmpty()) {
            models.put(norm(first.owner()), previous);
            restoreProbeState(first.owner(), beforeProbe, warnings);
            return;
        }

        Coordinate coordinates = Coordinate.parse(first.artifact());
        String inherited = inheritedVersions.get(first.artifact());
        StrategyDecision propertyDecision = decision(PlanningStrategy.REMOVE_PROPERTY, owner,
                coordinates.groupId(), coordinates.artifactId(), property.value(), inherited, first.property(),
                null, rel(repository, first.owner()), commit);
        List<String> affectedLibraries = usages.stream()
                .map(usage -> usage.artifact() + ":" + usage.current())
                .distinct().toList();
        Map<String, String> details = new LinkedHashMap<>(propertyDecision.details());
        details.put("affectedLibraries", String.join(",", affectedLibraries));
        details.put("affectedDependencies", usages.stream().map(Usage::artifact)
                .distinct().sorted().reduce((left, right) -> left + "," + right).orElse(""));
        decisions.add(new StrategyDecision(propertyDecision.strategy(), propertyDecision.targetProject(),
                propertyDecision.artifact(), propertyDecision.currentVersion(),
                propertyDecision.targetVersion(), propertyDecision.targetElements(),
                propertyDecision.propertyName(), propertyDecision.sourceSection(), affectedLibraries,
                propertyDecision.affectedCves(), propertyDecision.occurrences(), details,
                propertyDecision.warnings()));
        warnings.add(new PlanIssue("PARENT_PROPERTY_OVERRIDE_REDUNDANT",
                "projectId=" + owner.projectId()
                        + " property=" + first.property()
                        + " versionBefore=" + property.value()
                        + " versionAfter=" + inherited
                        + " strategy=REMOVE_PROPERTY"));
        entries.add(new OverrideReviewEntry(owner.projectId(), first.owner().toString(),
                coordinates.groupId(), coordinates.artifactId(), first.property(), property.value(), property.value(),
                inherited, OverrideReviewStatus.REDUNDANT,
                new PlanIssue("PROPERTY_REDUNDANT", "property=" + first.property()),
                usages.stream().map(Usage::artifact).toList()));
    }

    /**
     * Checks whether the direct parent can actually provide the property for
     * at least one local usage. The owner itself must have a direct parent;
     * therefore a property declared by a root project is never treated as a
     * removable override merely because it appears in a descendant's
     * effective model. Higher ancestors are considered only as the source of
     * the direct parent's inherited property, not as independent removal
     * targets.
     */
    private boolean hasMatchingInheritedPropertySource(
            Usage first, List<Usage> usages, Map<String, PlanningProject> byId,
            Map<Path, EffectivePom> models, Path repository) {
        if (projectStates != null) {
            List<MavenProjectStateProvider.PropertyUsage> parentUsages =
                    projectStates.findPropertyUsagesInParentChain(first.owner(), first.property());
            if (parentUsages.isEmpty()) return false;
            String inherited = inheritedPropertyValue(first.owner(), first.property(), models, repository);
            PomSourceModelReader.Model source = sourceModel(first.owner());
            PomSourceModelReader.PropertyDefinition local = source == null
                    ? null : source.properties().get(first.property());
            if (local == null || inherited == null
                    || MavenVersionComparator.compareVersions(local.value(), inherited) > 0) {
                return false;
            }
            Set<String> localGroups = usages.stream()
                    .map(Usage::artifact)
                    .map(key -> key.split(":", 2)[0])
                    .collect(java.util.stream.Collectors.toSet());
            return parentUsages.stream().anyMatch(usage -> localGroups.contains(usage.groupId()));
        }
        EffectivePom ownerModel = models.get(norm(first.owner()));
        if (ownerModel == null || ownerModel.pomChain().isEmpty()) {
            return false;
        }

        List<EffectivePom.PomSource> chain = ownerModel.pomChain();
        EffectivePom.PomSource source;
        if (ownerModel.parent() == null) {
            // Some callers provide the parent only through the serialized chain.
            // The first source after the owner is still the direct parent; do
            // not inspect any later ancestor as an independent source.
            source = chain.stream()
                    .filter(candidate -> !sameCoordinates(candidate, ownerModel))
                    .findFirst().orElse(null);
        } else {
            source = chain.stream()
                    .filter(candidate -> candidate.groupId().equals(ownerModel.parent().groupId())
                            && candidate.artifactId().equals(ownerModel.parent().artifactId()))
                    .findFirst().orElse(null);
        }
        if (source == null) {
            return false;
        }

        Path sourcePath = sourcePath(repository, source);
        if (sourcePath == null || sourcePath.equals(norm(first.owner()))) {
            return false;
        }

        PomSourceModelReader.Model sourceModel = readSourceModel(sourcePath);
        int sourceIndex = chain.indexOf(source);
        if (sourceModel == null || !propertyAvailableFrom(sourceModel, chain, sourceIndex + 1,
                first.property(), repository)) {
            return false;
        }

        PlanningProject selected = projectByPath(byId, sourcePath);
        EffectivePom effectiveSource = selected == null
                ? null : models.get(norm(selected.pomPath()));
        for (Usage usage : usages) {
            if (matchesInheritedUsage(effectiveSource, sourceModel, usage.artifact(),
                    first.property())) {
                return true;
            }
        }
        return false;
    }

    /** Returns the inherited value of a property from the owner's parent chain. */
    private String inheritedPropertyValue(Path owner, String property,
            Map<Path, EffectivePom> models, Path repository) {
        EffectivePom ownerModel = models.get(norm(owner));
        if (ownerModel == null || ownerModel.parent() == null) return null;
        for (EffectivePom.PomSource source : ownerModel.pomChain()) {
            if (!ownerModel.parent().key().equals(source.groupId() + ":" + source.artifactId())) continue;
            Path path = sourcePath(repository, source);
            if (path == null) return null;
            EffectivePom parentModel = models.get(norm(path));
            if (parentModel != null) {
                EffectivePom.Property value = parentModel.properties().get(property);
                if (value != null) return value.value();
            }
            PomSourceModelReader.Model sourceModel = readSourceModel(path);
            PomSourceModelReader.PropertyDefinition value = sourceModel == null
                    ? null : sourceModel.properties().get(property);
            return value == null ? null : value.value();
        }
        return null;
    }

    /** Compares a serialized chain source with the effective-POM owner. */
    private static boolean sameCoordinates(EffectivePom.PomSource source, EffectivePom model) {
        return source.groupId().equals(model.groupId())
                && source.artifactId().equals(model.artifactId());
    }

    /** Returns true when the property is declared by this source or inherited by it. */
    private boolean propertyAvailableFrom(PomSourceModelReader.Model source,
            List<EffectivePom.PomSource> chain, int nextIndex, String property,
            Path repository) {
        if (source.properties().containsKey(property)) {
            return true;
        }
        for (int index = nextIndex; index < chain.size(); index++) {
            Path ancestor = sourcePath(repository, chain.get(index));
            if (ancestor != null && !ancestor.equals(norm(source.pomPath()))) {
                PomSourceModelReader.Model ancestorModel = readSourceModel(ancestor);
                if (ancestorModel != null && ancestorModel.properties().containsKey(property)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Checks a matching dependency/property use in effective or source data. */
    private static boolean matchesInheritedUsage(EffectivePom effectiveSource,
            PomSourceModelReader.Model sourceModel, String artifact, String property) {
        if (effectiveSource != null) {
            boolean inheritedPropertyPresent = effectiveSource.properties().containsKey(property);
            boolean effectiveMatch = Stream.concat(effectiveSource.dependencies().stream(),
                    effectiveSource.dependencyManagement().stream())
                    .anyMatch(dependency -> dependency.key().equals(artifact)
                            && (property.equals(dependency.versionProperty())
                            // Maven resolves inherited expressions in effective-pom. In that
                            // representation versionProperty is unavailable, but the property
                            // and the matching dependency still prove the inherited use.
                            || inheritedPropertyPresent));
            if (effectiveMatch) {
                return true;
            }
        }
        return sourceModel.dependencies().stream()
                .anyMatch(dependency -> dependency.key().equals(artifact)
                        && ("${" + property + "}").equals(dependency.version()));
    }

    /** Reads a source POM if it is available in the local checkout/cache. */
    private PomSourceModelReader.Model readSourceModel(Path path) {
                return exists(path) ? sourceModel(path) : null;
    }

    /** Finds redundant source dependency-management declarations and probes their removal. */
    private void removeManagement(
            List<PlanningProject> projects, Map<String, PlanningProject> byId,
            Path repository, String commit, Map<Path, EffectivePom> models,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel level, UpdateLevelPatternRules patterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules, Map<Path, String> backups,
            List<StrategyDecision> decisions, List<OverrideReviewEntry> entries,
            List<PlanIssue> warnings) {
        for (PlanningProject project : projects) {
            Path pom = norm(project.pomPath());
            EffectivePom model = models.get(pom);
            for (PomSourceModelReader.DependencyDefinition declaration
                    : sourceModel(pom).dependencies()) {
                if (declaration.section() != VersionSource.SourceSection.DEPENDENCY_MANAGEMENT) {
                    continue;
                }
                EffectivePom.Dependency local = find(model.dependencyManagement(), declaration.key());
                EffectivePom.Dependency inherited = inheritedManagement(project, declaration, byId,
                        repository);
                if (local == null || inherited == null || !same(local, inherited)
                        || !validate(declaration.groupId(), declaration.artifactId(), local.version(),
                        inherited.version(), versions, level, patterns, rejects, customRules,
                        true).allowed()) {
                    continue;
                }

                String original = read(pom);
                String changed;
                try {
                    changed = editor.prepare(newRequest(pom, "REMOVE_DEPENDENCY_MANAGEMENT",
                            declaration.groupId(), declaration.artifactId(), local.version(), null,
                            requestDetails(declaration,
                                    Map.of("versionExpression", declaration.version()))))
                            .changedContent();
                } catch (RuntimeException exception) {
                    warnings.add(issue("REMOVE_DEPENDENCY_MANAGEMENT_FAILED", project,
                            declaration.key(), exception));
                    continue;
                }
                if (changed.equals(original) || !probe(project, changed, pom,
                        "REMOVE_DEPENDENCY_MANAGEMENT", backups, models, inherited.version(),
                        declaration.key(), warnings)) {
                    continue;
                }
                decisions.add(decision(PlanningStrategy.REMOVE_DEPENDENCY_MANAGEMENT, project,
                        declaration.groupId(), declaration.artifactId(), local.version(),
                        inherited.version(), propertyName(declaration.version()),
                        sourceCoordinatesForManagement(project, declaration, byId, repository),
                        rel(repository, pom), commit));
                entries.add(entry(project, declaration, local.version(), inherited.version(),
                        "REMOVE_DEPENDENCY_MANAGEMENT"));
            }
        }
    }

    /** Adds only source-POM property-backed dependencies to the property usage index. */
    private void collectUsages(PlanningProject project,
            List<PomSourceModelReader.DependencyDefinition> declarations,
            EffectivePom model, Map<String, List<Usage>> result) {
        PomSourceModelReader.Model source = sourceModel(project.pomPath());
        for (PomSourceModelReader.DependencyDefinition declaration : declarations) {
            List<EffectivePom.Dependency> section = declaration.section()
                    == VersionSource.SourceSection.DEPENDENCIES
                    ? model.dependencies()
                    : model.dependencyManagement();
            EffectivePom.Dependency dependency = find(section, declaration);
            if (dependency == null) {
                continue;
            }
            String property = propertyName(declaration.version());
            if (property == null || !source.properties().containsKey(property)) {
                continue;
            }
            Path owner = norm(project.pomPath());
            result.computeIfAbsent(owner + "|" + property, ignored -> new ArrayList<>())
                    .add(new Usage(owner, property, dependency.key(), dependency.version(), project));
        }
    }

    /** Extracts a Maven property name from an exact {@code ${property}} expression. */
    private static String propertyName(String version) {
        if (version == null) {
            return null;
        }
        Matcher matcher = Pattern.compile("^\\$\\{([^}]+)}$").matcher(version.trim());
        return matcher.matches() ? matcher.group(1).trim() : null;
    }

    /** Finds matching dependency management inherited from a selected local parent. */
    private EffectivePom.Dependency inheritedManagement(PlanningProject project,
            PomSourceModelReader.DependencyDefinition declaration,
            Map<String, PlanningProject> byId, Path repository) {
        Path current = norm(project.pomPath());
        for (EffectivePom.PomSource source : project.effectivePom().pomChain()) {
            Path path = sourcePath(repository, source);
            if (path == null || path.equals(current)) {
                continue;
            }
            PlanningProject parent = byId.values().stream()
                    .filter(candidate -> norm(candidate.pomPath()).equals(path))
                    .findFirst().orElse(null);
            if (parent != null) {
                EffectivePom.Dependency dependency = find(parent.effectivePom().dependencyManagement(),
                        declaration);
                if (dependency != null) {
                    return dependency;
                }
                continue;
            }

            if (exists(path)) {
                PomSourceModelReader.Model external = sourceModel(path);
                EffectivePom.Dependency externalDependency = external.dependencies().stream()
                        .filter(candidate -> candidate.section()
                                == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT)
                        .filter(candidate -> candidate.key().equals(declaration.key()))
                        .map(candidate -> new EffectivePom.Dependency(
                                candidate.groupId(), candidate.artifactId(), candidate.version(),
                                candidate.scope(), candidate.type(), candidate.classifier(), null,
                                propertyName(candidate.version()), candidate.optional(),
                                candidate.exclusions().stream().map(value -> {
                                    Coordinate coordinate = Coordinate.parse(value);
                                    return new EffectivePom.Exclusion(coordinate.groupId(), coordinate.artifactId());
                                }).toList()))
                        .map(dependency -> resolveExternalVersion(dependency, external))
                        .findFirst().orElse(null);
                if (externalDependency != null) {
                    return externalDependency;
                }
            }
        }

        PomSourceModelReader.Model bom = importedBomModel(project, repository);
        if (bom != null) {
            EffectivePom.Dependency bomDependency = bom.dependencies().stream()
                    .filter(candidate -> candidate.section()
                            == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT)
                    .filter(candidate -> candidate.key().equals(declaration.key()))
                    .map(candidate -> new EffectivePom.Dependency(
                            candidate.groupId(), candidate.artifactId(), candidate.version(),
                            candidate.scope(), candidate.type(), candidate.classifier(), null,
                            propertyName(candidate.version()), candidate.optional(),
                            candidate.exclusions().stream().map(value -> {
                                Coordinate coordinate = Coordinate.parse(value);
                                return new EffectivePom.Exclusion(coordinate.groupId(), coordinate.artifactId());
                            }).toList()))
                    .map(dependency -> resolveExternalVersion(dependency, bom))
                    .findFirst().orElse(null);
            if (bomDependency != null) {
                return bomDependency;
            }
        }
        return null;
    }

    /** Reads the directly imported BOM declared by the project, if available. */
    private PomSourceModelReader.Model importedBomModel(PlanningProject project, Path repository) {
        PomSourceModelReader.Model source = sourceModel(project.pomPath());
        for (PomSourceModelReader.DependencyDefinition dependency : source.dependencies()) {
            if (dependency.section() != VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                    || !"pom".equalsIgnoreCase(dependency.type())
                    || !"import".equalsIgnoreCase(dependency.scope())) {
                continue;
            }
            String version = dependency.version();
            String property = propertyName(version);
            if (property != null) {
                PomSourceModelReader.PropertyDefinition definition = source.properties().get(property);
                version = definition == null ? null : definition.value();
            }
            if (version == null || version.isBlank()) {
                continue;
            }
            Path path = mavenRepositoryPom(dependency.groupId(), dependency.artifactId(), version);
            if (path != null && exists(path)) {
                return sourceModel(path);
            }
        }
        return null;
    }

    /** Resolves a Maven-cache path for one imported BOM. */
    private static Path mavenRepositoryPom(String groupId, String artifactId, String version) {
        Path localRepository = Path.of(System.getProperty("maven.repo.local",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
        return localRepository.resolve(groupId.replace('.', java.io.File.separatorChar))
                .resolve(artifactId).resolve(version)
                .resolve(artifactId + "-" + version + ".pom")
                .toAbsolutePath().normalize();
    }

    /** Resolves a property expression in a dependency read from an external POM. */
    private static EffectivePom.Dependency resolveExternalVersion(
            EffectivePom.Dependency dependency, PomSourceModelReader.Model source) {
        String property = dependency.versionProperty();
        if (property == null) {
            return dependency;
        }
        PomSourceModelReader.PropertyDefinition definition = source.properties().get(property);
        if (definition == null) {
            return dependency;
        }
        return new EffectivePom.Dependency(
                dependency.groupId(), dependency.artifactId(), definition.value(),
                dependency.scope(), dependency.type(), dependency.classifier(),
                dependency.versionLocation(), property, dependency.optional(), dependency.exclusions());
    }

    /** Resolves a POM-chain path, including absolute paths to external cached POMs. */
    private static Path sourcePath(Path repository, EffectivePom.PomSource source) {
        if (!source.local()) {
            Path localRepository = Path.of(System.getProperty("maven.repo.local",
                    Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
            return localRepository.resolve(source.groupId().replace('.', java.io.File.separatorChar))
                    .resolve(source.artifactId())
                    .resolve(source.version())
                    .resolve(source.artifactId() + "-" + source.version() + ".pom")
                    .toAbsolutePath().normalize();
        }
        if (source.pomPath() == null || source.pomPath().isBlank()) {
            return null;
        }
        Path path = Path.of(source.pomPath());
        if (path.isAbsolute()) {
            return path.normalize();
        }
        return local(repository, source.pomPath());
    }

    /** Applies a temporary source change, regenerates effective POM and validates the result. */
    private boolean probe(PlanningProject project, String changed, Path pom, String operation,
            Map<Path, String> backups, Map<Path, EffectivePom> models, String expectedVersion,
            String dependencyKey, List<PlanIssue> warnings) {
        try {
            backups.putIfAbsent(pom, read(pom));
            if (activeTransaction != null) activeTransaction.snapshot(pom);
            files.writeBytes(pom, changed.getBytes(StandardCharsets.UTF_8));
            files.createDirectories(probe);
            Path output = probe.resolve(operation.toLowerCase() + "-" + UUID.randomUUID() + ".xml");
            var result = maven.generateEffectivePom(new MavenEffectivePomRequest(project.pomPath(), output));
            if (!result.successful()) {
                throw new IllegalStateException("Maven effective-pom failed: "
                        + result.processResult().stderr());
            }

            EffectivePom after = parser.parseModel(output, models.get(norm(pom)).metadata(),
                    models.get(norm(pom)).pomChain());
            EffectivePom.Dependency dependency = find(after.dependencies(), dependencyKey);
            if (dependency == null) {
                dependency = find(after.dependencyManagement(), dependencyKey);
            }
            if (dependency == null) {
                throw new IllegalStateException("result does not preserve " + dependencyKey);
            }
            if (expectedVersion != null && (dependency.version() == null
                    || MavenVersionComparator.compareVersions(dependency.version(), expectedVersion) < 0)) {
                throw new IllegalStateException("result version is older");
            }
            models.put(norm(pom), after);
            if (activeTransaction != null) activeTransaction.accept(pom);
            files.deleteIfExists(output);
            return true;
        } catch (RuntimeException exception) {
            warnings.add(new PlanIssue(operation + "_NOT_REDUNDANT",
                    "pomPath=" + pom + " key=" + dependencyKey + " message=" + safe(exception)));
            if (activeTransaction != null) activeTransaction.reject(pom);
            else restoreOne(pom, backups, warnings);
            return false;
        }
    }

    /** Checks ordering, reject rules, version patterns and update-level eligibility. */
    private static VersionPolicyValidation validate(String groupId, String artifactId, String current,
            String candidate, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel level, UpdateLevelPatternRules patterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules) {
        return validate(groupId, artifactId, current, candidate, versions, level, patterns, rejects,
                customRules, false);
    }

    /**
     * Checks version policy and optionally accepts equality for a removal-only
     * decision. Equality is safe for REMOVE_VERSION because the dependency
     * management already provides exactly the version that remains after the
     * explicit dependency version is removed.
     */
    private static VersionPolicyValidation validate(String groupId, String artifactId, String current,
            String candidate, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel level, UpdateLevelPatternRules patterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules, boolean allowEqual) {
        if (current == null || candidate == null) {
            return VersionPolicyValidation.rejected("INVALID_VERSION", null,
                    customRules.resolve(groupId, artifactId, level));
        }
        if (MavenVersionComparator.compareVersions(candidate, current) < 0) {
            return VersionPolicyValidation.rejected("OLDER_THAN_CURRENT", null,
                    customRules.resolve(groupId, artifactId, level));
        }
        String rejectDescriptor = rejects.matchingDescriptor(groupId, artifactId, candidate);
        if (rejectDescriptor != null) {
            return VersionPolicyValidation.rejected("REJECT_PATTERN", rejectDescriptor,
                    customRules.resolve(groupId, artifactId, level));
        }
        UpdateLevelPatternRules.Match matching = patterns.matchingRule(groupId, artifactId);
        if (matching != null && !matching.matchesVersions(current, candidate)) {
            return VersionPolicyValidation.rejected("VERSION_PATTERN_MISMATCH", matching.descriptor(),
                    customRules.resolve(groupId, artifactId, level));
        }
        UpdateLevel effectiveLevel = customRules.resolve(groupId, artifactId, level);
        if (allowEqual && MavenVersionComparator.compareVersions(candidate, current) == 0) {
            return VersionPolicyValidation.accepted(effectiveLevel);
        }
        List<VersionCacheDocument.VersionEntry> available = versions.getOrDefault(
                groupId + ":" + artifactId, List.of());
        if (available.isEmpty()) {
            return matchesUpdateLevel(current, candidate, effectiveLevel)
                    ? VersionPolicyValidation.accepted(effectiveLevel)
                    : VersionPolicyValidation.rejected("UPDATE_LEVEL_NOT_ALLOWED", null, effectiveLevel);
        }
        boolean eligible = new DefaultVersionUpdatePolicy(level, customRules, patterns, rejects)
                .recommend(groupId, artifactId, current, available)
                .eligibleVersions().contains(candidate);
        return eligible ? VersionPolicyValidation.accepted(effectiveLevel)
                : VersionPolicyValidation.rejected("UPDATE_LEVEL_NOT_ALLOWED", null, effectiveLevel);
    }

    /** Applies the update-level boundary when no version cache is available. */
    private static boolean matchesUpdateLevel(String current, String candidate, UpdateLevel level) {
        int[] expected = numericParts(current);
        int[] actual = numericParts(candidate);
        if (expected.length == 0 || actual.length == 0) return false;
        if (level == UpdateLevel.PATCH) {
            return actual[0] == expected[0] && value(actual, 1) == value(expected, 1);
        }
        if (level == UpdateLevel.MINOR) return actual[0] == expected[0];
        return true;
    }

    /** Extracts numeric major/minor/patch components from a Maven version. */
    private static int[] numericParts(String version) {
        String core = version == null ? "" : version.split("-", 2)[0];
        String[] parts = core.split("\\.");
        List<Integer> values = new ArrayList<>();
        for (String part : parts) {
            try {
                values.add(Integer.parseInt(part));
            } catch (NumberFormatException exception) {
                break;
            }
        }
        return values.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int value(int[] values, int index) {
        return index < values.length ? values[index] : 0;
    }

    /** Compares dependency attributes relevant to dependency-management identity. */
    private static boolean same(EffectivePom.Dependency left, EffectivePom.Dependency right) {
        return Objects.equals(n(left.scope(), "compile"), n(right.scope(), "compile"))
                && Objects.equals(n(left.type(), "jar"), n(right.type(), "jar"))
                && Objects.equals(left.classifier(), right.classifier())
                && Objects.equals(left.optional(), right.optional())
                && Set.copyOf(left.exclusions()).equals(Set.copyOf(right.exclusions()));
    }

    /** Removes one property element from the source properties block. */
    private static String removeProperty(String content, String name) {
        Matcher properties = Pattern.compile("<properties\\b[^>]*>(.*?)</properties>", Pattern.DOTALL)
                .matcher(content);
        if (!properties.find()) {
            return content;
        }
        Matcher property = Pattern.compile("<" + Pattern.quote(name)
                + "\\b[^>]*>.*?</" + Pattern.quote(name) + "\\s*>", Pattern.DOTALL)
                .matcher(properties.group(1));
        if (!property.find()) {
            return content;
        }
        return content.substring(0, properties.start(1)) + property.replaceFirst("")
                + content.substring(properties.end(1));
    }

    /** Creates the domain decision describing a successful removal candidate. */
    private StrategyDecision decision(PlanningStrategy strategy, PlanningProject project,
            String groupId, String artifactId, String current, String target, String property,
            String sourceCoordinates, String path, String commit) {
        Map<String, String> details = new LinkedHashMap<>();
        if (property != null) {
            details.put("propertyName", property);
        }
        details.put("operation", "REMOVE");
        details.put("affectedLibraries", groupId + ":" + artifactId + ":" + current);
        if (strategy == PlanningStrategy.REMOVE_PROPERTY) {
            details.put("localPropertyValue", current);
            details.put("affectedDependencies", groupId + ":" + artifactId);
        }
        if (sourceCoordinates != null) {
            details.put("sourceCoordinates", sourceCoordinates);
        }
        List<String> elements = strategy == PlanningStrategy.REMOVE_PROPERTY
                ? List.of("/project/properties/" + property)
                : strategy == PlanningStrategy.REMOVE_DEPENDENCY_MANAGEMENT
                        ? List.of("/project/dependencyManagement/dependencies/dependency")
                        : List.of("/project/dependencies/dependency/version");
        return new StrategyDecision(strategy, project, new PlanArtifact(groupId, artifactId),
                current, target, elements, property, VersionSource.SourceSection.UNKNOWN,
                List.of(groupId + ":" + artifactId + ":" + current),
                List.of(), List.of(), details, List.of());
    }

    /** Finds the source coordinates of the inherited management declaration. */
    private String sourceCoordinatesForManagement(PlanningProject project,
            PomSourceModelReader.DependencyDefinition declaration,
            Map<String, PlanningProject> byId, Path repository) {
        Path current = norm(project.pomPath());
        for (EffectivePom.PomSource source : project.effectivePom().pomChain()) {
            Path path = sourcePath(repository, source);
            if (path == null || path.equals(current)) {
                continue;
            }
            PlanningProject parent = byId.values().stream()
                    .filter(candidate -> norm(candidate.pomPath()).equals(path))
                    .findFirst().orElse(null);
            if (parent != null && find(parent.effectivePom().dependencyManagement(), declaration) != null) {
                return coords(parent.effectivePom()) + ":" + parent.effectivePom().version();
            }
            if (exists(path)) {
                PomSourceModelReader.Model external = sourceModel(path);
                boolean found = external.dependencies().stream()
                        .anyMatch(candidate -> candidate.section()
                                == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                                && candidate.key().equals(declaration.key()));
                if (found) {
                    return source.groupId() + ":" + source.artifactId() + ":" + source.version();
                }
            }
        }
        PomSourceModelReader.Model source = sourceModel(project.pomPath());
        for (PomSourceModelReader.DependencyDefinition dependency : source.dependencies()) {
            if (dependency.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                    && "pom".equalsIgnoreCase(dependency.type())
                    && "import".equalsIgnoreCase(dependency.scope())) {
                String version = dependency.version();
                String property = propertyName(version);
                if (property != null) {
                    PomSourceModelReader.PropertyDefinition definition = source.properties().get(property);
                    version = definition == null ? null : definition.value();
                }
                Path bom = version == null ? null
                        : mavenRepositoryPom(dependency.groupId(), dependency.artifactId(), version);
                if (bom != null && exists(bom)) {
                    boolean found = sourceModel(bom).dependencies().stream()
                            .anyMatch(candidate -> candidate.section()
                                    == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                                    && candidate.key().equals(declaration.key()));
                    if (found) {
                        return dependency.groupId() + ":" + dependency.artifactId() + ":" + version;
                    }
                }
            }
        }
        return null;
    }

    /** Creates the review entry shown to callers for a redundant declaration. */
    private static OverrideReviewEntry entry(PlanningProject project,
            PomSourceModelReader.DependencyDefinition declaration, String current, String target,
            String operation) {
        return new OverrideReviewEntry(project.projectId(), project.pomPath().toString(),
                declaration.groupId(), declaration.artifactId(), null, current, current, target,
                OverrideReviewStatus.REDUNDANT,
                new PlanIssue(operation + "_REDUNDANT",
                        "projectId=" + project.projectId() + " library=" + declaration.key()),
                List.of(declaration.key()));
    }

    /** Creates the editor request shared by removal operations. */
    private static PomEditRequest newRequest(Path pom, String operation, String groupId,
            String artifactId, String current, String target, Map<String, String> details) {
        return new PomEditRequest(pom, operation, groupId, artifactId, current, target,
                null, null, null, null, "REMOVE", details, null);
    }

    /** Converts source dependency attributes to editor request details. */
    private static Map<String, String> requestDetails(
            PomSourceModelReader.DependencyDefinition declaration, Map<String, String> extra) {
        Map<String, String> details = new LinkedHashMap<>(extra);
        details.put("scope", n(declaration.scope(), "compile"));
        details.put("type", n(declaration.type(), "jar"));
        if (declaration.classifier() != null) {
            details.put("classifier", declaration.classifier());
        }
        details.put("optional", String.valueOf(Boolean.TRUE.equals(declaration.optional())));
        return details;
    }

    /** Builds a stable key used to deduplicate equivalent decisions. */
    private static String decisionKey(StrategyDecision decision) {
        return norm(decision.targetProject().pomPath()) + "|" + decision.strategy() + "|"
                + decision.propertyName() + "|" + decision.artifact().groupId() + ":"
                + decision.artifact().artifactId();
    }

    /** Finds a dependency by its groupId/artifactId key. */
    private static EffectivePom.Dependency find(List<EffectivePom.Dependency> dependencies, String key) {
        return dependencies == null ? null : dependencies.stream()
                .filter(dependency -> dependency.key().equals(key)).findFirst().orElse(null);
    }

    /** Finds a dependency matching both coordinates and source declaration attributes. */
    private static EffectivePom.Dependency find(List<EffectivePom.Dependency> dependencies,
            PomSourceModelReader.DependencyDefinition declaration) {
        return dependencies == null ? null : dependencies.stream()
                .filter(dependency -> dependency.key().equals(declaration.key())
                        && sameAttributes(dependency, declaration))
                .findFirst().orElse(null);
    }

    /** Compares effective dependency attributes with a source declaration. */
    private static boolean sameAttributes(EffectivePom.Dependency dependency,
            PomSourceModelReader.DependencyDefinition declaration) {
        return Objects.equals(n(dependency.scope(), "compile"), n(declaration.scope(), "compile"))
                && Objects.equals(n(dependency.type(), "jar"), n(declaration.type(), "jar"))
                && Objects.equals(dependency.classifier(),
                        blank(declaration.classifier()) ? null : declaration.classifier())
                && Objects.equals(Boolean.TRUE.equals(dependency.optional()),
                        Boolean.TRUE.equals(declaration.optional()))
                && Set.copyOf(dependency.exclusions().stream()
                        .map(EffectivePom.Exclusion::key).toList())
                        .equals(Set.copyOf(declaration.exclusions()));
    }

    /** Reads a dependency version from dependencies or dependency management. */
    private static String effectiveVersion(EffectivePom model, String key) {
        if (model == null) {
            return null;
        }
        EffectivePom.Dependency dependency = find(model.dependencies(), key);
        if (dependency == null) {
            dependency = find(model.dependencyManagement(), key);
        }
        return dependency == null ? null : dependency.version();
    }

    /** Restores every source POM changed during the review. */
    private void restore(Map<Path, String> backups, List<PlanIssue> errors) {
        backups.forEach((path, original) -> {
            try {
                files.writeBytes(path, original.getBytes(StandardCharsets.UTF_8));
            } catch (RuntimeException exception) {
                errors.add(new PlanIssue("OVERRIDE_REVIEW_RESTORE_FAILED",
                        "pomPath=" + path + " message=" + safe(exception)));
            }
        });
    }

    /** Restores one POM after an unsuccessful sandbox probe. */
    private void restoreOne(Path path, Map<Path, String> backups, List<PlanIssue> warnings) {
        String original = backups.get(path);
        if (original == null) {
            return;
        }
        restoreProbeState(path, original, warnings);
    }

    /** Restores the state immediately preceding a probe and keeps its transaction hash in sync. */
    private void restoreProbeState(Path path, String content, List<PlanIssue> warnings) {
        try {
            files.writeBytes(path, content.getBytes(StandardCharsets.UTF_8));
            if (activeTransaction != null) activeTransaction.markWritten(path);
        } catch (RuntimeException exception) {
            warnings.add(new PlanIssue("OVERRIDE_REVIEW_RESTORE_FAILED",
                    "pomPath=" + path + " message=" + safe(exception)));
        }
    }

    /** Finds a selected project by its normalized POM path. */
    private static PlanningProject projectByPath(Map<String, PlanningProject> byId, Path path) {
        return byId.values().stream()
                .filter(project -> norm(project.pomPath()).equals(norm(path)))
                .findFirst().orElse(null);
    }

    /** Checks that a path points to an existing regular file. */
    private boolean exists(Path path) {
        return files.exists(path) && !files.isDirectory(path);
    }

    /** Reads a source POM as UTF-8 text. */
    private String read(Path path) {
        return files.readText(path, StandardCharsets.UTF_8);
    }

    /** Normalizes a path for use as a map key. */
    private static Path norm(Path path) {
        return path.toAbsolutePath().normalize();
    }

    /** Returns project coordinates without a version. */
    private static String coords(EffectivePom model) {
        return model.groupId() + ":" + model.artifactId();
    }

    /** Extracts groupId and artifactId from a Maven coordinate string. */
    private static String coords(String coordinates) {
        Coordinate coordinate = Coordinate.parse(coordinates);
        return coordinate.isBlank() ? null : coordinate.key();
    }

    /** Resolves a chain path only when it remains inside the selected repository. */
    private static Path local(Path repository, String path) {
        if (path == null) {
            return null;
        }
        Path candidate = repository.resolve(path).normalize();
        return candidate.startsWith(repository) ? candidate : null;
    }

    /** Converts an absolute POM path to a repository-relative path. */
    private static String rel(Path repository, Path path) {
        return repository.toAbsolutePath().normalize().relativize(norm(path)).toString()
                .replace('\\', '/');
    }

    /** Returns a fallback for null or blank values. */
    private static String n(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    /** Tests whether a string is null or blank. */
    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** Builds a contextual warning for one project and dependency. */
    private static PlanIssue issue(String reason, PlanningProject project, String key,
            RuntimeException exception) {
        return new PlanIssue(reason, "projectId=" + project.projectId() + " library=" + key
                + " message=" + safe(exception));
    }

    /** Returns an exception message suitable for a plan issue. */
    private static String safe(Throwable exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName()
                : exception.getMessage();
    }

    /** Counts local entries in a project's effective-POM chain. */
    private int localDepth(PlanningProject project) {
        return (int) project.effectivePom().pomChain().stream()
                .filter(EffectivePom.PomSource::local).count();
    }

    /** One effective dependency usage of a source property. */
    private record Usage(Path owner, String property, String artifact, String current,
            PlanningProject project) {
    }

    private record UsageFailure(Usage usage, String inherited, VersionPolicyValidation validation) {
    }

    private record VersionPolicyValidation(boolean allowed, String reason, String descriptor,
            UpdateLevel level) {
        private static VersionPolicyValidation accepted(UpdateLevel level) {
            return new VersionPolicyValidation(true, null, null, level);
        }

        private static VersionPolicyValidation rejected(String reason, String descriptor,
                UpdateLevel level) {
            return new VersionPolicyValidation(false, reason, descriptor, level);
        }
    }
}
