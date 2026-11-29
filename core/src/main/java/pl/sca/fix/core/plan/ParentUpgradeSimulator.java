package pl.sca.fix.core.plan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.EffectivePomParser;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;

/** Applies parent/BOM proposals together, regenerates each affected effective POM once, replans and restores files. */
public final class ParentUpgradeSimulator {
    private static final Logger LOG = LoggerFactory.getLogger(ParentUpgradeSimulator.class);
    private final FileSystemPort files;
    private final MavenPort maven;
    private final PomEditor editor;
    private final EffectivePomParser parser;

    public ParentUpgradeSimulator(FileSystemPort files, MavenPort maven) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.maven = Objects.requireNonNull(maven, "maven must not be null");
        this.editor = new PomEditor(files);
        this.parser = new EffectivePomParser(files);
    }

    public ParentUpgradeSimulationResult simulate(ParentUpgradeSimulationRequest request,
                                                  PlanningReplanner replanner) {
        Objects.requireNonNull(request, "request must not be null");
        List<StrategyDecision> parentChanges = request.proposals().stream()
                .filter(item -> item.strategy() == PlanningStrategy.UPGRADE_PARENT).toList();
        ParentUpgradeSimulationResult initial = simulateAttempt(request, replanner, parentChanges, false);
        if (initial.successful()) return initial;

        PlanIssue mavenFailure = initial.errors().stream()
                .filter(item -> "PARENT_REPLAN_MAVEN_FAILED".equals(item.reason())).findFirst().orElse(null);
        List<StrategyDecision> bomChanges = parentChanges.stream().filter(ParentUpgradeSimulator::isBomUpgrade).toList();
        boolean pomRestoreFailed = initial.errors().stream()
                .anyMatch(item -> "POM_RESTORE_FAILED".equals(item.reason()));
        if (mavenFailure == null || bomChanges.isEmpty() || pomRestoreFailed) return initial;

        List<StrategyDecision> remainingChanges = parentChanges.stream()
                .filter(item -> !isBomUpgrade(item)).toList();
        ParentUpgradeSimulationResult fallback = simulateAttempt(request, replanner, remainingChanges, true);
        if (!fallback.successful()) {
            List<PlanIssue> errors = new ArrayList<>(initial.errors());
            errors.addAll(fallback.errors());
            return new ParentUpgradeSimulationResult(false, request.projects(), List.of(), fallback.warnings(),
                    distinct(errors), fallback.effectivePomCount());
        }

        List<PlanIssue> warnings = new ArrayList<>(fallback.warnings());
        for (StrategyDecision bom : bomChanges) {
            warnings.add(issue("BOM_UPGRADE_REJECTED", "bom=" + bom.artifact().groupId() + ":"
                    + bom.artifact().artifactId() + " currentVersion=" + bom.currentVersion()
                    + " targetVersion=" + bom.targetVersion() + " editProjectId="
                    + bom.targetProject().projectId() + " simulationFailure=" + mavenFailure.message()
                    + "; upgrade was skipped and dependencies were replanned with existing versions"));
        }
        return new ParentUpgradeSimulationResult(true, fallback.projects(), fallback.decisions(),
                distinct(warnings), List.of(), fallback.effectivePomCount());
    }

    private ParentUpgradeSimulationResult simulateAttempt(ParentUpgradeSimulationRequest request,
                                                           PlanningReplanner replanner,
                                                           List<StrategyDecision> parentChanges,
                                                           boolean replanWithoutEdits) {
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        if (replanner == null) errors.add(issue("PARENT_REPLAN_FAILED", "replanner is required"));
        List<Edit> edits = normalizeEdits(parentChanges, request.repository(), errors);
        Map<String, PlanningProject> projectsById = new LinkedHashMap<>();
        request.projects().forEach(project -> projectsById.putIfAbsent(project.projectId(), project));
        Set<String> affectedProjectIds = affectedProjects(parentChanges, projectsById, errors);
        if (!errors.isEmpty()) return failure(request, warnings, errors, 0);
        if (edits.isEmpty()) {
            if (replanWithoutEdits) {
                try {
                    StrategyResolution replanned = replanner.replan(request.projects());
                    if (replanned == null) throw new IllegalStateException("Replanner returned no result");
                    warnings.addAll(replanned.warnings());
                    errors.addAll(replanned.errors());
                    if (!errors.isEmpty()) return failure(request, warnings, errors, 0);
                    return new ParentUpgradeSimulationResult(true, request.projects(),
                            replanned.decisions().stream()
                                    .filter(item -> item.strategy() != PlanningStrategy.UPGRADE_PARENT).toList(),
                            warnings, List.of(), 0);
                } catch (RuntimeException exception) {
                    errors.add(issue("PARENT_REPLAN_FAILED", safeMessage(exception)));
                    return failure(request, warnings, errors, 0);
                }
            }
            return new ParentUpgradeSimulationResult(true, request.projects(),
                    request.proposals().stream().filter(item -> item.strategy() != PlanningStrategy.UPGRADE_PARENT).toList(),
                    warnings, errors, 0);
        }

        Path repository = request.repository().toAbsolutePath().normalize();
        Map<Path, byte[]> originals = new LinkedHashMap<>();
        List<Path> outputs = new ArrayList<>();
        Map<String, PlanningProject> updatedById = new LinkedHashMap<>(projectsById);
        int effectivePomCount = 0;
        StrategyResolution replanned = null;
        try {
            files.createDirectories(request.probeDirectory());
            for (Edit edit : edits) {
                Path pom = edit.project().pomPath().toAbsolutePath().normalize();
                if (!pom.startsWith(repository)) throw new IllegalArgumentException(
                        "Parent/BOM edit is outside repository: " + pom);
                originals.putIfAbsent(pom, files.readBytes(pom));
                PomChange change = editor.prepare(edit.request());
                if (change.changed()) files.writeBytes(pom, change.changedContent().getBytes(StandardCharsets.UTF_8));
            }

            int projectIndex = 0;
            int projectTotal = affectedProjectIds.size();
            for (String projectId : affectedProjectIds) {
                projectIndex++;
                PlanningProject project = projectsById.get(projectId);
                LOG.info("Parent/BOM replan effective POM ({}/{}) project={}",
                        projectIndex, projectTotal, projectId);
                Path output = request.probeDirectory().resolve("effective-pom-parent-" + UUID.randomUUID() + ".xml");
                outputs.add(output);
                MavenExecutionResult result;
                try {
                    result = maven.generateEffectivePom(new MavenEffectivePomRequest(project.pomPath(), output));
                } catch (RuntimeException exception) {
                    throw new MavenReplanException(projectId, safeMessage(exception));
                }
                if (!result.successful()) throw new MavenReplanException(projectId,
                        "Maven failed to regenerate effective POM: " + result.processResult().stderr());
                // The effective model reflects the temporary parent upgrade, but plan items
                // must remain guarded by the source POM hash that exists before applying the plan.
                EffectivePom.Metadata metadata = new EffectivePom.Metadata(project.effectivePom().metadata().hash(),
                        files.lastModified(project.pomPath()));
                List<EffectivePom.PomSource> chain = updatePomChain(project.effectivePom().pomChain(),
                        decisionsForProject(projectId, parentChanges));
                EffectivePom effectivePom = parser.parseModel(output, metadata, chain);
                updatedById.put(projectId, new PlanningProject(project.projectId(), project.pomPath(),
                        effectivePom, project.editable()));
                effectivePomCount++;
            }

            List<PlanningProject> updatedProjects = request.projects().stream()
                    .map(project -> updatedById.get(project.projectId())).toList();
            replanned = replanner.replan(updatedProjects);
            if (replanned == null) throw new IllegalStateException("Replanner returned no result");
            warnings.addAll(replanned.warnings());
            errors.addAll(replanned.errors());
        } catch (MavenReplanException exception) {
            errors.add(issue("PARENT_REPLAN_MAVEN_FAILED", "projectId=" + exception.projectId
                    + " reason=" + exception.getMessage()));
        } catch (RuntimeException exception) {
            errors.add(issue("PARENT_REPLAN_FAILED", safeMessage(exception)));
        } finally {
            List<Map.Entry<Path, byte[]>> restore = new ArrayList<>(originals.entrySet());
            java.util.Collections.reverse(restore);
            for (Map.Entry<Path, byte[]> entry : restore) {
                try { files.writeBytes(entry.getKey(), entry.getValue()); }
                catch (RuntimeException exception) {
                    errors.add(issue("POM_RESTORE_FAILED", "pomPath=" + entry.getKey()
                            + " message=" + safeMessage(exception)));
                }
            }
            for (Path output : outputs) {
                try { files.deleteIfExists(output); }
                catch (RuntimeException exception) {
                    errors.add(issue("PARENT_REPLAN_OUTPUT_CLEANUP_FAILED", "path=" + output
                            + " message=" + safeMessage(exception)));
                }
            }
        }

        if (!errors.isEmpty()) return failure(request, warnings, errors, effectivePomCount);
        List<StrategyDecision> decisions = new ArrayList<>(mergeParentChanges(parentChanges));
        if (replanned != null) replanned.decisions().stream()
                .filter(item -> item.strategy() != PlanningStrategy.UPGRADE_PARENT).forEach(decisions::add);
        for (StrategyDecision decision : parentChanges) warnings.addAll(decision.warnings());
        return new ParentUpgradeSimulationResult(true, new ArrayList<>(updatedById.values()), decisions,
                distinct(warnings), List.of(), effectivePomCount);
    }

    private List<Edit> normalizeEdits(List<StrategyDecision> decisions, Path repository, List<PlanIssue> errors) {
        Map<String, Edit> unique = new LinkedHashMap<>();
        Map<String, StrategyDecision> targets = new LinkedHashMap<>();
        for (StrategyDecision decision : decisions) {
            if (decision.targetProject() == null || decision.artifact() == null
                    || blank(decision.currentVersion()) || blank(decision.targetVersion())) {
                errors.add(issue("INVALID_PARENT_UPGRADE", "parent upgrade decision is incomplete"));
                continue;
            }
            String element = decision.targetElements().isEmpty()
                    ? "/project/parent/version" : decision.targetElements().getFirst();
            String targetKey = decision.targetProject().pomPath().toAbsolutePath().normalize() + "|"
                    + decision.artifact().groupId() + ":" + decision.artifact().artifactId() + "|" + element;
            StrategyDecision previous = targets.putIfAbsent(targetKey, decision);
            if (previous != null && (!previous.targetVersion().equals(decision.targetVersion())
                    || !previous.currentVersion().equals(decision.currentVersion()))) {
                errors.add(issue("PARENT_UPGRADE_CONFLICT", "source=" + decision.artifact().groupId() + ":"
                        + decision.artifact().artifactId() + " has conflicting target versions "
                        + previous.targetVersion() + " and " + decision.targetVersion()));
                continue;
            }
            Path pom = decision.targetProject().pomPath();
            if (!pom.toAbsolutePath().normalize().startsWith(repository.toAbsolutePath().normalize())) {
                errors.add(issue("PARENT_UPGRADE_NOT_EDITABLE", "pomPath=" + pom + " is outside repository"));
                continue;
            }
            boolean bomImport = "BOM".equalsIgnoreCase(decision.details().get("editKind"))
                    || element.contains("dependencyManagement");
            boolean bomProperty = bomImport && decision.details().get("editPropertyName") != null;
            String strategy = bomProperty ? "PROPERTY" : bomImport ? "DEPENDENCY_MANAGEMENT" : "UPGRADE_PARENT";
            PomEditRequest edit = new PomEditRequest(pom, strategy, decision.artifact().groupId(),
                    decision.artifact().artifactId(), decision.details().getOrDefault("editCurrentExpression",
                            decision.currentVersion()), decision.targetVersion(), bomProperty
                                    ? decision.details().get("editPropertyName") : null,
                    bomImport && !bomProperty ? "import" : null, bomImport && !bomProperty ? "pom" : null, null, "ADD_OR_UPDATE",
                    decision.details(), null);
            unique.putIfAbsent(targetKey, new Edit(decision.targetProject(), edit));
        }
        return List.copyOf(unique.values());
    }

    private static Set<String> affectedProjects(List<StrategyDecision> decisions,
                                                Map<String, PlanningProject> projects,
                                                List<PlanIssue> errors) {
        Set<String> result = new LinkedHashSet<>();
        for (StrategyDecision decision : decisions) {
            for (var occurrence : decision.occurrences()) {
                if (!projects.containsKey(occurrence.projectId())) errors.add(issue("PARENT_REPLAN_PROJECT_NOT_FOUND",
                        "projectId=" + occurrence.projectId() + " source=" + decision.artifact().groupId()
                                + ":" + decision.artifact().artifactId()));
                else result.add(occurrence.projectId());
            }
            if ("BOM".equalsIgnoreCase(decision.details().get("editKind"))) {
                for (PlanningProject project : projects.values()) {
                    boolean consumesBom = java.util.stream.Stream.concat(project.effectivePom().dependencies().stream(),
                                    project.effectivePom().dependencyManagement().stream())
                            .map(EffectivePom.Dependency::versionLocation)
                            .filter(Objects::nonNull)
                            .map(EffectivePom.VersionLocation::artifact)
                            .filter(Objects::nonNull)
                            .anyMatch(origin -> origin.startsWith(decision.artifact().groupId() + ":"
                                    + decision.artifact().artifactId() + ":"));
                    if (consumesBom) result.add(project.projectId());
                }
            }
        }
        if (result.isEmpty()) decisions.stream().map(StrategyDecision::targetProject)
                .filter(Objects::nonNull).map(PlanningProject::projectId)
                .filter(projects::containsKey).forEach(result::add);
        return result;
    }

    private static List<StrategyDecision> mergeParentChanges(List<StrategyDecision> changes) {
        Map<String, StrategyDecision> merged = new LinkedHashMap<>();
        for (StrategyDecision item : changes) {
            String key = item.targetProject().pomPath().toAbsolutePath().normalize() + "|"
                    + item.artifact().groupId() + ":" + item.artifact().artifactId() + "|"
                    + String.join(",", item.targetElements()) + "|" + item.targetVersion();
            StrategyDecision previous = merged.get(key);
            if (previous == null) { merged.put(key, item); continue; }
            List<String> libraries = new ArrayList<>(previous.affectedLibraries());
            libraries.addAll(item.affectedLibraries());
            List<String> cves = new ArrayList<>(previous.affectedCves());
            cves.addAll(item.affectedCves());
            List<pl.sca.fix.core.report.DependencyTreeOccurrence> occurrences = new ArrayList<>(previous.occurrences());
            occurrences.addAll(item.occurrences());
            merged.put(key, new StrategyDecision(previous.strategy(), previous.targetProject(), previous.artifact(),
                    previous.currentVersion(), previous.targetVersion(), previous.targetElements(), previous.propertyName(),
                    previous.sourceSection(), distinct(libraries), distinct(cves), distinctOccurrences(occurrences),
                    previous.details(), previous.warnings()));
        }
        return List.copyOf(merged.values());
    }

    private static List<StrategyDecision> decisionsForProject(String projectId, List<StrategyDecision> decisions) {
        return decisions.stream().filter(item -> item.occurrences().stream()
                        .anyMatch(occurrence -> occurrence.projectId().equals(projectId))).toList();
    }

    private static List<EffectivePom.PomSource> updatePomChain(List<EffectivePom.PomSource> original,
                                                                List<StrategyDecision> decisions) {
        return original.stream().map(source -> {
            StrategyDecision matching = decisions.stream().filter(item ->
                            item.artifact().groupId().equals(source.groupId())
                                    && item.artifact().artifactId().equals(source.artifactId())
                                    && item.currentVersion().equals(source.version()))
                    .findFirst().orElse(null);
            return matching == null ? source : new EffectivePom.PomSource(source.groupId(), source.artifactId(),
                    matching.targetVersion(), source.pomPath(), source.hash(), source.lastModified(), source.local());
        }).toList();
    }

    private static <T> List<T> distinct(List<T> values) { return List.copyOf(new LinkedHashSet<>(values)); }

    private static List<pl.sca.fix.core.report.DependencyTreeOccurrence> distinctOccurrences(
            List<pl.sca.fix.core.report.DependencyTreeOccurrence> values) {
        Map<String, pl.sca.fix.core.report.DependencyTreeOccurrence> unique = new LinkedHashMap<>();
        values.forEach(item -> unique.putIfAbsent(item.projectId() + "|" + item.pathId(), item));
        return List.copyOf(unique.values());
    }

    private static ParentUpgradeSimulationResult failure(ParentUpgradeSimulationRequest request,
            List<PlanIssue> warnings, List<PlanIssue> errors, int effectivePomCount) {
        return new ParentUpgradeSimulationResult(false, request.projects(), List.of(), distinct(warnings),
                distinct(errors), effectivePomCount);
    }

    private static PlanIssue issue(String reason, String message) { return new PlanIssue(reason, message); }
    private static boolean isBomUpgrade(StrategyDecision decision) {
        return "BOM".equalsIgnoreCase(decision.details().get("editKind"))
                || decision.targetElements().stream().anyMatch(element -> element.contains("dependencyManagement"));
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static String safeMessage(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private record Edit(PlanningProject project, PomEditRequest request) { }
    private static final class MavenReplanException extends RuntimeException {
        private final String projectId;

        private MavenReplanException(String projectId, String message) {
            super(message);
            this.projectId = projectId;
        }
    }
}
