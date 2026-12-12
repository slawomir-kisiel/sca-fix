package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.VersionRecommendation;
import pl.sca.fix.core.maven.VersionRecommendationService;
import pl.sca.fix.core.report.UpdateLevel;

class RejectPatternRulesTest {
    @Test
    void matchesVersionFragmentsWithCoordinateWildcards() {
        RejectPatternRules rules = RejectPatternRules.parse(List.of("org.apache:*:(?i)(alpha|beta|snapshot)"));

        assertTrue(rules.rejects("org.apache", "commons-lang3", "3.0.0-BETA1"));
        assertFalse(rules.rejects("org.example", "commons-lang3", "3.0.0-BETA1"));
        assertEquals("org.apache:*:(?i)(alpha|beta|snapshot)",
                rules.matchingDescriptor("org.apache", "commons-lang3", "3.0.0-BETA1"));
    }

    @Test
    void combinesGlobalAndSpecificRules() {
        RejectPatternRules global = RejectPatternRules.parse(List.of("*:*:(?i)snapshot"));
        RejectPatternRules cve = RejectPatternRules.parse(List.of("org.example:*:(?i)rc"));

        assertTrue(global.plus(cve).rejects("org.example", "library", "1.0.0-RC1"));
        assertTrue(global.plus(cve).rejects("org.example", "library", "1.0.0-SNAPSHOT"));
    }

    @Test
    void rejectsMalformedDescriptorOrRegex() {
        assertThrows(IllegalArgumentException.class, () -> RejectPatternRules.parse(List.of("org.example:library")));
        assertThrows(IllegalArgumentException.class, () -> RejectPatternRules.parse(List.of("org.example:library:[")));
    }

    @Test
    void recommendationUsesLastCandidateThatSurvivesRejectFilter() {
        VersionRecommendation recommendation = new VersionRecommendationService().recommend(
                "org.example", "library", "1.0.0", entries("1.0.0", "1.1.0-beta", "1.1.0", "1.2.0-snapshot"),
                UpdateLevel.MINOR, UpdateLevelPatternRules.empty(),
                RejectPatternRules.parse(List.of("*:*:(?i)(beta|snapshot)")));

        assertEquals("1.1.0", recommendation.recommendedVersion());
        assertTrue(recommendation.rejections().stream().anyMatch(item -> "REJECT_PATTERN".equals(item.reasonCode())));
        assertEquals(List.of("1.1.0"), recommendation.eligibleVersions());
    }

    private static List<VersionCacheDocument.VersionEntry> entries(String... versions) {
        return java.util.Arrays.stream(versions)
                .map(version -> new VersionCacheDocument.VersionEntry(version, List.of("https://repo"), "RELEASE"))
                .toList();
    }
}
