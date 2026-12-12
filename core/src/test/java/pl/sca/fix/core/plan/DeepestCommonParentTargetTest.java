package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.Severity;
import pl.sca.fix.core.report.VulnerableLibrary;

class DeepestCommonParentTargetTest {
    @TempDir Path repository;

    @Test
    void groupsSiblingProjectsByBranchAndUsesTheirDeepestCommonLocalParent() throws Exception {
        PlanningProject g = project("g", "g/pom.xml", null, List.of("org.external:platform:1.0"));
        PlanningProject a1 = project("a1", "g/a1/pom.xml", g, List.of("org.external:platform:1.0"));
        PlanningProject a2 = project("a2", "g/a2/pom.xml", g, List.of("org.external:platform:1.0"));
        PlanningProject b = project("b", "b/pom.xml", null, List.of("org.external:platform:1.0"));
        PlanningProject b1 = project("b1", "b/b1/pom.xml", b, List.of("org.external:platform:1.0"));
        PlanningProject b2 = project("b2", "b/b2/pom.xml", b, List.of("org.external:platform:1.0"));
        List<PlanningProject> projects = List.of(g, a1, a2, b, b1, b2);
        List<PlanningCandidate> candidates = List.of(candidate(a1), candidate(a2), candidate(b1), candidate(b2));
        Map<PlanningCandidate, PlanningStrategyContext> contexts = candidates.stream().collect(
                java.util.stream.Collectors.toMap(item -> item, item -> externalContext()));

        Map<PlanningCandidate, PlanningProject> targets = new PlanningStrategyContextFactory(new NioFileSystemAdapter())
                .deepestCommonParentTargets(candidates, contexts, projects, repository);

        assertEquals(g.pomPath(), targets.get(candidates.get(0)).pomPath());
        assertEquals(g.pomPath(), targets.get(candidates.get(1)).pomPath());
        assertEquals(b.pomPath(), targets.get(candidates.get(2)).pomPath());
        assertEquals(b.pomPath(), targets.get(candidates.get(3)).pomPath());
    }

    @Test
    void bomImporterCapsOverrideTargetEvenWhenTheAnalyzedProjectIsDeeper() throws Exception {
        PlanningProject b = project("b", "b/pom.xml", null, List.of("org.external:platform:1.0"));
        PlanningProject d = project("d", "b/d/pom.xml", b, List.of("org.external:platform:1.0"));
        PlanningProject a = project("a", "b/d/a/pom.xml", d, List.of("org.external:platform:1.0"));
        PlanningProject c = project("c", "b/d/a/c/pom.xml", a, List.of("org.external:platform:1.0"));
        Files.writeString(d.pomPath(), "<project><dependencyManagement><dependencies><dependency>"
                + "<groupId>org.external</groupId><artifactId>library-bom</artifactId><version>1.0</version>"
                + "<type>pom</type><scope>import</scope></dependency></dependencies></dependencyManagement></project>");
        PlanningCandidate candidate = candidate(c, "org.external:library-bom");
        Map<PlanningCandidate, PlanningStrategyContext> contexts = Map.of(candidate, externalContext());

        Map<PlanningCandidate, PlanningProject> targets = new PlanningStrategyContextFactory(new NioFileSystemAdapter())
                .deepestCommonParentTargets(List.of(candidate), contexts, List.of(b, d, a, c), repository);

        assertEquals(d.pomPath(), targets.get(candidate).pomPath());
    }

    @Test
    void deepestParentMovesCommonTargetToLastLocalProjectBeforeExternalParent() throws Exception {
        PlanningProject x = chainedProject("x", "x/pom.xml", "com.external", "managed-parent", "1.0", null);
        PlanningProject a = chainedProject("a", "x/a/pom.xml", "com.example", "x", "1.0", x);
        PlanningProject b = chainedProject("b", "x/a/b/pom.xml", "com.example", "a", "1.0", a);
        PlanningProject c = chainedProject("c", "x/a/c/pom.xml", "com.example", "a", "1.0", a);
        PlanningProject d = chainedProject("d", "x/a/d/pom.xml", "com.example", "a", "1.0", a);
        List<PlanningProject> projects = List.of(x, a, b, c, d);
        List<PlanningCandidate> candidates = List.of(candidateWithExternalProperty(b),
                candidateWithExternalProperty(c), candidateWithExternalProperty(d));
        Map<PlanningCandidate, PlanningStrategyContext> contexts = candidates.stream().collect(
                java.util.stream.Collectors.toMap(item -> item, item -> externalPropertyContext(projects)));
        PlanningStrategyContextFactory factory = new PlanningStrategyContextFactory(new NioFileSystemAdapter());

        Map<PlanningCandidate, PlanningProject> common = factory.deepestCommonParentTargets(candidates, contexts,
                projects, repository);
        Map<PlanningCandidate, PlanningProject> deepest = factory.deepestParentTargets(candidates, contexts,
                projects, repository);

        assertEquals(a.pomPath(), common.get(candidates.get(0)).pomPath());
        assertEquals(x.pomPath(), deepest.get(candidates.get(0)).pomPath());
        assertEquals(x.pomPath(), deepest.get(candidates.get(1)).pomPath());
        assertEquals(x.pomPath(), deepest.get(candidates.get(2)).pomPath());
    }

    private PlanningProject chainedProject(String artifact, String relative, String parentGroup,
            String parentArtifact, String parentVersion, PlanningProject parent) throws Exception {
        Path pom = repository.resolve(relative);
        Files.createDirectories(pom.getParent());
        String parentXml = parentGroup == null ? "" : "<parent><groupId>" + parentGroup
                + "</groupId><artifactId>" + parentArtifact + "</artifactId><version>" + parentVersion
                + "</version></parent>";
        Files.writeString(pom, "<project><modelVersion>4.0.0</modelVersion>" + parentXml
                + "<groupId>com.example</groupId><artifactId>" + artifact
                + "</artifactId><version>1.0</version></project>");
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        List<EffectivePom.PomSource> chain = new java.util.ArrayList<>();
        chain.add(new EffectivePom.PomSource("com.example", artifact, "1.0",
                repository.relativize(pom).toString(), "hash-" + artifact, now, true));
        PlanningProject current = parent;
        while (current != null) {
            chain.add(new EffectivePom.PomSource(current.effectivePom().groupId(),
                    current.effectivePom().artifactId(), current.effectivePom().version(),
                    repository.relativize(current.pomPath()).toString(), "hash-parent", now, true));
            current = null;
        }
        EffectivePom.Dependency parentDependency = parentGroup == null ? null
                : new EffectivePom.Dependency(parentGroup, parentArtifact, parentVersion,
                        null, null, null, null);
        EffectivePom model = new EffectivePom(new EffectivePom.Metadata("hash-" + artifact, now),
                "com.example", artifact, "1.0", parentDependency, List.of(), List.of(), chain);
        return new PlanningProject("com.example:" + artifact + ":1.0", pom, model, true);
    }

    private PlanningCandidate candidateWithExternalProperty(PlanningProject project) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        VersionSource source = new VersionSource("org.example:lib", "1.0",
                VersionSource.SourceSection.DEPENDENCY_MANAGEMENT,
                "com.external:managed-parent:1.0", "com.external:managed-parent:1.0", null, null,
                1, "${vulnerable.version}", "vulnerable.version", "1.0", null, null, false,
                VersionSource.Status.RESOLVED, null);
        VulnerableLibrary library = new VulnerableLibrary("org.example", "lib", "1.0",
                List.of("CVE-1"), Severity.HIGH, null, List.of());
        return new PlanningCandidate(library, project, source,
                List.of(new DependencyTreeOccurrence(project.projectId(), project.projectId() + "/0", "0",
                        1, null, "1.0", "DEPENDENCY")), "1.0", "1.1", List.of());
    }

    private PlanningStrategyContext externalPropertyContext(List<PlanningProject> projects) {
        return new PlanningStrategyContext(repository, projects,
                PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT,
                PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null, null, null, null,
                true, false, null, ParentPropertyOverrideStrategy.DEEPEST_PARENT, null);
    }

    private PlanningProject project(String id, String relative, PlanningProject parent, List<String> chain) throws Exception {
        Path pom = repository.resolve(relative);
        Files.createDirectories(pom.getParent());
        if (!Files.exists(pom)) Files.writeString(pom, "<project><groupId>com.example</groupId><artifactId>"
                + id + "</artifactId><version>1.0</version></project>");
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        List<EffectivePom.PomSource> sources = new java.util.ArrayList<>();
        sources.add(new EffectivePom.PomSource("com.example", id, "1.0", repository.relativize(pom).toString(),
                "hash", now, true));
        PlanningProject current = parent;
        while (current != null) {
            sources.addAll(current.effectivePom().pomChain().stream().filter(item -> !item.local()).toList());
            if (current.effectivePom().pomChain().size() > 1) {
                sources.addAll(current.effectivePom().pomChain().stream().filter(EffectivePom.PomSource::local).toList());
            }
            break;
        }
        if (parent == null) for (String external : chain) {
            String[] parts = external.split(":");
            sources.add(new EffectivePom.PomSource(parts[0], parts[1], parts[2], null, "external", now, false));
        }
        EffectivePom model = new EffectivePom(new EffectivePom.Metadata("hash", now), "com.example", id, "1.0",
                null, List.of(), List.of(), sources);
        return new PlanningProject(id, pom, model, true);
    }

    private PlanningCandidate candidate(PlanningProject project) {
        return candidate(project, "org.external:platform");
    }

    private PlanningCandidate candidate(PlanningProject project, String source) {
        VulnerableLibrary library = new VulnerableLibrary("org.example", "lib", "1.0", List.of("CVE-1"),
                Severity.HIGH, null, List.of());
        VersionSource versionSource = new VersionSource("org.example:lib", "1.0",
                VersionSource.SourceSection.DEPENDENCY_MANAGEMENT, source, source,
                project.pomPath(), repository.relativize(project.pomPath()).toString(), 1,
                "${library.version}", "library.version", "1.0", project.pomPath(), 1, true,
                VersionSource.Status.RESOLVED, null);
        return new PlanningCandidate(library, project, versionSource,
                List.of(new DependencyTreeOccurrence(project.projectId(), project.projectId() + "/0", "0", 1,
                        null, "1.0", "DEPENDENCY")), "1.0", "1.1", List.of("org.example:lib:1.0"));
    }

    private PlanningStrategyContext externalContext() {
        return new PlanningStrategyContext(repository, List.of(),
                PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT,
                PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT, null, null, null, null,
                true, false, null, ParentPropertyOverrideStrategy.DEEPEST_COMMON_PARENT, null);
    }
}
