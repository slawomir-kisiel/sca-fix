package pl.sca.fix.core.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.port.ProcessResult;

class EffectivePomTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void parsesVerboseDependenciesAndBuildsRuntimeIndex() throws Exception {
        Path file = temporaryDirectory.resolve("effective-pom.xml");
        Files.writeString(file, """
                <project>
                  <groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version>
                  <parent><groupId>com.test</groupId><artifactId>parent</artifactId><version>2.0</version></parent>
                  <repositories><repository><id>project-repo</id><url>https://repo.example/maven</url>
                    <releases><enabled>true</enabled></releases><snapshots><enabled>false</enabled></snapshots>
                  </repository></repositories>
                  <dependencies>
                    <dependency>
                      <groupId>org.example</groupId><artifactId>lib</artifactId>
                      <version>1.2</version><!-- com.test:app:1.0, line 12 -->
                      <scope>test</scope><type>jar</type><classifier>tests</classifier>
                    </dependency>
                  </dependencies>
                  <dependencyManagement><dependencies>
                    <dependency>
                      <groupId>org.example</groupId><artifactId>lib</artifactId>
                      <version>1.3</version>
                    </dependency>
                  </dependencies></dependencyManagement>
                </project>
                """);

        FileSystemPort fs = new pl.sca.fix.core.maven.NioFileSystemAdapter();
        EffectivePom model = new EffectivePomParser(fs).parseModel(file,
                new EffectivePom.Metadata("hash", fs.lastModified(file)), java.util.List.of());

        assertEquals("com.test", model.groupId());
        assertEquals("com.test:parent:2.0", model.parent().groupId() + ":"
                + model.parent().artifactId() + ":" + model.parent().version());
        assertEquals(2, model.dependencyIndex().get("org.example:lib").size());
        assertEquals("com.test:app:1.0", model.dependencies().get(0).versionLocation().artifact());
        assertEquals(12, model.dependencies().get(0).versionLocation().line());
        assertEquals("test", model.dependencies().get(0).scope());
        assertEquals("tests", model.dependencies().get(0).classifier());
        assertEquals("dependencyManagement", model.dependencyIndex().get("org.example:lib")
                .get(1).section());
        assertEquals("https://repo.example/maven", model.repositories().get(0).url());
    }

    @Test
    void serializesOptionalAndExclusionsAndPreservesSetSemantics() throws Exception {
        EffectivePom.Dependency dependency = new EffectivePom.Dependency(
                "org.example", "library", "1.0.0", "compile", "jar", "tests",
                new EffectivePom.VersionLocation("com.test:parent:1.0", 12), "library.version",
                true, List.of(new EffectivePom.Exclusion("org.one", "first"),
                        new EffectivePom.Exclusion("org.two", "second")));
        EffectivePom model = new EffectivePom(
                new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                "com.test", "app", "1.0.0", Map.of(), null, List.of(dependency), List.of(), List.of(), List.of());

        EffectivePom restored = new EffectivePomJsonCodec(new NioFileSystemAdapter())
                .read(writeJson(model));
        EffectivePom.Dependency actual = restored.dependencies().get(0);

        assertTrue(actual.optional());
        assertEquals("library.version", actual.versionProperty());
        assertEquals(Set.of("org.one:first", "org.two:second"), actual.exclusions().stream()
                .map(EffectivePom.Exclusion::key).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of("org.one:first", "org.two:second"), List.of(
                new EffectivePom.Exclusion("org.two", "second"),
                new EffectivePom.Exclusion("org.one", "first")).stream()
                .map(EffectivePom.Exclusion::key).collect(java.util.stream.Collectors.toSet()));
    }

    private Path writeJson(EffectivePom model) throws Exception {
        Path path = temporaryDirectory.resolve("effective-pom.json");
        Files.write(path, new EffectivePomJsonCodec(new NioFileSystemAdapter()).writeBytes(model));
        return path;
    }

    @Test
    void parsesPropertiesAndTheirMavenProvenance() throws Exception {
        Path file = temporaryDirectory.resolve("effective-pom-properties.xml");
        Files.writeString(file, """
                <project>
                  <groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version>
                  <properties>
                    <a.version>1.0.0</a.version> <!-- com.test:parent:2.0, line 7 -->
                  </properties>
                </project>
                """);

        EffectivePom model = new EffectivePomParser(new NioFileSystemAdapter()).parseModel(file,
                new EffectivePom.Metadata("hash", java.time.Instant.now()), List.of());

        assertEquals("1.0.0", model.properties().get("a.version").value());
        assertEquals("com.test:parent:2.0", model.properties().get("a.version").location().artifact());
        assertEquals(7, model.properties().get("a.version").location().line());
    }

    @Test
    void readsMavenLocationCommentSeparatedByWhitespace() throws Exception {
        Path file = temporaryDirectory.resolve("verbose-effective-pom.xml");
        Files.writeString(file, """
                <project>
                  <groupId>com.test</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <dependencies>
                    <dependency>
                      <groupId>org.example</groupId>
                      <artifactId>lib</artifactId>
                      <version>2.0</version>  <!-- com.test:parent:1.0, line 42 -->
                    </dependency>
                  </dependencies>
                </project>
                """);

        EffectivePom model = new EffectivePomParser(new NioFileSystemAdapter()).parseModel(file,
                new EffectivePom.Metadata("hash", java.time.Instant.now()), java.util.List.of());

        assertEquals("com.test:parent:1.0", model.dependencies().get(0).versionLocation().artifact());
        assertEquals(42, model.dependencies().get(0).versionLocation().line());
    }

    @Test
    void prefersVersionLocationCommentOverPreviousArtifactComment() throws Exception {
        Path file = temporaryDirectory.resolve("verbose-effective-pom.xml");
        Files.writeString(file, """
                <project>
                  <groupId>com.test</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <dependencies>
                    <dependency>
                      <groupId>org.example</groupId>
                      <artifactId>lib</artifactId>  <!-- com.test:parent:1.0, line 42 -->
                      <version>2.0</version> <!-- com.test:app:1.0, line 43 -->
                    </dependency>
                  </dependencies>
                </project>
                """);

        EffectivePom model = new EffectivePomParser(new NioFileSystemAdapter()).parseModel(file,
                new EffectivePom.Metadata("hash", java.time.Instant.now()), java.util.List.of());

        assertEquals("com.test:app:1.0", model.dependencies().get(0).versionLocation().artifact());
        assertEquals(43, model.dependencies().get(0).versionLocation().line());
    }

    @Test
    void rejectsDoctypeAndExternalEntities() throws Exception {
        Path file = temporaryDirectory.resolve("malicious.xml");
        Files.writeString(file, """
                <!DOCTYPE project [ <!ENTITY secret SYSTEM "file:///etc/passwd"> ]>
                <project><groupId>com.test</groupId><artifactId>app</artifactId>
                <version>&secret;</version></project>
                """);

        assertThrows(EffectivePomParseException.class,
                () -> new EffectivePomParser(new NioFileSystemAdapter()).parse(file));
    }

    @Test
    void usesCacheUntilProjectOrLocalParentChanges() throws Exception {
        Path repository = temporaryDirectory.resolve("repo");
        Path child = repository.resolve("app/pom.xml");
        Path parent = repository.resolve("pom.xml");
        Files.createDirectories(child.getParent());
        Files.writeString(parent, """
                <project><groupId>com.test</groupId><artifactId>parent</artifactId><version>1.0</version></project>
                """);
        Files.writeString(child, """
                <project><groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version>
                  <parent><groupId>com.test</groupId><artifactId>parent</artifactId><version>1.0</version>
                    <relativePath>../pom.xml</relativePath></parent>
                </project>
                """);

        AtomicInteger invocations = new AtomicInteger();
        MavenPort maven = new FakeMaven(invocations);
        EffectivePomCache cache = new EffectivePomCache(new NioFileSystemAdapter(), maven);
        EffectivePomCacheRequest request = new EffectivePomCacheRequest(repository, child,
                temporaryDirectory.resolve("cache"), false);

        EffectivePomCache.Loaded first = cache.load(request);
        EffectivePomCache.Loaded second = cache.load(request);
        assertFalse(first.fromCache());
        assertTrue(second.fromCache());
        assertEquals(1, invocations.get());
        assertEquals(2, second.model().pomChain().size());
        assertTrue(Files.exists(temporaryDirectory.resolve("cache/com.test/app/1.0/effective-pom.json")));

        Files.writeString(parent, "<project><groupId>com.test</groupId><artifactId>parent</artifactId><version>1.0</version><!-- changed --></project>");
        EffectivePomCache.Loaded afterParentChange = cache.load(request);
        assertFalse(afterParentChange.fromCache());
        assertEquals(2, invocations.get());

        Files.writeString(child, "<project><groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version></project>");
        EffectivePomCache.Loaded afterChildChange = cache.load(request);
        assertFalse(afterChildChange.fromCache());
        assertEquals(3, invocations.get());
    }

    @Test
    void reusesCacheWhenCoordinatesAreInheritedFromParent() throws Exception {
        Path repository = temporaryDirectory.resolve("repo");
        Path child = repository.resolve("module/pom.xml");
        Files.createDirectories(child.getParent());
        Files.writeString(repository.resolve("pom.xml"),
                "<project><groupId>com.test</groupId><artifactId>parent</artifactId><version>1.0</version></project>");
        Files.writeString(child, """
                <project><artifactId>module</artifactId>
                  <parent><groupId>com.test</groupId><artifactId>parent</artifactId><version>1.0</version>
                    <relativePath>../pom.xml</relativePath></parent>
                </project>
                """);
        AtomicInteger invocations = new AtomicInteger();
        EffectivePomCache cache = new EffectivePomCache(new NioFileSystemAdapter(), new FakeMaven(invocations));
        EffectivePomCacheRequest request = new EffectivePomCacheRequest(repository, child,
                temporaryDirectory.resolve("cache"), false);

        assertFalse(cache.load(request).fromCache());
        assertTrue(cache.load(request).fromCache());
        assertEquals(1, invocations.get());
    }

    @Test
    void reusesCacheWhenOnlySourceLastModifiedChanges() throws Exception {
        Path repository = temporaryDirectory.resolve("repo");
        Path child = repository.resolve("pom.xml");
        Files.createDirectories(repository);
        Files.writeString(child,
                "<project><groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version></project>");
        AtomicInteger invocations = new AtomicInteger();
        EffectivePomCache cache = new EffectivePomCache(new NioFileSystemAdapter(), new FakeMaven(invocations));
        EffectivePomCacheRequest request = new EffectivePomCacheRequest(repository, child,
                temporaryDirectory.resolve("cache"), false);

        assertFalse(cache.load(request).fromCache());
        Files.setLastModifiedTime(child, FileTime.fromMillis(System.currentTimeMillis() + 10_000));

        assertTrue(cache.load(request).fromCache());
        assertEquals(1, invocations.get());
    }

    @Test
    void treatsExplicitlyEmptyRelativePathAsExternalParent() throws Exception {
        Path repository = temporaryDirectory.resolve("repo");
        Path child = repository.resolve("child/pom.xml");
        Files.createDirectories(child.getParent());
        Files.writeString(repository.resolve("pom.xml"),
                "<project><groupId>com.test</groupId><artifactId>aggregator</artifactId><version>1.0</version></project>");
        Files.writeString(child, """
                <project><groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version>
                  <parent><groupId>external.test</groupId><artifactId>external-parent</artifactId><version>2.0</version>
                    <relativePath/></parent>
                </project>
                """);
        EffectivePomCache cache = new EffectivePomCache(new NioFileSystemAdapter(),
                new FakeMaven(new AtomicInteger()));

        EffectivePom model = cache.load(new EffectivePomCacheRequest(repository, child,
                temporaryDirectory.resolve("cache"), false)).model();

        assertEquals(2, model.pomChain().size());
        assertEquals("external-parent", model.pomChain().get(1).artifactId());
        assertFalse(model.pomChain().get(1).local());
        assertNull(model.pomChain().get(1).pomPath());
    }

    @Test
    void followsParentOfExternalParentWhenPomIsAvailableInLocalMavenRepository() throws Exception {
        Path repository = temporaryDirectory.resolve("repo");
        Path child = repository.resolve("child/pom.xml");
        Path mavenRepository = temporaryDirectory.resolve("m2");
        Path firstParent = mavenRepository.resolve("com/example/starter-parent/1.0/starter-parent-1.0.pom");
        Path secondParent = mavenRepository.resolve("com/example/dependencies-parent/1.0/dependencies-parent-1.0.pom");
        Files.createDirectories(child.getParent());
        Files.writeString(child, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <parent><groupId>com.example</groupId><artifactId>starter-parent</artifactId><version>1.0</version>
                    <relativePath/></parent>
                </project>
                """);
        Files.createDirectories(firstParent.getParent());
        Files.createDirectories(secondParent.getParent());
        Files.writeString(firstParent, """
                <project><groupId>com.example</groupId><artifactId>starter-parent</artifactId><version>1.0</version>
                  <parent><groupId>com.example</groupId><artifactId>dependencies-parent</artifactId><version>1.0</version>
                    <relativePath/></parent>
                </project>
                """);
        Files.writeString(secondParent, """
                <project><groupId>com.example</groupId><artifactId>dependencies-parent</artifactId><version>1.0</version>
                  <dependencyManagement><dependencies><dependency><groupId>org.example</groupId>
                    <artifactId>vulnerable-library</artifactId><version>1.0.0</version></dependency></dependencies></dependencyManagement>
                </project>
                """);
        String oldRepository = System.getProperty("maven.repo.local");
        System.setProperty("maven.repo.local", mavenRepository.toString());
        try {
            EffectivePom model = new EffectivePomCache(new NioFileSystemAdapter(),
                    new FakeMaven(new AtomicInteger())).load(new EffectivePomCacheRequest(repository, child,
                            temporaryDirectory.resolve("cache"), false)).model();

            assertEquals(List.of("app", "starter-parent", "dependencies-parent"),
                    model.pomChain().stream().map(EffectivePom.PomSource::artifactId).toList());
            assertFalse(model.pomChain().get(1).local());
            assertFalse(model.pomChain().get(2).local());
        } finally {
            if (oldRepository == null) System.clearProperty("maven.repo.local");
            else System.setProperty("maven.repo.local", oldRepository);
        }
    }

    private static final class FakeMaven implements MavenPort {
        private final AtomicInteger invocations;

        private FakeMaven(AtomicInteger invocations) {
            this.invocations = invocations;
        }

        @Override
        public MavenExecutionResult generateEffectivePom(MavenEffectivePomRequest request) {
            invocations.incrementAndGet();
            try {
                Files.createDirectories(request.outputFile().toAbsolutePath().getParent());
                Files.writeString(request.outputFile(), """
                        <project>
                          <groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version>
                          <dependencies><dependency><groupId>org.example</groupId><artifactId>lib</artifactId>
                            <version>1.2</version><!-- com.test:app:1.0, line 5 --></dependency></dependencies>
                        </project>
                        """);
                return new MavenExecutionResult(new ProcessResult(0, "", "", Duration.ZERO, false), request.outputFile());
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }

        @Override
        public MavenExecutionResult generateDependencyTree(pl.sca.fix.core.port.MavenDependencyTreeRequest request) {
            throw new UnsupportedOperationException();
        }
    }
}
