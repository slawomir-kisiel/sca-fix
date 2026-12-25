package pl.sca.fix.core.plan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.maven.MavenProjectStateProvider;
import pl.sca.fix.core.report.UpdateLevel;

/** Builds an update-all plan from editable source-POM declarations. */
public final class UpdateAllPlanner {
    private static final Logger LOG = LoggerFactory.getLogger(UpdateAllPlanner.class);

    private final PomSourceModelReader source;
    private final MavenProjectStateProvider projectStates;
    public UpdateAllPlanner(FileSystemPort files) {
        source = new PomSourceModelReader(files, true);
        projectStates = null;
    }

    public UpdateAllPlanner(FileSystemPort files, MavenProjectStateProvider projectStates) {
        source = null;
        this.projectStates = Objects.requireNonNull(projectStates, "projectStates must not be null");
    }

    private PomSourceModelReader.Model sourceModel(Path pom) {
        return projectStates == null ? source.read(pom) : projectStates.sourceModel(pom);
    }

    public PlanDocument plan(List<PlanningProject> projects,
                             Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                             Path repository, String commitSha, UpdateLevel level) {
        return plan(projects, versions, repository, commitSha, level, List.of(),
                CustomUpdateLevelRules.empty(), UpdateLevelPatternRules.empty());
    }

    public PlanDocument plan(List<PlanningProject> projects,
                             Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                             Path repository, String commitSha, UpdateLevel level,
                             List<String> skipLibraries) {
        return plan(projects, versions, repository, commitSha, level, skipLibraries,
                CustomUpdateLevelRules.empty(), UpdateLevelPatternRules.empty());
    }

    public PlanDocument plan(List<PlanningProject> projects,
                             Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                             Path repository, String commitSha, UpdateLevel level,
                             List<String> skipLibraries, CustomUpdateLevelRules customRules,
                             UpdateLevelPatternRules patternRules) {
        return plan(projects, versions, repository, commitSha, level, skipLibraries, customRules, patternRules,
                RejectPatternRules.empty());
    }

    public PlanDocument plan(List<PlanningProject> projects,
                             Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                             Path repository, String commitSha, UpdateLevel level,
                             List<String> skipLibraries, CustomUpdateLevelRules customRules,
                             UpdateLevelPatternRules patternRules, RejectPatternRules rejectRules) {
        return plan(projects, versions, repository, commitSha,
                new DefaultVersionUpdatePolicy(level, customRules, patternRules, rejectRules), skipLibraries);
    }

    public PlanDocument plan(List<PlanningProject> projects,
                             Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                             Path repository, String commitSha, VersionUpdatePolicy updatePolicy,
                             List<String> skipLibraries) {
        Objects.requireNonNull(repository, "repository");
        VersionUpdatePolicy effectivePolicy = updatePolicy == null
                ? new DefaultVersionUpdatePolicy(UpdateLevel.MINOR, null, null) : updatePolicy;
        Path root = repository.toAbsolutePath().normalize();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        List<PlanSkipRule> skipRules = PlanSkipRule.parseAll(skipLibraries);
        Map<Path, PomSourceModelReader.Model> models = new LinkedHashMap<>();
        Set<String> localProjectKeys = new java.util.HashSet<>();

        for (PlanningProject project : projects) {
            Path pom = project.pomPath().toAbsolutePath().normalize();
            if (!pom.startsWith(root)) continue;
            models.put(pom, sourceModel(pom));
            localProjectKeys.add(project.effectivePom().groupId() + ":" + project.effectivePom().artifactId());
        }

        Map<String, List<Declaration>> propertyGroups = new LinkedHashMap<>();
        List<Declaration> literals = new ArrayList<>();
        for (var entry : models.entrySet()) {
            PomSourceModelReader.Model model = entry.getValue();
            for (PomSourceModelReader.DependencyDefinition dependency : model.dependencies()) {
                if (!valid(dependency)) continue;
                boolean skipped = matchesSkip(skipRules, dependency.key(), dependency.version());
                if (localProjectKeys.contains(dependency.key())) {
                    if (!isProperty(dependency.version())) warnings.add(new PlanIssue(
                            "LOCAL_PROJECT_LITERAL_VERSION", "pom=" + root.relativize(entry.getKey())
                                    + " dependency=" + dependency.key() + " version=" + dependency.version()));
                    continue;
                }
                String property = propertyName(dependency.version());
                if (property != null) {
                    PomSourceModelReader.PropertyDefinition definition = model.properties().get(property);
                    if (definition == null || definition.value() == null || definition.value().isBlank()
                            || definition.value().contains("${")) {
                        warnings.add(new PlanIssue("UPGRADE_VERSION_SOURCE_UNRESOLVED", "pom="
                                + root.relativize(entry.getKey()) + " property=" + property
                                + " could not be resolved to a local literal version"));
                    } else {
                        propertyGroups.computeIfAbsent(entry.getKey() + "|" + property,
                                ignored -> new ArrayList<>()).add(new Declaration(entry.getKey(), dependency,
                                property, definition.value(), null, null, skipped));
                    }
                } else if (!dependency.version().contains("${")) {
                    String forcedStrategy = isImportedBom(dependency) ? "UPGRADE_PARENT" : null;
                    String editKind = isImportedBom(dependency) ? "BOM" : null;
                    literals.add(new Declaration(entry.getKey(), dependency, null, dependency.version(),
                            forcedStrategy, editKind, skipped));
                } else {
                    warnings.add(new PlanIssue("UPGRADE_VERSION_SOURCE_UNRESOLVED", "pom="
                            + root.relativize(entry.getKey()) + " dependency=" + dependency.key()
                            + " version=" + dependency.version()));
                }
            }
        }

        // A parent is planned only when the effective parent is outside the selected repository.
        for (PlanningProject project : projects) {
            EffectivePom effective = project.effectivePom();
            EffectivePom.Dependency parent = effective.parent();
            if (parent == null || localProjectKeys.contains(parent.key())) continue;
            boolean skipped = matchesSkip(skipRules, parent.key(), parent.version());
            Path pom = project.pomPath().toAbsolutePath().normalize();
            PomSourceModelReader.Model model = models.get(pom);
            if (model == null) continue;
            String sourceVersion = model.parentVersion();
            String property = propertyName(sourceVersion);
            if (property != null) {
                PomSourceModelReader.PropertyDefinition definition = model.properties().get(property);
                if (definition != null && definition.value() != null && !definition.value().isBlank()) {
                    propertyGroups.computeIfAbsent(pom + "|" + property, ignored -> new ArrayList<>())
                            .add(new Declaration(pom, parentDefinition(parent, property), property,
                                    definition.value(), null, null, skipped));
                }
            } else if (sourceVersion != null && !sourceVersion.isBlank()) {
                literals.add(new Declaration(pom, parentDefinition(parent, null), null, sourceVersion,
                        "UPGRADE_PARENT", "PARENT", skipped));
            }
        }

        Map<Path, PlanningProject> projectsByPath = new LinkedHashMap<>();
        projects.forEach(project -> projectsByPath.put(project.pomPath().toAbsolutePath().normalize(), project));
        List<PlanItem> items = new ArrayList<>();
        int total = literals.size() + propertyGroups.size();
        int index = 0;
        for (Declaration declaration : literals) {
            planDeclaration(items, warnings, declaration, projectsByPath, versions,
                    effectivePolicy, root, commitSha, ++index, total);
        }
        for (List<Declaration> group : propertyGroups.values()) {
            planPropertyGroup(items, warnings, group, projectsByPath, versions,
                    effectivePolicy, root, commitSha, ++index, total);
        }

        Map<String, PlanItem> uniqueItems = new LinkedHashMap<>();
        for (PlanItem item : items) {
            String changeKey = physicalChangeKey(item);
            PlanItem previous = uniqueItems.putIfAbsent(changeKey, item);
            if (previous != null && !Objects.equals(previous.targetVersion(), item.targetVersion())) {
                errors.add(new PlanIssue("UPDATE_ALL_CHANGE_CONFLICT", "source=" + changeKey
                        + " targets=" + previous.targetVersion() + "," + item.targetVersion()
                        + " strategies=" + previous.strategy() + "," + item.strategy()));
            }
        }
        items = new ArrayList<>(uniqueItems.values());

        items.sort(Comparator.comparing((PlanItem item) -> item.project().pomPath())
                .thenComparing(item -> item.artifact().groupId())
                .thenComparing(item -> item.artifact().artifactId()));
        String id = "plan-" + hash(commitSha + "|UPDATE_ALL|"
                + items.stream().map(item -> item.itemId() + item.targetVersion()).reduce("", String::concat))
                .substring(0, 16);
        return new PlanDocument(1, id, Instant.now(), new PlanRepository(root.toString(), commitSha),
                effectivePolicy.getDefaultUpdateLevel(),
                items, List.copyOf(new LinkedHashSet<>(warnings)), List.copyOf(new LinkedHashSet<>(errors)), "PLANNED");
    }

    private void planDeclaration(List<PlanItem> items, List<PlanIssue> warnings, Declaration declaration,
                                 Map<Path, PlanningProject> projectsByPath,
                                 Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                                 VersionUpdatePolicy updatePolicy, Path root, String commitSha,
                                 int index, int total) {
        String key = declaration.dependency().key();
        LOG.info("UPDATE_ALL planning ({}/{}) library={} pom={}", index, total, key,
                root.relativize(declaration.pom()));
        List<VersionCacheDocument.VersionEntry> available = versions.getOrDefault(key, List.of());
        if (available.isEmpty()) {
            warnings.add(new PlanIssue("VERSION_METADATA_UNAVAILABLE", "library=" + key
                    + " currentVersion=" + declaration.version()));
            return;
        }
        String groupId = declaration.dependency().groupId();
        String artifactId = declaration.dependency().artifactId();
        String target = updatePolicy.recommend(groupId, artifactId, declaration.version(), available)
                .recommendedVersion();
        if (target == null) return;
        String strategy = declaration.forcedStrategy() != null ? declaration.forcedStrategy()
                : declaration.dependency().section() == VersionSource.SourceSection.DEPENDENCIES
                ? "DIRECT_DEPENDENCY" : "DEPENDENCY_MANAGEMENT";
        addItem(items, declaration, projectsByPath.get(declaration.pom()), target, strategy, key, root, commitSha,
                declaration.skipped());
    }

    private void planPropertyGroup(List<PlanItem> items, List<PlanIssue> warnings, List<Declaration> group,
                                   Map<Path, PlanningProject> projectsByPath,
                                   Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                                   VersionUpdatePolicy updatePolicy, Path root, String commitSha,
                                   int index, int total) {
        Declaration representative = group.get(0);
        LOG.info("UPDATE_ALL planning ({}/{}) property={} pom={}", index, total, representative.property(),
                root.relativize(representative.pom()));
        List<String> missing = group.stream()
                .filter(item -> versions.getOrDefault(item.dependency().key(), List.of()).isEmpty())
                .map(item -> item.dependency().key()).distinct().toList();
        if (!missing.isEmpty()) {
            warnings.add(new PlanIssue("VERSION_METADATA_UNAVAILABLE", "property=" + representative.property()
                    + " libraries=" + missing));
            return;
        }
        String current = representative.version();
        if (group.stream().anyMatch(item -> !current.equals(item.version()))) {
            warnings.add(new PlanIssue("UPGRADE_PROPERTY_CONFLICT", "property=" + representative.property()
                    + " pom=" + root.relativize(representative.pom()) + " libraries="
                    + group.stream().map(item -> item.dependency().key()).distinct().toList()));
            return;
        }
        List<String> common = null;
        for (Declaration declaration : group) {
            List<String> eligible = updatePolicy.recommend(declaration.dependency().groupId(),
                    declaration.dependency().artifactId(), declaration.version(),
                    versions.getOrDefault(declaration.dependency().key(), List.of())).eligibleVersions();
            if (common == null) common = new ArrayList<>(eligible);
            else common.retainAll(eligible);
        }
        if (common == null || common.isEmpty()) return;
        addItem(items, representative, projectsByPath.get(representative.pom()), common.get(common.size() - 1), "PROPERTY",
                group.stream().map(item -> item.dependency().key()).distinct().sorted()
                        .collect(java.util.stream.Collectors.joining(",")), root, commitSha,
                group.stream().anyMatch(Declaration::skipped));
    }

    private static String physicalChangeKey(PlanItem item) {
        String property = item.details().getOrDefault("propertyName", "");
        String section = item.details().getOrDefault("sourceSection", "");
        String editKind = item.details().getOrDefault("editKind", "");
        String target = item.details().getOrDefault("targetElements", "");
        return item.project().pomPath() + "|" + section + "|" + editKind + "|"
                + property + "|" + item.artifact().groupId() + ":" + item.artifact().artifactId()
                + "|" + target;
    }

    private static void addItem(List<PlanItem> items, Declaration declaration, PlanningProject project,
                                String target, String strategy, String affected, Path root, String commitSha,
                                boolean skipped) {
        if (project == null) return;
        String pomPath = declaration.pom().toAbsolutePath().normalize().toString();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("planningMode", "UPDATE_ALL");
        details.put("affectedLibraries", affected);
        if (declaration.property() != null) details.put("propertyName", declaration.property());
        if (declaration.editKind() != null) details.put("editKind", declaration.editKind());
        var dependency = declaration.dependency();
        if (dependency.scope() != null) details.put("scope", dependency.scope());
        if (dependency.type() != null) details.put("type", dependency.type());
        if (dependency.classifier() != null) details.put("classifier", dependency.classifier());
        details.put("sourceSection", dependency.section().name());
        String targetElements = strategy.equals("PROPERTY") ? "/project/properties/" + declaration.property()
                : strategy.equals("DIRECT_DEPENDENCY") ? "/project/dependencies/dependency/version"
                : strategy.equals("UPGRADE_PARENT") && "PARENT".equalsIgnoreCase(declaration.editKind())
                ? "/project/parent/version" : "/project/dependencyManagement/dependencies/dependency/version";
        details.put("targetElements", targetElements);
        String itemId = hash(pomPath + "|" + strategy + "|" + dependency.key() + "|"
                + declaration.property() + "|" + target).substring(0, 16);
        String status = skipped ? "SKIPPED" : "PLANNED";
        String message = skipped ? "Library excluded by skip rule" : null;
        if (skipped) details.put("skipReason", message);
        items.add(new PlanItem(itemId, new PlanProject(project.effectivePom().groupId(),
                project.effectivePom().artifactId(), project.effectivePom().version(),
                root.relativize(project.pomPath().toAbsolutePath().normalize()).toString().replace('\\', '/')),
                new PlanArtifact(dependency.groupId(), dependency.artifactId()), declaration.version(), target,
                strategy, null, project.effectivePom().metadata().hash(), commitSha, status, List.of(), List.of(),
                details, message));
    }

    private static PomSourceModelReader.DependencyDefinition parentDefinition(EffectivePom.Dependency parent,
                                                                               String property) {
        String version = property == null ? parent.version() : "${" + property + "}";
        return new PomSourceModelReader.DependencyDefinition(parent.groupId(), parent.artifactId(), version,
                null, "pom", null, VersionSource.SourceSection.DEPENDENCIES, 0, 0);
    }

    private static boolean valid(PomSourceModelReader.DependencyDefinition dependency) {
        return dependency.groupId() != null && dependency.artifactId() != null
                && dependency.version() != null && !dependency.version().isBlank();
    }

    private static boolean matchesSkip(List<PlanSkipRule> rules, String key, String version) {
        Coordinate coordinate = Coordinate.parse(key);
        return !coordinate.isBlank() && rules.stream().anyMatch(rule ->
                rule.matches(coordinate.groupId(), coordinate.artifactId(), version));
    }

    private static boolean isImportedBom(PomSourceModelReader.DependencyDefinition dependency) {
        return dependency.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                && "pom".equalsIgnoreCase(dependency.type()) && "import".equalsIgnoreCase(dependency.scope());
    }

    private static boolean isProperty(String version) { return propertyName(version) != null; }

    private static String propertyName(String version) {
        if (version == null || !version.startsWith("${") || !version.endsWith("}")) return null;
        String value = version.substring(2, version.length() - 1).trim();
        return value.isBlank() ? null : value;
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(value).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private record Declaration(Path pom, PomSourceModelReader.DependencyDefinition dependency,
                               String property, String version, String forcedStrategy, String editKind,
                               boolean skipped) { }
}
