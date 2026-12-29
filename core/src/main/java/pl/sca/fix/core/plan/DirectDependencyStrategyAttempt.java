package pl.sca.fix.core.plan;

import java.nio.file.Path;
import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.EffectivePom;

public record DirectDependencyStrategyAttempt(String projectId, DependencyTreeNode root,
        String targetVersion) implements StrategyAttempt {
    @Override
    public PomEditRequest toPomEditRequest(Path pomPath, EffectivePom effectivePom, String expectedSha256) {
        return new PomEditRequest(pomPath, "DIRECT_DEPENDENCY", root.coordinate().groupId(),
                root.coordinate().artifactId(), root.coordinate().version(), targetVersion, null,
                root.scope(), root.coordinate().type(), root.coordinate().classifier(), null, java.util.Map.of(),
                expectedSha256);
    }

    @Override
    public String changeKey() {
        return projectId + "|DIRECT_DEPENDENCY|" + root.coordinate().groupId()
                + ":" + root.coordinate().artifactId();
    }

    @Override
    public StrategyAttemptDescription describe(EffectivePom effectivePom) {
        return new StrategyAttemptDescription(PlanningStrategy.DIRECT_DEPENDENCY,
                root.coordinate().groupId(), root.coordinate().artifactId(), root.coordinate().version(), null,
                VersionSource.SourceSection.DEPENDENCIES, java.util.Map.of());
    }
}
