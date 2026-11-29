package pl.sca.fix.maven;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MavenPluginDescriptorTest {
    @Test
    void registersAnalysisApplicationAndHelpGoals() throws Exception {
        try (InputStream descriptor = getClass().getResourceAsStream("/META-INF/maven/plugin.xml")) {
            assertTrue(descriptor != null, "Maven plugin descriptor should be generated");
            String xml = new String(descriptor.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(xml.contains("<goal>scan</goal>"));
            assertTrue(xml.contains("<goal>upgrade</goal>"));
            assertTrue(xml.contains("<goal>override-review</goal>"));
            assertTrue(xml.contains("<goal>apply</goal>"));
            assertTrue(xml.contains("<goal>help</goal>"));
        }
    }
}
