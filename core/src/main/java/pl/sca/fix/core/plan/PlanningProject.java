package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.Objects;
import pl.sca.fix.core.maven.EffectivePom;

/** Effective-POM context required to prepare a PlanItem. */
public record PlanningProject(String projectId, Path pomPath, EffectivePom effectivePom,
                              boolean editable) {
    public PlanningProject {
        projectId = Objects.requireNonNull(projectId, "projectId").trim();
        // PlanningProject is a repository-state model. Keeping one canonical
        // absolute path prevents every consumer from re-resolving the same POM.
        pomPath = Objects.requireNonNull(pomPath, "pomPath").toAbsolutePath().normalize();
        effectivePom = Objects.requireNonNull(effectivePom, "effectivePom");
    }
}
