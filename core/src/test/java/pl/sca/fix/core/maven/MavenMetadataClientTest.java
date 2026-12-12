package pl.sca.fix.core.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.port.VersionLookupRequest;

class MavenMetadataClientTest {
    private HttpServer server;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/com/example/library/maven-metadata.xml", exchange -> {
            String xml = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <metadata>
                      <groupId>com.example</groupId>
                      <artifactId>library</artifactId>
                      <version>3.3.0</version>
                      <versioning>
                        <latest>3.3.0</latest>
                        <release>3.3.0</release>
                        <versions>
                          <version>3.0.0-rc1</version>
                          <version>3.0.0</version>
                          <version>3.0.1</version>
                          <version>3.3.0</version>
                        </versions>
                      </versioning>
                    </metadata>
                    """;
            byte[] body = xml.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void readsOnlyVersionsFromVersioningVersions() {
        VersionLookupRequest request = new VersionLookupRequest(
                "com.example", "library", "http://localhost:" + server.getAddress().getPort(),
                Duration.ofSeconds(2));

        assertEquals(List.of("3.0.0-rc1", "3.0.0", "3.0.1", "3.3.0"),
                new MavenMetadataClient().findVersions(request).versions());
    }
}
