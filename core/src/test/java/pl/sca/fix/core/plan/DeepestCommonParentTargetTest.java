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
