package pl.sca.fix.core.maven;

import java.nio.file.Path;
import java.util.Objects;

/** Inputs required to lazily load both Maven models for one project. */
public record ProjectStateRequest(String projectId, Path repositoryRoot, Path pomFile, Path cacheRoot) {
    public ProjectStateRequest {
        projectId = Objects.requireNonNull(projectId, "projectId");
        repositoryRoot = Objects.requireNonNull(repositoryRoot, "repositoryRoot").toAbsolutePath().normalize();
        pomFile = Objects.requireNonNull(pomFile, "pomFile").toAbsolutePath().normalize();
        cacheRoot = Objects.requireNonNull(cacheRoot, "cacheRoot").toAbsolutePath().normalize();
    }

    public EffectivePomCacheRequest effectivePomRequest() {
        return new EffectivePomCacheRequest(repositoryRoot, pomFile, cacheRoot, false);
    }
}
