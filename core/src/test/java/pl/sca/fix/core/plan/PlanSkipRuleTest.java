package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlanSkipRuleTest {
    @Test
    void matchesGroupArtifactAndVersionPrefix() {
        PlanItem item = new PlanItem("item", new PlanProject("g", "app", "1", "pom.xml"),
                new PlanArtifact("org.example", "library"), "3.12.4", "3.13.0", "PROPERTY",
                null, "hash", "commit", "PLANNED", List.of(), List.of());

        assertTrue(PlanSkipRule.parse("org.example").matches(item));
        assertTrue(PlanSkipRule.parse("org.example:library").matches(item));
        assertTrue(PlanSkipRule.parse("org.example:library:3.*").matches(item));
        assertFalse(PlanSkipRule.parse("org.example:library:3").matches(item));
        assertFalse(PlanSkipRule.parse("org.example:library:4.*").matches(item));
        assertFalse(PlanSkipRule.parse("org.other").matches(item));
    }

    @Test
    void matchesWildcardsInGroupArtifactAndVersion() {
        PlanItem item = new PlanItem("item", new PlanProject("g", "app", "1", "pom.xml"),
                new PlanArtifact("org.springframework.boot", "spring-boot-api"), "3.2.1-beta", "3.3.0",
                "PROPERTY", null, "hash", "commit", "PLANNED", List.of(), List.of());

        assertTrue(PlanSkipRule.parse("org.springframework.*:*").matches(item));
        assertTrue(PlanSkipRule.parse("org.springframework.boot:spring-*-api").matches(item));
        assertTrue(PlanSkipRule.parse("org.springframework.boot:spring-boot-api:*beta*").matches(item));
        assertFalse(PlanSkipRule.parse("org.springframework.cloud:*").matches(item));
        assertFalse(PlanSkipRule.parse("org.springframework.boot:spring-boot-api:*rc*").matches(item));
    }

    @Test
    void treatsNonWildcardCharactersLiterally() {
        PlanItem item = new PlanItem("item", new PlanProject("g", "app", "1", "pom.xml"),
                new PlanArtifact("org.example", "library."), "1.2.3", "1.3.0", "PROPERTY",
                null, "hash", "commit", "PLANNED", List.of(), List.of());

        assertTrue(PlanSkipRule.parse("org.example:library.").matches(item));
        assertFalse(PlanSkipRule.parse("org.example:library+").matches(item));
    }

    @Test
    void matchesVulnerableArtifactWhenPlanChangesAnotherArtifact() {
        PlanItem item = new PlanItem("item", new PlanProject("g", "app", "1", "pom.xml"),
                new PlanArtifact("org.docx4j", "docx4j-core"), "8.3.14", "8.3.16", "PROPERTY",
                null, "hash", "commit", "PLANNED", List.of(), List.of(), Map.of(), null,
                new PlanArtifact("org.apache.xmlgraphics", "batik-bridge"));

        assertTrue(PlanSkipRule.parse("org.apache.xmlgraphics:batik-bridge").matches(item));
        assertFalse(PlanSkipRule.parse("org.docx4j:docx4j-core").matches(item));
    }

    @Test
    void wildcardMatchesEmptyFragmentAndParseAllDeduplicates() {
        PlanItem item = new PlanItem("item", new PlanProject("g", "app", "1", "pom.xml"),
                new PlanArtifact("org.example", "library"), "1.2.3", "1.3.0", "PROPERTY",
                null, "hash", "commit", "PLANNED", List.of(), List.of());

        assertTrue(PlanSkipRule.parse("org.*:lib*ry").matches(item));
        assertEquals(1, PlanSkipRule.parseAll(List.of("org.example:*", "org.example:*")).size());
    }

    @Test
    void rejectsMalformedDescriptor() {
        assertThrows(IllegalArgumentException.class, () -> PlanSkipRule.parse("org.example:library:3.12:extra"));
        assertThrows(IllegalArgumentException.class, () -> PlanSkipRule.parse(":library"));
    }
}
