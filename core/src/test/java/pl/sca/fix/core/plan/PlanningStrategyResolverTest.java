package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.VulnerableLibrary;

class PlanningStrategyResolverTest {
    private final Path repository = Path.of("C:/repo");
    private final PlanningProject app = project("app", "app/pom.xml");
    private final PlanningProject group = project("group", "group/pom.xml");
    private final PlanningProject deepest = project("deep", "group/deep/pom.xml");
    private final PlanningStrategyResolver resolver = new PlanningStrategyResolver();

    @Test
    void resolvesTheStrategyMatrixForAllSourceLocations() {
        List<MatrixCase> cases = List.of(
                row("DIRECT_LITERAL_A", VersionSource.SourceSection.DEPENDENCIES, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null,
                        PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                        "DIRECT_DEPENDENCY", "app/pom.xml", 1, false),
                row("DEP1", VersionSource.SourceSection.DEPENDENCIES, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null, null, false, false,
                        "PROPERTY", "app/pom.xml", 1, false),
                row("DEP2", VersionSource.SourceSection.DEPENDENCIES, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, group, null, false, false,
                        "PROPERTY", "group/pom.xml", 2, false),
                row("DEP3", VersionSource.SourceSection.DEPENDENCIES, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null, null, true, false,
                        "PARENT_PROPERTY_OVERRIDE", "app/pom.xml", 1, false),
                row("DEP4", VersionSource.SourceSection.DEPENDENCIES, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, group,
                        PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY, null, null, false, false,
                        "PROPERTY", "group/pom.xml", 1, false),
                row("DEP5", VersionSource.SourceSection.DEPENDENCIES, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null, null, false, false,
                        "PARENT_PROPERTY_OVERRIDE", "app/pom.xml", 1, false),
                row("PAR1", VersionSource.SourceSection.DEPENDENCIES, group,
                        PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY, null,
                        PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                        "DIRECT_DEPENDENCY", "group/pom.xml", 1, false),
                row("PAR2", VersionSource.SourceSection.DEPENDENCIES, group,
                        PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY, group,
                        PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY, null, null, false, false,
                        "PROPERTY", "group/pom.xml", 1, false),
                row("PAR3", VersionSource.SourceSection.DEPENDENCIES, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                        "CVE_OVERRIDE", "app/pom.xml", 1, false),
                row("PAR4", VersionSource.SourceSection.DEPENDENCIES, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null, null, false, false,
                        "PARENT_PROPERTY_OVERRIDE", "app/pom.xml", 1, false),
                row("MGT1", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null,
                        PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                        "DEPENDENCY_MANAGEMENT", "app/pom.xml", 1, false),
                row("MGT2", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null, null, false, false,
                        "PROPERTY", "app/pom.xml", 1, false),
                row("MGT3", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, group, null, false, false,
                        "PROPERTY", "group/pom.xml", 2, false),
                row("MGT4", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, app,
                        PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null, deepest, true, false,
                        "PARENT_PROPERTY_OVERRIDE", "group/deep/pom.xml", 1, false),
                row("MGT5", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, group,
                        PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY, null,
                        PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                        "DEPENDENCY_MANAGEMENT", "group/pom.xml", 1, false),
                row("MGT6", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                        "CVE_OVERRIDE", "app/pom.xml", 1, false),
                row("MGT7", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, group,
                        PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY, group,
                        PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY, null, null, false, false,
                        "PROPERTY", "group/pom.xml", 1, false),
                row("MGT8", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null, null, false, false,
                        "PARENT_PROPERTY_OVERRIDE", "app/pom.xml", 1, false),
                row("MGT9", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null, null, false, true,
                        "CVE_OVERRIDE", "app/pom.xml", 1, true),
                row("C1", VersionSource.SourceSection.DEPENDENCIES, null,
                        PlanningStrategyContext.VersionSourceOwnership.FOREIGN_PROJECT, null,
                        PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                        "CVE_OVERRIDE", "app/pom.xml", 1, false),
                row("C2", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, null,
                        PlanningStrategyContext.VersionSourceOwnership.FOREIGN_PROJECT, null,
                        PlanningStrategyContext.VersionSourceOwnership.FOREIGN_PROJECT, null, null, false, false,
                        "CVE_OVERRIDE", "app/pom.xml", 1, false),
                row("C3", VersionSource.SourceSection.TRANSITIVE, null,
                        PlanningStrategyContext.VersionSourceOwnership.TRANSITIVE, null,
                        PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                        "CVE_OVERRIDE", "app/pom.xml", 1, false));

        for (MatrixCase matrixCase : cases) {
            StrategyResolution result = resolver.resolve(candidate(matrixCase.code(), matrixCase.section(), matrixCase.sourceProject()),
                    context(matrixCase));
            assertEquals(matrixCase.expectedCount(), result.decisions().size(), matrixCase.code());
            assertEquals(matrixCase.expectedStrategy(), result.decisions().get(0).strategy().name(), matrixCase.code());
            assertEquals(matrixCase.expectedPath(), repository.relativize(
                    result.decisions().get(0).targetProject().pomPath()).toString().replace('\\', '/'), matrixCase.code());
            assertEquals("1.0", result.decisions().get(0).currentVersion(), matrixCase.code());
            assertEquals("1.1", result.decisions().get(0).targetVersion(), matrixCase.code());
            assertEquals(matrixCase.section().name(), result.decisions().get(0).details().get("sourceSection"),
                    matrixCase.code());
            if (!matrixCase.expectedStrategy().equals("UPGRADE_PARENT"))
                assertEquals(new PlanArtifact("org.example", "lib"), result.decisions().get(0).artifact(), matrixCase.code());
            assertEquals(List.of("org.example:lib:1.0", "org.example:peer:2.0"),
                    List.of(result.decisions().get(0).details().get("affectedLibraries").split(",")), matrixCase.code());
            assertEquals("CVE-2026-0001,CVE-2026-0002",
                    result.decisions().get(0).details().get("affectedCves"), matrixCase.code());
            assertEquals(matrixCase.warning(), result.warnings().stream()
                    .anyMatch(issue -> issue.reason().equals("PROPERTY_ID_CONFLICT")), matrixCase.code());
            assertTrue(result.errors().isEmpty(), matrixCase.code());
            if (matrixCase.expectedCount() == 2) {
                assertTrue(result.decisions().stream().anyMatch(item -> item.strategy() == PlanningStrategy.REMOVE_PROPERTY), matrixCase.code());
                assertTrue(result.decisions().stream().anyMatch(item -> item.strategy() == PlanningStrategy.PROPERTY), matrixCase.code());
                StrategyDecision remove = result.decisions().stream().filter(item -> item.strategy() == PlanningStrategy.REMOVE_PROPERTY)
                        .findFirst().orElseThrow();
                assertEquals("0.9", remove.currentVersion(), matrixCase.code());
                assertEquals("1.1", remove.targetVersion(), matrixCase.code());
            }
        }
    }

    @Test
    void projectOverridePolicyTargetsAnalyzedProjectEvenWhenADeepestParentIsAvailable() {
        MatrixCase matrixCase = row("project-override", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT,
                app, PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, app,
                PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null, deepest, true, false,
                "PARENT_PROPERTY_OVERRIDE", "app/pom.xml", 1, false);
        PlanningStrategyContext deepestContext = context(matrixCase);
        PlanningStrategyContext projectContext = new PlanningStrategyContext(deepestContext.repository(),
                deepestContext.projects(), deepestContext.declarationOwnership(), deepestContext.propertyOwnership(),
                deepestContext.declarationProject(), deepestContext.propertyProject(),
                deepestContext.matchingParentPropertyProject(), deepestContext.deepestCommonParentProject(),
                deepestContext.matchingExternalParentProperty(), deepestContext.conflictingPropertyId(),
                deepestContext.shadowedPropertyValue(), ParentPropertyOverrideStrategy.PROJECT, null);

        StrategyDecision item = resolver.resolve(candidate(matrixCase.code(), matrixCase.section(), app), projectContext)
                .decisions().get(0);

        assertEquals(app.pomPath(), item.targetProject().pomPath());
    }

    @Test
    void cveOverrideUsesTheSelectedDeepestParentTarget() {
        MatrixCase matrixCase = row("MGT6", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT,
                null, PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null,
                PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, deepest, false, false,
                "CVE_OVERRIDE", "group/deep/pom.xml", 1, false);
        PlanningStrategyContext base = context(matrixCase);
        PlanningStrategyContext selected = new PlanningStrategyContext(base.repository(), base.projects(),
                base.declarationOwnership(), base.propertyOwnership(), base.declarationProject(),
                base.propertyProject(), base.matchingParentPropertyProject(), base.deepestCommonParentProject(),
                base.matchingExternalParentProperty(), base.conflictingPropertyId(), base.shadowedPropertyValue(),
                ParentPropertyOverrideStrategy.DEEPEST_PARENT, base.parentUpgrade());

        StrategyDecision item = resolver.resolve(candidate(matrixCase.code(), matrixCase.section(), null), selected)
                .decisions().get(0);

        assertEquals(PlanningStrategy.CVE_OVERRIDE, item.strategy());
        assertEquals(deepest.pomPath(), item.targetProject().pomPath());
    }

    @Test
    void prefersProvenExternalParentUpgradeAndUsesItsCompleteCoordinates() {
        MatrixCase matrixCase = row("external-parent-update", VersionSource.SourceSection.DEPENDENCY_MANAGEMENT,
                null, PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null,
                PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null, null, false, false,
                "UPGRADE_PARENT", "app/pom.xml", 1, false);
        PlanningStrategyContext context = context(matrixCase);
        context = new PlanningStrategyContext(context.repository(), context.projects(), context.declarationOwnership(),
                context.propertyOwnership(), context.declarationProject(), context.propertyProject(),
                context.matchingParentPropertyProject(), context.deepestCommonParentProject(),
                context.matchingExternalParentProperty(), context.conflictingPropertyId(), context.shadowedPropertyValue(),
                context.parentPropertyOverrideStrategy(), new PlanningStrategyContext.ParentUpgrade(app,
                        "org.springframework.boot", "spring-boot-starter-parent", "3.3.0", "3.4.1",
                        "org.springframework.boot:spring-boot-starter-parent:3.3.0"));

        StrategyDecision item = resolver.resolve(candidate(matrixCase.code(), matrixCase.section(), null), context)
                .decisions().get(0);

        assertEquals(PlanningStrategy.UPGRADE_PARENT, item.strategy());
        assertEquals(new PlanArtifact("org.springframework.boot", "spring-boot-starter-parent"), item.artifact());
        assertEquals("3.3.0", item.currentVersion());
        assertEquals("3.4.1", item.targetVersion());
    }

    @Test
    void warnsForUnsupportedExpressionWithoutSuggestingAnEdit() {
        PlanningCandidate candidate = candidate("unsupported", VersionSource.SourceSection.DEPENDENCIES, app);
        VersionSource unsupported = new VersionSource(candidate.source().libraryKey(), "1.0",
                VersionSource.SourceSection.DEPENDENCIES, "com.example:app:1.0", "app", app.pomPath(),
                "app/pom.xml", 7, "${major}.${minor}", null, null, null, null, false,
                VersionSource.Status.UNSUPPORTED_EXPRESSION, "COMPLEX_VERSION_EXPRESSION");
        candidate = new PlanningCandidate(candidate.library(), app, unsupported, candidate.occurrences(),
                candidate.currentVersion(), candidate.targetVersion(), candidate.affectedLibraries());
        MatrixCase matrixCase = row("unsupported", VersionSource.SourceSection.DEPENDENCIES, app,
                PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT, null,
                PlanningStrategyContext.VersionSourceOwnership.UNKNOWN, null, null, false, false,
                "", "", 0, false);

        StrategyResolution result = resolver.resolve(candidate, context(matrixCase));

        assertTrue(result.decisions().isEmpty());
        assertEquals("VERSION_SOURCE_UNRESOLVED", result.warnings().get(0).reason());
    }

    private MatrixCase row(String code, VersionSource.SourceSection section, PlanningProject sourceProject,
                           PlanningStrategyContext.VersionSourceOwnership declarationOwnership,
                           PlanningProject propertyProject,
                           PlanningStrategyContext.VersionSourceOwnership propertyOwnership,
                           PlanningProject matchingParent, PlanningProject deepestCommonParent,
                           boolean externalMatch, boolean conflict, String expectedStrategy,
                           String expectedPath, int expectedCount, boolean warning) {
        return new MatrixCase(code, section, sourceProject, declarationOwnership, propertyProject,
                propertyOwnership, matchingParent, deepestCommonParent, externalMatch, conflict,
                expectedStrategy, expectedPath, expectedCount, warning);
    }

    private PlanningStrategyContext context(MatrixCase row) {
        return new PlanningStrategyContext(repository, List.of(app, group, deepest), row.declarationOwnership(),
                row.propertyOwnership(), row.sourceProject(), row.propertyProject(), row.matchingParent(),
                row.deepestCommonParent(), row.externalMatch(), row.conflict(), "0.9",
                ParentPropertyOverrideStrategy.DEEPEST_COMMON_PARENT, null);
    }

    private PlanningCandidate candidate(String code, VersionSource.SourceSection section, PlanningProject sourceProject) {
        String key = "org.example:lib";
        boolean property = section != VersionSource.SourceSection.TRANSITIVE
                && !List.of("DIRECT_LITERAL_A", "PAR1", "PAR3", "MGT1", "MGT5", "MGT6", "C1")
                        .contains(code);
        Path sourcePath = sourceProject == null ? null : sourceProject.pomPath();
        String sourceId = sourceProject == null ? "external" : sourceProject.projectId();
        VersionSource source = new VersionSource(key, "1.0", section,
                sourceProject == null ? "org.external:parent:1.0" : sourceProject.effectivePom().groupId()
                        + ":" + sourceProject.effectivePom().artifactId() + ":1.0",
                sourceId, sourcePath, sourceProject == null ? null : repository.relativize(sourcePath).toString(),
                6, property ? "${library.version}" : "1.0", property ? "library.version" : null,
                property ? "1.0" : null, property && sourceProject != null ? sourcePath : null,
                property && sourceProject != null ? 3 : null,
                sourceProject != null, section == VersionSource.SourceSection.TRANSITIVE
                        ? VersionSource.Status.UNRESOLVED : VersionSource.Status.RESOLVED,
                section == VersionSource.SourceSection.TRANSITIVE ? "DEPENDENCY_NOT_DECLARED_IN_PROJECT" : null);
        VulnerableLibrary library = new VulnerableLibrary("org.example", "lib", "1.0",
                List.of("CVE-2026-0001", "CVE-2026-0002"), Severity.HIGH, null, List.of());
        return new PlanningCandidate(library, app, source,
                List.of(new DependencyTreeOccurrence("app", "app/0", "0", 1, null, "1.0", "DEPENDENCY")),
                "1.0", "1.1", List.of("org.example:lib:1.0", "org.example:peer:2.0"));
    }

    private PlanningProject project(String artifact, String pomPath) {
        Path path = repository.resolve(pomPath);
        EffectivePom model = new EffectivePom(new EffectivePom.Metadata("hash-" + artifact,
                Instant.parse("2026-01-01T00:00:00Z")), "com.example", artifact, "1.0", null,
                List.of(), List.of(), List.of());
        return new PlanningProject(artifact, path, model, true);
    }

    private record MatrixCase(String code, VersionSource.SourceSection section, PlanningProject sourceProject,
                              PlanningStrategyContext.VersionSourceOwnership declarationOwnership,
                              PlanningProject propertyProject,
                              PlanningStrategyContext.VersionSourceOwnership propertyOwnership,
                              PlanningProject matchingParent, PlanningProject deepestCommonParent,
                              boolean externalMatch, boolean conflict, String expectedStrategy,
                              String expectedPath, int expectedCount, boolean warning) { }
}
