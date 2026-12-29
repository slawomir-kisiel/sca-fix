package pl.sca.fix.cli;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Renders the startup banner shown by the standalone CLI. */
final class CliBanner {
    private static final String ART = loadArt();

    private CliBanner() { }

    static String render() {
        return ART + "\nVersion: " + CliVersion.value() + "\n"
                + "Date: " + CliVersion.buildDate();
    }

    private static String loadArt() {
        try (InputStream input = CliBanner.class.getResourceAsStream("/banner.txt")) {
            if (input == null) throw new IllegalStateException("Missing CLI banner resource: /banner.txt");
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to read CLI banner resource", exception);
        }
    }
}
