package pl.sca.fix.core.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.plan.UpdateLevelPatternRules;
import pl.sca.fix.core.report.UpdateLevel;

class VersionRecommendationServiceTest {
    private final VersionRecommendationService service = new VersionRecommendationService();

    @Test
    void recommendsLastEligibleVersionWithinMinorLineAndGroupsRejections() {
        VersionRecommendation result = service.recommend("g", "a", "1.2.3", entries(
                "1.2.3", "0.9.0", "1.0.0", "1.3.0", "1.4.2", "2.0.1"), UpdateLevel.MINOR);

        assertEquals("1.4.2", result.recommendedVersion());
        assertEquals(List.of("1.3.0", "1.4.2"), result.eligibleVersions());
        assertEquals(List.of("2.0.1"), rejection(result, "MAJOR_CHANGE_NOT_ALLOWED").versions());
        assertEquals(List.of("1.2.3", "0.9.0", "1.0.0"),
                rejection(result, "NOT_NEWER_THAN_CURRENT").versions());
    }

    @Test
    void selectsTheHighestNumericVectorAndUsesMetadataOrderForTies() {
        VersionRecommendation result = service.recommend("g", "a", "1.0.0", entries(
                "1.0.0", "1.0.1", "2.0.0-b1", "2.0.0.1-b2", "2.0.0.1-b3"),
                UpdateLevel.MAJOR);

        assertEquals("2.0.0.1-b3", result.recommendedVersion());
        assertEquals(List.of("1.0.1", "2.0.0-b1", "2.0.0.1-b2", "2.0.0.1-b3"),
                result.eligibleVersions());
    }

    @Test
    void ignoresQualifierWhenComparingNumericVersionDirection() {
        VersionRecommendation result = service.recommend("g", "a", "1.5.7-9",
                entries("1.5.7-9", "1.5.7-29"), UpdateLevel.PATCH);

        assertEquals("1.5.7-29", result.recommendedVersion());
    }

    @Test
    void patchKeepsMajorAndMinorAndMajorAllowsMajorChange() {
        VersionRecommendation patch = service.recommend("g", "a", "1.2.3",
                entries("1.2.9", "1.3.0", "2.0.0"), UpdateLevel.PATCH);
        assertEquals("1.2.9", patch.recommendedVersion());
        assertEquals(List.of("2.0.0"), rejection(patch, "MAJOR_CHANGE_NOT_ALLOWED").versions());
        assertEquals(List.of("1.3.0"), rejection(patch, "MINOR_CHANGE_NOT_ALLOWED").versions());

        VersionRecommendation major = service.recommend("g", "a", "1.2.3",
                entries("2.0.0", "1.5.0"), UpdateLevel.MAJOR);
        assertEquals("2.0.0", major.recommendedVersion());
    }

    @Test
    void handlesZeroMajorQualifiersAndDuplicateVersions() {
        VersionRecommendation result = service.recommend("g", "a", "0.1.0-SNAPSHOT",
                entries("0.1.0-SNAPSHOT", "0.2.0-SNAPSHOT", "0.2.0-SNAPSHOT", "1.0.0"), UpdateLevel.MINOR);

        assertEquals("0.2.0-SNAPSHOT", result.recommendedVersion());
        assertEquals(1, result.eligibleVersions().size());
        assertTrue(result.rejections().stream().anyMatch(item -> item.reasonCode().equals("MAJOR_CHANGE_NOT_ALLOWED")));
    }

    @Test
    void returnsEmptyRecommendationWhenNoCandidateIsEligible() {
        VersionRecommendation result = service.recommend("g", "a", "1.2.3",
                entries("1.0.0", "1.2.3"), UpdateLevel.MINOR);
        assertEquals(null, result.recommendedVersion());
        assertTrue(result.eligibleVersions().isEmpty());
    }

    @Test
    void allowsDifferentQualifiersByDefault() {
        VersionRecommendation release = service.recommend("g", "a", "2.3.3",
                entries("2.4.0-b180830.0438", "2.4.0"), UpdateLevel.MINOR);
        assertEquals("2.4.0", release.recommendedVersion());
        assertEquals(List.of("2.4.0-b180830.0438", "2.4.0"), release.eligibleVersions());

        VersionRecommendation qualified = service.recommend("g", "a", "2.3.3-SNAPSHOT",
                entries("2.4.0", "2.4.0-SNAPSHOT"), UpdateLevel.MINOR);
        assertEquals("2.4.0-SNAPSHOT", qualified.recommendedVersion());
        assertEquals(List.of("2.4.0", "2.4.0-SNAPSHOT"), qualified.eligibleVersions());
        assertTrue(qualified.rejections().stream().noneMatch(item -> item.reasonCode().equals("QUALIFIER_MISMATCH")));
    }

    @Test
    void choosesLastMatchingVersionInMetadataOrder() {
        VersionRecommendation result = service.recommend("g", "a", "2.32-jdk21-SNAPSHOT", entries(
                "1.0.10.1", "1.1.0", "1.0.10.1-jakarta", "2.32-jdk21-SNAPSHOT",
                "2.32-jdk21-base-SNAPSHOT", "2.32-migrated-SNAPSHOT", "3.49"), UpdateLevel.MINOR);

        assertEquals("2.32-migrated-SNAPSHOT", result.recommendedVersion());
        assertEquals(List.of("2.32-jdk21-base-SNAPSHOT", "2.32-migrated-SNAPSHOT"),
                result.eligibleVersions());
        assertEquals(List.of("3.49"), rejection(result, "MAJOR_CHANGE_NOT_ALLOWED").versions());
    }

    @Test
    void selectsHighestNumericCandidateInsteadOfLastMetadataCandidate() {
        VersionRecommendation result = service.recommend("g", "a", "1.2.3", entries(
                "1.2.3", "1.4.0", "1.3.0"), UpdateLevel.MINOR);

        assertEquals("1.4.0", result.recommendedVersion());
        assertEquals(List.of("1.4.0", "1.3.0"), result.eligibleVersions());
    }

    @Test
    void rejectsLowerVersionEvenWhenItAppearsAfterCurrentVersionInMetadataOrder() {
        VersionRecommendation result = service.recommend("g", "a", "1.0.10", entries(
                "1.0.10", "1.0.9", "1.0.11"), UpdateLevel.PATCH);

        assertEquals("1.0.11", result.recommendedVersion());
        assertEquals(List.of("1.0.11"), result.eligibleVersions());
        assertEquals(List.of("1.0.10", "1.0.9"),
                rejection(result, "NOT_NEWER_THAN_CURRENT").versions());
    }

    @Test
    void usesMetadataOrderWhenOnlyQualifiersDiffer() {
        VersionRecommendation result = service.recommend("g", "a", "1.5.7-9", entries(
                "1.5.7-9", "1.5.7-29"), UpdateLevel.PATCH);

        assertEquals("1.5.7-29", result.recommendedVersion());
        assertEquals(List.of("1.5.7-29"), result.eligibleVersions());
    }

    @Test
    void ignoresQualifierDuringNumericComparisonAndUsesMetadataOrder() {
        VersionRecommendation result = service.recommend("g", "a", "1.5.7-9", entries(
                "1.5.7-8", "1.5.7-9"), UpdateLevel.PATCH);

        assertEquals("1.5.7-8", result.recommendedVersion());
        assertEquals(List.of("1.5.7-8"), result.eligibleVersions());
    }

    @Test
    void treatsMissingPatchAndAdditionalNumericPartAsCompatible() {
        VersionRecommendation result = service.recommend("g", "a", "1.2", entries(
                "1.2", "1.2.3.1", "1.3.0"), UpdateLevel.PATCH);

        assertEquals("1.2.3.1", result.recommendedVersion());
        assertEquals(List.of("1.2.3.1"), result.eligibleVersions());
    }

    @Test
    void appliesPatternAfterStandardUpdateLevelValidation() {
        UpdateLevelPatternRules rules = UpdateLevelPatternRules.parse(List.of(
                "g:a:.*-springboot-(\\d+)\\..*"));

        VersionRecommendation result = service.recommend("g", "a", "26.11.326-springboot-4.1.2",
                entries("26.12.100-springboot-4.2.0", "26.12.200-springboot-5.0.0",
                        "27.0.0-springboot-4.3.0"), UpdateLevel.MINOR, rules);

        assertEquals("26.12.100-springboot-4.2.0", result.recommendedVersion());
        assertEquals(List.of("26.12.100-springboot-4.2.0"), result.eligibleVersions());
        assertEquals(List.of("26.12.200-springboot-5.0.0"),
                rejection(result, "VERSION_PATTERN_MISMATCH").versions());
        assertEquals(List.of("27.0.0-springboot-4.3.0"),
                rejection(result, "MAJOR_CHANGE_NOT_ALLOWED").versions());
    }

    @Test
    void cveRecommendationRequiresBothCommonAndCveSpecificPatterns() {
        UpdateLevelPatternRules common = UpdateLevelPatternRules.parse(List.of(
                "g:a:.*-line-(\\d+)-.*"));
        UpdateLevelPatternRules cve = UpdateLevelPatternRules.parse(List.of(
                "g:a:.*-java-(\\d+).*"));

        VersionRecommendation result = service.recommend("g", "a", "1.2.3-line-17-java-8",
                entries("1.3.0-line-17-java-8", "1.3.1-line-11-java-8", "1.3.2-line-17-java-11"),
                UpdateLevel.MINOR, cve, common, pl.sca.fix.core.plan.RejectPatternRules.empty());

        assertEquals("1.3.0-line-17-java-8", result.recommendedVersion());
        assertEquals(List.of("1.3.0-line-17-java-8"), result.eligibleVersions());
        assertEquals(List.of("1.3.1-line-11-java-8", "1.3.2-line-17-java-11"),
                rejection(result, "VERSION_PATTERN_MISMATCH").versions());
    }

    private static VersionRejection rejection(VersionRecommendation result, String code) {
        return result.rejections().stream().filter(item -> item.reasonCode().equals(code)).findFirst().orElseThrow();
    }

    private static List<VersionCacheDocument.VersionEntry> entries(String... versions) {
        return java.util.Arrays.stream(versions)
                .map(version -> new VersionCacheDocument.VersionEntry(version, List.of("test"), "RELEASE"))
                .toList();
    }
}
