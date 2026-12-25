package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.HashSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.report.CanonicalScanReport;
import pl.sca.fix.core.report.CorrelationResult;
import pl.sca.fix.core.report.CorrelationEntry;
import pl.sca.fix.core.report.CorrelationStatus;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.VulnerableLibrary;
import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.VersionCacheDocument;

/** Resolves every dependency coordinate whose version is controlled by a reported property's source. */
public final class PlanningVersionRequirements {
    private static final Logger LOG = LoggerFactory.getLogger(PlanningVersionRequirements.class);
    private final VersionSourceResolver sources;
    private final PomSourceModelReader sourceReader;
    private String indexedFingerprint;
    private boolean indexInvalidated = true;
    private long indexBuilds;
    private Map<String, List<SharedPropertyLibrary>> librariesByProperty = Map.of();

    public PlanningVersionRequirements(FileSystemPort files) {
        this(files, new PomSourceModelReader(files, true));
    }

    PlanningVersionRequirements(FileSystemPort files, PomSourceModelReader sourceReader) {
        this.sourceReader = sourceReader;
        this.sources = new VersionSourceResolver(files, sourceReader);
    }

    PomSourceModelReader sourceReader() { return sourceReader; }
    VersionSourceResolver sourceResolver() { return sources; }

    /** Imported BOMs are not retained as import declarations in Maven's expanded effective model. */
    public Set<String> importedBomCoordinates(List<PlanningProject> projects) {
        if (projects == null || projects.isEmpty()) return Set.of();
        Set<String> result = new TreeSet<>();
        for (PlanningProject project : projects) {
            sourceReader.read(project.pomPath()).dependencies().stream()
                    .filter(item -> item.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                            && "pom".equalsIgnoreCase(item.type()) && "import".equalsIgnoreCase(item.scope()))
                    .map(PomSourceModelReader.DependencyDefinition::key)
                    .filter(key -> key.contains(":") && !key.startsWith("null:"))
                    .forEach(result::add);
        }
        return Set.copyOf(result);
    }

    /** Drops facts derived from source POMs after temporary or persistent edits. */
    public synchronized void invalidate() {
        // Keep the last index available for diagnostics, but prevent it from
        // being reused until a later read supplies a fresh project fingerprint.
        indexInvalidated = true;
        indexedFingerprint = null;
        sourceReader.clearCache();
    }

    /** Returns the number of full shared-property index builds in this instance. */
    long indexBuildCount() {
        return indexBuilds;
    }

    /**
     * Returns extra coordinates needed to evaluate shared-property recommendations.
     * The list includes the reported libraries too; callers can de-duplicate it with
     * their ordinary report and parent/BOM coordinates.
     */
    public Set<String> sharedPropertyCoordinates(CanonicalScanReport report, CorrelationResult correlation,
            List<PlanningProject> projects, Path repository) {
        if (report == null || correlation == null || projects == null || projects.isEmpty()) return Set.of();

        Map<String, PlanningProject> projectsById = new LinkedHashMap<>();
        projects.forEach(project -> projectsById.putIfAbsent(project.projectId(), project));
        Map<String, List<pl.sca.fix.core.report.CorrelationEntry>> correlationByLibrary = new LinkedHashMap<>();
        correlation.entries().forEach(entry -> correlationByLibrary
                .computeIfAbsent(entry.libraryKey(), ignored -> new ArrayList<>()).add(entry));
        Set<String> physicalProperties = new LinkedHashSet<>();
        for (VulnerableLibrary library : report.vulnerableLibraries()) {
            String key = library.groupId() + ":" + library.artifactId() + ":" + library.version();
            for (var entry : correlationByLibrary.getOrDefault(key, List.of()))
                for (var occurrence : entry.occurrences()) {
                    PlanningProject project = projectsById.get(occurrence.projectId());
                    if (project == null) continue;
                    VersionSource source = sources.resolve(library, project, projects, repository);
                    if (source.physicalPropertyKey() != null) physicalProperties.add(source.physicalPropertyKey());
                }
        }
        if (physicalProperties.isEmpty()) return Set.of();

        Set<String> coordinates = new TreeSet<>();
        Map<String, List<SharedPropertyLibrary>> index = index(projects, repository);
        physicalProperties.forEach(property -> index.getOrDefault(property, List.of())
                .forEach(library -> coordinates.add(library.key())));
        return Set.copyOf(coordinates);
    }

    public List<SharedPropertyLibrary> librariesFor(VersionSource propertySource,
            List<PlanningProject> projects, Path repository) {
        String identity = propertySource == null ? null : propertySource.physicalPropertyKey();
        if (identity == null || projects == null) return List.of();
        return index(projects, repository).getOrDefault(identity, List.of());
    }

    /**
     * Calculates a recommendation from versions that every consumer of the
     * same physical property can resolve.  The policy is applied only after
     * the intersection is built, so a shared property can never be advanced
     * for one dependency to a value unavailable to another dependency.
     */
    public pl.sca.fix.core.maven.VersionRecommendation recommendSharedProperty(
            VersionSource propertySource, String groupId, String artifactId, String currentVersion,
            List<VersionCacheDocument.VersionEntry> primaryVersions, PipelineVersionPolicy policy,
            List<PlanningProject> projects, Path repository,
            Map<String, List<VersionCacheDocument.VersionEntry>> versionsByCoordinate,
            boolean cveOverride) {
        List<SharedPropertyLibrary> consumers = librariesFor(propertySource, projects, repository);
        if (consumers.isEmpty()) {
            return cveOverride ? policy.recommendCveOverride(groupId, artifactId, currentVersion, primaryVersions)
                    : policy.recommendNormal(groupId, artifactId, currentVersion, primaryVersions);
        }

        Set<String> commonVersions = null;
        for (SharedPropertyLibrary consumer : consumers) {
            // The shared-property restriction is meaningful only when the
            // caller supplied version metadata for every consumer.  Some
            // callers intentionally load only the primary coordinate; in
            // that case preserve the ordinary recommendation instead of
            // treating an absent cache entry as an empty version set.
            if (versionsByCoordinate == null || !versionsByCoordinate.containsKey(consumer.key())) {
                return cveOverride ? policy.recommendCveOverride(groupId, artifactId, currentVersion, primaryVersions)
                        : policy.recommendNormal(groupId, artifactId, currentVersion, primaryVersions);
            }
            List<VersionCacheDocument.VersionEntry> versions = versionsByCoordinate.get(consumer.key());
            Set<String> available = new HashSet<>();
            versions.stream().map(VersionCacheDocument.VersionEntry::version)
                    .filter(version -> version != null && !version.isBlank())
                    .forEach(available::add);
            if (commonVersions == null) commonVersions = available;
            else {
                Set<String> intersection = new HashSet<>(commonVersions);
                intersection.retainAll(available);
                commonVersions = intersection;
            }
            if (commonVersions.isEmpty()) break;
        }
        if (commonVersions == null || commonVersions.isEmpty()) {
            return cveOverride ? policy.recommendCveOverride(groupId, artifactId, currentVersion, List.of())
                    : policy.recommendNormal(groupId, artifactId, currentVersion, List.of());
        }

        Set<String> allowedVersions = Set.copyOf(commonVersions);
        List<VersionCacheDocument.VersionEntry> candidates = primaryVersions == null ? List.of()
                : primaryVersions.stream().filter(entry -> allowedVersions.contains(entry.version())).toList();
        return cveOverride ? policy.recommendCveOverride(groupId, artifactId, currentVersion, candidates)
                : policy.recommendNormal(groupId, artifactId, currentVersion, candidates);
    }

    /**
     * Returns all coordinates sharing the source property of a direct dependency
     * selected as a fallback for a matched transitive finding.
     */
    public Set<String> directTransitiveCoordinates(CorrelationResult correlation,
            List<ProjectTree> trees, List<PlanningProject> projects, Path repository) {
        if (correlation == null || trees == null || projects == null) return Set.of();
        Map<String, ProjectTree> treesByProject = new LinkedHashMap<>();
        trees.forEach(tree -> treesByProject.putIfAbsent(tree.projectId(), tree));
        Map<String, PlanningProject> projectsById = new LinkedHashMap<>();
        projects.forEach(project -> projectsById.putIfAbsent(project.projectId(), project));
        Set<String> result = new LinkedHashSet<>();
        for (CorrelationEntry entry : correlation.entries()) {
            if (entry.status() != CorrelationStatus.MATCHED) continue;
            for (DependencyTreeOccurrence occurrence : entry.occurrences()) {
                ProjectTree projectTree = treesByProject.get(occurrence.projectId());
                PlanningProject project = projectsById.get(occurrence.projectId());
                DependencyTreeNode direct = projectTree == null ? null
                        : firstDependencyNode(projectTree.tree().root(), occurrence.vulnerableNodeId());
                if (project == null || direct == null) continue;
                VulnerableLibrary library = new VulnerableLibrary(direct.coordinate().groupId(),
                        direct.coordinate().artifactId(), direct.coordinate().version(), List.of(), null, null, List.of());
                VersionSource source = sources.resolve(library, project, projects, repository);
                if (source.physicalPropertyKey() != null) {
                    librariesFor(source, projects, repository).forEach(item -> result.add(item.key()));
                } else {
                    result.add(library.groupId() + ":" + library.artifactId());
                }
            }
        }
        return Set.copyOf(result);
    }

    private static DependencyTreeNode firstDependencyNode(DependencyTreeNode root, String nodeId) {
        if (root == null || nodeId == null || nodeId.isBlank()) return null;
        String first = nodeId.contains(".") ? nodeId.substring(0, nodeId.indexOf('.')) : nodeId;
        try {
            int index = Integer.parseInt(first);
            return index >= 0 && index < root.children().size() ? root.children().get(index) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private synchronized Map<String, List<SharedPropertyLibrary>> index(List<PlanningProject> projects,
                                                                         Path repository) {
        Path root = repository.toAbsolutePath().normalize();
        String fingerprint = indexFingerprint(projects, root);
        if (!indexInvalidated && fingerprint.equals(indexedFingerprint)) {
            LOG.debug("Shared-property index cache=HIT fingerprint={}", shortFingerprint(fingerprint));
            return librariesByProperty;
        }
        long started = System.nanoTime();
        PomSourceModelReader.ReadStats before = sourceReader.stats();
        Map<String, Set<SharedPropertyLibrary>> mutable = new LinkedHashMap<>();
        for (PlanningProject project : projects) {
            List<EffectivePom.Dependency> dependencies = new ArrayList<>(project.effectivePom().dependencies());
            dependencies.addAll(project.effectivePom().dependencyManagement());
            for (EffectivePom.Dependency dependency : dependencies) {
                if (dependency.version() == null || dependency.version().isBlank()) continue;
                VulnerableLibrary library = new VulnerableLibrary(dependency.groupId(), dependency.artifactId(),
                        dependency.version(), List.of(), null, null, List.of());
                VersionSource source = sources.resolve(library, project, projects, root);
                String property = source.physicalPropertyKey();
                if (property != null) mutable.computeIfAbsent(property, ignored -> new LinkedHashSet<>())
                        .add(new SharedPropertyLibrary(dependency.key(), dependency.version()));
            }
        }
        Map<String, List<SharedPropertyLibrary>> built = new LinkedHashMap<>();
        mutable.forEach((key, values) -> built.put(key, values.stream().sorted().toList()));
        indexedFingerprint = fingerprint;
        indexInvalidated = false;
        indexBuilds++;
        librariesByProperty = Map.copyOf(built);
        PomSourceModelReader.ReadStats after = sourceReader.stats();
        LOG.info("Indexed shared-property libraries cache=MISS fingerprint={} projects={} declarations={} propertyGroups={} elapsedMs={}",
                shortFingerprint(fingerprint),
                projects.size(), mutable.values().stream().mapToInt(Set::size).sum(), mutable.size(),
                java.time.Duration.ofNanos(System.nanoTime() - started).toMillis());
        LOG.debug("Planning POM source analysis reads={} parses={} cacheHits={}",
                after.reads() - before.reads(), after.parses() - before.parses(),
                after.cacheHits() - before.cacheHits());
        return librariesByProperty;
    }

    /** Builds a stable key from project identity and effective-POM content metadata. */
    private static String indexFingerprint(List<PlanningProject> projects, Path repository) {
        String payload = projects.stream()
                .sorted(java.util.Comparator.comparing(PlanningProject::projectId)
                        .thenComparing(project -> project.pomPath().toString()))
                .map(project -> project.projectId() + "|" + project.pomPath() + "|" + project.editable()
                        + "|" + project.effectivePom().metadata().hash())
                .collect(java.util.stream.Collectors.joining("\n", repository + "\n", ""));
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private static String shortFingerprint(String fingerprint) {
        return fingerprint == null ? "none" : fingerprint.substring(0, Math.min(12, fingerprint.length()));
    }

    public record SharedPropertyLibrary(String key, String currentVersion) implements Comparable<SharedPropertyLibrary> {
        @Override public int compareTo(SharedPropertyLibrary other) {
            int keyOrder = key.compareTo(other.key);
            return keyOrder != 0 ? keyOrder : currentVersion.compareTo(other.currentVersion);
        }
    }
}
