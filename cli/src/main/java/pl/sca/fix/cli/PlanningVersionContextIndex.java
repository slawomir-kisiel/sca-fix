package pl.sca.fix.cli;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.MavenRepositorySpec;
import pl.sca.fix.core.plan.PlanningProject;

/** Selects effective-POM repository contexts for planning version lookups. */
final class PlanningVersionContextIndex {
    private final Map<String, EffectivePom> dependencyContexts;
    private final Map<String, List<EffectivePom>> externalParentContexts;

    private PlanningVersionContextIndex(Map<String, EffectivePom> dependencyContexts,
                                        Map<String, List<EffectivePom>> externalParentContexts) {
        this.dependencyContexts = Map.copyOf(dependencyContexts);
        this.externalParentContexts = externalParentContexts.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey,
                        entry -> List.copyOf(entry.getValue())));
    }

    static PlanningVersionContextIndex build(List<PlanningProject> projects) {
        Map<String, EffectivePom> dependencies = new LinkedHashMap<>();
        Map<String, List<EffectivePom>> parents = new LinkedHashMap<>();
        for (PlanningProject project : projects == null ? List.<PlanningProject>of() : projects) {
            EffectivePom pom = project.effectivePom();
            pom.dependencies().forEach(item -> dependencies.putIfAbsent(item.key(), pom));
            pom.dependencyManagement().forEach(item -> dependencies.putIfAbsent(item.key(), pom));
            EffectivePom.Dependency parent = pom.parent();
            if (parent != null && isExternalParent(pom, parent)) {
                parents.computeIfAbsent(parent.key(), ignored -> new ArrayList<>()).add(pom);
            }
        }
        return new PlanningVersionContextIndex(dependencies, parents);
    }

    EffectivePom dependencyContext(String key) { return dependencyContexts.get(key); }

    /**
     * Returns project repositories for an external-parent lookup. If the same
     * coordinates are also used as a dependency, its context is kept first in
     * the repository order; parent contexts are then added without replacing
     * that existing dependency context.
     */
    List<MavenRepositorySpec> repositoriesForExternalParent(String key,
                                                              List<MavenRepositorySpec> global) {
        List<EffectivePom> contexts = externalParentContexts.get(key);
        if (contexts == null || contexts.isEmpty()) return null;

        Map<String, MavenRepositorySpec> unique = new LinkedHashMap<>();
        EffectivePom dependencyContext = dependencyContexts.get(key);
        if (dependencyContext != null) {
            dependencyContext.repositories().forEach(repository ->
                    unique.putIfAbsent(repository.key(), repository));
        }
        contexts.forEach(pom -> pom.repositories().forEach(repository ->
                unique.putIfAbsent(repository.key(), repository)));
        if (global != null) global.forEach(repository -> unique.putIfAbsent(repository.key(), repository));
        return List.copyOf(unique.values());
    }

    private static boolean isExternalParent(EffectivePom pom, EffectivePom.Dependency parent) {
        return pom.pomChain().stream().noneMatch(source -> source.local()
                && source.groupId().equals(parent.groupId())
                && source.artifactId().equals(parent.artifactId())
                && source.version().equals(parent.version()));
    }
}
