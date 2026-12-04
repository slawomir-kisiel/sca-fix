package pl.sca.fix.cli;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** Resolves the CLI version from the Maven metadata packaged in the executable jar. */
final class CliVersion {
    private static final String POM_PROPERTIES =
            "/META-INF/maven/pl.sca/sca-fix-cli/pom.properties";
    private static final String UNKNOWN = "unknown";

    private CliVersion() { }

    static String displayName() {
        return "sca-fix-cli " + value();
    }

    static String value() {
        try (InputStream input = CliVersion.class.getResourceAsStream(POM_PROPERTIES)) {
            if (input != null) {
                Properties properties = new Properties();
                properties.load(input);
                String version = properties.getProperty("version");
                if (version != null && !version.isBlank()) return version.trim();
            }
        } catch (IOException ignored) {
            // Fall back to the package metadata below.
        }
        String version = CliVersion.class.getPackage().getImplementationVersion();
        return version == null || version.isBlank() ? UNKNOWN : version;
    }
}
