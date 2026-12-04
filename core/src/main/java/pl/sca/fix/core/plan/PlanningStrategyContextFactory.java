package pl.sca.fix.core.plan;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.HashMap;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.MavenVersionComparator;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionRecommendation;
import pl.sca.fix.core.maven.VersionRecommendationService;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.report.UpdateLevel;

/** Resolves graph and property facts before invoking the pure strategy matrix resolver. */
public final class PlanningStrategyContextFactory {
    private final FileSystemPort files;
    private final PomSourceModelReader sourceReader;
    private final VersionRecommendationService recommendations = new VersionRecommendationService();
    private List<PlanningProject> projectScope = List.of();
    private Path repositoryScope;
    private Map<Path, PlanningProject> projectsByPom = Map.of();
    private final Map<String, List<PlanningProject>> localChains = new HashMap<>();
    /** One repository-wide parent/BOM graph shared by all planning candidates. */
    private ParentsTree parentsTree;

    public PlanningStrategyContextFactory(FileSystemPort files) {
        this(files, new PomSourceModelReader(files));
    }

    PlanningStrategyContextFactory(FileSystemPort files, PomSourceModelReader sourceReader) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.sourceReader = Objects.requireNonNull(sourceReader, "sourceReader must not be null");
    }

    public PlanningStrategyContext create(PlanningCandidate candidate, List<PlanningProject> projects,
            Path repository, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel updateLevel, ParentPropertyOverrideStrategy overrideStrategy,
            boolean allowParentUpgrade) {
        return create(candidate, projects, repository, versions, updateLevel, overrideStrategy,
                allowParentUpgrade, null, CustomUpdateLevelRules.empty(), UpdateLevelPatternRules.empty());
    }

    public PlanningStrategyContext create(PlanningCandidate candidate, List<PlanningProject> projects,
            Path repository, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel updateLevel, ParentPropertyOverrideStrategy overrideStrategy,
            boolean allowParentUpgrade, PlanningProject deepestCommonParent) {
        return create(candidate, projects, repository, versions, updateLevel, overrideStrategy,
                allowParentUpgrade, deepestCommonParent, CustomUpdateLevelRules.empty(),
                UpdateLevelPatternRules.empty());
    }

    public PlanningStrategyContext create(PlanningCandidate candidate, List<PlanningProject> projects,
            Path repository, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel updateLevel, ParentPropertyOverrideStrategy overrideStrategy,
            boolean allowParentUpgrade, PlanningProject deepestCommonParent,
            CustomUpdateLevelRules customRules) {
        return create(candidate, projects, repository, versions, updateLevel, overrideStrategy,
                allowParentUpgrade, deepestCommonParent, customRules, UpdateLevelPatternRules.empty());
    }

    public PlanningStrategyContext create(PlanningCandidate candidate, List<PlanningProject> projects,
            Path repository, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel updateLevel, ParentPropertyOverrideStrategy overrideStrategy,
            boolean allowParentUpgrade, PlanningProject deepestCommonParent,
            CustomUpdateLevelRules customRules, UpdateLevelPatternRules patternRules) {
        return create(candidate, projects, repository, versions, updateLevel, overrideStrategy,
                allowParentUpgrade, deepestCommonParent, customRules, patternRules,
                ManagedExternalProjectRules.empty());
    }

    public PlanningStrategyContext create(PlanningCandidate candidate, List<PlanningProject> projects,
            Path repository, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel updateLevel, ParentPropertyOverrideStrategy overrideStrategy,
            boolean allowParentUpgrade, PlanningProject deepestCommonParent,
            CustomUpdateLevelRules customRules, UpdateLevelPatternRules patternRules,
            ManagedExternalProjectRules managedExternalProjects) {
        return create(candidate, projects, repository, versions, updateLevel, overrideStrategy,
                allowParentUpgrade, deepestCommonParent, customRules, patternRules,
                managedExternalProjects, List.of(candidate));
    }

    /** Creates a context using all candidates from the current planning run for property conflict detection. */
    public PlanningStrategyContext create(PlanningCandidate candidate, List<PlanningProject> projects,
            Path repository, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
            UpdateLevel updateLevel, ParentPropertyOverrideStrategy overrideStrategy,
            boolean allowParentUpgrade, PlanningProject deepestCommonParent,
            CustomUpdateLevelRules customRules, UpdateLevelPatternRules patternRules,
            ManagedExternalProjectRules managedExternalProjects, List<PlanningCandidate> planningCandidates) {
        List<PlanningProject> allProjects = projects == null ? List.of() : projects;
        Path root = repository.toAbsolutePath().normalize();
        prepareProjectIndex(allProjects, root);
        PlanningProject analyzed = candidate.project();
        VersionSource source = candidate.source();
        PlanningProject declarationProject = projectAt(source.sourcePomPath(), allProjects, root);
        PlanningProject propertyProject = projectAt(source.propertyPomPath(), allProjects, root);
        PlanningStrategyContext.VersionSourceOwnership declarationOwnership = ownership(
                source.sourcePomPath(), source.sourceCoordinates(), source.section(), analyzed, allProjects, root);
        PlanningStrategyContext.VersionSourceOwnership propertyOwnership = source.propertyName() == null
                ? PlanningStrategyContext.VersionSourceOwnership.UNKNOWN
                : propertyProject != null ? ownership(source.propertyPomPath(), source.sourceCoordinates(),
                        source.section(), analyzed, allProjects, root)
                        : localParentSource(analyzed, source.propertyPomPath(), root)
                                ? PlanningStrategyContext.VersionSourceOwnership.UNSELECTED_LOCAL_PARENT
                        : externalProperty(source, analyzed) ? PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT
                                : PlanningStrategyContext.VersionSourceOwnership.UNKNOWN;

        PlanningProject matchingParent = matchingLocalParentProperty(candidate, analyzed, allProjects, root);
        boolean externalPropertyMatch = source.propertyName() != null
                && ((declarationOwnership == PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT
                        && hasExternalSource(analyzed.effectivePom(), source.sourceCoordinates()))
                    || externalParentDefinesPropertyForLibrary(analyzed, source.propertyName(),
                            candidate.library().groupId() + ":" + candidate.library().artifactId()));
        boolean conflict = externalPropertyMatch && propertyUsedForAnotherId(candidate, planningCandidates);
        PlanningProject deepestCommon = overrideStrategy == ParentPropertyOverrideStrategy.DEEPEST_COMMON_PARENT
                ? deepestCommonParent : null;
        PlanningStrategyContext.ParentUpgrade parentUpgrade = allowParentUpgrade
                ? parentUpgrade(candidate, allProjects, root, versions, updateLevel,
                        customRules == null ? CustomUpdateLevelRules.empty() : customRules,
                        patternRules == null ? UpdateLevelPatternRules.empty() : patternRules,
                        managedExternalProjects == null ? ManagedExternalProjectRules.empty() : managedExternalProjects) : null;
        return new PlanningStrategyContext(root, allProjects, declarationOwnership, propertyOwnership,
                declarationProject, propertyProject, matchingParent, deepestCommon, externalPropertyMatch,
                conflict, localPropertyValue(source, propertyProject), overrideStrategy, parentUpgrade);
    }

    /** Selects one local override target per inheritance/import branch for an external property source. */
    public Map<PlanningCandidate, PlanningProject> deepestCommonParentTargets(List<PlanningCandidate> candidates,
            Map<PlanningCandidate, PlanningStrategyContext> contexts, List<PlanningProject> projects, Path repository) {
        Map<String, List<PlanningCandidate>> groups = new LinkedHashMap<>();
        for (PlanningCandidate candidate : candidates == null ? List.<PlanningCandidate>of() : candidates) {
            PlanningStrategyContext context = contexts.get(candidate);
            VersionSource source = candidate.source();
            if (context == null || source.propertyName() == null || source.sourceCoordinates() == null
                    || context.conflictingPropertyId() || context.matchingParentPropertyProject() != null
                    || !(context.matchingExternalParentProperty()
                            || context.propertyOwnership() == PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT))
                continue;
            groups.computeIfAbsent(source.sourceCoordinates() + "|" + source.propertyName(), ignored -> new ArrayList<>())
                    .add(candidate);
        }
        Map<PlanningCandidate, PlanningProject> result = new LinkedHashMap<>();
        Path root = repository.toAbsolutePath().normalize();
        for (List<PlanningCandidate> group : groups.values()) {
            Map<Path, List<PlanningCandidate>> branches = new LinkedHashMap<>();
            Map<PlanningCandidate, PlanningProject> importOwners = new LinkedHashMap<>();
            for (PlanningCandidate candidate : group) {
                List<PlanningProject> chain = localChain(candidate.project(), projects, root);
                PlanningProject importer = importOwner(chain, candidate.source().sourceCoordinates());
                if (importer != null) importOwners.put(candidate, importer);
                PlanningProject branch = importer != null ? importer
                        : chain.isEmpty() ? candidate.project() : chain.get(chain.size() - 1);
                branches.computeIfAbsent(branch.pomPath().toAbsolutePath().normalize(), ignored -> new ArrayList<>())
                        .add(candidate);
            }
            for (List<PlanningCandidate> branch : branches.values()) {
                PlanningProject importer = importOwners.get(branch.get(0));
                if (importer != null && branch.stream().allMatch(item -> importer.equals(importOwners.get(item)))) {
                    branch.forEach(candidate -> result.put(candidate, importer));
                    continue;
                }
                List<List<PlanningProject>> chains = branch.stream()
                        .map(item -> localChain(item.project(), projects, root)).toList();
                List<PlanningProject> common = chains.get(0).stream()
                        .filter(project -> chains.stream().allMatch(chain -> chain.stream()
                                .anyMatch(item -> samePath(item.pomPath(), project.pomPath())))).toList();
                PlanningProject target = common.isEmpty() ? branch.get(0).project() : common.get(0);
                branch.forEach(candidate -> result.put(candidate, target));
            }
        }
        return Map.copyOf(result);
    }

    private PlanningProject importOwner(List<PlanningProject> chain, String sourceCoordinates) {
        if (sourceCoordinates == null || !sourceCoordinates.contains(":")) return null;
        String[] coordinates = sourceCoordinates.split(":", 2);
        for (PlanningProject project : chain) {
            boolean imports = sourceReader.read(project.pomPath()).dependencies().stream()
                    .anyMatch(item -> item.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                            && matches(item.groupId(), item.artifactId(), coordinates[0], coordinates[1])
                            && "pom".equalsIgnoreCase(item.type()) && "import".equalsIgnoreCase(item.scope()));
            if (imports) return project;
        }
        return null;
    }

    private PlanningStrategyContext.ParentUpgrade parentUpgrade(PlanningCandidate candidate,
            List<PlanningProject> projects, Path repository,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, UpdateLevel updateLevel,
            CustomUpdateLevelRules customRules, UpdateLevelPatternRules patternRules,
            ManagedExternalProjectRules managedExternalProjects) {
        String sourceCoordinates = candidate.source().sourceCoordinates();
        if (sourceCoordinates == null || !sourceCoordinates.contains(":")) return null;
        String[] source = sourceCoordinates.split(":");
        if (source.length < 2) return null;

        // The effective POM may point at a dependency-management entry several
        // parent/BOM levels above the analysed project. Resolve that provenance
        // through the shared repository graph first. This makes the editable
        // project the last local node before the first external boundary.
        PlanningStrategyContext.ParentUpgrade graphUpgrade = sharedBoundaryUpgrade(
                candidate, source[0], source[1], projects, repository, versions, updateLevel, customRules, patternRules,
                managedExternalProjects);
        if (graphUpgrade != null) return graphUpgrade;

        List<PlanningProject> chain = localChain(candidate.project(), projects, repository);

        // A verbose effective POM points to the POM where the inherited version was
        // introduced. That POM can be several levels below the parent declared by
        // the analyzed project. In that case the editable change point is the
        // analyzed project's direct parent, not the deepest ancestor containing the
        // dependencyManagement entry.
        if (containsAncestor(candidate.project().effectivePom(), source[0], source[1])) {
            EffectivePom.Dependency parent = candidate.project().effectivePom().parent();
            if (parent != null) {
                String target = recommendation(parent.groupId(), parent.artifactId(), parent.version(),
                        versions, customRules.resolve(parent.groupId(), parent.artifactId(), updateLevel), patternRules);
                if (target != null) {
                    String editExpression = sourceReader.read(candidate.project().pomPath()).parentVersion();
                    return new PlanningStrategyContext.ParentUpgrade(candidate.project(), parent.groupId(),
                            parent.artifactId(), parent.version(), target, sourceCoordinates,
                            "/project/parent/version",
                            editExpression == null ? parent.version() : editExpression);
                }
            }
        }

        for (PlanningProject owner : chain) {
            EffectivePom.Dependency parent = owner.effectivePom().parent();
            if (parent != null && matches(parent.groupId(), parent.artifactId(), source[0], source[1])
                    && hasExternalSource(candidate.project().effectivePom(), sourceCoordinates)) {
                String target = recommendation(source[0], source[1], parent.version(), versions,
                        customRules.resolve(source[0], source[1], updateLevel), patternRules);
                if (target != null) {
                    String editExpression = sourceReader.read(owner.pomPath()).parentVersion();
                    return new PlanningStrategyContext.ParentUpgrade(owner, source[0], source[1],
                            parent.version(), target, sourceCoordinates, "/project/parent/version",
                            editExpression == null ? parent.version() : editExpression);
                }
            }
            ParentUpdateMarker bom = matchingImport(owner, candidate.library().groupId() + ":"
                    + candidate.library().artifactId(), source[0], source[1], versions, updateLevel,
                    projects, repository, customRules, patternRules);
            if (bom != null) return new PlanningStrategyContext.ParentUpgrade(owner, source[0], source[1],
                    bom.currentVersion(), bom.targetVersion(), sourceCoordinates,
                    bom.targetElement(), bom.editExpression(), "BOM", bom.propertyName());
        }
        return null;
    }

    private PlanningStrategyContext.ParentUpgrade sharedBoundaryUpgrade(PlanningCandidate candidate,
            String sourceGroupId, String sourceArtifactId, List<PlanningProject> projects, Path repository,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, UpdateLevel updateLevel,
            CustomUpdateLevelRules customRules, UpdateLevelPatternRules patternRules,
            ManagedExternalProjectRules managedExternalProjects) {
        if (parentsTree == null) return null;
        // A managed external parent is only an alternative change location for
        // an actual vulnerable-library upgrade. It must not be proposed merely
        // because the external parent is allow-listed when V has no eligible
        // newer version of its own.
        if (!hasVulnerableLibraryUpgrade(candidate)) return null;
        String projectId = candidate.project().effectivePom().groupId() + ":"
                + candidate.project().effectivePom().artifactId();
        ParentsTree.Boundary boundary = parentsTree.boundary(projectId, sourceGroupId + ":" + sourceArtifactId);
        if (boundary == null || !boundary.externalNode().external()) return null;

        ParentsTree.ParentTreeNode external = boundary.externalNode();
        String current = external.version();
        if (current == null || current.isBlank()) return null;
        String target = recommendation(external.groupId(), external.artifactId(), current, versions,
                customRules.resolve(external.groupId(), external.artifactId(), updateLevel), patternRules);

        PlanningProject owner = projectById(boundary.localProject().id());
        if (owner == null) return null;
        if (target == null) {
            if (!external.external() || !managedExternalProjects.matches(external.groupId(), external.artifactId())) {
                return null;
            }
            return PlanningStrategyContext.ParentUpgrade.managedExternal(owner, external.groupId(),
                    external.artifactId(), current, sourceGroupId + ":" + sourceArtifactId);
        }
        PomSourceModelReader.Model model = sourceReader.read(owner.pomPath());
        EffectivePom.Dependency declaredParent = owner.effectivePom().parent();
        if (declaredParent != null && matches(declaredParent.groupId(), declaredParent.artifactId(),
                external.groupId(), external.artifactId())) {
            String expression = model.parentVersion();
            return new PlanningStrategyContext.ParentUpgrade(owner, external.groupId(), external.artifactId(),
                    current, target, sourceGroupId + ":" + sourceArtifactId, "/project/parent/version",
                    expression == null ? current : expression);
        }

        PomSourceModelReader.DependencyDefinition bom = model.dependencies().stream()
                .filter(item -> item.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT)
                .filter(item -> "pom".equalsIgnoreCase(item.type()) && "import".equalsIgnoreCase(item.scope()))
                .filter(item -> matches(item.groupId(), item.artifactId(), external.groupId(), external.artifactId()))
                .findFirst().orElse(null);
        if (bom == null || bom.version() == null) return null;
        String property = propertyName(bom.version());
        String expression = property == null ? bom.version() : propertyValue(owner, property, projects, repository);
        if (expression == null || expression.isBlank()) expression = current;
        return property == null
                ? new PlanningStrategyContext.ParentUpgrade(owner, external.groupId(), external.artifactId(),
                current, target, sourceGroupId + ":" + sourceArtifactId,
                "/project/dependencyManagement/dependencies/dependency/version", expression, "BOM", null)
                : new PlanningStrategyContext.ParentUpgrade(owner, external.groupId(), external.artifactId(),
                current, target, sourceGroupId + ":" + sourceArtifactId, "/project/properties/" + property,
                expression, "BOM", property);
    }

    private static boolean hasVulnerableLibraryUpgrade(PlanningCandidate candidate) {
        return isNewer(candidate.currentVersion(), candidate.targetVersion())
                || isNewer(candidate.currentVersion(), candidate.cveOverrideTargetVersion());
    }

    private static boolean isNewer(String current, String target) {
        if (current == null || current.isBlank() || target == null || target.isBlank()) return false;
        try {
            return MavenVersionComparator.compareVersions(target, current) > 0;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private PlanningProject projectById(String id) {
        for (PlanningProject project : projectScope) {
            String projectId = project.effectivePom().groupId() + ":" + project.effectivePom().artifactId();
            if (projectId.equals(id)) return project;
        }
        return null;
    }

    private static boolean containsAncestor(EffectivePom effectivePom, String groupId, String artifactId) {
        if (effectivePom == null || effectivePom.pomChain() == null) return false;
        return effectivePom.pomChain().stream().skip(1)
                .anyMatch(source -> matches(source.groupId(), source.artifactId(), groupId, artifactId));
    }

    private ParentUpdateMarker matchingImport(PlanningProject project, String libraryKey, String groupId, String artifactId,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, UpdateLevel updateLevel,
            List<PlanningProject> projects, Path repository, CustomUpdateLevelRules customRules) {
        return matchingImport(project, libraryKey, groupId, artifactId, versions, updateLevel, projects, repository,
                customRules, UpdateLevelPatternRules.empty());
    }

    private ParentUpdateMarker matchingImport(PlanningProject project, String libraryKey, String groupId, String artifactId,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, UpdateLevel updateLevel,
            List<PlanningProject> projects, Path repository, CustomUpdateLevelRules customRules,
            UpdateLevelPatternRules patternRules) {
        EffectivePom.Dependency managed = java.util.stream.Stream.concat(
                        project.effectivePom().dependencies().stream(), project.effectivePom().dependencyManagement().stream())
                .filter(item -> item.key().equals(libraryKey))
                .filter(item -> originCoordinates(item.versionLocation()) != null
                        && matches(groupId, artifactId, originCoordinates(item.versionLocation())[0],
                                originCoordinates(item.versionLocation())[1]))
                .findFirst().orElse(null);
        if (managed == null) return null;
        PomSourceModelReader.DependencyDefinition source = sourceReader.read(project.pomPath()).dependencies().stream()
                .filter(item -> item.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                        && item.key().equals(groupId + ":" + artifactId)
                        && "pom".equalsIgnoreCase(item.type()) && "import".equalsIgnoreCase(item.scope()))
                .findFirst().orElse(null);
        if (source == null || source.version() == null) return null;
        String property = propertyName(source.version());
        String current = property == null ? source.version() : propertyValue(project, property, projects, repository);
        // A property may be inherited from an external parent. In that case its effective value
        // is still present in Maven's origin comment, while the local import can be made explicit.
        if (current == null) {
            current = originVersion(managed.versionLocation());
            property = null;
        }
        if (current == null) return null;
        String target = recommendation(groupId, artifactId, current, versions,
                customRules.resolve(groupId, artifactId, updateLevel), patternRules);
        if (target == null) return null;
        return property == null
                ? new ParentUpdateMarker(current, target, source.version(),
                        "/project/dependencyManagement/dependencies/dependency/version", null)
                : new ParentUpdateMarker(current, target, current, "/project/properties/" + property, property);
    }

    private String propertyValue(PlanningProject project, String property, List<PlanningProject> projects, Path repository) {
        for (PlanningProject sourceProject : localChain(project, projects, repository)) {
            PomSourceModelReader.PropertyDefinition definition = sourceReader.read(sourceProject.pomPath()).properties().get(property);
            if (definition != null) return definition.value();
        }
        return null;
    }

    private static String[] originCoordinates(EffectivePom.VersionLocation location) {
        if (location == null || location.artifact() == null) return null;
        String[] parts = location.artifact().split(":");
        return parts.length >= 2 ? new String[]{parts[0], parts[1]} : null;
    }

    private static String originVersion(EffectivePom.VersionLocation location) {
        if (location == null || location.artifact() == null) return null;
        String[] parts = location.artifact().split(":");
        return parts.length >= 3 && !parts[2].isBlank() ? parts[2] : null;
    }

    private String recommendation(String groupId, String artifactId, String current,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, UpdateLevel level) {
        return recommendation(groupId, artifactId, current, versions, level, UpdateLevelPatternRules.empty());
    }

    private String recommendation(String groupId, String artifactId, String current,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, UpdateLevel level,
            UpdateLevelPatternRules patternRules) {
        if (current == null) return null;
        VersionRecommendation recommendation = recommendations.recommend(groupId, artifactId, current,
                versions == null ? List.of() : versions.getOrDefault(groupId + ":" + artifactId, List.of()), level,
                patternRules);
        if (recommendation.recommendedVersion() == null) return null;
        return MavenVersionComparator.compareVersions(recommendation.recommendedVersion(), current) > 0
                ? recommendation.recommendedVersion() : null;
    }

    private PlanningProject matchingLocalParentProperty(PlanningCandidate candidate, PlanningProject analyzed,
            List<PlanningProject> projects, Path root) {
        String property = candidate.source().propertyName();
        if (property == null || candidate.source().propertyPomPath() == null
                || !samePath(candidate.source().propertyPomPath(), analyzed.pomPath())) return null;
        String libraryKey = candidate.library().groupId() + ":" + candidate.library().artifactId();
        for (PlanningProject parent : localChain(analyzed, projects, root).stream()
                .filter(item -> !samePath(item.pomPath(), analyzed.pomPath())).toList()) {
            if (!sourceReader.read(parent.pomPath()).properties().containsKey(property)) continue;
            boolean sameId = sourceReader.read(parent.pomPath()).dependencies().stream()
                    .anyMatch(dependency -> dependency.key().equals(libraryKey)
                            && ("${" + property + "}").equals(dependency.version()));
            if (sameId) return parent;
        }
        return null;
    }

    static boolean propertyUsedForAnotherId(PlanningCandidate candidate, List<PlanningCandidate> planningCandidates) {
        VersionSource source = candidate.source();
        if (source.propertyName() == null) return false;
        String physicalPropertyKey = source.physicalPropertyKey();
        if (physicalPropertyKey == null) return false;
        return (planningCandidates == null ? List.<PlanningCandidate>of() : planningCandidates).stream()
                .filter(Objects::nonNull)
                .map(PlanningCandidate::source)
                .filter(other -> physicalPropertyKey.equals(other.physicalPropertyKey()))
                .map(PlanningStrategyContextFactory::versionLocation)
                .filter(Objects::nonNull)
                .distinct()
                .count() > 1;
    }

    private static VersionLocation versionLocation(VersionSource source) {
        EffectivePom.VersionLocation location = source.versionLocation();
        if (location != null && location.artifact() != null && !location.artifact().isBlank()
                && location.line() != null) return new VersionLocation(location.artifact(), location.line());
        if (source.sourceCoordinates() == null || source.sourceCoordinates().isBlank()
                || source.sourceLine() == null) return null;
        return new VersionLocation(source.sourceCoordinates(), source.sourceLine());
    }

    private record VersionLocation(String artifact, Integer line) { }

    private static boolean localParentSource(PlanningProject analyzed, Path propertyPomPath, Path repository) {
        if (propertyPomPath == null) return false;
        Path sourcePath = propertyPomPath.isAbsolute() ? propertyPomPath.normalize()
                : repository.resolve(propertyPomPath).normalize();
        return analyzed.effectivePom().pomChain().stream().anyMatch(source -> source.local()
                && source.pomPath() != null && samePath(resolve(repository, source.pomPath()), sourcePath));
    }

    private boolean externalParentDefinesPropertyForLibrary(PlanningProject analyzed, String property,
            String libraryKey) {
        for (EffectivePom.PomSource pom : analyzed.effectivePom().pomChain()) {
            if (pom.local()) continue;
            Path externalPom = externalPomPath(pom);
            if (!files.exists(externalPom)) continue;
            PomSourceModelReader.Model model = sourceReader.read(externalPom);
            if (!model.properties().containsKey(property)) continue;
            boolean controlsLibrary = model.dependencies().stream().anyMatch(dependency ->
                    dependency.key().equals(libraryKey) && property.equals(propertyName(dependency.version())));
            if (controlsLibrary) return true;
        }
        return false;
    }

    private static Path externalPomPath(EffectivePom.PomSource pom) {
        Path localRepository = Path.of(System.getProperty("maven.repo.local",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
        return localRepository.resolve(pom.groupId().replace('.', File.separatorChar)).resolve(pom.artifactId())
                .resolve(pom.version()).resolve(pom.artifactId() + "-" + pom.version() + ".pom")
                .toAbsolutePath().normalize();
    }

    private static String localPropertyValue(VersionSource source, PlanningProject propertyProject) {
        return propertyProject == null || source.propertyName() == null ? source.propertyValue()
                : source.propertyValue();
    }

    private static boolean externalProperty(VersionSource source, PlanningProject analyzed) {
        return source.propertyName() != null && analyzed.effectivePom().pomChain().stream()
                .anyMatch(item -> !item.local());
    }

    private static boolean hasExternalSource(EffectivePom pom, String coordinates) {
        if (coordinates == null) return false;
        return pom.pomChain().stream().anyMatch(item -> !item.local()
                && matches(item.groupId(), item.artifactId(), coordinates.split(":", 2)[0],
                        coordinates.split(":", 2)[1]));
    }

    private List<PlanningProject> localChain(PlanningProject analyzed, List<PlanningProject> projects,
                                             Path repository) {
        Path root = repository.toAbsolutePath().normalize();
        prepareProjectIndex(projects, root);
        String cacheKey = analyzed.projectId() + "|" + analyzed.pomPath().toAbsolutePath().normalize();
        List<PlanningProject> cached = localChains.get(cacheKey);
        if (cached != null) return cached;
        List<PlanningProject> result = new ArrayList<>();
        for (EffectivePom.PomSource source : analyzed.effectivePom().pomChain()) {
            if (!source.local() || source.pomPath() == null) continue;
            Path path = resolve(root, source.pomPath());
            PlanningProject project = projectsByPom.get(path);
            if (project != null && !result.contains(project)) result.add(project);
        }
        if (result.stream().noneMatch(project -> samePath(project.pomPath(), analyzed.pomPath())))
            result.add(0, analyzed);
        List<PlanningProject> chain = List.copyOf(result);
        localChains.put(cacheKey, chain);
        return chain;
    }

    private void prepareProjectIndex(List<PlanningProject> projects, Path root) {
        boolean same = root.equals(repositoryScope) && projects.size() == projectScope.size();
        if (same) for (int index = 0; index < projects.size(); index++)
            if (projects.get(index) != projectScope.get(index)) { same = false; break; }
        if (same) return;
        Map<Path, PlanningProject> byPom = new LinkedHashMap<>();
        for (PlanningProject project : projects)
            byPom.putIfAbsent(project.pomPath().toAbsolutePath().normalize(), project);
        projectScope = List.copyOf(projects);
        repositoryScope = root;
        projectsByPom = Map.copyOf(byPom);
        localChains.clear();
        parentsTree = ParentsTree.build(projectScope, root, sourceReader, files);
    }

    private PlanningStrategyContext.VersionSourceOwnership ownership(Path sourcePath, String coordinates,
            VersionSource.SourceSection section, PlanningProject analyzed, List<PlanningProject> projects, Path root) {
        if (section == VersionSource.SourceSection.TRANSITIVE)
            return PlanningStrategyContext.VersionSourceOwnership.TRANSITIVE;
        PlanningProject source = projectAt(sourcePath, projects, root);
        if (source != null) return samePath(source.pomPath(), analyzed.pomPath())
                ? PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT
                : PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY;
        if (coordinates != null && (hasExternalSource(analyzed.effectivePom(), coordinates)
                || importsBom(analyzed, coordinates, projects, root)))
            return PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT;
        return sourcePath == null ? PlanningStrategyContext.VersionSourceOwnership.FOREIGN_PROJECT
                : PlanningStrategyContext.VersionSourceOwnership.UNKNOWN;
    }

    private boolean importsBom(PlanningProject analyzed, String coordinates, List<PlanningProject> projects, Path root) {
        String[] parts = coordinates.split(":", 2);
        return localChain(analyzed, projects, root).stream().anyMatch(project -> sourceReader.read(project.pomPath())
                .dependencies().stream().anyMatch(item -> item.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                        && matches(item.groupId(), item.artifactId(), parts[0], parts[1])
                        && "pom".equalsIgnoreCase(item.type()) && "import".equalsIgnoreCase(item.scope())));
    }

    private PlanningProject projectAt(Path sourcePath, List<PlanningProject> projects, Path root) {
        if (sourcePath == null) return null;
        prepareProjectIndex(projects, root);
        Path source = sourcePath.isAbsolute() ? sourcePath.normalize() : root.resolve(sourcePath).normalize();
        return projectsByPom.get(source);
    }

    private static Path resolve(Path root, String path) {
        Path value = Path.of(path);
        return value.isAbsolute() ? value.normalize() : root.resolve(value).normalize();
    }

    private static boolean samePath(Path left, Path right) {
        return left != null && right != null && left.toAbsolutePath().normalize().equals(right.toAbsolutePath().normalize());
    }

    private static boolean matches(String groupA, String artifactA, String groupB, String artifactB) {
        return Objects.equals(groupA, groupB) && Objects.equals(artifactA, artifactB);
    }

    private static String propertyName(String expression) {
        if (expression == null) return null;
        String value = expression.trim();
        return value.matches("^\\$\\{[^{}]+}$") ? value.substring(2, value.length() - 1) : null;
    }

    private record ParentUpdateMarker(String currentVersion, String targetVersion, String editExpression,
                                      String targetElement, String propertyName) { }
}
