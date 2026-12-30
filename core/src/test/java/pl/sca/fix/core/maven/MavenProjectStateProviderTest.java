package pl.sca.fix.core.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.ProcessResult;
import pl.sca.fix.core.port.PortTestDoubles;
import pl.sca.fix.core.plan.PomSourceModelReader;

class MavenProjectStateProviderTest {
    @TempDir
    Path repository;

    @Test
    void cachesSourcePomModelUntilThePomChanges() throws Exception {
        Path pom = createPom("app", "1.0.0", null);
        MavenProjectStateProvider provider = provider(new FakeMaven());

        PomSourceModelReader.Model first = provider.sourceModel(pom);
        PomSourceModelReader.Model second = provider.sourceModel(pom);

        assertSame(first, second);
        Files.writeString(pom, pom("test", "app", "1.1.0", null));

        PomSourceModelReader.Model changed = provider.sourceModel(pom);
        assertNotSame(first, changed);
    }

    @Test
    void reusesDependencyTreeWhenFingerprintIsUnchanged() throws Exception {
        Path pom = createPom("app", "1.0.0", null);
        FakeMaven maven = new FakeMaven();
        MavenProjectStateProvider provider = provider(maven);
        ProjectStateRequest request = request("app", pom);

        provider.get(request);
        provider.get(request);

        assertEquals(1, maven.dependencyTreeCalls.get());
        assertEquals(1, maven.effectivePomCalls.get());
    }

    @Test
    void deduplicatesRepeatedBatchReadsOfTheSamePom() throws Exception {
        Path pom = createPom("app", "1.0.0", null);
        FakeMaven maven = new FakeMaven();
        MavenProjectStateProvider provider = provider(maven);
        ProjectStateRequest request = request("app", pom);

        provider.getAll(List.of(request, request));

        assertEquals(1, maven.effectivePomCalls.get());
        assertEquals(1, maven.dependencyTreeCalls.get());
    }

    @Test
    void invalidatesConsumerTreeLazilyAfterParentChanges() throws Exception {
        Path parent = createPom("parent", "1.0.0", null);
        Path child = createPom("child", "1.0.0", """
                <parent><groupId>test</groupId><artifactId>parent</artifactId><version>1.0.0</version>
                <relativePath>../parent/pom.xml</relativePath></parent>
                """);
        FakeMaven maven = new FakeMaven();
        MavenProjectStateProvider provider = provider(maven);
        ProjectStateRequest parentRequest = request("parent", parent);
        ProjectStateRequest childRequest = request("child", child);

        List<ProjectState> states = provider.getAll(List.of(parentRequest, childRequest));
        provider.registerProjectRelations(states);
        assertEquals(2, maven.dependencyTreeCalls.get());

        Files.writeString(parent, pom("test", "parent", "1.1.0", null));
        provider.invalidate(parent);
        provider.get(childRequest);

        assertEquals(3, maven.dependencyTreeCalls.get());
        assertEquals(3, maven.effectivePomCalls.get());
    }

    @Test
    void invalidatesConsumersOfOrdinaryDependenciesAndImportedBoms() throws Exception {
        Path consumer = createPom("consumer", "1.0.0", null);
        Path library = createPom("library", "1.0.0", null);
        Path bom = createPom("bom", "1.0.0", null);
        FakeMaven maven = new FakeMaven();
        MavenProjectStateProvider provider = provider(maven);
        List<ProjectStateRequest> requests = List.of(request("consumer", consumer), request("library", library),
                request("bom", bom));

        provider.registerProjectRelations(provider.getAll(requests));
        assertEquals(3, maven.dependencyTreeCalls.get());

        Files.writeString(library, pom("test", "library", "1.1.0", null));
        provider.invalidate(library);
        // Invalidation is deliberately lazy: it marks the consumer stale but
        // must not start Maven before a consumer is read.
        assertEquals(3, maven.dependencyTreeCalls.get());
        provider.get(requests.get(0));
        assertEquals(4, maven.dependencyTreeCalls.get());

        Files.writeString(bom, pom("test", "bom", "1.1.0", null));
        provider.invalidate(bom);
        provider.get(requests.get(0));
        assertEquals(5, maven.dependencyTreeCalls.get());
    }

    private MavenProjectStateProvider provider(FakeMaven maven) {
        FileSystemPort files = new PortTestDoubles.TempFileSystem();
        return new MavenProjectStateProvider(new EffectivePomProvider(files, maven), files, maven);
    }

    private ProjectStateRequest request(String id, Path pom) {
        return new ProjectStateRequest(id, repository, pom, repository.resolve("target/scafix/poms"));
    }

    private Path createPom(String artifactId, String version, String parent) throws Exception {
        Path directory = repository.resolve(artifactId);
        Files.createDirectories(directory);
        Path pom = directory.resolve("pom.xml");
        String content = pom("test", artifactId, version, parent);
        if ("consumer".equals(artifactId)) {
            content = content.replace("</project>", """
                    <dependencyManagement><dependencies><dependency>
                      <groupId>test</groupId><artifactId>bom</artifactId><version>1.0.0</version>
                      <type>pom</type><scope>import</scope>
                    </dependency></dependencies></dependencyManagement>
                    </project>""");
        }
        Files.writeString(pom, content);
        return pom;
    }

    private static String pom(String groupId, String artifactId, String version, String parent) {
        return """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  %s
                  <groupId>%s</groupId><artifactId>%s</artifactId><version>%s</version>
                </project>
                """.formatted(parent == null ? "" : parent, groupId, artifactId, version);
    }

    private static final class FakeMaven implements MavenPort {
        private final AtomicInteger effectivePomCalls = new AtomicInteger();
        private final AtomicInteger dependencyTreeCalls = new AtomicInteger();

        @Override
        public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
            effectivePomCalls.incrementAndGet();
            String artifactId = request.pomFile().getParent().getFileName().toString();
            String parent = "parent".equals(artifactId) ? "" : """
                    <parent><groupId>test</groupId><artifactId>parent</artifactId><version>1.0.0</version></parent>
                    """;
            String xml = pom("test", artifactId, "1.0.0", parent)
                    .replace("</project>", effectiveDependencies(artifactId) + "</project>");
            write(request.outputFile(), xml);
            return success(request.outputFile());
        }

        private static String effectiveDependencies(String artifactId) {
            if (!"consumer".equals(artifactId)) return "";
            return """
                    <dependencies><dependency><groupId>test</groupId><artifactId>library</artifactId>
                    <version>1.0.0</version></dependency></dependencies>
                    <dependencyManagement><dependencies><dependency><groupId>test</groupId><artifactId>bom</artifactId>
                    <version>1.0.0</version><type>pom</type><scope>import</scope></dependency></dependencies>
                    </dependencyManagement>
                    """;
        }

        @Override
        public MavenExecutionResult generateDependencyTree(MavenDependencyTreeRequest request) {
            dependencyTreeCalls.incrementAndGet();
            write(request.outputFile(), """
                    {"project":{"groupId":"test","artifactId":"app","version":"1.0.0"},"dependencies":[]}
                    """);
            return success(request.outputFile());
        }

        private static void write(Path path, String content) {
            try {
                Files.createDirectories(path.toAbsolutePath().getParent());
                Files.writeString(path, content);
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }

        private static MavenExecutionResult success(Path output) {
            return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false), output);
        }
    }
}
