package pl.sca.fix.core.maven;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import pl.sca.fix.core.maven.VersionCacheDocument.KindState;
import pl.sca.fix.core.maven.VersionCacheDocument.RepositoryState;
import pl.sca.fix.core.port.ClockPort;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.VersionLookupRequest;
import pl.sca.fix.core.port.VersionLookupResult;
import pl.sca.fix.core.port.VersionRepositoryClientPort;

/** Persistent, multi-repository cache for Maven version metadata. */
public final class VersionCacheService {
    /** Schema 2 may contain version order altered by the old release-prepend logic. */
    private static final int SCHEMA_VERSION = 3;
    private static final int LEGACY_SCHEMA_VERSION = 1;
    private final FileSystemPort fileSystem;
    private final VersionRepositoryClientPort client;
    private final ClockPort clock;
    private final Path cacheRoot;
    private final Duration blockedDuration;
    private final VersionLookupRequest.ProxySettings proxy;
    private final MavenSettingsCredentialsResolver credentialsResolver;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .enable(SerializationFeature.INDENT_OUTPUT);

    public VersionCacheService(FileSystemPort fileSystem, VersionRepositoryClientPort client,
                               ClockPort clock, Path cacheRoot, Duration blockedDuration) {
        this(fileSystem, client, clock, cacheRoot, blockedDuration, null);
    }

    public VersionCacheService(FileSystemPort fileSystem, VersionRepositoryClientPort client,
                               ClockPort clock, Path cacheRoot, Duration blockedDuration,
                               VersionLookupRequest.ProxySettings proxy) {
        this(fileSystem, client, clock, cacheRoot, blockedDuration, proxy,
                new MavenSettingsCredentialsResolver());
    }

    public VersionCacheService(FileSystemPort fileSystem, VersionRepositoryClientPort client,
                               ClockPort clock, Path cacheRoot, Duration blockedDuration,
                               VersionLookupRequest.ProxySettings proxy,
                               MavenSettingsCredentialsResolver credentialsResolver) {
        this.fileSystem = Objects.requireNonNull(fileSystem, "fileSystem must not be null");
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.cacheRoot = Objects.requireNonNull(cacheRoot, "cacheRoot must not be null").toAbsolutePath().normalize();
        this.blockedDuration = positive(blockedDuration, "blockedDuration");
        this.proxy = proxy;
        this.credentialsResolver = Objects.requireNonNull(credentialsResolver, "credentialsResolver must not be null");
    }

    public VersionCacheResult findVersions(String groupId, String artifactId,
                                           List<MavenRepositorySpec> repositories,
                                           VersionInfoTtl ttl, Duration timeout) {
        Objects.requireNonNull(ttl, "ttl must not be null");
        Objects.requireNonNull(timeout, "timeout must not be null");
        MavenSettingsCredentialsResolver.Resolution credentials = credentialsResolver.resolve(repositories);
        List<MavenRepositorySpec> configured = unique(credentials.repositories());
        Path path = cachePath(groupId, artifactId);
        CacheRead cacheRead = read(path, groupId, artifactId);
        VersionCacheDocument cached = cacheRead.document();
        Instant now = clock.now();
        List<RepositoryState> states = new ArrayList<>();
        List<String> warnings = new ArrayList<>(credentials.warnings());
        boolean network = false;

        for (MavenRepositorySpec repository : configured) {
            RepositoryState previous = find(cached, repository.key());
            KindState previousReleases = state(previous == null ? null : previous.releases());
            KindState previousSnapshots = state(previous == null ? null : previous.snapshots());
            boolean refreshReleases = repository.releases() && !fresh(previousReleases, now);
            boolean refreshSnapshots = repository.snapshots() && !fresh(previousSnapshots, now);

            if (!refreshReleases && !refreshSnapshots) {
                if (previous != null) states.add(previous);
                else states.add(empty(repository));
                continue;
            }
            if (previous != null && previous.blockedUntil() != null && previous.blockedUntil().isAfter(now)) {
                states.add(blocked(repository, previous, refreshReleases, refreshSnapshots, warnings));
                continue;
            }

            network = true;
            try {
                VersionLookupResult result = client.findVersions(new VersionLookupRequest(groupId, artifactId,
                        repository.url(), timeout, repository.username(), repository.password(), proxy));
                states.add(success(repository, previous, result.versions(), now, ttl,
                        refreshReleases, refreshSnapshots));
            } catch (PortException exception) {
                Instant blockedUntil = now.plus(blockedDuration);
                states.add(failure(repository, previous, blockedUntil, exception,
                        refreshReleases, refreshSnapshots, warnings));
            }
        }

        List<VersionCacheDocument.VersionEntry> versions = aggregate(states);
        VersionCacheDocument document = new VersionCacheDocument(SCHEMA_VERSION, groupId, artifactId, states);
        if (network || cached == null || cacheRead.migrated() || !sameStates(cached.repositories(), states))
            write(path, document);
        return new VersionCacheResult(versions, warnings, !network && cached != null);
    }

    public VersionCacheResult findVersions(String groupId, String artifactId, EffectivePom effectivePom,
                                           List<MavenRepositorySpec> globalRepositories,
                                           VersionInfoTtl ttl, Duration timeout) {
        List<MavenRepositorySpec> all = new ArrayList<>();
        if (effectivePom != null) all.addAll(effectivePom.repositories());
        if (globalRepositories != null) all.addAll(globalRepositories);
        return findVersions(groupId, artifactId, all, ttl, timeout);
    }

    private static RepositoryState success(MavenRepositorySpec repository, RepositoryState previous,
            List<String> versions, Instant now, VersionInfoTtl ttl,
            boolean refreshReleases, boolean refreshSnapshots) {
        KindState releases = repository.releases()
                ? refreshReleases ? successfulKind(versions, false, now, ttl.release())
                        : state(previous == null ? null : previous.releases())
                : notConfigured();
        KindState snapshots = repository.snapshots()
                ? refreshSnapshots ? successfulKind(versions, true, now, ttl.snapshot())
                        : state(previous == null ? null : previous.snapshots())
                : notConfigured();
        return new RepositoryState(repository.url(), releases, snapshots, null,
                mergedVersionOrder(previous, versions, repository.releases(), repository.snapshots(),
                        refreshReleases, refreshSnapshots));
    }

    private static KindState successfulKind(List<String> versions, boolean snapshots,
            Instant now, Duration ttl) {
        List<String> selected = versions.stream().filter(version -> MavenVersionComparator.isSnapshot(version) == snapshots)
                .distinct().toList();
        return new KindState("AVAILABLE", now, now.plus(ttl), selected, null);
    }

    private static RepositoryState failure(MavenRepositorySpec repository, RepositoryState previous,
            Instant blockedUntil, PortException exception, boolean refreshReleases,
            boolean refreshSnapshots, List<String> warnings) {
        KindState releases = repository.releases()
                ? refreshReleases ? failedKind(previous == null ? null : previous.releases(), exception)
                        : state(previous == null ? null : previous.releases())
                : notConfigured();
        KindState snapshots = repository.snapshots()
                ? refreshSnapshots ? failedKind(previous == null ? null : previous.snapshots(), exception)
                        : state(previous == null ? null : previous.snapshots())
                : notConfigured();
        addFailureWarnings(repository, exception, refreshReleases, refreshSnapshots, warnings);
        return new RepositoryState(repository.url(), releases, snapshots, blockedUntil,
                previous == null ? List.of() : previous.allVersions());
    }

    private static KindState failedKind(KindState previous, PortException exception) {
        KindState old = state(previous);
        return new KindState(exception.kind().name(), old.fetchedAt(), old.expiresAt(),
                old.versions(), exception.kind().name());
    }

    private static RepositoryState blocked(MavenRepositorySpec repository, RepositoryState previous,
            boolean refreshReleases, boolean refreshSnapshots, List<String> warnings) {
        if (refreshReleases) warnings.add(repository.id() + " RELEASE: REPOSITORY_TEMPORARILY_BLOCKED");
        if (refreshSnapshots) warnings.add(repository.id() + " SNAPSHOT: REPOSITORY_TEMPORARILY_BLOCKED");
        return new RepositoryState(repository.url(), state(previous.releases()), state(previous.snapshots()),
                previous.blockedUntil(), previous.allVersions());
    }

    private static void addFailureWarnings(MavenRepositorySpec repository, PortException exception,
            boolean refreshReleases, boolean refreshSnapshots, List<String> warnings) {
        if (refreshReleases) warnings.add(repository.id() + " RELEASE: " + exception.kind());
        if (refreshSnapshots) warnings.add(repository.id() + " SNAPSHOT: " + exception.kind());
    }

    private static RepositoryState empty(MavenRepositorySpec repository) {
        return new RepositoryState(repository.url(), repository.releases() ? unknown() : notConfigured(),
                repository.snapshots() ? unknown() : notConfigured(), null);
    }

    private static boolean fresh(KindState state, Instant now) {
        return state != null && state.expiresAt() != null && state.expiresAt().isAfter(now);
    }

    private static KindState unknown() { return new KindState("UNKNOWN", null, null, List.of(), null); }
    private static KindState notConfigured() { return new KindState("NOT_CONFIGURED", null, null, List.of(), null); }
    private static KindState state(KindState value) { return value == null ? unknown() : value; }

    private static List<String> distinctVersions(List<String> versions) {
        return versions == null ? List.of() : versions.stream()
                .filter(version -> version != null && !version.isBlank())
                .distinct().toList();
    }

    private static List<String> mergedVersionOrder(RepositoryState previous, List<String> fetched,
                                                   boolean releasesEnabled, boolean snapshotsEnabled,
                                                   boolean refreshReleases, boolean refreshSnapshots) {
        List<String> configured = distinctVersions(fetched).stream()
                .filter(version -> (releasesEnabled && !MavenVersionComparator.isSnapshot(version))
                        || (snapshotsEnabled && MavenVersionComparator.isSnapshot(version)))
                .toList();
        if (previous == null || (refreshReleases && refreshSnapshots)) return configured;
        List<String> previousOrder = previous.allVersions().isEmpty()
                ? java.util.stream.Stream.concat(previous.releases().versions().stream(),
                        previous.snapshots().versions().stream()).distinct().toList()
                : previous.allVersions();
        List<String> merged = new ArrayList<>();
        for (String version : previousOrder) {
            boolean refreshedKind = (refreshReleases && !MavenVersionComparator.isSnapshot(version))
                    || (refreshSnapshots && MavenVersionComparator.isSnapshot(version));
            if (!refreshedKind) merged.add(version);
        }
        for (String version : configured) {
            boolean includedKind = (refreshReleases && !MavenVersionComparator.isSnapshot(version))
                    || (refreshSnapshots && MavenVersionComparator.isSnapshot(version));
            if (includedKind && !merged.contains(version)) merged.add(version);
        }
        return List.copyOf(merged);
    }

    private List<VersionCacheDocument.VersionEntry> aggregate(List<RepositoryState> states) {
        Map<String, List<String>> sources = new LinkedHashMap<>();
        for (RepositoryState state : states) {
            List<String> ordered = state.allVersions().isEmpty()
                    ? java.util.stream.Stream.concat(state.releases().versions().stream(),
                            state.snapshots().versions().stream()).distinct().toList()
                    : state.allVersions();
            for (String version : ordered)
                sources.computeIfAbsent(version, ignored -> new ArrayList<>()).add(state.url());
        }
        return sources.entrySet().stream()
                .map(entry -> new VersionCacheDocument.VersionEntry(entry.getKey(), entry.getValue().stream().distinct().toList(),
                        MavenVersionComparator.isSnapshot(entry.getKey()) ? "SNAPSHOT" : "RELEASE"))
                .toList();
    }

    private CacheRead read(Path path, String groupId, String artifactId) {
        if (!fileSystem.exists(path)) return new CacheRead(null, false);
        try {
            JsonNode root = mapper.readTree(fileSystem.readBytes(path));
            if (!groupId.equals(root.path("groupId").asText())
                    || !artifactId.equals(root.path("artifactId").asText())) return new CacheRead(null, false);
            int schema = root.path("schemaVersion").asInt(-1);
            if (schema == SCHEMA_VERSION)
                return new CacheRead(mapper.treeToValue(root, VersionCacheDocument.class), false);
            if (schema == LEGACY_SCHEMA_VERSION) {
                LegacyDocument legacy = mapper.treeToValue(root, LegacyDocument.class);
                return new CacheRead(migrate(legacy), true);
            }
            return new CacheRead(null, false);
        } catch (Exception ignored) {
            return new CacheRead(null, false);
        }
    }

    private static VersionCacheDocument migrate(LegacyDocument legacy) {
        List<RepositoryState> repositories = legacy.repositories().stream().map(old -> {
            List<String> releases = old.versions().stream().filter(version -> !MavenVersionComparator.isSnapshot(version)).toList();
            List<String> snapshots = old.versions().stream().filter(MavenVersionComparator::isSnapshot).toList();
            KindState releaseState = old.releaseExpiresAt() == null && releases.isEmpty() ? unknown()
                    : new KindState(old.status(), old.fetchedAt(), old.releaseExpiresAt(), releases, old.error());
            KindState snapshotState = old.snapshotExpiresAt() == null && snapshots.isEmpty() ? unknown()
                    : new KindState(old.status(), old.fetchedAt(), old.snapshotExpiresAt(), snapshots, old.error());
            return new RepositoryState(old.url(), releaseState, snapshotState, old.blockedUntil(), old.versions());
        }).toList();
        return new VersionCacheDocument(SCHEMA_VERSION, legacy.groupId(), legacy.artifactId(), repositories);
    }

    private void write(Path path, VersionCacheDocument document) {
        try {
            fileSystem.writeAtomically(path, mapper.writeValueAsBytes(document));
        } catch (Exception exception) {
            throw new PortException(PortException.Kind.IO, "Unable to write version cache: " + path, exception);
        }
    }

    private Path cachePath(String groupId, String artifactId) {
        return safe(cacheRoot, groupId).resolve(safeSegment(artifactId)).resolve("versions.json");
    }

    private static Path safe(Path root, String value) { return root.resolve(safeSegment(value)); }
    private static String safeSegment(String value) {
        if (value == null || value.isBlank() || value.equals(".") || value.equals("..")
                || value.contains("/") || value.contains("\\")) throw new IllegalArgumentException("Unsafe cache key");
        return value;
    }

    private static RepositoryState find(VersionCacheDocument document, String key) {
        if (document == null) return null;
        return document.repositories().stream().filter(item -> item.url().replaceAll("/+$", "")
                .equalsIgnoreCase(key)).findFirst().orElse(null);
    }

    private static boolean sameStates(List<RepositoryState> left, List<RepositoryState> right) {
        return left.equals(right);
    }

    private static List<MavenRepositorySpec> unique(List<MavenRepositorySpec> values) {
        Map<String, MavenRepositorySpec> result = new LinkedHashMap<>();
        List<MavenRepositorySpec> input = values == null ? List.of() : values;
        for (MavenRepositorySpec value : input) {
            if (value != null) result.putIfAbsent(value.key(), value);
        }
        return List.copyOf(result.values());
    }

    private static Duration positive(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative()) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }

    private record CacheRead(VersionCacheDocument document, boolean migrated) { }
    private record LegacyDocument(int schemaVersion, String groupId, String artifactId,
                                  List<LegacyRepositoryState> repositories) { }
    private record LegacyRepositoryState(String url, String status, Instant fetchedAt,
            Instant releaseExpiresAt, Instant snapshotExpiresAt, Instant blockedUntil,
            List<String> versions, String error) { }
}
