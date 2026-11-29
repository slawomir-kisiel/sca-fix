package pl.sca.fix.maven;

public final class MavenPluginConfigurationValidator {
    public MavenPluginMode validateMode(String value) {
        return MavenPluginMode.parse(value);
    }
}
