package pl.sca.fix.core.plan;

import java.util.List;
import java.util.Objects;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionRecommendation;
import pl.sca.fix.core.maven.VersionRecommendationService;
import pl.sca.fix.core.report.UpdateLevel;

/** Default immutable policy combining global, per-coordinate and pattern rules. */
public final class DefaultVersionUpdatePolicy implements VersionUpdatePolicy {
    private final UpdateLevel defaultLevel;
    private final CustomUpdateLevelRules customRules;
    private final UpdateLevelPatternRules patternRules;
    private final UpdateLevelPatternRules additionalPatternRules;
    private final RejectPatternRules rejectRules;
    private final VersionRecommendationService recommendations;

    public DefaultVersionUpdatePolicy(UpdateLevel defaultLevel,
                                      CustomUpdateLevelRules customRules,
                                      UpdateLevelPatternRules patternRules) {
        this(defaultLevel, customRules, patternRules, RejectPatternRules.empty(), new VersionRecommendationService());
    }

    public DefaultVersionUpdatePolicy(UpdateLevel defaultLevel,
                                      CustomUpdateLevelRules customRules,
                                      UpdateLevelPatternRules patternRules,
                                      RejectPatternRules rejectRules) {
        this(defaultLevel, customRules, patternRules, rejectRules, new VersionRecommendationService());
    }

    public DefaultVersionUpdatePolicy(UpdateLevel defaultLevel,
                                      CustomUpdateLevelRules customRules,
                                      UpdateLevelPatternRules patternRules,
                                      VersionRecommendationService recommendations) {
        this(defaultLevel, customRules, patternRules, RejectPatternRules.empty(), recommendations);
    }

    public DefaultVersionUpdatePolicy(UpdateLevel defaultLevel,
                                      CustomUpdateLevelRules customRules,
                                      UpdateLevelPatternRules patternRules,
                                      RejectPatternRules rejectRules,
                                      VersionRecommendationService recommendations) {
        this(defaultLevel, customRules, patternRules, UpdateLevelPatternRules.empty(), rejectRules, recommendations);
    }

    public DefaultVersionUpdatePolicy(UpdateLevel defaultLevel,
                                      CustomUpdateLevelRules customRules,
                                      UpdateLevelPatternRules patternRules,
                                      UpdateLevelPatternRules additionalPatternRules,
                                      RejectPatternRules rejectRules) {
        this(defaultLevel, customRules, patternRules, additionalPatternRules, rejectRules,
                new VersionRecommendationService());
    }

    public DefaultVersionUpdatePolicy(UpdateLevel defaultLevel,
                                      CustomUpdateLevelRules customRules,
                                      UpdateLevelPatternRules patternRules,
                                      UpdateLevelPatternRules additionalPatternRules,
                                      RejectPatternRules rejectRules,
                                      VersionRecommendationService recommendations) {
        this.defaultLevel = defaultLevel == null ? UpdateLevel.MINOR : defaultLevel;
        this.customRules = customRules == null ? CustomUpdateLevelRules.empty() : customRules;
        this.patternRules = patternRules == null ? UpdateLevelPatternRules.empty() : patternRules;
        this.additionalPatternRules = additionalPatternRules == null
                ? UpdateLevelPatternRules.empty() : additionalPatternRules;
        this.rejectRules = rejectRules == null ? RejectPatternRules.empty() : rejectRules;
        this.recommendations = Objects.requireNonNull(recommendations, "recommendations");
    }

    @Override
    public UpdateLevel getDefaultUpdateLevel() {
        return defaultLevel;
    }

    @Override
    public UpdateLevel getUpdateLevelForArtifact(String groupId, String artifactId) {
        return customRules.resolve(groupId, artifactId, defaultLevel);
    }

    @Override
    public VersionRecommendation recommend(String groupId, String artifactId, String currentVersion,
                                           List<VersionCacheDocument.VersionEntry> versions) {
        return recommendations.recommend(groupId, artifactId, currentVersion,
                versions == null ? List.of() : versions,
                getUpdateLevelForArtifact(groupId, artifactId), patternRules, additionalPatternRules, rejectRules);
    }
}
