package pl.sca.fix.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class MavenPluginConfigurationValidatorTest {
    private final MavenPluginConfigurationValidator validator = new MavenPluginConfigurationValidator();

    @Test
    void defaultsToNormalMode() {
        assertEquals(MavenPluginMode.NORMAL, validator.validateMode("normal"));
    }

    @Test
    void acceptsEachModeCaseInsensitively() {
        assertEquals(MavenPluginMode.NORMAL, validator.validateMode("NORMAL"));
        assertEquals(MavenPluginMode.QUIET, validator.validateMode("quiet"));
        assertEquals(MavenPluginMode.UP_TO_DATE, validator.validateMode("up-to-date"));
    }

    @Test
    void rejectsEmptyAndUnknownModes() {
        assertThrows(IllegalArgumentException.class, () -> validator.validateMode(null));
        assertThrows(IllegalArgumentException.class, () -> validator.validateMode(""));
        assertThrows(IllegalArgumentException.class, () -> validator.validateMode("silent"));
    }
}
