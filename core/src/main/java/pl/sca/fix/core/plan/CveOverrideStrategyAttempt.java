package pl.sca.fix.core.plan;

import java.nio.file.Path;
import pl.sca.fix.core.maven.EffectivePom;

public record CveOverrideStrategyAttempt(String projectId, String groupId,
        String artifactId, String currentVersion, String targetVersion) implements StrategyAttempt {
    @Override
    public PomEditRequest toPomEditRequest(Path pomPath, EffectivePom effectivePom, String expectedSha256) {
        return new PomEditRequest(pomPath, "CVE_OVERRIDE", groupId, artifactId, null, targetVersion,
                null, null, null, null, null, java.util.Map.of(), expectedSha256);
    }

    @Override
    public String changeKey() { return projectId + "|CVE_OVERRIDE|" + groupId + ":" + artifactId; }

    @Override
    public StrategyAttemptDescription describe(EffectivePom effectivePom) {
        return new StrategyAttemptDescription(PlanningStrategy.CVE_OVERRIDE, groupId, artifactId,
                currentVersion, null, VersionSource.SourceSection.TRANSITIVE, java.util.Map.of());
    }
}
