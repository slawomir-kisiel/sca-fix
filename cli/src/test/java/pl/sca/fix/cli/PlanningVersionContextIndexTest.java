package pl.sca.fix.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.MavenRepositorySpec;
import pl.sca.fix.core.plan.PlanningProject;

class PlanningVersionContextIndexTest {

    private static final MavenRepositorySpec CENTRAL =
            new MavenRepositorySpec("central", "https://repo.maven.apache.org/maven2", true, true);

    @Test
    void usesRepositoriesFromProjectDeclaringExternalParent() {
        MavenRepositorySpec projectRepository = repository("project", "https://repo.example/maven");
        PlanningProject project = project("com.example", "application",
                externalParent("org.example", "parent", "1.0"),
                List.of(), List.of(), List.of(projectRepository));

        PlanningVersionContextIndex index = PlanningVersionContextIndex.build(List.of(project));

        assertEquals(List.of("https://repo.example/maven", CENTRAL.url()),
                urls(index.repositoriesForExternalParent("org.example:parent", List.of(CENTRAL))));
    }

    @Test
    void combinesParentContextsFromSeveralProjectsAndKeepsCentral() {
        PlanningProject first = project("com.example", "first",
                externalParent("org.example", "parent", "1.0"), List.of(), List.of(),
                List.of(repository("first", "https://first.example/maven")));
        PlanningProject second = project("com.example", "second",
                externalParent("org.example", "parent", "1.0"), List.of(), List.of(),
                List.of(repository("second", "https://second.example/maven"),
                        repository("first-copy", "https://first.example/maven/")));

        PlanningVersionContextIndex index = PlanningVersionContextIndex.build(List.of(first, second));

        assertEquals(List.of("https://first.example/maven", "https://second.example/maven", CENTRAL.url()),
                urls(index.repositoriesForExternalParent("org.example:parent", List.of(CENTRAL))));
    }

    @Test
    void addsParentRepositoriesWithoutReplacingDependencyContext() {
        MavenRepositorySpec dependencyRepository = repository("dependency", "https://dependency.example/maven");
        MavenRepositorySpec parentRepository = repository("parent", "https://parent.example/maven");
        EffectivePom.Dependency parent = externalParent("org.example", "shared", "1.0");
        EffectivePom.Dependency dependency = dependency("org.example", "shared", "1.0");
        PlanningProject dependencyProject = project("com.example", "dependency-project", null,
                List.of(dependency), List.of(), List.of(dependencyRepository));
        PlanningProject parentProject = project("com.example", "parent-project", parent,
                List.of(), List.of(), List.of(parentRepository));

        PlanningVersionContextIndex index = PlanningVersionContextIndex.build(
                List.of(dependencyProject, parentProject));

        assertNotNull(index.dependencyContext("org.example:shared"));
        assertEquals(dependencyProject.effectivePom(), index.dependencyContext("org.example:shared"));
        assertEquals(List.of(dependencyRepository.url(), parentRepository.url(), CENTRAL.url()),
                urls(index.repositoriesForExternalParent("org.example:shared", List.of(CENTRAL))));
    }

    @Test
    void doesNotCreateExternalParentContextForLocalParent() {
        EffectivePom.Dependency parent = new EffectivePom.Dependency(
                "com.example", "parent", "1.0", null, "pom", null, null);
        EffectivePom.PomSource localParent = new EffectivePom.PomSource(
                "com.example", "parent", "1.0", "parent/pom.xml", "hash-parent",
                Instant.parse("2026-01-01T00:00:00Z"), true);
        PlanningProject project = project("com.example", "child", parent, List.of(), List.of(),
                List.of(), localParent);

        PlanningVersionContextIndex index = PlanningVersionContextIndex.build(List.of(project));

        assertNull(index.repositoriesForExternalParent("com.example:parent", List.of(CENTRAL)));
    }

    private static PlanningProject project(String group, String artifact, EffectivePom.Dependency parent,
                                           List<EffectivePom.Dependency> dependencies,
                                           List<EffectivePom.Dependency> managed,
                                           List<MavenRepositorySpec> repositories) {
        return project(group, artifact, parent, dependencies, managed, repositories,
                (EffectivePom.PomSource[]) null);
    }

    private static PlanningProject project(String group, String artifact, EffectivePom.Dependency parent,
                                           List<EffectivePom.Dependency> dependencies,
                                           List<EffectivePom.Dependency> managed,
                                           List<MavenRepositorySpec> repositories,
                                           EffectivePom.PomSource... additionalSources) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        List<EffectivePom.PomSource> sources = new java.util.ArrayList<>();
        sources.add(new EffectivePom.PomSource(group, artifact, "1.0", artifact + "/pom.xml",
                "hash-" + artifact, now, true));
        if (additionalSources != null) {
            for (EffectivePom.PomSource source : additionalSources) {
                if (source != null) sources.add(source);
            }
        }
        EffectivePom pom = new EffectivePom(new EffectivePom.Metadata("hash-" + artifact, now),
                group, artifact, "1.0", parent, dependencies, managed, sources, repositories);
        return new PlanningProject(group + ":" + artifact + ":1.0", Path.of(artifact, "pom.xml"), pom, true);
    }

    private static EffectivePom.Dependency externalParent(String group, String artifact, String version) {
        return new EffectivePom.Dependency(group, artifact, version, null, "pom", null, null);
    }

    private static EffectivePom.Dependency dependency(String group, String artifact, String version) {
        return new EffectivePom.Dependency(group, artifact, version, null, null, null, null);
    }

    private static MavenRepositorySpec repository(String id, String url) {
        return new MavenRepositorySpec(id, url, true, true);
    }

    private static List<String> urls(List<MavenRepositorySpec> repositories) {
        return repositories.stream().map(MavenRepositorySpec::url).collect(Collectors.toList());
    }
}
