package pl.sca.fix.core.plan;

import java.util.List;
import java.util.Objects;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionRecommendation;
import pl.sca.fix.core.maven.VersionRecommendationService;
import pl.sca.fix.core.report.UpdateLevel;

/** One immutable version-policy configuration shared by all Maven pipeline stages. */
public class PipelineVersionPolicy {
    private final VersionUpdatePolicy normal;
    private final VersionUpdatePolicy cveOverride;
    private final ReviewPolicy cveReview;

    public PipelineVersionPolicy(UpdateLevel updateLevel, CustomUpdateLevelRules customUpdateLevels,
            UpdateLevelPatternRules versionPatterns, RejectPatternRules rejectPatterns,
            UpdateLevel cveOverrideUpdateLevel, CustomUpdateLevelRules cveOverrideCustomUpdateLevels,
            UpdateLevelPatternRules cveOverrideVersionPatterns, RejectPatternRules cveOverrideRejectPatterns,
            VersionRecommendationService recommendations) {
        Objects.requireNonNull(recommendations, "recommendations must not be null");
        CustomUpdateLevelRules normalRules = customUpdateLevels == null
                ? CustomUpdateLevelRules.empty() : customUpdateLevels;
        CustomUpdateLevelRules cveRules = cveOverrideCustomUpdateLevels == null
                ? CustomUpdateLevelRules.empty() : cveOverrideCustomUpdateLevels;
        UpdateLevelPatternRules normalPatterns = versionPatterns == null
                ? UpdateLevelPatternRules.empty() : versionPatterns;
        UpdateLevelPatternRules cvePatterns = cveOverrideVersionPatterns == null
                ? UpdateLevelPatternRules.empty() : cveOverrideVersionPatterns;
        RejectPatternRules normalRejects = rejectPatterns == null
                ? RejectPatternRules.empty() : rejectPatterns;
        RejectPatternRules cveRejects = cveOverrideRejectPatterns == null
                ? RejectPatternRules.empty() : cveOverrideRejectPatterns;
        normal = new DefaultVersionUpdatePolicy(updateLevel, normalRules, normalPatterns,
                normalRejects, recommendations);
        cveOverride = new DefaultVersionUpdatePolicy(cveOverrideUpdateLevel,
                cveRules.withFallback(normalRules), cvePatterns, normalPatterns,
                normalRejects.plus(cveRejects), recommendations);
        cveReview = new ReviewPolicy(cveOverrideUpdateLevel,
                cvePatterns.plus(normalPatterns), normalPatterns, normalRejects.plus(cveRejects),
                cveRules.withFallback(normalRules));
    }

    public VersionUpdatePolicy normalPolicy() { return normal; }

    public VersionUpdatePolicy cveOverridePolicy() { return cveOverride; }

    public ReviewPolicy cveReviewPolicy() { return cveReview; }

    public VersionRecommendation recommendNormal(String groupId, String artifactId, String currentVersion,
            List<VersionCacheDocument.VersionEntry> versions) {
        return normal.recommend(groupId, artifactId, currentVersion, versions);
    }

    public VersionRecommendation recommendCveOverride(String groupId, String artifactId, String currentVersion,
            List<VersionCacheDocument.VersionEntry> versions) {
        return cveOverride.recommend(groupId, artifactId, currentVersion, versions);
    }

    public record ReviewPolicy(UpdateLevel updateLevel, UpdateLevelPatternRules patterns,
            UpdateLevelPatternRules additionalPatterns, RejectPatternRules rejects,
            CustomUpdateLevelRules customRules) {
    }
}
