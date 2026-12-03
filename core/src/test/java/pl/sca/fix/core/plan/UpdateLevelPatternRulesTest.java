package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class UpdateLevelPatternRulesTest {
    @Test
    void comparesFullVersionsAndRequiresEqualCapturedGroups() {
        UpdateLevelPatternRules rules = UpdateLevelPatternRules.parse(List.of(
                "pl.example:parent:.*-springboot-(\\d+)\\..*"));
        UpdateLevelPatternRules.Match match = rules.matchingRule("pl.example", "parent");

        assertTrue(match.matchesVersions("26.11.326-springboot-4.1.2", "26.12.100-springboot-4.2.0"));
        assertFalse(match.matchesVersions("26.11.326-springboot-4.1.2", "26.12.100-springboot-5.0.0"));
        assertFalse(match.matchesVersions("26.11.326-springboot-4.1.2", "26.12.100-other-4.2.0"));
    }

    @Test
    void selectsMostSpecificRuleAndKeepsDeclarationOrderForTies() {
        UpdateLevelPatternRules rules = UpdateLevelPatternRules.parse(List.of(
                "org.*:*:first-(\\d+)",
                "org.example:*:second-(\\d+)",
                "org.example:library:third-(\\d+)"));

        assertEquals("org.example:library:third-(\\d+)",
                rules.matchingDescriptor("org.example", "library"));
        assertEquals("org.example:*:second-(\\d+)",
                rules.matchingDescriptor("org.example", "other"));
    }

    @Test
    void rejectsMalformedPattern() {
        assertThrows(IllegalArgumentException.class,
                () -> UpdateLevelPatternRules.parse(List.of("org.example:library")));
        assertThrows(IllegalArgumentException.class,
                () -> UpdateLevelPatternRules.parse(List.of("org.example:library:[")));
    }
}
