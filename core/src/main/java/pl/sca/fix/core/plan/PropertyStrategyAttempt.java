package pl.sca.fix.core.plan;

import java.nio.file.Path;
import pl.sca.fix.core.maven.EffectivePom;

public record PropertyStrategyAttempt(String projectId, String propertyName,
        String targetVersion) implements StrategyAttempt {
    @Override
    public PomEditRequest toPomEditRequest(Path pomPath, EffectivePom effectivePom, String expectedSha256) {
        EffectivePom.Dependency dependency = java.util.stream.Stream.concat(effectivePom.dependencies().stream(),
                        effectivePom.dependencyManagement().stream())
                .filter(item -> propertyName.equals(item.versionProperty()))
                .findFirst().orElse(null);
        String groupId = dependency == null ? effectivePom.groupId() : dependency.groupId();
        String artifactId = dependency == null ? effectivePom.artifactId() : dependency.artifactId();
        EffectivePom.Property property = effectivePom.properties().get(propertyName);
        String currentVersion = property == null ? null : property.value();
        return new PomEditRequest(pomPath, "PROPERTY", groupId, artifactId, currentVersion, targetVersion,
                propertyName, null, null, null, null, java.util.Map.of(), expectedSha256);
    }

    @Override
    public String changeKey() { return projectId + "|PROPERTY|" + propertyName; }

    @Override
    public StrategyAttemptDescription describe(EffectivePom effectivePom) {
        EffectivePom.Dependency dependency = java.util.stream.Stream.concat(effectivePom.dependencies().stream(),
                        effectivePom.dependencyManagement().stream())
                .filter(item -> propertyName.equals(item.versionProperty()))
                .findFirst().orElse(null);
        EffectivePom.Property definition = effectivePom.properties().get(propertyName);
        boolean management = dependency != null && effectivePom.dependencyManagement().contains(dependency);
        return new StrategyAttemptDescription(PlanningStrategy.PROPERTY,
                dependency == null ? effectivePom.groupId() : dependency.groupId(),
                dependency == null ? effectivePom.artifactId() : dependency.artifactId(),
                definition == null ? null : definition.value(), propertyName,
                management ? VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                        : VersionSource.SourceSection.DEPENDENCIES, java.util.Map.of());
    }
}
