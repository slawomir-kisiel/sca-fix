package pl.sca.fix.core.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.port.ClockPort;
import pl.sca.fix.core.port.PortException;
import pl.sca.fix.core.port.VersionLookupRequest;
import pl.sca.fix.core.port.VersionLookupResult;
import pl.sca.fix.core.port.VersionRepositoryClientPort;

class VersionCacheServiceTest {
    @TempDir Path temporaryDirectory;

    @Test
    void parsesIndependentReleaseAndSnapshotTtls() {
        VersionInfoTtl ttl = VersionInfoTtl.parse("R1d,S10m");
        assertEquals(Duration.ofDays(1), ttl.release());
        assertEquals(Duration.ofMinutes(10), ttl.snapshot());
        assertEquals(Duration.ofDays(1), VersionInfoTtl.parse("R1d").release());
        assertEquals(Duration.ofMinutes(10), VersionInfoTtl.parse("R1d").snapshot());
        assertThrows(IllegalArgumentException.class, () -> VersionInfoTtl.parse("R0d,S1m"));
        assertThrows(IllegalArgumentException.class, () -> VersionInfoTtl.parse("R1x"));
    }

    @Test
    void cachesFullDeduplicatedVersionListInMetadataOrder() throws Exception {
        FixedClock clock = new FixedClock(Instant.parse("2026-11-22T12:00:00Z"));
        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            calls.incrementAndGet();
            return new VersionLookupResult(List.of("1.10", "1.2", "1.10", "1.3-SNAPSHOT"), request.repositoryUrl());
        };
        VersionCacheService service = service(client, clock, Duration.ofMinutes(10));
        List<MavenRepositorySpec> repositories = List.of(
                new MavenRepositorySpec("central", "https://repo.example/maven", true, true, "cache-user", "cache-secret"),
                new MavenRepositorySpec("duplicate", "https://repo.example/maven/", true, true));

        VersionCacheResult first = service.findVersions("org.example", "library", repositories,
                VersionInfoTtl.parse("R1d,S10m"), Duration.ofSeconds(2));
        VersionCacheResult second = service.findVersions("org.example", "library", repositories,
                VersionInfoTtl.parse("R1d,S10m"), Duration.ofSeconds(2));

        assertFalse(first.fromCache());
        assertTrue(second.fromCache());
        assertEquals(1, calls.get());
        assertEquals(List.of("1.10", "1.2", "1.3-SNAPSHOT"),
                first.versions().stream().map(VersionCacheDocument.VersionEntry::version).toList());
        Path cacheFile = temporaryDirectory.resolve("org.example/library/versions.json");
        assertTrue(Files.exists(cacheFile));
        String persisted = Files.readString(cacheFile);
        assertFalse(persisted.contains("repositoryUrls"));
        assertFalse(persisted.contains("\"kind\""));
        assertFalse(persisted.contains("cache-user"));
        assertFalse(persisted.contains("cache-secret"));
    }

    @Test
    void refreshesSchemaTwoCacheSoMetadataOrderIsRestored() throws Exception {
        FixedClock clock = new FixedClock(Instant.parse("2026-11-22T12:00:00Z"));
        Path cacheFile = temporaryDirectory.resolve("tools.jackson.dataformat/jackson-dataformat-csv/versions.json");
        Files.createDirectories(cacheFile.getParent());
        Files.writeString(cacheFile, """
                {
                  "schemaVersion":2,
                  "groupId":"tools.jackson.dataformat",
                  "artifactId":"jackson-dataformat-csv",
                  "repositories":[{
                    "url":"https://repo.example/maven",
                    "releases":{"status":"AVAILABLE","fetchedAt":"2026-11-22T11:00:00Z",
                      "expiresAt":"2026-11-23T12:00:00Z","versions":["3.3.0","3.0.0-rc1"],"error":null},
                    "snapshots":{"status":"NOT_CONFIGURED","fetchedAt":null,
                      "expiresAt":null,"versions":[],"error":null},
                    "blockedUntil":null,"allVersions":["3.3.0","3.0.0-rc1"]
                  }]
                }
                """);

        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            calls.incrementAndGet();
            return new VersionLookupResult(List.of("3.0.0-rc1", "3.0.0", "3.0.1", "3.3.0"),
                    request.repositoryUrl());
        };

        VersionCacheResult result = service(client, clock, Duration.ofMinutes(10)).findVersions(
                "tools.jackson.dataformat", "jackson-dataformat-csv",
                List.of(new MavenRepositorySpec("central", "https://repo.example/maven", true, false)),
                VersionInfoTtl.defaults(), Duration.ofSeconds(1));

        assertEquals(1, calls.get());
        assertEquals(List.of("3.0.0-rc1", "3.0.0", "3.0.1", "3.3.0"),
                result.versions().stream().map(VersionCacheDocument.VersionEntry::version).toList());
        assertEquals(3, new ObjectMapper().readTree(Files.readAllBytes(cacheFile)).path("schemaVersion").asInt());
    }

    @Test
    void blocksFailedRepositoryAndDoesNotBlock404() {
        FixedClock clock = new FixedClock(Instant.parse("2026-11-22T12:00:00Z"));
        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            calls.incrementAndGet();
            if (request.repositoryUrl().contains("auth")) throw new PortException(PortException.Kind.AUTHENTICATION, "auth failed");
            return new VersionLookupResult(List.of(), request.repositoryUrl());
        };
        VersionCacheService service = service(client, clock, Duration.ofMinutes(10));
        List<MavenRepositorySpec> repositories = List.of(
                new MavenRepositorySpec("auth", "https://auth.example/maven", true, false),
                new MavenRepositorySpec("empty", "https://empty.example/maven", true, false));

        VersionCacheResult first = service.findVersions("org.example", "library", repositories,
                VersionInfoTtl.defaults(), Duration.ofSeconds(1));
        VersionCacheResult second = service.findVersions("org.example", "library", repositories,
                VersionInfoTtl.defaults(), Duration.ofSeconds(1));

        assertEquals(2, calls.get());
        assertTrue(first.warnings().stream().anyMatch(value -> value.contains("AUTHENTICATION")));
        assertTrue(second.warnings().stream().anyMatch(value -> value.contains("REPOSITORY_TEMPORARILY_BLOCKED")));
    }

    @Test
    void releasesCacheWhenTtlExpires() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-22T12:00:00Z"));
        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            calls.incrementAndGet();
            return new VersionLookupResult(List.of("1." + calls.get()), request.repositoryUrl());
        };
        VersionCacheService service = service(client, clock, Duration.ofMinutes(10));
        List<MavenRepositorySpec> repositories = List.of(new MavenRepositorySpec("central", "https://repo.example", true, false));
        service.findVersions("org.example", "library", repositories, VersionInfoTtl.parse("R1m,S10m"), Duration.ofSeconds(1));
        clock.advance(Duration.ofMinutes(2));
        VersionCacheResult refreshed = service.findVersions("org.example", "library", repositories,
                VersionInfoTtl.parse("R1m,S10m"), Duration.ofSeconds(1));
        assertFalse(refreshed.fromCache());
        assertEquals(2, calls.get());
    }

    @Test
    void refreshesSnapshotsWithoutResettingReleaseTtlAndSurvivesServiceRecreation() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-22T12:00:00Z"));
        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            int call = calls.incrementAndGet();
            return new VersionLookupResult(List.of("1." + call, "1." + call + "-SNAPSHOT"), request.repositoryUrl());
        };
        List<MavenRepositorySpec> repositories = List.of(
                new MavenRepositorySpec("central", "https://repo.example", true, true));
        VersionInfoTtl ttl = VersionInfoTtl.parse("R1d,S10m");
        VersionCacheService service = service(client, clock, Duration.ofMinutes(10));

        VersionCacheResult initial = service.findVersions("org.example", "library", repositories, ttl, Duration.ofSeconds(1));
        clock.advance(Duration.ofMinutes(11));
        VersionCacheService recreatedService = service(client, clock, Duration.ofMinutes(10));
        VersionCacheResult refreshed = recreatedService.findVersions("org.example", "library", repositories, ttl, Duration.ofSeconds(1));

        assertEquals(2, calls.get());
        assertEquals(List.of("1.1", "1.2-SNAPSHOT"),
                refreshed.versions().stream().map(VersionCacheDocument.VersionEntry::version).toList());
        assertEquals(initial.versions().stream().filter(v -> "RELEASE".equals(v.kind())).toList(),
                refreshed.versions().stream().filter(v -> "RELEASE".equals(v.kind())).toList());
        assertFalse(refreshed.fromCache());
    }

    @Test
    void refreshesReleasesWithoutResettingFreshSnapshotTtl() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-22T12:00:00Z"));
        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            int call = calls.incrementAndGet();
            return new VersionLookupResult(List.of("1." + call, "1." + call + "-SNAPSHOT"), request.repositoryUrl());
        };
        List<MavenRepositorySpec> repositories = List.of(
                new MavenRepositorySpec("central", "https://repo.example", true, true));
        VersionInfoTtl ttl = VersionInfoTtl.parse("R10m,S1d");
        VersionCacheService service = service(client, clock, Duration.ofMinutes(10));
        service.findVersions("org.example", "library", repositories, ttl, Duration.ofSeconds(1));
        Path cacheFile = temporaryDirectory.resolve("org.example/library/versions.json");
        JsonNode before = new ObjectMapper().readTree(Files.readAllBytes(cacheFile));

        clock.advance(Duration.ofMinutes(11));
        VersionCacheResult refreshed = service.findVersions("org.example", "library", repositories, ttl, Duration.ofSeconds(1));
        JsonNode after = new ObjectMapper().readTree(Files.readAllBytes(cacheFile));

        assertEquals(2, calls.get());
        assertEquals("1.2", refreshed.versions().stream().filter(v -> "RELEASE".equals(v.kind()))
                .map(VersionCacheDocument.VersionEntry::version).findFirst().orElseThrow());
        assertEquals("1.1-SNAPSHOT", refreshed.versions().stream().filter(v -> "SNAPSHOT".equals(v.kind()))
                .map(VersionCacheDocument.VersionEntry::version).findFirst().orElseThrow());
        assertEquals(before.at("/repositories/0/snapshots/expiresAt"), after.at("/repositories/0/snapshots/expiresAt"));
        assertEquals(before.at("/repositories/0/snapshots/versions"), after.at("/repositories/0/snapshots/versions"));
    }

    @Test
    void preservesStaleVersionsAndFreshOtherKindWhenRefreshFails() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-22T12:00:00Z"));
        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            if (calls.incrementAndGet() > 1) throw new PortException(PortException.Kind.IO, "offline");
            return new VersionLookupResult(List.of("1.0", "1.0-SNAPSHOT"), request.repositoryUrl());
        };
        List<MavenRepositorySpec> repositories = List.of(
                new MavenRepositorySpec("central", "https://repo.example", true, true));
        VersionCacheService service = service(client, clock, Duration.ofMinutes(10));
        service.findVersions("org.example", "library", repositories, VersionInfoTtl.parse("R1d,S10m"), Duration.ofSeconds(1));
        clock.advance(Duration.ofMinutes(11));

        VersionCacheResult stale = service.findVersions("org.example", "library", repositories,
                VersionInfoTtl.parse("R1d,S10m"), Duration.ofSeconds(1));

        assertEquals(2, calls.get());
        assertEquals(List.of("1.0", "1.0-SNAPSHOT"), stale.versions().stream()
                .map(VersionCacheDocument.VersionEntry::version).sorted().toList());
        assertTrue(stale.warnings().stream().anyMatch(w -> w.contains("central SNAPSHOT") && w.contains("IO")));
    }

    @Test
    void migratesLegacyCacheAndKeepsRecoverableData() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-22T12:00:00Z"));
        Path cacheFile = temporaryDirectory.resolve("org.example/library/versions.json");
        Files.createDirectories(cacheFile.getParent());
        Files.writeString(cacheFile, """
                {"schemaVersion":1,"groupId":"org.example","artifactId":"library","repositories":[
                  {"url":"https://repo.example","status":"AVAILABLE","fetchedAt":"2026-11-22T11:00:00Z",
                   "releaseExpiresAt":"2026-11-23T12:00:00Z","snapshotExpiresAt":"2026-11-22T12:10:00Z",
                   "blockedUntil":null,"versions":["1.0","1.0-SNAPSHOT"],"error":null}]}
                """);
        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            calls.incrementAndGet();
            return new VersionLookupResult(List.of("2.0", "2.0-SNAPSHOT"), request.repositoryUrl());
        };

        VersionCacheResult result = service(client, clock, Duration.ofMinutes(10)).findVersions(
                "org.example", "library", List.of(new MavenRepositorySpec("central", "https://repo.example", true, true)),
                VersionInfoTtl.parse("R1d,S10m"), Duration.ofSeconds(1));
        JsonNode migrated = new ObjectMapper().readTree(Files.readAllBytes(cacheFile));

        assertEquals(0, calls.get());
        assertTrue(result.fromCache());
        assertEquals(3, migrated.path("schemaVersion").asInt());
        assertTrue(migrated.at("/repositories/0/releases/versions").toString().contains("1.0"));
        assertTrue(migrated.at("/repositories/0/snapshots/versions").toString().contains("1.0-SNAPSHOT"));
    }

    @Test
    void cachesSnapshotOnlyRepository() {
        AtomicInteger calls = new AtomicInteger();
        VersionRepositoryClientPort client = request -> {
            calls.incrementAndGet();
            return new VersionLookupResult(List.of("1.0", "1.0-SNAPSHOT"), request.repositoryUrl());
        };
        VersionCacheService service = service(client, new FixedClock(Instant.parse("2026-11-22T12:00:00Z")),
                Duration.ofMinutes(10));
        List<MavenRepositorySpec> repositories = List.of(
                new MavenRepositorySpec("snapshots", "https://repo.example/snapshots", false, true));

        VersionCacheResult result = service.findVersions("org.example", "library", repositories,
                VersionInfoTtl.defaults(), Duration.ofSeconds(1));

        assertEquals(1, calls.get());
        assertEquals(List.of("1.0-SNAPSHOT"), result.versions().stream()
                .map(VersionCacheDocument.VersionEntry::version).toList());
    }

    private VersionCacheService service(VersionRepositoryClientPort client, ClockPort clock, Duration blocked) {
        return new VersionCacheService(new pl.sca.fix.core.maven.NioFileSystemAdapter(), client, clock,
                temporaryDirectory, blocked);
    }

    private static class FixedClock implements ClockPort {
        private final Instant value;
        FixedClock(Instant value) { this.value = value; }
        @Override public Instant now() { return value; }
    }

    private static final class MutableClock implements ClockPort {
        private Instant value;
        MutableClock(Instant value) { this.value = value; }
        @Override public Instant now() { return value; }
        void advance(Duration duration) { value = value.plus(duration); }
    }
}
