package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import pl.sca.fix.core.maven.EffectivePom;

public record UpgradeParentStrategyAttempt(String projectId, String groupId, String artifactId,
        String currentVersion, String targetVersion, String editKind)
        implements StrategyAttempt {
    @Override
    public PomEditRequest toPomEditRequest(Path pomPath, EffectivePom effectivePom, String expectedSha256) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("editKind", editKind);
        if ("PARENT".equalsIgnoreCase(editKind)) {
            details.put("parentGroupId", groupId);
            details.put("parentArtifactId", artifactId);
        }
        return new PomEditRequest(pomPath, "UPGRADE_PARENT", groupId, artifactId, currentVersion, targetVersion,
                null, "import".equalsIgnoreCase(editKind) ? "import" : null,
                "BOM".equalsIgnoreCase(editKind) ? "pom" : null, null, null, details, expectedSha256);
    }

    @Override
    public String changeKey() {
        return projectId + "|UPGRADE_PARENT|" + editKind + "|" + groupId + ":" + artifactId;
    }

    @Override
    public StrategyAttemptDescription describe(EffectivePom effectivePom) {
        return new StrategyAttemptDescription(PlanningStrategy.UPGRADE_PARENT, groupId, artifactId,
                currentVersion, null, VersionSource.SourceSection.UNKNOWN,
                java.util.Map.of("editKind", editKind));
    }
}
