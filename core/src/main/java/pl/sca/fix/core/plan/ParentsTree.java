package pl.sca.fix.core.plan;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.port.FileSystemPort;

/**
 * One repository-wide, shared tree of Maven parents and imported BOMs.
 * Coordinates are intentionally versionless; the project model guarantees one
 * version for a coordinate within a repository. Versions are kept on edges and
 * nodes for the boundary decision.
 */
public final class ParentsTree {
    private final Map<String, ParentTreeNode> nodes;

    private ParentsTree(Map<String, ParentTreeNode> nodes) {
        this.nodes = Map.copyOf(nodes);
    }

    public static ParentsTree build(List<PlanningProject> projects, Path repository,
                                    PomSourceModelReader sourceReader, FileSystemPort files) {
        Objects.requireNonNull(repository, "repository must not be null");
        Objects.requireNonNull(sourceReader, "sourceReader must not be null");
        Objects.requireNonNull(files, "files must not be null");
        Path root = repository.toAbsolutePath().normalize();
        Map<String, PlanningProject> local = new LinkedHashMap<>();
        for (PlanningProject project : projects == null ? List.<PlanningProject>of() : projects)
            local.putIfAbsent(coordinates(project.effectivePom()), project);
        Builder builder = new Builder(root, local, sourceReader, files);
        for (PlanningProject project : local.values()) builder.ensureLocal(project);
        return new ParentsTree(builder.nodes.entrySet().stream()
                .collect(LinkedHashMap::new, (result, entry) -> result.put(entry.getKey(), entry.getValue().node()),
                        Map::putAll));
    }

    public Map<String, ParentTreeNode> nodes() { return nodes; }

    public ParentTreeNode node(String id) { return nodes.get(id); }

    /** Finds the first external node on the path from a local project to target. */
    public Boundary boundary(String projectId, String targetId) {
        ParentTreeNode root = nodes.get(projectId);
        if (root == null || targetId == null) return null;
        List<ParentTreeNode> path = new ArrayList<>();
        if (!findPath(root, targetId, new LinkedHashSet<>(), path)) return null;
        for (int index = 1; index < path.size(); index++) {
            ParentTreeNode current = path.get(index);
            if (current.external()) {
                ParentTreeNode previous = path.get(index - 1);
                return new Boundary(previous, current, path);
            }
        }
        return null;
    }

    private static boolean findPath(ParentTreeNode current, String target, Set<String> visited,
                                    List<ParentTreeNode> path) {
        if (!visited.add(current.id())) return false;
        path.add(current);
        if (current.id().equals(target)) return true;
        if (current.parent() != null && findPath(current.parent(), target, visited, path)) return true;
        for (ParentTreeNode bom : current.boms()) if (findPath(bom, target, visited, path)) return true;
        path.remove(path.size() - 1);
        return false;
    }

    public record Boundary(ParentTreeNode localProject, ParentTreeNode externalNode,
                           List<ParentTreeNode> path) {
        public Boundary {
            path = List.copyOf(path);
        }
    }

    public record ParentTreeNode(String id, boolean external, String version, String parentVersion,
                                 ParentTreeNode parent, List<ParentTreeNode> boms, Set<String> ancestors) {
        public ParentTreeNode {
            boms = List.copyOf(boms == null ? List.of() : boms);
            ancestors = Set.copyOf(ancestors == null ? Set.of() : ancestors);
        }

        public String groupId() {
            int separator = id.indexOf(':');
            return separator < 0 ? id : id.substring(0, separator);
        }

        public String artifactId() {
            int separator = id.indexOf(':');
            return separator < 0 ? "" : id.substring(separator + 1);
        }
    }

    private static final class Builder {
        private final Path repository;
        private final Map<String, PlanningProject> local;
        private final PomSourceModelReader sourceReader;
        private final FileSystemPort files;
        private final Map<String, MutableNode> nodes = new LinkedHashMap<>();
        private final Set<String> building = new LinkedHashSet<>();

        private Builder(Path repository, Map<String, PlanningProject> local,
                        PomSourceModelReader sourceReader, FileSystemPort files) {
            this.repository = repository;
            this.local = local;
            this.sourceReader = sourceReader;
            this.files = files;
        }

        private MutableNode ensureLocal(PlanningProject project) {
            String id = coordinates(project.effectivePom());
            MutableNode node = nodes.computeIfAbsent(id,
                    ignored -> new MutableNode(id, false, project.effectivePom().version()));
            if (building.add(id)) {
                EffectivePom.Dependency parent = project.effectivePom().parent();
                if (parent != null) {
                    node.parent = ensure(parent.groupId(), parent.artifactId(), parent.version());
                }
                addBoms(node, sourceReader.read(project.pomPath()));
                finish(node);
                building.remove(id);
            }
            return node;
        }

        private MutableNode ensure(String groupId, String artifactId, String version) {
            String id = groupId + ":" + artifactId;
            PlanningProject project = local.get(id);
            if (project != null) return ensureLocal(project);
            MutableNode node = nodes.computeIfAbsent(id, ignored -> new MutableNode(id, true, version));
            if (node.version == null) node.version = version;
            if (building.add(id)) {
                Path pom = externalPom(groupId, artifactId, node.version);
                if (pom != null && files.exists(pom)) {
                    PomSourceModelReader.Model model = sourceReader.read(pom);
                    String parentVersion = resolve(model, model.parentVersion(), model.properties());
                    if (model.parentGroupId() != null && model.parentArtifactId() != null)
                        node.parent = ensure(model.parentGroupId(), model.parentArtifactId(), parentVersion);
                    addBoms(node, model);
                }
                finish(node);
                building.remove(id);
            }
            return node;
        }

        private void addBoms(MutableNode node, PomSourceModelReader.Model model) {
            for (PomSourceModelReader.DependencyDefinition dependency : model.dependencies()) {
                if (dependency.section() != VersionSource.SourceSection.DEPENDENCY_MANAGEMENT
                        || !"pom".equalsIgnoreCase(dependency.type())
                        || !"import".equalsIgnoreCase(dependency.scope())
                        || dependency.groupId() == null || dependency.artifactId() == null) continue;
                String version = resolve(model, dependency.version(), model.properties());
                node.boms.add(ensure(dependency.groupId(), dependency.artifactId(), version));
            }
        }

        private void finish(MutableNode node) {
            LinkedHashSet<String> ancestors = new LinkedHashSet<>();
            if (node.parent != null) {
                ancestors.add(node.parent.id);
                ancestors.addAll(node.parent.ancestors);
            }
            for (MutableNode bom : node.boms) {
                ancestors.add(bom.id);
                ancestors.addAll(bom.ancestors);
            }
            node.ancestors = ancestors;
        }

        private Path externalPom(String groupId, String artifactId, String version) {
            if (version == null || version.isBlank()) return null;
            Path localRepository = Path.of(System.getProperty("maven.repo.local",
                    Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
            return localRepository.resolve(groupId.replace('.', File.separatorChar)).resolve(artifactId)
                    .resolve(version).resolve(artifactId + "-" + version + ".pom").toAbsolutePath().normalize();
        }

        private static String resolve(PomSourceModelReader.Model model, String expression,
                                      Map<String, PomSourceModelReader.PropertyDefinition> properties) {
            if (expression == null) return null;
            String value = expression.trim();
            if (value.matches("\\$\\{[^{}]+}")) {
                PomSourceModelReader.PropertyDefinition property = properties.get(value.substring(2, value.length() - 1));
                return property == null ? value : property.value();
            }
            return value;
        }
    }

    private static final class MutableNode {
        private final String id;
        private final boolean external;
        private String version;
        private String parentVersion;
        private MutableNode parent;
        private final List<MutableNode> boms = new ArrayList<>();
        private Set<String> ancestors = new LinkedHashSet<>();

        private MutableNode(String id, boolean external, String version) {
            this.id = id;
            this.external = external;
            this.version = version;
        }

        private ParentTreeNode node() {
            return new ParentTreeNode(id, external, version, parent == null ? null : parent.version,
                    parent == null ? null : parent.node(), boms.stream().map(MutableNode::node).toList(), ancestors);
        }
    }

    private static String coordinates(EffectivePom pom) {
        return pom.groupId() + ":" + pom.artifactId();
    }
}
