package pl.sca.fix.core.plan;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import pl.sca.fix.core.maven.DependencyTree;
import pl.sca.fix.core.maven.DependencyTreeNode;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.EffectivePomParser;
import pl.sca.fix.core.maven.JsonDependencyTreeParser;
import pl.sca.fix.core.maven.MavenVersionComparator;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenDependencyTreeRequest;
import pl.sca.fix.core.port.MavenEffectivePomRequest;
import pl.sca.fix.core.port.MavenExecutionResult;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.report.DependencyTreeOccurrence;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.VulnerableLibrary;

/**
 * Tests a direct dependency upgrade in an isolated temporary edit and restores
 * every source POM before returning.
 */
public final class DirectDependencySimulator {
    private final FileSystemPort files;
    private final MavenPort maven;
    private final PomEditor editor;
    private final EffectivePomParser effectivePomParser;
    private final JsonDependencyTreeParser dependencyTreeParser;

    public DirectDependencySimulator(FileSystemPort files, MavenPort maven) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.maven = Objects.requireNonNull(maven, "maven must not be null");
        this.editor = new PomEditor(files);
        this.effectivePomParser = new EffectivePomParser(files);
        this.dependencyTreeParser = new JsonDependencyTreeParser(new com.fasterxml.jackson.databind.ObjectMapper(), files);
    }

    public DirectDependencySimulationResult simulate(List<StrategyDecision> proposals,
            PlanningProject analyzedProject, ProjectTree originalTree, VulnerableLibrary vulnerableLibrary,
            String requiredVersion, Path repository, Path probeDirectory) {
        if (proposals == null || proposals.isEmpty())
            return failure("DIRECT_DEPENDENCY_NOT_AVAILABLE", "No direct dependency proposal was created");
        if (analyzedProject == null || originalTree == null)
            return failure("DIRECT_DEPENDENCY_SIMULATION_FAILED", "Analyzed project tree is required");
        Path root = repository.toAbsolutePath().normalize();
        Map<Path, byte[]> originals = new LinkedHashMap<>();
        List<Path> outputs = new ArrayList<>();
        Map<Path, Path> backups = new LinkedHashMap<>();
        List<PlanIssue> warnings = new ArrayList<>();
        List<PlanIssue> errors = new ArrayList<>();
        DirectDependencySimulationResult result;
        try {
            for (StrategyDecision proposal : proposals) {
                Path pom = proposal.targetProject().pomPath().toAbsolutePath().normalize();
                if (!pom.startsWith(root)) throw new IllegalStateException("Target POM is outside repository: " + pom);
                if (!originals.containsKey(pom)) {
                    byte[] original = files.readBytes(pom);
                    originals.put(pom, original);
                    Path backup = pom.resolveSibling(pom.getFileName() + ".scafix-direct-" + UUID.randomUUID() + ".bak");
                    files.writeBytes(backup, original);
                    backups.put(pom, backup);
                }
                PomChange change = editor.prepare(toEditRequest(proposal));
                if (change.changed()) files.writeBytes(pom, change.changedContent().getBytes(StandardCharsets.UTF_8));
            }
            files.createDirectories(probeDirectory);
            String token = UUID.randomUUID().toString();
            Path effectiveOutput = probeDirectory.resolve("effective-pom-direct-" + token + ".xml");
            Path treeOutput = probeDirectory.resolve("dependency-tree-direct-" + token + ".json");
            outputs.add(effectiveOutput);
            outputs.add(treeOutput);
            MavenExecutionResult effective = maven.generateEffectivePom(
                    new MavenEffectivePomRequest(analyzedProject.pomPath(), effectiveOutput));
            if (!effective.successful()) throw new IllegalStateException("Maven effective-pom failed: "
                    + effective.processResult().stderr());
            MavenExecutionResult tree = maven.generateDependencyTree(
                    new MavenDependencyTreeRequest(analyzedProject.pomPath(), treeOutput, null, false));
            if (!tree.successful()) throw new IllegalStateException("Maven dependency:tree failed: "
                    + tree.processResult().stderr());
            EffectivePom.Metadata metadata = new EffectivePom.Metadata(
                    analyzedProject.effectivePom().metadata().hash(), files.lastModified(analyzedProject.pomPath()));
            EffectivePom updatedPom = effectivePomParser.parseModel(effectiveOutput, metadata,
                    analyzedProject.effectivePom().pomChain());
            DependencyTree updatedTree = dependencyTreeParser.parse(treeOutput);
            boolean resolved = vulnerabilityResolved(updatedTree, vulnerableLibrary, requiredVersion);
            if (!resolved) warnings.add(new PlanIssue("DIRECT_DEPENDENCY_DID_NOT_RESOLVE",
                    "library=" + vulnerableLibrary.groupId() + ":" + vulnerableLibrary.artifactId()
                            + " requiredVersion=" + requiredVersion + " remains in dependency tree"));
            // Parsing both outputs is intentional: it verifies that the temporary edit
            // is valid for Maven and that the resulting model is usable by replanning.
            if (updatedPom.dependencies().isEmpty() && updatedPom.dependencyManagement().isEmpty()) {
                warnings.add(new PlanIssue("DIRECT_DEPENDENCY_EMPTY_EFFECTIVE_POM",
                        "projectId=" + analyzedProject.projectId() + " effective POM contains no dependencies"));
            }
            result = new DirectDependencySimulationResult(true, resolved, warnings, errors);
        } catch (RuntimeException exception) {
            errors.add(new PlanIssue("DIRECT_DEPENDENCY_SIMULATION_FAILED", "projectId="
                    + analyzedProject.projectId() + " message=" + safeMessage(exception)));
            result = new DirectDependencySimulationResult(false, false, warnings, errors);
        } finally {
            List<Map.Entry<Path, byte[]>> restore = new ArrayList<>(originals.entrySet());
            java.util.Collections.reverse(restore);
            for (Map.Entry<Path, byte[]> entry : restore) {
                try { files.writeBytes(entry.getKey(), entry.getValue()); }
                catch (RuntimeException exception) { errors.add(new PlanIssue("POM_RESTORE_FAILED",
                        "pomPath=" + entry.getKey() + " message=" + safeMessage(exception))); }
            }
            for (Path output : outputs) {
                try { files.deleteIfExists(output); }
                catch (RuntimeException exception) { errors.add(new PlanIssue("DIRECT_DEPENDENCY_OUTPUT_CLEANUP_FAILED",
                        "path=" + output + " message=" + safeMessage(exception))); }
            }
            for (Path backup : backups.values()) {
                try { files.deleteIfExists(backup); }
                catch (RuntimeException exception) { errors.add(new PlanIssue("DIRECT_DEPENDENCY_BACKUP_CLEANUP_FAILED",
                        "path=" + backup + " message=" + safeMessage(exception))); }
            }
        }
        List<PlanIssue> allErrors = new ArrayList<>(result.errors());
        errors.stream().filter(issue -> !allErrors.contains(issue)).forEach(allErrors::add);
        if (!allErrors.equals(result.errors()))
            result = new DirectDependencySimulationResult(result.successful() && allErrors.isEmpty(),
                    result.vulnerabilityResolved() && allErrors.isEmpty(), result.warnings(), allErrors);
        return result;
    }

    private PomEditRequest toEditRequest(StrategyDecision decision) {
        return new PomEditRequest(decision.targetProject().pomPath(), decision.strategy().name(),
                decision.artifact().groupId(), decision.artifact().artifactId(), decision.currentVersion(),
                decision.targetVersion(), decision.propertyName(), null, null, null, "ADD_OR_UPDATE",
                decision.details(), null);
    }

    private boolean vulnerabilityResolved(DependencyTree tree, VulnerableLibrary vulnerable, String requiredVersion) {
        String key = vulnerable.groupId() + ":" + vulnerable.artifactId();
        List<String> references = tree.references().get(key);
        if (references == null) return false;
        Map<String, DependencyTreeNode> nodes = new LinkedHashMap<>();
        collect(tree.root(), nodes);
        for (String nodeId : references) {
            DependencyTreeNode node = nodes.get(nodeId);
            if (node == null) continue;
            if (requiredVersion == null || MavenVersionComparator.compareVersions(node.coordinate().version(), requiredVersion) >= 0)
                return true;
        }
        return references.isEmpty();
    }

    private static void collect(DependencyTreeNode node, Map<String, DependencyTreeNode> nodes) {
        if (node.nodeId() != null) nodes.put(node.nodeId(), node);
        node.children().forEach(child -> collect(child, nodes));
    }

    private static DirectDependencySimulationResult failure(String reason, String message) {
        return new DirectDependencySimulationResult(false, false, List.of(), List.of(new PlanIssue(reason, message)));
    }

    private static String safeMessage(Throwable exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}
