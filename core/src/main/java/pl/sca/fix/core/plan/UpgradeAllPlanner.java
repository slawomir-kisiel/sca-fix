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
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.VersionRecommendation;
import pl.sca.fix.core.maven.VersionRecommendationService;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.report.UpdateLevel;

/** Builds an UPGRADE_ALL plan from editable source-POM declarations. */
public final class UpgradeAllPlanner {
    private final PomSourceModelReader source;
    private final VersionRecommendationService recommendations = new VersionRecommendationService();

    public UpgradeAllPlanner(FileSystemPort files) { source = new PomSourceModelReader(files, true); }

    public PlanDocument plan(List<PlanningProject> projects, Map<String, List<VersionCacheDocument.VersionEntry>> versions,
                             Path repository, String commitSha, UpdateLevel level) {
        Objects.requireNonNull(repository);
        UpdateLevel updateLevel = level == null ? UpdateLevel.MINOR : level;
        Path root = repository.toAbsolutePath().normalize();
        List<PlanIssue> warnings = new ArrayList<>();
        Map<Path, PomSourceModelReader.Model> models = new LinkedHashMap<>();
        for (PlanningProject project : projects) {
            Path pom = project.pomPath().toAbsolutePath().normalize();
            if (!pom.startsWith(root)) continue;
            models.put(pom, source.read(pom));
        }
        Map<String, List<Declaration>> propertyGroups = new LinkedHashMap<>();
        java.util.Set<String> bomProperties = new java.util.LinkedHashSet<>();
        List<Declaration> literals = new ArrayList<>();
        for (var entry : models.entrySet()) {
            var model = entry.getValue();
            for (var dependency : model.dependencies()) {
                if (dependency.groupId() == null || dependency.artifactId() == null
                        || dependency.version() == null || dependency.version().isBlank()) continue;
                if (dependency.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                        && "pom".equalsIgnoreCase(dependency.type())
                        && "import".equalsIgnoreCase(dependency.scope())) {
                    if (dependency.version().matches("\\$\\{[^}]+}"))
                        bomProperties.add(entry.getKey() + "|" + dependency.version().substring(2,
                                dependency.version().length() - 1));
                    String bomVersion = dependency.version();
                    if (bomVersion.matches("\\$\\{[^}]+}")) {
                        var property = model.properties().get(bomVersion.substring(2, bomVersion.length() - 1));
                        if (property != null && property.value() != null) bomVersion = property.value();
                    }
                    String target = recommend(dependency, bomVersion, versions, updateLevel);
                    if (target != null) warnings.add(new PlanIssue("BOM_UPGRADE_SIMULATION_REQUIRED",
                            "bom=" + dependency.key() + " currentVersion=" + bomVersion
                                    + " targetVersion=" + target + " pom=" + root.relativize(entry.getKey())
                                    + "; update omitted until effective-POM simulation is available"));
                    continue;
                }
                String expression = dependency.version();
                if (expression.matches("\\$\\{[^}]+}")) {
                    String property = expression.substring(2, expression.length() - 1);
                    var value = model.properties().get(property);
                    if (value == null || value.value() == null || value.value().isBlank()
                            || value.value().contains("${")) {
                        warnings.add(new PlanIssue("UPGRADE_VERSION_SOURCE_UNRESOLVED", "pom="
                                + root.relativize(entry.getKey()) + " property=" + property
                                + " could not be resolved to a local literal version"));
                        continue;
                    }
                    propertyGroups.computeIfAbsent(entry.getKey() + "|" + property, ignored -> new ArrayList<>())
                            .add(new Declaration(entry.getKey(), dependency, property, value.value()));
                } else if (!expression.contains("${")) {
                    literals.add(new Declaration(entry.getKey(), dependency, null, expression));
                } else warnings.add(new PlanIssue("UPGRADE_VERSION_SOURCE_UNRESOLVED", "pom="
                        + root.relativize(entry.getKey()) + " dependency=" + dependency.key()
                        + " version=" + expression));
            }
        }
        for (String key : bomProperties) {
            List<Declaration> unsafe = propertyGroups.remove(key);
            if (unsafe != null) warnings.add(new PlanIssue("BOM_PROPERTY_UPGRADE_SIMULATION_REQUIRED",
                    "property=" + unsafe.getFirst().property() + " pom=" + root.relativize(unsafe.getFirst().pom())
                            + " also controls an imported BOM; shared update omitted until effective-POM simulation is available"));
        }
        for (PlanningProject project : projects) {
            EffectivePom.Dependency parent = project.effectivePom().parent();
            if (parent == null || !project.effectivePom().pomChain().stream().noneMatch(sourcePom -> sourcePom.local()
                    && sourcePom.groupId().equals(parent.groupId())
                    && sourcePom.artifactId().equals(parent.artifactId())
                    && sourcePom.version().equals(parent.version()))) continue;
            String target = recommendations.recommend(parent.groupId(), parent.artifactId(), parent.version(),
                    versions.getOrDefault(parent.key(), List.of()), updateLevel).recommendedVersion();
            if (target != null) warnings.add(new PlanIssue("PARENT_UPGRADE_SIMULATION_REQUIRED",
                    "parent=" + parent.key() + " currentVersion=" + parent.version() + " targetVersion=" + target
                            + " project=" + project.projectId()
                            + "; update omitted until effective-POM simulation is available"));
        }
        List<PlanItem> items = new ArrayList<>();
        Map<Path, PlanningProject> projectsByPath = new LinkedHashMap<>();
        projects.forEach(project -> projectsByPath.put(project.pomPath().toAbsolutePath().normalize(), project));
        for (Declaration declaration : literals) {
            String target = recommend(declaration.dependency(), declaration.version(), versions, updateLevel);
            if (target == null) {
                String reason = versions.getOrDefault(declaration.dependency().key(), List.of()).isEmpty()
                        ? "VERSION_METADATA_UNAVAILABLE" : "NO_UPDATE_AVAILABLE";
                warnings.add(new PlanIssue(reason, "library=" + declaration.dependency().key()
                        + " currentVersion=" + declaration.version()));
                continue;
            }
            String strategy = declaration.dependency().section() == VersionSource.SourceSection.DEPENDENCIES
                    ? "DIRECT_DEPENDENCY" : "DEPENDENCY_MANAGEMENT";
            addItem(items, declaration, projectsByPath.get(declaration.pom()), target, strategy,
                    declaration.dependency().key(), root, commitSha);
        }
        for (var entry : propertyGroups.entrySet()) {
            List<Declaration> group = entry.getValue();
            List<Declaration> unavailable = group.stream().filter(item ->
                    versions.getOrDefault(item.dependency().key(), List.of()).isEmpty()).toList();
            if (!unavailable.isEmpty()) {
                warnings.add(new PlanIssue("VERSION_METADATA_UNAVAILABLE", "property=" + group.getFirst().property()
                        + " libraries=" + unavailable.stream().map(item -> item.dependency().key()).distinct().toList()));
                continue;
            }
            String current = group.getFirst().version();
            boolean sameCurrent = group.stream().allMatch(item -> item.version().equals(current));
            List<String> common = null;
            Map<String, VersionRecommendation> perLibrary = new LinkedHashMap<>();
            for (Declaration declaration : group) {
                VersionRecommendation recommendation = recommendation(declaration.dependency(), declaration.version(),
                        versions, updateLevel);
                perLibrary.putIfAbsent(declaration.dependency().key(), recommendation);
                List<String> eligible = recommendation.eligibleVersions();
                if (common == null) common = new ArrayList<>(eligible);
                else common.retainAll(eligible);
            }
            if (!sameCurrent || common == null || common.isEmpty()) {
                warnings.add(new PlanIssue("UPGRADE_PROPERTY_CONFLICT", "property="
                        + group.getFirst().property() + " pom=" + root.relativize(group.getFirst().pom())
                        + " libraries=" + group.stream().map(item -> item.dependency().key()).distinct().toList()));
                continue;
            }
            common.sort(new pl.sca.fix.core.maven.MavenVersionComparator().reversed());
            String target = common.getFirst();
            for (VersionRecommendation recommendation : perLibrary.values()) {
                if (recommendation.recommendedVersion() != null
                        && pl.sca.fix.core.maven.MavenVersionComparator.compareVersions(
                                recommendation.recommendedVersion(), target) > 0) {
                    warnings.add(new PlanIssue("UPGRADE_SHARED_PROPERTY_LIMITED", "library="
                            + recommendation.groupId() + ":" + recommendation.artifactId()
                            + " individualRecommendation=" + recommendation.recommendedVersion()
                            + " sharedVersion=" + target + " property=" + group.getFirst().property()));
                }
            }
            Declaration representative = group.getFirst();
            addItem(items, representative, projectsByPath.get(representative.pom()), target, "PROPERTY",
                    group.stream().map(item -> item.dependency().key()).distinct().sorted()
                            .collect(java.util.stream.Collectors.joining(",")), root, commitSha);
        }
        items.sort(Comparator.comparing((PlanItem item) -> item.project().pomPath())
                .thenComparing(item -> item.artifact().groupId()).thenComparing(item -> item.artifact().artifactId()));
        String id = "plan-" + hash(commitSha + "|UPGRADE_ALL|" + items.stream()
                .map(item -> item.itemId() + item.targetVersion()).reduce("", String::concat)).substring(0, 16);
        return new PlanDocument(1, id, Instant.now(), new PlanRepository(root.toString(), commitSha),
                updateLevel, items, List.copyOf(new LinkedHashSet<>(warnings)), List.of());
    }

    private String recommend(PomSourceModelReader.DependencyDefinition dependency, String current,
                             Map<String, List<VersionCacheDocument.VersionEntry>> versions, UpdateLevel level) {
        return recommendation(dependency, current, versions, level).recommendedVersion();
    }

    private VersionRecommendation recommendation(PomSourceModelReader.DependencyDefinition dependency, String current,
                             Map<String, List<VersionCacheDocument.VersionEntry>> versions, UpdateLevel level) {
        String[] parts = dependency.key().split(":", 2);
        return recommendations.recommend(parts[0], parts[1], current,
                versions.getOrDefault(dependency.key(), List.of()), level);
    }

    private static void addItem(List<PlanItem> items, Declaration declaration, PlanningProject project,
                                String target, String strategy, String affected, Path root, String commitSha) {
        if (project == null) return;
        String pomPath = declaration.pom().toAbsolutePath().normalize().toString();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("planningMode", "UPGRADE_ALL");
        details.put("affectedLibraries", affected);
        if (declaration.property() != null) details.put("propertyName", declaration.property());
        var dependency = declaration.dependency();
        if (dependency.scope() != null) details.put("scope", dependency.scope());
        if (dependency.type() != null) details.put("type", dependency.type());
        if (dependency.classifier() != null) details.put("classifier", dependency.classifier());
        details.put("sourceSection", dependency.section().name());
        String targetElements = strategy.equals("PROPERTY") ? "/project/properties/" + declaration.property()
                : strategy.equals("DIRECT_DEPENDENCY") ? "/project/dependencies/dependency/version"
                : "/project/dependencyManagement/dependencies/dependency/version";
        details.put("targetElements", targetElements);
        String itemId = hash(pomPath + "|" + strategy + "|" + declaration.dependency().key() + "|"
                + declaration.property() + "|" + target).substring(0, 16);
        items.add(new PlanItem(itemId, new PlanProject(project.effectivePom().groupId(),
                project.effectivePom().artifactId(), project.effectivePom().version(),
                root.relativize(project.pomPath().toAbsolutePath().normalize()).toString().replace('\\', '/')),
                new PlanArtifact(dependency.groupId(), dependency.artifactId()), declaration.version(), target,
                strategy, null, project.effectivePom().metadata().hash(),
                commitSha, "PLANNED", List.of(), List.of(), details));
    }

    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(String.valueOf(value).getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private record Declaration(Path pom, PomSourceModelReader.DependencyDefinition dependency,
                               String property, String version) { }
}
