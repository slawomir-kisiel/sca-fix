package pl.sca.fix.core.maven;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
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
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import pl.sca.fix.core.model.ProjectModel;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenPort;

/**
 * Central lazy provider for effective POM models and their cache invalidation.
 * The provider deliberately separates cache invalidation from regeneration.
 */
public final class EffectivePomProvider {
    private static final Logger LOG = LoggerFactory.getLogger(EffectivePomProvider.class);

    private final EffectivePomCache cache;
    private final FileSystemPort files;
    private final Set<Path> knownPoms = ConcurrentHashMap.newKeySet();
    private final Map<Path, Set<Path>> consumersBySource = new ConcurrentHashMap<>();
    private final Map<Path, Set<Path>> sourcesByConsumer = new ConcurrentHashMap<>();
    private final Map<Path, String> sourceHashes = new ConcurrentHashMap<>();
    private final Set<Path> invalidated = ConcurrentHashMap.newKeySet();

    public EffectivePomProvider(FileSystemPort files, MavenPort maven) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.cache = new EffectivePomCache(files, Objects.requireNonNull(maven, "maven must not be null"));
    }

    public EffectivePomCache.Loaded get(EffectivePomCacheRequest request) {
        Path pom = request.pomFile().toAbsolutePath().normalize();
        knownPoms.add(pom);
        invalidateChangedSources(pom, new LinkedHashSet<>());
        boolean force = request.forceRefresh() || invalidated.remove(pom);
        return cache.load(new EffectivePomCacheRequest(request.repositoryRoot(), pom,
                request.cacheRoot(), force));
    }

    /** Loads all requested models concurrently and preserves request order. */
    public List<EffectivePomCache.Loaded> getAll(Collection<EffectivePomCacheRequest> requests, int threads) {
        List<EffectivePomCacheRequest> ordered = List.copyOf(requests == null ? List.of() : requests);
        if (ordered.isEmpty()) return List.of();
        int workers = Math.max(1, Math.min(threads, ordered.size()));
        LOG.info("Starting effective POM cache warm-up projects={} threads={}", ordered.size(), workers);
        long started = System.nanoTime();
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        try {
            List<Future<EffectivePomCache.Loaded>> futures = new ArrayList<>();
            for (EffectivePomCacheRequest request : ordered) futures.add(executor.submit(() -> get(request)));
            List<EffectivePomCache.Loaded> result = new ArrayList<>(ordered.size());
            int cached = 0;
            for (int index = 0; index < futures.size(); index++) {
                EffectivePomCache.Loaded loaded;
                try {
                    loaded = futures.get(index).get();
                } catch (Exception exception) {
                    if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
                    throw new IllegalStateException("Unable to load effective POM " + ordered.get(index).pomFile(),
                            exception);
                }
                result.add(loaded);
                if (loaded.fromCache()) cached++;
                int completed = index + 1;
                if (completed == 1 || completed % 10 == 0 || completed == futures.size()) {
                    LOG.info("Effective POM cache warm-up progress={}/{} cached={} elapsedMs={}",
                            completed, futures.size(), cached, elapsedMillis(started));
                }
            }
            LOG.info("Finished effective POM cache warm-up projects={} cached={} generated={} elapsedMs={}",
                    result.size(), cached, result.size() - cached, elapsedMillis(started));
            return List.copyOf(result);
        } finally {
            executor.shutdown();
        }
    }

    /**
     * Builds the reverse local parent/BOM index from source POM declarations.
     * It does not generate any effective POM.
     */
    public void registerProjectRelations(Path repositoryRoot, List<ProjectModel> projects) {
        if (projects == null) return;
        consumersBySource.clear();
        sourcesByConsumer.clear();
        Set<Path> changedSources = new LinkedHashSet<>();
        Map<String, Path> byCoordinates = new LinkedHashMap<>();
        for (ProjectModel project : projects) {
            Path pom = repositoryRoot.resolve(project.pomPath()).toAbsolutePath().normalize();
            knownPoms.add(pom);
            String currentHash = files.sha256(pom);
            String previousHash = sourceHashes.put(pom, currentHash);
            if (previousHash != null && !previousHash.equals(currentHash)) changedSources.add(pom);
            byCoordinates.put(project.coordinate().groupId() + ":" + project.coordinate().artifactId(), pom);
        }
        for (ProjectModel project : projects) {
            Path consumer = repositoryRoot.resolve(project.pomPath()).toAbsolutePath().normalize();
            Set<Path> sources = new LinkedHashSet<>();
            if (project.parent() != null) {
                Path parent = byCoordinates.get(project.parent().groupId() + ":" + project.parent().artifactId());
                if (parent != null) sources.add(parent);
            }
            sources.addAll(localImportedBoms(repositoryRoot, project.pomPath(), byCoordinates));
            sourcesByConsumer.put(consumer, Set.copyOf(sources));
            for (Path source : sources) {
                consumersBySource.computeIfAbsent(source, ignored -> ConcurrentHashMap.newKeySet()).add(consumer);
                String currentHash = files.sha256(source);
                String previousHash = sourceHashes.put(source, currentHash);
                if (previousHash != null && !previousHash.equals(currentHash)) changedSources.add(source);
            }
        }
        changedSources.forEach(this::invalidate);
    }

    /** Invalidates the project and every local consumer reachable through parent/BOM edges. */
    public void invalidate(Path pom) {
        if (pom == null) return;
        Path root = pom.toAbsolutePath().normalize();
        Deque<Path> queue = new ArrayDeque<>();
        Set<Path> visited = new LinkedHashSet<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            Path current = queue.removeFirst();
            if (!visited.add(current)) continue;
            invalidated.add(current);
            for (Path consumer : consumersBySource.getOrDefault(current, Set.of())) queue.addLast(consumer);
        }
        LOG.info("Invalidated effective POM cache source={} affectedProjects={}", root, visited.size());
    }

    public void invalidateAll() {
        invalidated.addAll(knownPoms);
        LOG.info("Invalidated all effective POM cache entries projects={}", knownPoms.size());
    }

    /** Removes physical cache files without regenerating the effective POM. */
    public void purge(EffectivePomCacheRequest request) {
        if (request != null) cache.delete(request);
    }

    private void invalidateChangedSources(Path pom, Set<Path> visited) {
        if (!visited.add(pom)) return;
        if (files.exists(pom)) {
            String currentHash = files.sha256(pom);
            String previousHash = sourceHashes.put(pom, currentHash);
            if (previousHash != null && !previousHash.equals(currentHash)) invalidate(pom);
        } else if (sourceHashes.containsKey(pom)) {
            sourceHashes.remove(pom);
            invalidate(pom);
        }
        for (Path source : sourcesByConsumer.getOrDefault(pom, Set.of()))
            invalidateChangedSources(source, visited);
    }

    private Set<Path> localImportedBoms(Path repositoryRoot, Path relativePom, Map<String, Path> byCoordinates) {
        Path pom = repositoryRoot.resolve(relativePom).normalize();
        Set<Path> result = new LinkedHashSet<>();
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            Element project = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(files.readBytes(pom))).getDocumentElement();
            Element management = directChild(project, "dependencyManagement");
            Element dependencies = directChild(management, "dependencies");
            if (dependencies == null) return result;
            NodeList nodes = dependencies.getChildNodes();
            for (int index = 0; index < nodes.getLength(); index++) {
                if (!(nodes.item(index) instanceof Element dependency)
                        || !"dependency".equals(dependency.getNodeName())) continue;
                if (!"pom".equals(text(directChild(dependency, "type")))
                        || !"import".equals(text(directChild(dependency, "scope")))) continue;
                String key = text(directChild(dependency, "groupId")) + ":"
                        + text(directChild(dependency, "artifactId"));
                Path local = byCoordinates.get(key);
                if (local != null) result.add(local);
            }
        } catch (Exception exception) {
            LOG.debug("Unable to index imported BOMs pom={} message={}", pom, exception.getMessage());
        }
        return result;
    }

    private static Element directChild(Element parent, String name) {
        if (parent == null) return null;
        NodeList children = parent.getChildNodes();
        for (int index = 0; index < children.getLength(); index++) {
            Node node = children.item(index);
            if (node instanceof Element element && name.equals(element.getNodeName())) return element;
        }
        return null;
    }

    private static String text(Element element) {
        return element == null ? null : element.getTextContent().trim();
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000L;
    }
}
