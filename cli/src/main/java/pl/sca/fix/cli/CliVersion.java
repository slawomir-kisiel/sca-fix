package pl.sca.fix.cli;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Properties;
import java.util.Optional;

/** Resolves the CLI version from the Maven metadata packaged in the executable jar. */
final class CliVersion {
    private static final String POM_PROPERTIES =
            "/META-INF/maven/pl.sca/sca-fix-core/pom.properties";
    private static final String UNKNOWN = "unknown";
    private static final DateTimeFormatter BUILD_DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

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

    static String buildDate() {
        return resourceLastModified()
                .map(instant -> BUILD_DATE_FORMAT.format(instant))
                .orElse(UNKNOWN);
    }

    private static Optional<Instant> resourceLastModified() {
        URL resource = CliVersion.class.getResource(POM_PROPERTIES);
        if (resource == null) return Optional.empty();
        try {
            if ("file".equalsIgnoreCase(resource.getProtocol())) {
                URI uri = resource.toURI();
                return Optional.of(Files.getLastModifiedTime(Path.of(uri)).toInstant());
            }
            if (resource.openConnection() instanceof JarURLConnection connection) {
                long time = connection.getJarEntry().getTime();
                return time > 0 ? Optional.of(Instant.ofEpochMilli(time)) : Optional.empty();
            }
            long time = resource.openConnection().getLastModified();
            return time > 0 ? Optional.of(Instant.ofEpochMilli(time)) : Optional.empty();
        } catch (IOException | URISyntaxException ignored) {
            return Optional.empty();
        }
    }
}
