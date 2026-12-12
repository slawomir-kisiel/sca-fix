package pl.sca.fix.core.plan;

import java.util.List;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionRecommendation;
import pl.sca.fix.core.report.UpdateLevel;

/** Resolves update levels and recommendations for one planning policy. */
public interface VersionUpdatePolicy {
    UpdateLevel getDefaultUpdateLevel();

    UpdateLevel getUpdateLevelForArtifact(String groupId, String artifactId);

    VersionRecommendation recommend(String groupId, String artifactId, String currentVersion,
                                    List<VersionCacheDocument.VersionEntry> versions);
}
