package pl.sca.fix.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import pl.sca.fix.cli.CliConfigurationPreview;

class HelpMojoTest {
    @Test
    void helpGoalPrintsTheSameTextAsCliHelpWithoutNeedingCliArguments() throws Exception {
        String goalHelp = capture(() -> new HelpMojo().execute());
        String cliHelp = capture(() -> CliConfigurationPreview.main(new String[]{"--help"}));
        assertEquals(cliHelp, goalHelp);
        assertTrue(goalHelp.contains("sca-fix-cli"));
    }

    private static String capture(ThrowingRunnable action) throws Exception {
        PrintStream original = System.out;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            action.run();
        } finally {
            System.setOut(original);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    @FunctionalInterface private interface ThrowingRunnable { void run() throws Exception; }
}
