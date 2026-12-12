package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.report.UpdateLevel;

class VersionUpdatePolicyTest {
    @Test
    void resolvesSpecificCustomLevelBeforeGlobalLevel() {
        VersionUpdatePolicy policy = new DefaultVersionUpdatePolicy(UpdateLevel.MINOR,
                CustomUpdateLevelRules.parse(List.of("org.apache:*:PATCH")),
                UpdateLevelPatternRules.empty());

        assertEquals(UpdateLevel.PATCH, policy.getUpdateLevelForArtifact("org.apache", "commons-lang3"));
        assertEquals(UpdateLevel.MINOR, policy.getUpdateLevelForArtifact("org.example", "library"));
    }

    @Test
    void appliesPatternAsPartOfTheSameRecommendation() {
        VersionUpdatePolicy policy = new DefaultVersionUpdatePolicy(UpdateLevel.PATCH,
                CustomUpdateLevelRules.empty(),
                UpdateLevelPatternRules.parse(List.of("org.example:library:1\\.2\\..*")));

        assertEquals("1.2.5", policy.recommend("org.example", "library", "1.2.3",
                entries("1.2.3", "1.2.4", "1.2.5", "1.3.0")).recommendedVersion());
        assertNull(policy.recommend("org.example", "library", "1.2.3",
                entries("1.2.3", "1.3.0")).recommendedVersion());
    }

    @Test
    void nullRulesUseSafeDefaults() {
        VersionUpdatePolicy policy = new DefaultVersionUpdatePolicy(null, null, null);

        assertEquals(UpdateLevel.MINOR, policy.getDefaultUpdateLevel());
        assertEquals(UpdateLevel.MINOR, policy.getUpdateLevelForArtifact("org.example", "library"));
    }

    private static List<VersionCacheDocument.VersionEntry> entries(String... versions) {
        return java.util.Arrays.stream(versions)
                .map(version -> new VersionCacheDocument.VersionEntry(version, List.of("https://repo"), "RELEASE"))
                .toList();
    }
}
