package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import pl.sca.fix.core.maven.EffectivePom;

public record ParentPropertyOverrideStrategyAttempt(String projectId, String propertyName,
        String currentVersion, String targetVersion) implements StrategyAttempt {
    @Override
    public PomEditRequest toPomEditRequest(Path pomPath, EffectivePom effectivePom, String expectedSha256) {
        Map<String, String> details = new LinkedHashMap<>();
        EffectivePom.Dependency parent = effectivePom.parent();
        String groupId = parent == null ? effectivePom.groupId() : parent.groupId();
        String artifactId = parent == null ? effectivePom.artifactId() : parent.artifactId();
        if (parent != null) {
            details.put("parentGroupId", parent.groupId());
            details.put("parentArtifactId", parent.artifactId());
        }
        return new PomEditRequest(pomPath, "PARENT_PROPERTY_OVERRIDE", groupId, artifactId,
                null, targetVersion, propertyName, null, null, null, null, details, expectedSha256);
    }

    @Override
    public String changeKey() { return projectId + "|PARENT_PROPERTY_OVERRIDE|" + propertyName; }

    @Override
    public StrategyAttemptDescription describe(EffectivePom effectivePom) {
        EffectivePom.Dependency parent = effectivePom.parent();
        return new StrategyAttemptDescription(PlanningStrategy.PARENT_PROPERTY_OVERRIDE,
                parent == null ? effectivePom.groupId() : parent.groupId(),
                parent == null ? effectivePom.artifactId() : parent.artifactId(), currentVersion, propertyName,
                VersionSource.SourceSection.UNKNOWN, java.util.Map.of());
    }
}
