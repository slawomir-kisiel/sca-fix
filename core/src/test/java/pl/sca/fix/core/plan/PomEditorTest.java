package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.NioFileSystemAdapter;

class PomEditorTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void changesDirectDependencyAndKeepsSurroundingText() throws Exception {
        Path pom = write("""
                <?xml version="1.0" encoding="UTF-8"?>
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <!-- keep this comment -->
                  <dependencies>
                    <dependency>
                      <groupId>g</groupId>
                      <artifactId>a</artifactId>
                      <version>1.0.0</version>
                    </dependency>
                  </dependencies>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "DIRECT_DEPENDENCY", "g", "a",
                "1.0.0", "1.1.0", null, null, null, null, null, Map.of(), null));

        assertTrue(change.changed());
        assertEquals("  ", change.indentation());
        assertTrue(change.changedContent().contains("<version>1.1.0</version>"));
        assertTrue(change.changedContent().contains("<!-- keep this comment -->"));
        assertTrue(change.diff().contains("-"));
        assertEquals(Files.readString(pom), change.originalContent());
    }

    @Test
    void changesOnlyDependencyManagementEntry() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <dependencies><dependency><groupId>g</groupId><artifactId>a</artifactId><version>9</version></dependency></dependencies>
                    <dependencyManagement><dependencies><dependency><groupId>g</groupId><artifactId>a</artifactId><version>1</version></dependency></dependencies></dependencyManagement>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "DEPENDENCY_MANAGEMENT", "g", "a",
                "1", "2", null, null, null, null, null, Map.of(), null));

        assertEquals("    ", change.indentation());
        assertTrue(change.changedContent().contains("<version>9</version>"));
        assertTrue(change.changedContent().contains("<version>2</version>"));
    }

    @Test
    void removesDependencyManagementEntryUsingItsPropertyExpression() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <properties><shared.version>1.2.3</shared.version></properties>
                    <dependencyManagement><dependencies><dependency>
                        <groupId>g</groupId><artifactId>a</artifactId><version>${shared.version}</version>
                    </dependency></dependencies></dependencyManagement>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "REMOVE_DEPENDENCY_MANAGEMENT", "g", "a",
                "1.2.3", "1.2.3", null, null, null, null, null,
                Map.of("propertyName", "shared.version"), null));

        assertTrue(change.changed());
        assertFalse(change.changedContent().contains("<artifactId>a</artifactId>"));
        assertTrue(change.changedContent().contains("<shared.version>1.2.3</shared.version>"));
    }

    @Test
    void directDependencyDoesNotSelectDependencyManagementSection() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <dependencyManagement><dependencies><dependency><groupId>g</groupId><artifactId>a</artifactId><version>1</version></dependency></dependencies></dependencyManagement>
                    <dependencies><dependency><groupId>g</groupId><artifactId>a</artifactId><version>2</version></dependency></dependencies>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "DIRECT_DEPENDENCY", "g", "a",
                "2", "3", null, null, null, null, null, Map.of(), null));

        assertTrue(change.changedContent().contains("<version>1</version>"));
        assertTrue(change.changedContent().contains("<version>3</version>"));
    }

    @Test
    void changesPropertyAndIsIdempotent() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <properties><a.version>1.0</a.version></properties>
                </project>
                """);
        PomEditRequest request = new PomEditRequest(pom, "PROPERTY", "g", "a", "1.0", "2.0",
                "a.version", null, null, null, null, Map.of(), null);

        PomChange first = editor().prepare(request);
        Files.writeString(pom, first.changedContent());
        PomChange second = editor().prepare(request);

        assertTrue(first.changed());
        assertTrue(!second.changed());
        assertEquals(first.changedContent(), second.changedContent());
    }

    @Test
    void changesOnlyExternalParentVersion() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>org.example</groupId>
                        <artifactId>platform</artifactId>
                        <version>2.0.0</version>
                    </parent>
                    <version>1.0.0</version>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "UPGRADE_PARENT", "org.example", "platform",
                "2.0.0", "2.1.0", null, null, null, null, null, Map.of(), null));

        assertTrue(change.changed());
        assertTrue(change.changedContent().contains("<version>2.1.0</version>"));
        assertTrue(change.changedContent().contains("<version>1.0.0</version>"));
    }

    @Test
    void upgradesImportedBomPropertyUsingExistingUpgradeParentStrategy() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <properties><platform.version>1.0.0</platform.version></properties>
                    <dependencyManagement><dependencies><dependency>
                        <groupId>org.example</groupId><artifactId>platform-bom</artifactId>
                        <version>${platform.version}</version><type>pom</type><scope>import</scope>
                    </dependency></dependencies></dependencyManagement>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "UPGRADE_PARENT", "org.example",
                "platform-bom", "1.0.0", "1.1.0", "platform.version", null, null, null, null,
                Map.of("editKind", "BOM", "editPropertyName", "platform.version"), null));

        assertTrue(change.changed());
        assertTrue(change.changedContent().contains("<platform.version>1.1.0</platform.version>"));
        assertTrue(change.changedContent().contains("<version>${platform.version}</version>"));
    }

    @Test
    void upgradesLiteralImportedBomVersionUsingExistingUpgradeParentStrategy() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <dependencyManagement><dependencies><dependency>
                        <groupId>org.example</groupId><artifactId>platform-bom</artifactId>
                        <version>1.0.0</version><type>pom</type><scope>import</scope>
                    </dependency></dependencies></dependencyManagement>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "UPGRADE_PARENT", "org.example",
                "platform-bom", "1.0.0", "1.1.0", null, null, null, null, null,
                Map.of("editKind", "BOM"), null));

        assertTrue(change.changed());
        assertTrue(change.changedContent().contains("<version>1.1.0</version>"));
        assertTrue(change.changedContent().contains("<scope>import</scope>"));
    }

    @Test
    void createsOrUpdatesParentPropertyWithoutCveOverride() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2.0.0</version></parent>
                    <properties><shared.version>1.2.3</shared.version></properties>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "PARENT_PROPERTY_OVERRIDE", "org.example",
                "platform", "1.2.3", "1.4.0", "shared.version", null, null, null, null, Map.of(), null));

        assertTrue(change.changed());
        assertTrue(change.changedContent().contains("<shared.version>1.4.0</shared.version>"));
        assertTrue(!change.changedContent().contains("cve-override"));
    }

    @Test
    void doesNotUseVersionSourceCoordinatesAsParentCoordinates() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent><groupId>com.coig.eflow</groupId><artifactId>eflow</artifactId><version>2.33</version></parent>
                    <properties></properties>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "PARENT_PROPERTY_OVERRIDE", "ch.qos.logback",
                "logback-classic", "1.2.13", "1.6.8", "logback.version", null, null, null, null,
                Map.of("sourceCoordinates", "com.coig.eflow:eflow:2.33"), null));

        assertTrue(change.changed());
        assertTrue(change.changedContent().contains("<logback.version>1.6.8</logback.version>"));
        assertTrue(change.changedContent().contains("<groupId>com.coig.eflow</groupId>"));
        assertTrue(change.changedContent().contains("<artifactId>eflow</artifactId>"));
    }

    @Test
    void validatesExplicitMatchingParentCoordinates() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2.0</version></parent>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "PARENT_PROPERTY_OVERRIDE", "g", "a",
                "1.0", "2.0", "shared.version", null, null, null, null,
                Map.of("parentGroupId", "org.example", "parentArtifactId", "platform"), null));

        assertTrue(change.changed());
        assertTrue(change.changedContent().contains("<shared.version>2.0</shared.version>"));
    }

    @Test
    void rejectsExplicitMismatchingParentCoordinatesWithoutChangingFile() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2.0</version></parent>
                    <properties><shared.version>1.0</shared.version></properties>
                </project>
                """);

        PomEditException exception = assertThrows(PomEditException.class, () -> editor().prepare(
                new PomEditRequest(pom, "PARENT_PROPERTY_OVERRIDE", "g", "a", "1.0", "2.0",
                        "shared.version", null, null, null, null,
                        Map.of("parentGroupId", "org.other", "parentArtifactId", "platform"), null)));

        assertEquals("PARENT_COORDINATES_MISMATCH", exception.issue().reason());
        assertTrue(Files.readString(pom).contains("<shared.version>1.0</shared.version>"));
    }

    @Test
    void rejectsIncompleteExplicitParentCoordinates() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2.0</version></parent>
                </project>
                """);

        PomEditException exception = assertThrows(PomEditException.class, () -> editor().prepare(
                new PomEditRequest(pom, "PARENT_PROPERTY_OVERRIDE", "g", "a", "1.0", "2.0",
                        "shared.version", null, null, null, null,
                        Map.of("parentGroupId", "org.example"), null)));

        assertEquals("PARENT_COORDINATES_INCOMPLETE", exception.issue().reason());
        assertFalse(Files.readString(pom).contains("shared.version"));
    }

    @Test
    void rejectsParentPropertyOverrideWhenParentIsMissing() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                </project>
                """);

        PomEditException exception = assertThrows(PomEditException.class, () -> editor().prepare(
                new PomEditRequest(pom, "PARENT_PROPERTY_OVERRIDE", "g", "a", "1.0", "2.0",
                        "shared.version", null, null, null, null, Map.of(), null)));

        assertEquals("PARENT_NOT_FOUND", exception.issue().reason());
    }

    @Test
    void removesParentPropertyForReviewOperation() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent><groupId>org.example</groupId><artifactId>platform</artifactId><version>2.0.0</version></parent>
                    <properties><shared.version>1.0.0</shared.version><other>value</other></properties>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "PARENT_PROPERTY_OVERRIDE", "org.example",
                "platform", "1.0.0", "1.1.0", "shared.version", null, null, null, "REMOVE",
                Map.of("localVersion", "1.0.0"), null));

        assertTrue(change.changed());
        assertTrue(!change.changedContent().contains("shared.version"));
        assertTrue(change.changedContent().contains("<other>value</other>"));
    }

    @Test
    void removesLocalPropertyUsingDedicatedStrategyAndChecksItsValue() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <properties><shared.version>2.0.0</shared.version><other>value</other></properties>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "REMOVE_PROPERTY", "g", "a",
                "2.0.0", "2.1.0", "shared.version", null, null, null, "REMOVE",
                Map.of("localPropertyValue", "2.0.0"), null));

        assertTrue(change.changed());
        assertFalse(change.changedContent().contains("shared.version"));
        assertTrue(change.changedContent().contains("<other>value</other>"));

        PomEditException mismatch = assertThrows(PomEditException.class, () -> editor().prepare(
                new PomEditRequest(pom, "REMOVE_PROPERTY", "g", "a", "2.0.0", "2.1.0",
                        "shared.version", null, null, null, "REMOVE",
                        Map.of("localPropertyValue", "1.0.0"), null)));
        assertEquals("PROPERTY_VALUE_MISMATCH", mismatch.issue().reason());
    }

    @Test
    void createsCveOverrideAndUsesExistingPropertiesSection() throws Exception {
        Path pom = write("""
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <properties>
                        <existing>value</existing>
                    </properties>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "CVE_OVERRIDE", "g", "a", null, "2.1",
                null, null, null, null, null, Map.of(), null));

        assertTrue(change.changedContent().contains("<dependencyManagement>"));
        assertTrue(change.changedContent().contains("<cve-override.a.version>2.1</cve-override.a.version>"));
        assertEquals(3, count(change.changedContent(), "cve-override.a.version"));
        assertTrue(change.changedContent().contains("        <existing>value</existing>"));
        assertTrue(change.changedContent().contains("        <cve-override.a.version>2.1</cve-override.a.version>"));
        assertTrue(change.changedContent().contains("    </dependencies>"));
    }

    @Test
    void detectsTabIndentationForNewSections() throws Exception {
        Path pom = write("""
                <project>
                \t<modelVersion>4.0.0</modelVersion>
                </project>
                """);

        PomChange change = editor().prepare(new PomEditRequest(pom, "CVE_OVERRIDE", "g", "a", null, "1",
                null, null, null, null, null, Map.of(), null));

        assertEquals("\t", change.indentation());
        assertTrue(change.changedContent().contains("\t<dependencyManagement>"));
        assertTrue(change.changedContent().contains("\t\t<dependencies>"), change.changedContent());
    }

    @Test
    void rejectsVersionMismatchAndMissingIndentation() throws Exception {
        Path pom = write("<project>\n  <modelVersion>4.0.0</modelVersion>\n  <dependencies><dependency><groupId>g</groupId><artifactId>a</artifactId><version>1</version></dependency></dependencies>\n</project>\n");
        PomEditException mismatch = assertThrows(PomEditException.class, () -> editor().prepare(new PomEditRequest(pom,
                "DIRECT_DEPENDENCY", "g", "a", "2", "3", null, null, null, null, null, Map.of(), null)));
        assertEquals("CURRENT_VERSION_MISMATCH", mismatch.issue().reason());

        Path noIndent = write("<project></project>");
        PomEditException indentation = assertThrows(PomEditException.class, () -> editor().prepare(new PomEditRequest(noIndent,
                "CVE_OVERRIDE", "g", "a", null, "3", null, null, null, null, null, Map.of(), null)));
        assertEquals("INDENTATION_STYLE_NOT_DETECTED", indentation.issue().reason());
    }

    private PomEditor editor() { return new PomEditor(new NioFileSystemAdapter()); }

    private Path write(String content) throws Exception {
        Path pom = temporaryDirectory.resolve("pom-" + System.nanoTime() + ".xml");
        Files.writeString(pom, content);
        return pom;
    }

    private static int count(String value, String needle) {
        int count = 0, from = 0;
        while ((from = value.indexOf(needle, from)) >= 0) { count++; from += needle.length(); }
        return count;
    }
}
