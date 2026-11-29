package pl.sca.fix.cli.ta;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Strict whole-document matcher with explicit regular-expression leaf values. */
final class ExpectedPlanMatcher {
    private ExpectedPlanMatcher() { }

    static List<String> differences(JsonNode expected, JsonNode actual) {
        List<String> differences = new ArrayList<>();
        match(expected, actual, "$", differences);
        return List.copyOf(differences);
    }

    private static void match(JsonNode expected, JsonNode actual, String path, List<String> differences) {
        if (expected.isObject() && expected.size() == 1 && expected.has("matches")) {
            String expression = expected.get("matches").asText();
            try {
                if (!actual.isValueNode() || !Pattern.matches(expression, actual.asText()))
                    differences.add(path + " expected /" + expression + "/ but was " + actual);
            } catch (PatternSyntaxException exception) {
                differences.add(path + " contains invalid expected regex /" + expression + "/: " + exception.getMessage());
            }
            return;
        }
        if (expected.isObject()) {
            if (!actual.isObject()) { differences.add(path + " expected object but was " + actual); return; }
            expected.fieldNames().forEachRemaining(key -> {
                if (!actual.has(key)) differences.add(path + "." + key + " is missing");
                else match(expected.get(key), actual.get(key), path + "." + key, differences);
            });
            actual.fieldNames().forEachRemaining(key -> {
                if (!expected.has(key)) differences.add(path + "." + key + " was unexpected: " + actual.get(key));
            });
            return;
        }
        if (expected.isArray()) {
            if (!actual.isArray() || expected.size() != actual.size()) {
                differences.add(path + " expected array size " + expected.size() + " but was "
                        + (actual.isArray() ? actual.size() : actual));
                return;
            }
            for (int index = 0; index < expected.size(); index++)
                match(expected.get(index), actual.get(index), path + "[" + index + "]", differences);
            return;
        }
        if (!expected.equals(actual)) differences.add(path + " expected " + expected + " but was " + actual);
    }
}
