package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class CliBannerTest {
    @Test
    void rendersConfiguredBannerAndBuildMetadataAtTheBottom() throws IOException {
        String art;
        try (var input = CliBanner.class.getResourceAsStream("/banner.txt")) {
            art = new String(input.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
        }
        String banner = CliBanner.render();

        assertTrue(art.chars().allMatch(character -> character < 128));
        assertEquals(art + "\nVersion: " + CliVersion.value()
                + "\nDate: " + CliVersion.buildDate(), banner);
    }
}
