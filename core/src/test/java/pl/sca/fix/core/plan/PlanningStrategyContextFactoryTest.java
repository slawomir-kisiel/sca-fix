package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.VulnerableLibrary;

class PlanningStrategyContextFactoryTest {
    private static final Path PROPERTY_POM = Path.of("C:/repo/platform/pom.xml");
    private static final PlanningProject PROJECT = new PlanningProject("app", Path.of("C:/repo/app/pom.xml"),
            new EffectivePom(new EffectivePom.Metadata("hash", Instant.parse("2026-01-01T00:00:00Z")),
                    "com.example", "app", "1.0", null, List.of(), List.of(), List.of()), true);

    @Test
    void doesNotReportConflictWhenDifferentLibrariesShareTheSameVersionLocation() {
        VersionSource first = source("org.hibernate:hibernate-core", "org.springframework.boot:spring-boot-dependencies", 759);
        VersionSource second = source("org.hibernate.orm:hibernate-envers", "org.springframework.boot:spring-boot-dependencies", 759);

        assertFalse(conflict(first, second));
    }

    @Test
    void reportsConflictWhenVersionLocationsHaveDifferentArtifacts() {
        VersionSource first = source("org.hibernate:hibernate-core", "org.springframework.boot:spring-boot-dependencies", 759);
        VersionSource second = source("org.hibernate.orm:hibernate-envers", "com.example:company-bom", 141);

        assertTrue(conflict(first, second));
    }

    @Test
    void reportsConflictWhenVersionLocationsHaveDifferentLines() {
        VersionSource first = source("org.hibernate:hibernate-core", "org.springframework.boot:spring-boot-dependencies", 759);
        VersionSource second = source("org.hibernate.orm:hibernate-envers", "org.springframework.boot:spring-boot-dependencies", 760);

        assertTrue(conflict(first, second));
    }

    @Test
    void ignoresIncompleteVersionLocationsWhenClassifyingConflict() {
        VersionSource known = source("org.hibernate:hibernate-core", "org.springframework.boot:spring-boot-dependencies", 759);
        VersionSource unknown = source("org.hibernate.orm:hibernate-envers", null, null);

        assertFalse(conflict(known, unknown));
    }

    private static boolean conflict(VersionSource first, VersionSource second) {
        return PlanningStrategyContextFactory.propertyUsedForAnotherId(candidate(first), List.of(
                candidate(first), candidate(second)));
    }

    private static PlanningCandidate candidate(VersionSource source) {
        VulnerableLibrary library = new VulnerableLibrary(source.libraryKey().split(":")[0],
                source.libraryKey().split(":")[1], "1.0", List.of("CVE-2026-0001"), Severity.HIGH, null, List.of());
        return new PlanningCandidate(library, PROJECT, source,
                List.of(new DependencyTreeOccurrence(PROJECT.projectId(), "0", "0", 0, null, "1.0", "DEPENDENCY")),
                "1.0", "1.1", "1.1", List.of());
    }

    private static VersionSource source(String libraryKey, String artifact, Integer line) {
        return new VersionSource(libraryKey, "1.0", VersionSource.SourceSection.DEPENDENCIES,
                artifact, "com.example:platform", PROPERTY_POM, "platform/pom.xml", line,
                "${shared.version}", "shared.version", "1.0", PROPERTY_POM, 20, true,
                VersionSource.Status.RESOLVED, null,
                artifact == null || line == null ? null : new EffectivePom.VersionLocation(artifact, line));
    }
}
