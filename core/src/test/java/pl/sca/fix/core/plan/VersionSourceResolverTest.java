package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.VulnerableLibrary;

class VersionSourceResolverTest {
    @TempDir
    Path repository;

    private final NioFileSystemAdapter files = new NioFileSystemAdapter();
    private final VersionSourceResolver resolver = new VersionSourceResolver(files);

    @Test
    void selectsOneSourceDeclarationByVersionLocationLine() {
        PomSourceModelReader.DependencyDefinition definition = definition("org.example", "library", 12);

        VersionSourceResolver.DeclarationResolution result = VersionSourceResolver.selectDefinition(
                List.of(definition), 12);

        assertEquals(VersionSourceResolver.DeclarationStatus.MATCHED, result.status());
        assertEquals(definition, result.definition());
    }

    @Test
    void reportsMissingSourceDeclarationWhenLocationDoesNotMatch() {
        VersionSourceResolver.DeclarationResolution result = VersionSourceResolver.selectDefinition(
                List.of(), 20);

        assertEquals(VersionSourceResolver.DeclarationStatus.NOT_FOUND, result.status());
        assertNull(result.definition());
    }

    @Test
    void reportsAmbiguousSourceDeclarationInsteadOfSelectingFirst() {
        VersionSourceResolver.DeclarationResolution result = VersionSourceResolver.selectDefinition(List.of(
                definition("org.example", "library", 12),
                definition("org.example", "library", 20)), null);

        assertEquals(VersionSourceResolver.DeclarationStatus.AMBIGUOUS, result.status());
        assertNull(result.definition());
    }

    @Test
    void resolvesLiteralDirectDependencyToItsSourcePom() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project>
                  <groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <dependencies>
                    <dependency>
                      <groupId>org.example</groupId><artifactId>library</artifactId>
                      <version>1.2.0</version>
                    </dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = project("app", pom, effective("com.example", "app", null,
                List.of(dependency("org.example", "library", "1.2.0", "com.example:app:1.0", 6)), List.of(),
                List.of(source("com.example", "app", "1.0", "pom.xml", true))));

        VersionSource source = resolver.resolve(library("org.example", "library", "1.2.0"), project,
                List.of(project), repository);

        assertEquals(VersionSource.Status.RESOLVED, source.status());
        assertEquals(VersionSource.SourceSection.DEPENDENCIES, source.section());
        assertEquals("1.2.0", source.versionExpression());
        assertEquals("pom.xml", source.sourcePomRelativePath());
        assertTrue(source.editable());
    }

    @Test
    void resolvesSimplePropertyAndItsDefinition() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project>
                  <groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <properties><library.version>1.2.0</library.version></properties>
                  <dependencies>
                    <dependency>
                      <groupId>org.example</groupId><artifactId>library</artifactId>
                      <version>${library.version}</version>
                    </dependency>
                  </dependencies>
                </project>
                """);
        PlanningProject project = project("app", pom, effectiveWithProperties("com.example", "app", null,
                List.of(new EffectivePom.Dependency("org.example", "library", "1.2.0", null, null, null,
                        new EffectivePom.VersionLocation("com.example:app:1.0", 7), "library.version")), List.of(),
                List.of(source("com.example", "app", "1.0", "pom.xml", true)),
                Map.of("library.version", property("library.version", "1.2.0", "com.example:app:1.0", 3))));

        VersionSource source = resolver.resolve(library("org.example", "library", "1.2.0"), project,
                List.of(project), repository);

        assertEquals("library.version", source.propertyName());
        assertEquals("1.2.0", source.propertyValue());
        assertEquals(pom, source.propertyPomPath());
        assertTrue(source.editable());
    }

    @Test
    void mapsDependencyManagementSourceAndPropertyToLocalParent() throws Exception {
        Path parentPom = repository.resolve("parent/pom.xml");
        Path appPom = repository.resolve("app/pom.xml");
        Files.createDirectories(parentPom.getParent());
        Files.createDirectories(appPom.getParent());
        Files.writeString(parentPom, """
                <project>
                  <groupId>com.example</groupId><artifactId>platform</artifactId><version>1.0</version>
                  <properties><library.version>1.2.0</library.version></properties>
                  <dependencyManagement><dependencies>
                    <dependency>
                      <groupId>org.example</groupId><artifactId>library</artifactId>
                      <version>${library.version}</version>
                    </dependency>
                  </dependencies></dependencyManagement>
                </project>
                """);
        Files.writeString(appPom, """
                <project>
                  <parent><groupId>com.example</groupId><artifactId>platform</artifactId><version>1.0</version>
                    <relativePath>../parent/pom.xml</relativePath></parent>
                  <artifactId>app</artifactId><version>1.0</version>
                </project>
                """);
        PlanningProject parent = project("platform", parentPom, effectiveWithProperties("com.example", "platform", null,
                List.of(), List.of(dependency("org.example", "library", "1.2.0", "com.example:platform:1.0", 7)),
                List.of(source("com.example", "platform", "1.0", "parent/pom.xml", true)),
                Map.of("library.version", property("library.version", "1.2.0", "com.example:platform:1.0", 4))));
        PlanningProject app = project("app", appPom, effectiveWithProperties("com.example", "app",
                new EffectivePom.Dependency("com.example", "platform", "1.0", null, null, null, null),
                List.of(), List.of(dependency("org.example", "library", "1.2.0", "com.example:platform:1.0", 7)),
                List.of(source("com.example", "app", "1.0", "app/pom.xml", true),
                        source("com.example", "platform", "1.0", "parent/pom.xml", true)),
                Map.of("library.version", property("library.version", "1.2.0", "com.example:platform:1.0", 4))));

        VersionSource source = resolver.resolve(library("org.example", "library", "1.2.0"), app,
                List.of(app, parent), repository);

        assertEquals(VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, source.section());
        assertEquals("platform", source.sourceProjectId());
        assertEquals("parent/pom.xml", source.sourcePomRelativePath());
        assertEquals("library.version", source.propertyName());
        assertEquals(parentPom, source.propertyPomPath());
        assertTrue(source.editable());
    }

    @Test
    void mapsDirectDependencyWithoutVersionToInheritedManagementProperty() throws Exception {
        Path parentPom = repository.resolve("parent/pom.xml");
        Path appPom = repository.resolve("app/pom.xml");
        Files.createDirectories(parentPom.getParent());
        Files.createDirectories(appPom.getParent());
        Files.writeString(parentPom, """
                <project>
                  <groupId>com.example</groupId><artifactId>platform</artifactId><version>1.0</version>
                  <properties><jaxws.version>2.3.3</jaxws.version></properties>
                  <dependencyManagement><dependencies>
                    <dependency>
                      <groupId>com.sun.xml.ws</groupId><artifactId>jaxws-rt</artifactId>
                      <version>${jaxws.version}</version>
                    </dependency>
                  </dependencies></dependencyManagement>
                </project>
                """);
        Files.writeString(appPom, """
                <project>
                  <parent><groupId>com.example</groupId><artifactId>platform</artifactId><version>1.0</version>
                    <relativePath>../parent/pom.xml</relativePath></parent>
                  <artifactId>app</artifactId><version>1.0</version>
                  <dependencies><dependency>
                    <groupId>com.sun.xml.ws</groupId><artifactId>jaxws-rt</artifactId>
                  </dependency></dependencies>
                </project>
                """);
        PlanningProject parent = project("platform", parentPom, effectiveWithProperties("com.example", "platform", null,
                List.of(), List.of(dependency("com.sun.xml.ws", "jaxws-rt", "2.3.3",
                        "com.example:platform:1.0", 7)),
                List.of(source("com.example", "platform", "1.0", "parent/pom.xml", true)),
                Map.of("jaxws.version", property("jaxws.version", "2.3.3", "com.example:platform:1.0", 4))));
        PlanningProject app = project("app", appPom, effectiveWithProperties("com.example", "app",
                new EffectivePom.Dependency("com.example", "platform", "1.0", null, null, null, null),
                List.of(dependency("com.sun.xml.ws", "jaxws-rt", "2.3.3", "com.example:platform:1.0", 7)),
                List.of(),
                List.of(source("com.example", "app", "1.0", "app/pom.xml", true),
                        source("com.example", "platform", "1.0", "parent/pom.xml", true)),
                Map.of("jaxws.version", property("jaxws.version", "2.3.3", "com.example:platform:1.0", 4))));

        VersionSource source = resolver.resolve(library("com.sun.xml.ws", "jaxws-rt", "2.3.3"), app,
                List.of(app, parent), repository);

        assertEquals(VersionSource.Status.RESOLVED, source.status());
        assertEquals(VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, source.section());
        assertEquals("parent/pom.xml", source.sourcePomRelativePath());
        assertEquals("jaxws.version", source.propertyName());
        assertEquals(parentPom, source.propertyPomPath());
        assertTrue(source.editable());
    }

    @Test
    void keepsLiteralDirectDependencySourceWhenManagementContainsSameArtifact() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project>
                  <groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <dependencyManagement><dependencies>
                    <dependency>
                      <groupId>org.example</groupId><artifactId>library</artifactId>
                      <version>1.0.0</version>
                    </dependency>
                  </dependencies></dependencyManagement>
                  <dependencies><dependency>
                    <groupId>org.example</groupId><artifactId>library</artifactId>
                    <version>2.0.0</version>
                  </dependency></dependencies>
                </project>
                """);
        PlanningProject project = project("app", pom, effective("com.example", "app", null,
                List.of(dependency("org.example", "library", "2.0.0", "com.example:app:1.0", 12)),
                List.of(dependency("org.example", "library", "1.0.0", "com.example:app:1.0", 6)),
                List.of(source("com.example", "app", "1.0", "pom.xml", true))));

        VersionSource source = resolver.resolve(library("org.example", "library", "2.0.0"), project,
                List.of(project), repository);

        assertEquals(VersionSource.Status.RESOLVED, source.status());
        assertEquals(VersionSource.SourceSection.DEPENDENCIES, source.section());
        assertEquals("2.0.0", source.versionExpression());
        assertEquals("pom.xml", source.sourcePomRelativePath());
        assertTrue(source.editable());
    }

    @Test
    void representsExternalSourceAsResolvedButNotEditable() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, "<project><groupId>com.example</groupId><artifactId>app</artifactId><version>1</version></project>");
        PlanningProject app = project("app", pom, effective("com.example", "app",
                new EffectivePom.Dependency("org.external", "parent", "2.0", null, null, null, null),
                List.of(), List.of(dependency("org.example", "library", "1.2.0", "org.external:parent:2.0", 12)),
                List.of(source("com.example", "app", "1.0", "pom.xml", true),
                        source("org.external", "parent", "2.0", null, false))));

        VersionSource source = resolver.resolve(library("org.example", "library", "1.2.0"), app,
                List.of(app), repository);

        assertEquals(VersionSource.Status.RESOLVED, source.status());
        assertEquals("org.external:parent", source.sourceCoordinates());
        assertEquals("DEPENDENCY_MANAGEMENT", source.section().name());
        assertFalse(source.editable());
        assertEquals(null, source.sourcePomPath());
    }

    @Test
    void reportsComplexVersionExpressionAsUnsupported() throws Exception {
        Path pom = repository.resolve("pom.xml");
        Files.writeString(pom, """
                <project><groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                  <dependencies><dependency><groupId>org.example</groupId><artifactId>library</artifactId>
                    <version>${major}.${minor}</version>
                  </dependency></dependencies>
                </project>
                """);
        PlanningProject app = project("app", pom, effective("com.example", "app", null,
                List.of(dependency("org.example", "library", "3.2", "com.example:app:1.0", 3)), List.of(),
                List.of(source("com.example", "app", "1.0", "pom.xml", true))));

        VersionSource source = resolver.resolve(library("org.example", "library", "3.2"), app,
                List.of(app), repository);

        assertEquals(VersionSource.Status.UNSUPPORTED_EXPRESSION, source.status());
        assertEquals("COMPLEX_VERSION_EXPRESSION", source.issue());
        assertFalse(source.editable());
    }

    private PlanningProject project(String id, Path path, EffectivePom pom) {
        return new PlanningProject(id, path, pom, true);
    }

    private EffectivePom effective(String group, String artifact, EffectivePom.Dependency parent,
                                   List<EffectivePom.Dependency> dependencies,
                                   List<EffectivePom.Dependency> management,
                                   List<EffectivePom.PomSource> chain) {
        return new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                group, artifact, "1.0", parent, dependencies, management, chain);
    }

    private EffectivePom effectiveWithProperties(String group, String artifact, EffectivePom.Dependency parent,
                                                 List<EffectivePom.Dependency> dependencies,
                                                 List<EffectivePom.Dependency> management,
                                                 List<EffectivePom.PomSource> chain,
                                                 Map<String, EffectivePom.Property> properties) {
        return new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                group, artifact, "1.0", properties, parent, dependencies, management, chain, List.of());
    }

    private EffectivePom.Property property(String name, String value, String origin, int line) {
        return new EffectivePom.Property(name, value, new EffectivePom.VersionLocation(origin, line));
    }

    private EffectivePom.Dependency dependency(String group, String artifact, String version,
                                               String origin, int line) {
        return new EffectivePom.Dependency(group, artifact, version, null, null, null,
                new EffectivePom.VersionLocation(origin, line));
    }

    private EffectivePom.PomSource source(String group, String artifact, String version,
                                          String path, boolean local) {
        return new EffectivePom.PomSource(group, artifact, version, path, "hash",
                Instant.parse("2026-01-01T00:00:00Z"), local);
    }

    private VulnerableLibrary library(String group, String artifact, String version) {
        return new VulnerableLibrary(group, artifact, version, List.of("CVE-2026-0001"),
                Severity.MEDIUM, null, List.of());
    }

    private PomSourceModelReader.DependencyDefinition definition(String group, String artifact, int line) {
        return new PomSourceModelReader.DependencyDefinition(group, artifact, "1.0.0", null, null, null,
                VersionSource.SourceSection.DEPENDENCIES, line, line);
    }
}
