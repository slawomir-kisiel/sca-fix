package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.report.UpdateLevel;

class CustomUpdateLevelRulesTest {
    @Test
    void selectsMostSpecificMatchingRuleAndKeepsDeclarationOrderForTies() {
        CustomUpdateLevelRules rules = CustomUpdateLevelRules.parse(List.of(
                "org.springframework.boot:*:PATCH",
                "org.springframework.boot:spring-boot-starter-parent:MAJOR",
                "org.*:*:MINOR"));

        assertEquals(UpdateLevel.MAJOR,
                rules.resolve("org.springframework.boot", "spring-boot-starter-parent", UpdateLevel.PATCH));
        assertEquals(UpdateLevel.PATCH,
                rules.resolve("org.springframework.boot", "spring-boot-dependencies", UpdateLevel.MAJOR));
        assertEquals(UpdateLevel.MINOR,
                rules.resolve("org.apache", "commons-lang", UpdateLevel.MAJOR));
    }

    @Test
    void supportsSubstringWildcardsAndFallback() {
        CustomUpdateLevelRules rules = CustomUpdateLevelRules.parse(List.of("org.asm.*:*:MAJOR"));

        assertEquals(UpdateLevel.MAJOR, rules.resolve("org.asm.extra", "asm", UpdateLevel.PATCH));
        assertEquals(UpdateLevel.PATCH, rules.resolve("org.apache", "asm", UpdateLevel.PATCH));
    }

    @Test
    void usesFallbackOnlyWhenThePrimaryRulesDoNotMatch() {
        CustomUpdateLevelRules regular = CustomUpdateLevelRules.parse(List.of("org.apache:*:PATCH"));
        CustomUpdateLevelRules cve = CustomUpdateLevelRules.parse(List.of("org.apache:commons-lang:MAJOR"))
                .withFallback(regular);

        assertEquals(UpdateLevel.MAJOR, cve.resolve("org.apache", "commons-lang", UpdateLevel.MINOR));
        assertEquals(UpdateLevel.PATCH, cve.resolve("org.apache", "commons-io", UpdateLevel.MINOR));
        assertEquals(UpdateLevel.MINOR, cve.resolve("org.example", "library", UpdateLevel.MINOR));
    }

    @Test
    void rejectsMalformedRules() {
        assertThrows(IllegalArgumentException.class,
                () -> CustomUpdateLevelRules.parse(List.of("org.example:library")));
        assertThrows(IllegalArgumentException.class,
                () -> CustomUpdateLevelRules.parse(List.of("org.example:library:INVALID")));
    }
}
