package pl.sca.fix.core.plan;

import java.nio.file.Path;
import pl.sca.fix.core.maven.EffectivePom;

public record DependencyManagementStrategyAttempt(String projectId, String groupId,
        String artifactId, String targetVersion) implements StrategyAttempt {
    @Override
    public PomEditRequest toPomEditRequest(Path pomPath, EffectivePom effectivePom, String expectedSha256) {
        EffectivePom.Dependency dependency = effectivePom.findDependencyManagement(groupId, artifactId);
        String currentVersion = dependency == null ? null : dependency.version();
        String scope = dependency == null ? null : dependency.scope();
        String type = dependency == null ? null : dependency.type();
        String classifier = dependency == null ? null : dependency.classifier();
        return new PomEditRequest(pomPath, "DEPENDENCY_MANAGEMENT", groupId, artifactId,
                currentVersion, targetVersion, null, scope, type, classifier, null, java.util.Map.of(), expectedSha256);
    }

    @Override
    public String changeKey() { return projectId + "|DEPENDENCY_MANAGEMENT|" + groupId + ":" + artifactId; }

    @Override
    public StrategyAttemptDescription describe(EffectivePom effectivePom) {
        EffectivePom.Dependency dependency = effectivePom.findDependencyManagement(groupId, artifactId);
        return new StrategyAttemptDescription(PlanningStrategy.DEPENDENCY_MANAGEMENT, groupId, artifactId,
                dependency == null ? null : dependency.version(), null,
                VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, java.util.Map.of());
    }
}
