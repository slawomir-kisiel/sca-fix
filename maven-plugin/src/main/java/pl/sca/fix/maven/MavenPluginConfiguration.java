package pl.sca.fix.maven;

import java.util.Objects;
import pl.sca.fix.cli.CliConfiguration;

/** Validated CLI configuration and Maven result policy for one goal invocation. */
public record MavenPluginConfiguration(CliConfiguration cli, MavenPluginMode mode) {
    public MavenPluginConfiguration {
        Objects.requireNonNull(cli, "cli configuration must not be null");
        Objects.requireNonNull(mode, "mode must not be null");
    }
}
