package pl.sca.fix.core.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.port.VersionLookupRequest;
import pl.sca.fix.core.port.VersionLookupResult;
import pl.sca.fix.core.port.VersionRepositoryClientPort;

class MavenSettingsCredentialsResolverTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void mergesCredentialsByRepositoryId() throws Exception {
        Path settings = writeSettings("""
                <settings><servers>
                  <server><id>private</id><username>alice</username><password>secret</password></server>
                  <server><id>other</id><username>bob</username><password>other-secret</password></server>
                </servers></settings>
                """);

        var result = new MavenSettingsCredentialsResolver(settings).resolve(List.of(
                new MavenRepositorySpec(" private ", "https://private.example/maven", true, true),
                new MavenRepositorySpec("missing", "https://missing.example/maven", true, true)));

        assertEquals("alice", result.repositories().get(0).username());
        assertEquals("secret", result.repositories().get(0).password());
        assertEquals(null, result.repositories().get(1).username());
        assertTrue(result.warnings().isEmpty());
    }

    @Test
    void keepsExplicitCredentialsAndDoesNotMatchByUrl() throws Exception {
        Path settings = writeSettings("""
                <settings><servers>
                  <server><id>settings-id</id><username>settings-user</username><password>settings-secret</password></server>
                </servers></settings>
                """);

        var result = new MavenSettingsCredentialsResolver(settings).resolve(List.of(
                new MavenRepositorySpec("different-id", "https://private.example/maven", true, true,
                        "explicit-user", "explicit-secret"),
                new MavenRepositorySpec("settings-id", "https://other.example/maven", true, true,
                        "explicit-user", null)));

        assertEquals("explicit-user", result.repositories().get(0).username());
        assertEquals("explicit-secret", result.repositories().get(0).password());
        assertEquals("explicit-user", result.repositories().get(1).username());
        assertEquals("settings-secret", result.repositories().get(1).password());
    }

    @Test
    void ignoresMissingSettingsAndReportsMalformedXml() throws Exception {
        var missing = new MavenSettingsCredentialsResolver(temporaryDirectory.resolve("missing.xml"))
                .resolve(List.of(new MavenRepositorySpec("central", "https://repo.example", true, true)));
        assertTrue(missing.warnings().isEmpty());

        Path malformed = temporaryDirectory.resolve("malformed.xml");
        Files.writeString(malformed, "<settings><servers>");
        var invalid = new MavenSettingsCredentialsResolver(malformed).resolve(List.of());
        assertEquals(1, invalid.warnings().size());
        assertTrue(invalid.warnings().get(0).contains("settings.xml="));
    }

    @Test
    void doesNotUseEncryptedPassword() throws Exception {
        Path settings = writeSettings("""
                <settings><servers>
                  <server><id>private</id><username>alice</username><password>{encrypted}</password></server>
                </servers></settings>
                """);

        var result = new MavenSettingsCredentialsResolver(settings).resolve(List.of(
                new MavenRepositorySpec("private", "https://private.example/maven", true, true)));

        assertEquals(null, result.repositories().get(0).username());
        assertEquals(null, result.repositories().get(0).password());
        assertEquals(1, result.warnings().size());
        assertFalse(result.warnings().get(0).contains("encrypted}"));
    }

    @Test
    void passesSettingsCredentialsToVersionLookupRequest() throws Exception {
        Path settings = writeSettings("""
                <settings><servers>
                  <server><id>private</id><username>alice</username><password>secret</password></server>
                </servers></settings>
                """);
        AtomicReference<VersionLookupRequest> request = new AtomicReference<>();
        VersionRepositoryClientPort client = value -> {
            request.set(value);
            return new VersionLookupResult(List.of("1.0"), value.repositoryUrl());
        };
        var service = new VersionCacheService(new NioFileSystemAdapter(), client,
                () -> Instant.parse("2026-01-01T00:00:00Z"), temporaryDirectory.resolve("cache"),
                Duration.ofMinutes(10), null, new MavenSettingsCredentialsResolver(settings));

        service.findVersions("org.example", "library",
                List.of(new MavenRepositorySpec("private", "https://private.example/maven", true, false)),
                VersionInfoTtl.defaults(), Duration.ofSeconds(1));

        assertEquals("alice", request.get().username());
        assertEquals("secret", request.get().password());
    }

    private Path writeSettings(String content) throws Exception {
        Path settings = temporaryDirectory.resolve("settings.xml");
        Files.writeString(settings, content);
        return settings;
    }
}
