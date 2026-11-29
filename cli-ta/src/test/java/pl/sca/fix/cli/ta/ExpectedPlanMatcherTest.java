package pl.sca.fix.cli.ta;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExpectedPlanMatcherTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void checksWholeObjectsAndArraysWhileSupportingRegexLeaves() throws Exception {
        var expected = json.readTree("""
                {"items":[{"strategy":"PROPERTY","targetVersion":{"matches":"^2\\\\.\\\\d+$"}}],"warnings":[]}
                """);
        var actual = json.readTree("""
                {"items":[{"strategy":"PROPERTY","targetVersion":"2.4"}],"warnings":[]}
                """);

        assertTrue(ExpectedPlanMatcher.differences(expected, actual).isEmpty());
    }

    @Test
    void reportsAdditionalFieldsAndValues() throws Exception {
        var expected = json.readTree("{\"strategy\":\"PROPERTY\"}");
        var actual = json.readTree("{\"strategy\":\"PROPERTY\",\"unexpected\":true}");

        assertEquals(List.of("$.unexpected was unexpected: true"), ExpectedPlanMatcher.differences(expected, actual));
    }
}
