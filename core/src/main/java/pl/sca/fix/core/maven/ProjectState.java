package pl.sca.fix.core.maven;

import java.nio.file.Path;
import java.util.Objects;

/** Current lazily loaded Maven models and cache provenance for one project. */
public record ProjectState(String projectId, Path pomFile, EffectivePom effectivePom, DependencyTree dependencyTree,
        boolean effectivePomFromCache, boolean dependencyTreeFromCache, String fingerprint) {
    public ProjectState {
        Objects.requireNonNull(projectId);
        pomFile = Objects.requireNonNull(pomFile).toAbsolutePath().normalize();
        Objects.requireNonNull(effectivePom);
        Objects.requireNonNull(dependencyTree);
        Objects.requireNonNull(fingerprint);
    }
}
