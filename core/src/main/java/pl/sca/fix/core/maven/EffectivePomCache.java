package pl.sca.fix.core.maven;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import pl.sca.fix.core.discovery.MavenPomParser;
import pl.sca.fix.core.discovery.ParentDescriptor;
import pl.sca.fix.core.discovery.PomDescriptor;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenPort;

/** Loads a valid effective-POM cache entry or creates it atomically. */
public final class EffectivePomCache {
    private final FileSystemPort fileSystem;
    private final MavenPort maven;
    private final EffectivePomParser parser;
    private final EffectivePomJsonCodec json;
    private final MavenPomParser pomParser;
    private final ConcurrentHashMap<String, Object> generationLocks = new ConcurrentHashMap<>();

    public EffectivePomCache(FileSystemPort fileSystem, MavenPort maven) {
        this.fileSystem = Objects.requireNonNull(fileSystem, "fileSystem must not be null");
        this.maven = Objects.requireNonNull(maven, "maven must not be null");
        this.parser = new EffectivePomParser(fileSystem);
        this.json = new EffectivePomJsonCodec(fileSystem);
        this.pomParser = new MavenPomParser(fileSystem);
    }

    public Loaded load(EffectivePomCacheRequest request) {
        PomDescriptor descriptor = pomParser.parse(request.repositoryRoot(),
                request.repositoryRoot().relativize(request.pomFile()));
        String lockKey = descriptor.hasCompleteCoordinates()
                ? request.cacheRoot().toAbsolutePath().normalize() + ":" + descriptor.groupId() + ":"
                        + descriptor.artifactId() + ":" + descriptor.version()
                : request.cacheRoot().toAbsolutePath().normalize() + ":" + request.pomFile().toAbsolutePath().normalize();
        Object lock = generationLocks.computeIfAbsent(lockKey, ignored -> new Object());
        synchronized (lock) {
            return loadLocked(request, descriptor);
        }
    }

    /** Removes the disk cache entry associated with a source POM, if present. */
    public void delete(EffectivePomCacheRequest request) {
        if (request == null || request.pomFile() == null) return;
        CachePaths paths = findCachedPaths(request);
        if (paths == null) {
            try {
                PomDescriptor descriptor = pomParser.parse(request.repositoryRoot(),
                        request.repositoryRoot().relativize(request.pomFile()));
                if (descriptor.hasCompleteCoordinates()) paths = paths(request, descriptor);
            } catch (RuntimeException ignored) {
                // The source may be temporarily incomplete; there is no
                // deterministic coordinate-based cache path in that case.
            }
        }
        if (paths != null) {
            fileSystem.deleteIfExists(paths.xml());
            fileSystem.deleteIfExists(paths.json());
        }
    }

    private Loaded loadLocked(EffectivePomCacheRequest request, PomDescriptor descriptor) {
        CachePaths paths = descriptor.hasCompleteCoordinates()
                ? paths(request, descriptor) : findCachedPaths(request);
        // MavenPomParser may complete groupId/version from the parent.  Those
        // coordinates are useful for parsing the source POM, but they are not
        // necessarily the coordinates of the effective model (the effective
        // model may still resolve a different artifactId or inherited identity).
        // If the source-coordinate cache slot is absent, recover the entry by
        // its source POM path before invoking Maven again.
        if (paths != null && (!fileSystem.exists(paths.xml()) || !fileSystem.exists(paths.json()))) {
            CachePaths sourcePaths = findCachedPaths(request);
            if (sourcePaths != null) paths = sourcePaths;
        }
        if (!request.forceRefresh() && paths != null && fileSystem.exists(paths.xml()) && fileSystem.exists(paths.json())) {
            EffectivePom cached = json.read(paths.json());
            if (isFresh(cached, request.repositoryRoot())) return new Loaded(cached, paths, true);
        }

        fileSystem.createDirectories(request.cacheRoot());
        Path temporaryXml = fileSystem.createTempFile(request.cacheRoot(), ".tmp-effective-pom-", ".xml");
        try {
            maven.generateEffectivePom(new MavenEffectivePomRequest(request.pomFile(), temporaryXml));
            EffectivePomParser.Parsed parsed = parser.parse(temporaryXml);
            List<EffectivePom.PomSource> chain = buildChain(request, descriptor, parsed);
            EffectivePom.Metadata metadata = new EffectivePom.Metadata(
                    fileSystem.sha256(request.pomFile()), fileSystem.lastModified(request.pomFile()));
            EffectivePom model = new EffectivePom(metadata, parsed.groupId(), parsed.artifactId(), parsed.version(),
                    parsed.properties(), parsed.parent(), parsed.dependencies(), parsed.dependencyManagement(),
                    chain, parsed.repositories());
            CachePaths finalPaths = paths(request, model);
            fileSystem.writeAtomically(finalPaths.xml(), fileSystem.readBytes(temporaryXml));
            json.writeAtomically(finalPaths.json(), model);
            return new Loaded(model, finalPaths, false);
        } finally {
            fileSystem.deleteIfExists(temporaryXml);
        }
    }

    private boolean isFresh(EffectivePom cached, Path repositoryRoot) {
        if (!Integer.valueOf(EffectivePom.CACHE_FORMAT_VERSION).equals(cached.metadata().formatVersion())) return false;
        for (EffectivePom.PomSource source : cached.pomChain()) {
            if (!source.local() || source.pomPath() == null) continue;
            Path pom = repositoryRoot.resolve(source.pomPath()).normalize();
            if (!pom.startsWith(repositoryRoot) || !fileSystem.exists(pom)) return false;
            // The content hash is authoritative.  A transactional simulation
            // may restore identical POM content with a different filesystem
            // timestamp; that must not cause a false cache miss.
            if (!source.hash().equals(fileSystem.sha256(pom))) return false;
        }
        return true;
    }

    private List<EffectivePom.PomSource> buildChain(EffectivePomCacheRequest request,
                                                     PomDescriptor initial,
                                                     EffectivePomParser.Parsed effective) {
        List<EffectivePom.PomSource> result = new ArrayList<>();
        Map<String, Path> repositoryPoms = repositoryPomIndex(request.repositoryRoot());
        PomDescriptor current = initial;
        Path currentPath = request.pomFile().toAbsolutePath().normalize();
        boolean currentLocal = true;
        Set<String> visited = new HashSet<>();
        boolean first = true;
        while (current != null && visited.add((first ? effective.groupId() : current.groupId()) + ":"
                + (first ? effective.artifactId() : current.artifactId()) + ":"
                + (first ? effective.version() : current.version()))) {
            Path absolute = currentPath;
            String groupId = first && effective.groupId() != null ? effective.groupId() : current.groupId();
            String artifactId = first && effective.artifactId() != null ? effective.artifactId() : current.artifactId();
            String version = first && effective.version() != null ? effective.version() : current.version();
            if (groupId == null || artifactId == null || version == null) break;
            result.add(currentLocal
                    ? new EffectivePom.PomSource(groupId, artifactId, version,
                            request.repositoryRoot().relativize(absolute).toString().replace('\\', '/'),
                            fileSystem.sha256(absolute), fileSystem.lastModified(absolute), true)
                    : new EffectivePom.PomSource(groupId, artifactId, version,
                            null, null, null, false));
            first = false;
            ParentDescriptor parent = current.parent();
            if (parent == null || !parent.complete()) break;
            String parentKey = parent.groupId() + ":" + parent.artifactId();
            Path repositoryParent = repositoryPoms.get(parentKey);
            if (repositoryParent != null) {
                currentPath = repositoryParent;
                current = pomParser.parse(request.repositoryRoot(), request.repositoryRoot().relativize(repositoryParent));
                currentLocal = true;
                continue;
            }

            Path externalParent = externalPomPath(parent);
            if (externalParent == null || !fileSystem.exists(externalParent)) {
                result.add(new EffectivePom.PomSource(parent.groupId(), parent.artifactId(), parent.version(),
                        null, null, null, false));
                break;
            }
            EffectivePomParser.Parsed parsedParent = parser.parse(externalParent);
            ParentDescriptor nextParent = parsedParent.parent() == null ? null
                    : new ParentDescriptor(parsedParent.parent().groupId(), parsedParent.parent().artifactId(),
                            parsedParent.parent().version());
            current = new PomDescriptor(Path.of("external-pom"),
                    parsedParent.groupId() == null ? parent.groupId() : parsedParent.groupId(),
                    parsedParent.artifactId() == null ? parent.artifactId() : parsedParent.artifactId(),
                    parsedParent.version() == null ? parent.version() : parsedParent.version(),
                    "pom", nextParent, List.of());
            currentPath = externalParent;
            currentLocal = false;
        }
        return List.copyOf(result);
    }

    /**
     * Indexes every source POM in the checkout by its complete GAV. The index
     * deliberately does not depend on Maven's relativePath convention: the
     * repository structure and the declared coordinates are the source of
     * truth for local projects.
     */
    private Map<String, Path> repositoryPomIndex(Path repositoryRoot) {
        Map<String, Path> result = new HashMap<>();
        for (Path pom : fileSystem.listFiles(repositoryRoot)) {
            if (!"pom.xml".equalsIgnoreCase(String.valueOf(pom.getFileName()))) continue;
            try {
                Path absolute = pom.toAbsolutePath().normalize();
                PomDescriptor descriptor = pomParser.parse(repositoryRoot,
                        repositoryRoot.toAbsolutePath().normalize().relativize(absolute));
                if (descriptor.hasCompleteCoordinates()) {
                    result.putIfAbsent(descriptor.groupId() + ":" + descriptor.artifactId(),
                            absolute);
                }
            } catch (RuntimeException ignored) {
                // A non-project or incomplete POM must not prevent another
                // project from obtaining its parent chain.
            }
        }
        return result;
    }

    private static Path externalPomPath(ParentDescriptor parent) {
        if (parent == null || !parent.complete()) return null;
        Path localRepository = Path.of(System.getProperty("maven.repo.local",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
        return localRepository.resolve(parent.groupId().replace('.', java.io.File.separatorChar))
                .resolve(parent.artifactId()).resolve(parent.version())
                .resolve(parent.artifactId() + "-" + parent.version() + ".pom")
                .toAbsolutePath().normalize();
    }

    private CachePaths findCachedPaths(EffectivePomCacheRequest request) {
        if (!fileSystem.exists(request.cacheRoot()) || !fileSystem.isDirectory(request.cacheRoot())) return null;
        String relativePom = request.repositoryRoot().relativize(request.pomFile()).toString().replace('\\', '/');
        for (Path candidate : fileSystem.listFiles(request.cacheRoot())) {
            if (!candidate.getFileName().toString().equals("effective-pom.json")) continue;
            try {
                EffectivePom model = json.read(candidate);
                if (!model.pomChain().isEmpty() && relativePom.equals(model.pomChain().get(0).pomPath())) {
                    return new CachePaths(candidate.resolveSibling("effective-pom.xml"), candidate);
                }
            } catch (RuntimeException ignored) {
                // A malformed cache entry is simply ignored and regenerated later.
            }
        }
        return null;
    }

    private CachePaths paths(EffectivePomCacheRequest request, PomDescriptor descriptor) {
        if (!descriptor.hasCompleteCoordinates()) {
            throw new EffectivePomParseException("POM must have complete coordinates before cache lookup: " + descriptor.pomPath());
        }
        return paths(request, descriptor.groupId(), descriptor.artifactId(), descriptor.version());
    }

    private CachePaths paths(EffectivePomCacheRequest request, EffectivePom model) {
        return paths(request, model.groupId(), model.artifactId(), model.version());
    }

    private CachePaths paths(EffectivePomCacheRequest request, String groupId, String artifactId, String version) {
        Path directory = safeResolve(request.cacheRoot(), groupId);
        directory = safeResolve(directory, artifactId);
        directory = safeResolve(directory, version);
        return new CachePaths(directory.resolve("effective-pom.xml"), directory.resolve("effective-pom.json"));
    }

    private static Path safeResolve(Path base, String segment) {
        if (segment == null || segment.isBlank() || segment.equals(".") || segment.equals("..")
                || segment.contains("/") || segment.contains("\\")) {
            throw new IllegalArgumentException("Unsafe cache path segment: " + segment);
        }
        return base.resolve(segment);
    }

    public record CachePaths(Path xml, Path json) { }
    public record Loaded(EffectivePom model, CachePaths paths, boolean fromCache) { }
}
