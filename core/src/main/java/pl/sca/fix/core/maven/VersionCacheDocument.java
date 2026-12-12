package pl.sca.fix.core.maven;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Persistent versions.json document. Secrets are deliberately not part of this model. */
public record VersionCacheDocument(int schemaVersion, String groupId, String artifactId,
                                   List<RepositoryState> repositories) {
    public VersionCacheDocument {
        groupId = Objects.requireNonNull(groupId, "groupId must not be null");
        artifactId = Objects.requireNonNull(artifactId, "artifactId must not be null");
        repositories = List.copyOf(Objects.requireNonNullElse(repositories, List.of()));
    }

    public record RepositoryState(String url, KindState releases, KindState snapshots,
                                  Instant blockedUntil, List<String> allVersions) {
        public RepositoryState(String url, KindState releases, KindState snapshots, Instant blockedUntil) {
            this(url, releases, snapshots, blockedUntil, List.of());
        }

        public RepositoryState {
            allVersions = List.copyOf(Objects.requireNonNullElse(allVersions, List.of()));
        }
    }

    /** Cache state and freshness for one version kind in one Maven repository. */
    public record KindState(String status, Instant fetchedAt, Instant expiresAt,
                            List<String> versions, String error) {
        public KindState {
            status = status == null || status.isBlank() ? "UNKNOWN" : status;
            versions = List.copyOf(Objects.requireNonNullElse(versions, List.of()));
        }
    }

    public record VersionEntry(String version, List<String> repositoryUrls, String kind) {
        public VersionEntry {
            repositoryUrls = List.copyOf(Objects.requireNonNullElse(repositoryUrls, List.of()));
        }
    }
}
