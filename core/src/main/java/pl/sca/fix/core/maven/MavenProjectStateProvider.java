package pl.sca.fix.core.maven;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.model.ArtifactCoordinate;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.plan.PomSourceModelReader;
import pl.sca.fix.core.plan.VersionSource;
import pl.sca.fix.core.discovery.MavenPomParser;
import pl.sca.fix.core.discovery.PomDescriptor;

/** Lazily provides effective-POM and dependency-tree state for local Maven projects. */
public final class MavenProjectStateProvider {
    private static final Logger LOG = LoggerFactory.getLogger(MavenProjectStateProvider.class);
    private final EffectivePomProvider effectivePoms;
    private final FileSystemPort files;
    private final MavenPort maven;
    private final JsonDependencyTreeParser treeParser;
    private final DependencyTreeFileReader treeReader;
    private final DependencyTreeFileWriter treeWriter;
    private final PomSourceModelReader sourcePoms;
    private final MavenPomParser pomParser;
    private final Map<Path, CachedTree> trees = new ConcurrentHashMap<>();
    /** Tree entries whose disk snapshots must not be reused after invalidation. */
    private final Set<Path> invalidatedTrees = ConcurrentHashMap.newKeySet();
    private final Map<Path, ProjectStateRequest> requests = new ConcurrentHashMap<>();
    private final Map<Path, Set<Path>> consumers = new ConcurrentHashMap<>();
    private final Map<Path, Set<Path>> sourcesByConsumer = new ConcurrentHashMap<>();
    private final Map<Path, CachedSourceModel> sourceModels = new ConcurrentHashMap<>();
    private final Map<Path, EffectivePom> effectiveModels = new ConcurrentHashMap<>();
    private final Map<Path, Path> repositories = new ConcurrentHashMap<>();
    private final Map<Path, List<Path>> parentChains = new ConcurrentHashMap<>();
    private final Map<Path, Map<String, Path>> repositoryPomIndexes = new ConcurrentHashMap<>();

    public MavenProjectStateProvider(EffectivePomProvider effectivePoms, FileSystemPort files, MavenPort maven) {
        this.effectivePoms = Objects.requireNonNull(effectivePoms);
        this.files = Objects.requireNonNull(files);
        this.maven = Objects.requireNonNull(maven);
        this.treeParser = new JsonDependencyTreeParser(new com.fasterxml.jackson.databind.ObjectMapper(), files);
        this.treeReader = new DependencyTreeFileReader(files);
        this.treeWriter = new DependencyTreeFileWriter(files);
        this.sourcePoms = new PomSourceModelReader(files);
        this.pomParser = new MavenPomParser(files);
    }

    /** Returns explicit BOM imports declared in the source POM. */
    public List<PomSourceModelReader.DependencyDefinition> findImportedBoms(Path pomFile) {
        if (pomFile == null || !files.exists(pomFile)) return List.of();
        return sourceModel(pomFile).dependencies().stream()
                .filter(item -> "pom".equalsIgnoreCase(item.type())
                        && "import".equalsIgnoreCase(item.scope()))
                .toList();
    }

    /** Finds one explicit BOM import declared in the source POM. */
    public PomSourceModelReader.DependencyDefinition findImportedBom(Path pomFile,
            String groupId, String artifactId) {
        if (groupId == null || artifactId == null) return null;
        return findImportedBoms(pomFile).stream()
                .filter(item -> groupId.equals(item.groupId()) && artifactId.equals(item.artifactId()))
                .findFirst().orElse(null);
    }

    /**
     * Resolves the source POM for a dependency using the repository GA index
     * first and the local Maven repository for external artifacts.
     */
    public Path resolveSourcePom(String groupId, String artifactId, String version, Path repositoryRoot) {
        if (groupId == null || artifactId == null || version == null
                || groupId.isBlank() || artifactId.isBlank() || version.isBlank()) return null;
        Path localProject = repositoryPomIndex(normalize(repositoryRoot)).get(groupId + ":" + artifactId);
        if (localProject != null) return localProject;
        Path localRepository = Path.of(System.getProperty("maven.repo.local",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
        Path external = localRepository.resolve(groupId.replace('.', java.io.File.separatorChar))
                .resolve(artifactId).resolve(version).resolve(artifactId + "-" + version + ".pom")
                .toAbsolutePath().normalize();
        return files.exists(external) ? external : null;
    }

    /** Returns the cached source model for a POM and reloads it when its hash changes. */
    public PomSourceModelReader.Model sourceModel(Path pomFile) {
        if (pomFile == null) return null;
        Path normalized = pomFile.toAbsolutePath().normalize();
        if (!files.exists(normalized)) return null;
        String fingerprint = files.sha256(normalized);
        CachedSourceModel cached = sourceModels.get(normalized);
        if (cached != null && cached.fingerprint().equals(fingerprint)) return cached.model();
        PomSourceModelReader.Model model = sourcePoms.read(normalized);
        sourceModels.put(normalized, new CachedSourceModel(fingerprint, model));
        return model;
    }

    /** Clears only source-POM models; effective POM and dependency-tree caches remain intact. */
    public void clearSourceCache() {
        sourceModels.clear();
        parentChains.clear();
        repositoryPomIndexes.clear();
    }

    /** Returns the direct parent chain without generating an effective-POM. */
    public List<Path> parentChain(Path projectPom, Path repositoryRoot) {
        Path project = normalize(projectPom);
        Path repository = normalize(repositoryRoot);
        if (project == null || repository == null) return List.of();
        List<Path> cached = parentChains.get(project);
        if (cached != null) return cached;
        List<Path> result = parentChain(project, repository, new LinkedHashSet<>());
        parentChains.put(project, result);
        return result;
    }

    private List<Path> parentChain(Path project, Path repository, Set<Path> visited) {
        if (!visited.add(project)) return List.of();
        List<Path> cached = parentChains.get(project);
        if (cached != null) return cached;
        Path parent = resolveParentPom(project, repository);
        if (parent == null) return List.of();
        List<Path> chain = new ArrayList<>();
        chain.add(parent);
        chain.addAll(parentChain(parent, repository, visited));
        List<Path> result = List.copyOf(chain);
        parentChains.put(project, result);
        return result;
    }

    /** Finds a parent POM in the chain by groupId and artifactId. */
    public Path findParentPom(Path projectPom, Path repositoryRoot, String groupId, String artifactId) {
        if (groupId == null || artifactId == null) return null;
        String coordinates = groupId.trim() + ":" + artifactId.trim();
        return parentChain(projectPom, repositoryRoot).stream()
                .filter(path -> coordinates.equals(sourceCoordinates(path)))
                .findFirst().orElse(null);
    }

    /** Returns source-POM coordinates without creating any Maven model. */
    public String sourceCoordinates(Path pomFile) {
        PomDescriptor descriptor = pomParser.parse(pomFile.getParent(), Path.of(pomFile.getFileName().toString()));
        return descriptor.hasCompleteCoordinates()
                ? descriptor.groupId() + ":" + descriptor.artifactId() : null;
    }

    private Path resolveParentPom(Path projectPom, Path repository) {
        PomSourceModelReader.Model source = sourceModel(projectPom);
        if (source == null || source.parentGroupId() == null || source.parentArtifactId() == null) return null;
        String groupId = source.parentGroupId();
        String artifactId = source.parentArtifactId();
        Path local = repositoryPomIndex(repository).get(groupId + ":" + artifactId);
        if (local != null) return local;
        String version = resolveProperty(source, source.parentVersion());
        if (version == null || version.isBlank()) return null;
        Path localRepository = Path.of(System.getProperty("maven.repo.local",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
        Path external = localRepository.resolve(groupId.replace('.', java.io.File.separatorChar))
                .resolve(artifactId).resolve(version).resolve(artifactId + "-" + version + ".pom")
                .toAbsolutePath().normalize();
        return files.exists(external) ? external : null;
    }

    private Map<String, Path> repositoryPomIndex(Path repository) {
        return repositoryPomIndexes.computeIfAbsent(repository, root -> {
            Map<String, Path> result = new LinkedHashMap<>();
            for (Path pom : files.listFiles(root)) {
                if (!"pom.xml".equalsIgnoreCase(String.valueOf(pom.getFileName()))) continue;
                try {
                    Path absolute = normalize(pom);
                    PomDescriptor descriptor = pomParser.parse(root, root.relativize(absolute));
                    if (descriptor.hasCompleteCoordinates()) {
                        result.putIfAbsent(descriptor.groupId() + ":" + descriptor.artifactId(), absolute);
                    }
                } catch (RuntimeException ignored) {
                    // Ignore incomplete or malformed POMs while indexing the repository.
                }
            }
            return Map.copyOf(result);
        });
    }

    private static String resolveProperty(PomSourceModelReader.Model source, String expression) {
        if (expression == null) return null;
        String value = expression.trim();
        if (value.startsWith("${") && value.endsWith("}") && value.length() > 3) {
            PomSourceModelReader.PropertyDefinition property = source.properties()
                    .get(value.substring(2, value.length() - 1));
            return property == null ? value : property.value();
        }
        return value;
    }

    public ProjectState get(ProjectStateRequest request) {
        Path pom = request.pomFile().toAbsolutePath().normalize();
        requests.put(pom, request);
        EffectivePomCache.Loaded effective = effectivePoms.get(request.effectivePomRequest());
        effectiveModels.put(pom, effective.model());
        repositories.put(pom, request.repositoryRoot());
        String fingerprint = fingerprint(request, effective.model());
        CachedTree cached = trees.get(pom);
        boolean treeInvalidated = invalidatedTrees.contains(pom);
        if (cached == null && !treeInvalidated) {
            cached = loadDiskTree(request, effective.model(), fingerprint);
        }
        // An invalidation must make an existing in-memory tree unusable as well
        // as prevent loading its disk copy. Regeneration remains lazy: it happens
        // here, on the first subsequent state read.
        boolean treeFromCache = !treeInvalidated && cached != null
                && cached.fingerprint().equals(fingerprint)
                && files.exists(cached.output());
        LOG.debug("Maven project state read project={} pom={} effectivePomCache={} treeCache={} treeInvalidated={}",
                request.projectId(), pom, effective.fromCache(), treeFromCache, treeInvalidated);
        if (!treeFromCache) {
            // Invalidated trees are materialized only when this project is actually read.
            // invalidate(...) itself never starts Maven and therefore remains cheap.
            long started = System.nanoTime();
            Path output = treePath(request);
            files.createDirectories(output.getParent());
            maven.generateDependencyTree(new MavenDependencyTreeRequest(pom, output, null, false));
            DependencyTree tree = treeParser.parse(output, new ArtifactCoordinate(
                    effective.model().groupId(), effective.model().artifactId(), effective.model().version(), "pom", ""));
            cached = new CachedTree(fingerprint, output, new ProjectTree(request.projectId(), pom, tree),
                    effective.model());
            treeWriter.write(output, tree);
            files.writeAtomically(fingerprintPath(output), fingerprint.getBytes(StandardCharsets.UTF_8));
            trees.put(pom, cached);
            invalidatedTrees.remove(pom);
            LOG.info("Dependency tree materialized project={} pom={} elapsedMs={}", request.projectId(), pom,
                    (System.nanoTime() - started) / 1_000_000L);
        }
        return new ProjectState(request.projectId(), pom, effective.model(), cached.projectTree().tree(),
                effective.fromCache(), treeFromCache, fingerprint);
    }

    public List<ProjectState> getAll(List<ProjectStateRequest> projectRequests) {
        List<ProjectStateRequest> requested = deduplicateRequests(projectRequests);
        if (requested.isEmpty()) return List.of();
        LOG.debug("Maven project state batch read requested={} unique={}",
                projectRequests == null ? 0 : projectRequests.size(), requested.size());
        requested.forEach(request -> requests.put(request.pomFile(), request));
        List<EffectivePomCache.Loaded> effectiveModels = effectivePoms.getAll(
                requested.stream().map(ProjectStateRequest::effectivePomRequest).toList(),
                Math.min(Runtime.getRuntime().availableProcessors(), requested.size()));
        registerRelations(requested, effectiveModels.stream().map(EffectivePomCache.Loaded::model).toList());
        ExecutorService executor = Executors.newFixedThreadPool(Math.min(
                Runtime.getRuntime().availableProcessors(), requested.size()));
        try {
            List<Future<ProjectState>> futures = requested.stream()
                    .map(request -> executor.submit(() -> get(request))).toList();
            List<ProjectState> result = new ArrayList<>(requested.size());
            for (Future<ProjectState> future : futures) {
                try {
                    result.add(future.get());
                } catch (Exception exception) {
                    throw new IllegalStateException("Unable to load Maven project state", exception);
                }
            }
            return List.copyOf(result);
        } finally {
            executor.shutdown();
        }
    }

    /** Removes duplicate reads of the same POM while preserving request order. */
    private static List<ProjectStateRequest> deduplicateRequests(List<ProjectStateRequest> projectRequests) {
        if (projectRequests == null || projectRequests.isEmpty()) return List.of();
        Map<Path, ProjectStateRequest> unique = new LinkedHashMap<>();
        for (ProjectStateRequest request : projectRequests) {
            if (request == null || request.pomFile() == null) continue;
            unique.putIfAbsent(request.pomFile().toAbsolutePath().normalize(), request);
        }
        return List.copyOf(unique.values());
    }

    /** Registers local dependency consumers so invalidation can be propagated lazily. */
    public void registerProjectRelations(List<ProjectState> states) {
        List<ProjectStateRequest> stateRequests = states.stream()
                .map(state -> requests.get(state.pomFile()))
                .filter(Objects::nonNull)
                .toList();
        registerRelations(stateRequests, states.stream()
                .filter(state -> requests.containsKey(state.pomFile()))
                .map(ProjectState::effectivePom).toList());
    }

    private void registerRelations(List<ProjectStateRequest> projectRequests, List<EffectivePom> models) {
        consumers.clear();
        sourcesByConsumer.clear();
        Map<String, Path> byCoordinates = new LinkedHashMap<>();
        for (int index = 0; index < projectRequests.size(); index++) {
            EffectivePom model = models.get(index);
            byCoordinates.put(model.groupId() + ":" + model.artifactId(), projectRequests.get(index).pomFile());
        }
        for (int index = 0; index < projectRequests.size(); index++) {
            ProjectStateRequest project = projectRequests.get(index);
            EffectivePom model = models.get(index);
            Set<Path> sources = new LinkedHashSet<>();
            addSource(byCoordinates, sources, model.parent());
            findImportedBoms(project.pomFile()).forEach(bom -> addSource(byCoordinates, sources, bom.key()));
            for (EffectivePom.Dependency dependency : model.dependencies()) {
                addSource(byCoordinates, sources, dependency);
            }
            sourcesByConsumer.put(project.pomFile(), Set.copyOf(sources));
            for (Path source : sources)
                consumers.computeIfAbsent(source, ignored -> ConcurrentHashMap.newKeySet()).add(project.pomFile());
        }
    }

    private static void addSource(Map<String, Path> byCoordinates, Set<Path> sources,
            EffectivePom.Dependency dependency) {
        if (dependency == null) return;
        Path source = byCoordinates.get(dependency.key());
        if (source != null) sources.add(source);
    }

    private static void addSource(Map<String, Path> byCoordinates, Set<Path> sources, String coordinates) {
        Path source = byCoordinates.get(coordinates);
        if (source != null) sources.add(source);
    }

    public void invalidate(Path pom) {
        if (pom == null) return;
        Path normalized = pom.toAbsolutePath().normalize();
        LOG.debug("Invalidating Maven project state pom={}", normalized);
        parentChains.clear();
        repositoryPomIndexes.clear();
        sourceModels.remove(normalized);
        effectiveModels.remove(normalized);
        repositories.remove(normalized);
        effectivePoms.invalidate(normalized);
        trees.remove(normalized);
        invalidatedTrees.add(normalized);
        // Mark dependent trees stale without generating them. Their next get regenerates lazily.
        for (Path consumer : transitiveConsumers(normalized)) {
            effectivePoms.invalidate(consumer);
            trees.remove(consumer);
            invalidatedTrees.add(consumer);
        }
    }

    public void invalidate(Collection<Path> poms) {
        if (poms != null) poms.forEach(this::invalidate);
    }

    /**
     * Invalidates and removes cache for the supplied changed sources and their
     * known reverse consumers. Models are regenerated only by a later get.
     */
    public void purgeCache(Collection<Path> changedSources) {
        if (changedSources == null || changedSources.isEmpty()) return;
        Set<Path> affected = new LinkedHashSet<>();
        for (Path source : changedSources) {
            Path normalized = normalize(source);
            if (normalized == null) continue;
            affected.add(normalized);
            affected.addAll(transitiveConsumers(normalized));
            invalidate(normalized);
        }
        for (Path project : affected) {
            ProjectStateRequest request = requests.get(project);
            if (request == null) continue;
            effectivePoms.purge(request.effectivePomRequest());
            Path tree = treePath(request);
            files.deleteIfExists(tree);
            files.deleteIfExists(fingerprintPath(tree));
        }
    }

    /**
     * Finds property uses in the selected project and all its local children.
     * The source POM is used deliberately: effective-POM entries do not reveal
     * whether the version expression was declared locally or inherited.
     */
    public List<PropertyUsage> findPropertyUsagesInProjectSubtree(Path projectPom,
            String propertyName) {
        Path root = normalize(projectPom);
        if (root == null || propertyName == null || propertyName.isBlank()) return List.of();
        Set<Path> subtree = new LinkedHashSet<>();
        subtree.add(root);
        ArrayDeque<Path> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            Path parent = pending.removeFirst();
            EffectivePom parentModel = effectiveModels.get(parent);
            if (parentModel == null) continue;
            String parentKey = parentModel.groupId() + ":" + parentModel.artifactId();
            for (Path candidate : effectiveModels.keySet()) {
                if (subtree.contains(candidate)) continue;
                EffectivePom candidateModel = effectiveModels.get(candidate);
                if (candidateModel != null && candidateModel.parent() != null
                        && parentKey.equals(candidateModel.parent().key())
                        && subtree.add(candidate)) {
                    pending.addLast(candidate);
                }
            }
        }
        return collectPropertyUsages(subtree, propertyName);
    }

    /**
     * Finds property uses in the parent chain, starting at the direct parent
     * and ending at the POM that declares the property.
     */
    public List<PropertyUsage> findPropertyUsagesInParentChain(Path projectPom,
            String propertyName) {
        Path current = normalize(projectPom);
        if (current == null || propertyName == null || propertyName.isBlank()) return List.of();
        Set<Path> chain = new LinkedHashSet<>();
        while (current != null) {
            EffectivePom model = effectiveModels.get(current);
            if (model == null || model.parent() == null) break;
            Path parent = findPomSource(model, model.parent().key(), current);
            if (parent == null || !chain.add(parent)) break;
            PomSourceModelReader.Model source = sourceModel(parent);
            current = parent;
            if (source != null && source.properties().containsKey(propertyName)) break;
        }
        return collectPropertyUsages(chain, propertyName);
    }

    private List<PropertyUsage> collectPropertyUsages(Collection<Path> poms, String propertyName) {
        List<PropertyUsage> result = new ArrayList<>();
        for (Path pom : poms) {
            PomSourceModelReader.Model source = sourceModel(pom);
            if (source == null) continue;
            for (PomSourceModelReader.DependencyDefinition dependency : source.dependencies()) {
                if (!("${" + propertyName + "}").equals(dependency.version() == null
                        ? null : dependency.version().trim())) continue;
                result.add(new PropertyUsage(pom, dependency.groupId(), dependency.artifactId(),
                        dependency.section(), dependency.versionLine()));
            }
        }
        return List.copyOf(result);
    }

    private Path findPomSource(EffectivePom model, String coordinates, Path current) {
        for (EffectivePom.PomSource source : model.pomChain()) {
            if (!coordinates.equals(source.groupId() + ":" + source.artifactId())) continue;
            Path path = sourcePath(current, source);
            if (path != null && files.exists(path)) return path;
            if (path != null) return path;
        }
        for (Map.Entry<Path, EffectivePom> entry : effectiveModels.entrySet()) {
            EffectivePom candidate = entry.getValue();
            if (coordinates.equals(candidate.groupId() + ":" + candidate.artifactId()))
                return entry.getKey();
        }
        return null;
    }

    private Path sourcePath(Path current, EffectivePom.PomSource source) {
        if (source.pomPath() == null || source.pomPath().isBlank()) return null;
        Path path = Path.of(source.pomPath());
        if (path.isAbsolute()) return path.normalize();
        Path repository = repositories.getOrDefault(current, current.getParent());
        return repository.resolve(source.pomPath()).toAbsolutePath().normalize();
    }

    private static Path normalize(Path path) {
        return path == null ? null : path.toAbsolutePath().normalize();
    }

    /** One explicit source-POM use of a property as a dependency version. */
    public record PropertyUsage(Path pomFile, String groupId, String artifactId,
            VersionSource.SourceSection section, int line) {
        public PropertyUsage {
            pomFile = Objects.requireNonNull(pomFile).toAbsolutePath().normalize();
            groupId = Objects.requireNonNull(groupId).trim();
            artifactId = Objects.requireNonNull(artifactId).trim();
            section = Objects.requireNonNull(section);
        }

        public String key() { return groupId + ":" + artifactId; }
    }

    private Set<Path> transitiveConsumers(Path source) {
        Set<Path> result = new LinkedHashSet<>();
        ArrayDeque<Path> pending = new ArrayDeque<>();
        pending.add(source);
        while (!pending.isEmpty()) {
            Path current = pending.removeFirst();
            for (Path consumer : consumers.getOrDefault(current, Set.of()))
                if (result.add(consumer)) pending.addLast(consumer);
        }
        return result;
    }

    private String fingerprint(ProjectStateRequest request, EffectivePom effectivePom) {
        Path pom = request.pomFile();
        StringBuilder value = new StringBuilder();
        appendHash(value, pom);
        for (EffectivePom.PomSource source : effectivePom.pomChain()) {
            if (source.local() && source.pomPath() != null) {
                Path path = request.repositoryRoot().resolve(source.pomPath()).toAbsolutePath().normalize();
                appendHash(value, path);
            }
        }
        for (Path source : sourcesByConsumer.getOrDefault(pom, Set.of())) appendHash(value, source);
        return Integer.toHexString(value.toString().hashCode()) + ":" + value;
    }

    private void appendHash(StringBuilder value, Path path) {
        if (files.exists(path)) value.append(path.toAbsolutePath().normalize()).append('=').append(files.sha256(path)).append(';');
    }

    private CachedTree loadDiskTree(ProjectStateRequest request, EffectivePom effectivePom, String fingerprint) {
        Path output = treePath(request);
        Path metadata = fingerprintPath(output);
        if (!files.exists(output) || !files.exists(metadata)) return null;
        String stored = files.readText(metadata, StandardCharsets.UTF_8);
        if (!fingerprint.equals(stored)) return null;
        DependencyTree tree = treeReader.read(output);
        CachedTree cached = new CachedTree(fingerprint, output,
                new ProjectTree(request.projectId(), request.pomFile(), tree), effectivePom);
        trees.put(request.pomFile(), cached);
        return cached;
    }

    private Path treePath(ProjectStateRequest request) {
        return request.cacheRoot().resolve("dependency-trees")
                .resolve(Integer.toHexString(request.pomFile().toString().hashCode()) + ".json");
    }

    private static Path fingerprintPath(Path output) {
        return output.resolveSibling(output.getFileName() + ".fingerprint");
    }

    private record CachedTree(String fingerprint, Path output, ProjectTree projectTree, EffectivePom effectivePom) { }
    private record CachedSourceModel(String fingerprint, PomSourceModelReader.Model model) { }
}
