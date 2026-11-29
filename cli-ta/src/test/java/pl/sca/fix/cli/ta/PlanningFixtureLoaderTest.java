package pl.sca.fix.cli.ta;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanningFixtureLoaderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void discoversNestedCasesByCodeAndVariant() throws Exception {
        createCase("strategies/DEP1/basic");
        createCase("strategies/DEP1/inherited");
        createCase("strategies/MGT1");

        assertEquals(2, PlanningFixtureLoader.discover(temporaryDirectory, "DEP1").size());
        assertEquals("strategies/DEP1/inherited",
                PlanningFixtureLoader.discover(temporaryDirectory, "strategies/DEP1/inherited")
                        .getFirst().relativePath());
    }

    @Test
    void rejectsPathsEscapingCaseDirectory() throws Exception {
        Path directory = temporaryDirectory.resolve("DEP1");
        createCase("DEP1");
        Files.writeString(directory.resolve("case.json"), """
                {"name":"DEP1","configuration":"config.json","expectedPlan":"../../outside.json"}
                """);

        assertThrows(IOException.class, () -> PlanningFixtureLoader.discover(temporaryDirectory, null));
    }

    private void createCase(String relative) throws IOException {
        Path directory = temporaryDirectory.resolve(relative);
        Files.createDirectories(directory.resolve("repository"));
        Files.writeString(directory.resolve("case.json"), """
                {"name":"test","configuration":"config.json","expectedPlan":"expected-plan.json"}
                """);
        Files.writeString(directory.resolve("config.json"), "{}");
        Files.writeString(directory.resolve("expected-plan.json"), "{}");
        Files.writeString(directory.resolve("report.json"), "{}");
        Files.writeString(directory.resolve("repository/pom.xml"), "<project/>");
    }
}
