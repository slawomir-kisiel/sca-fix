package pl.sca.fix.core.report;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.sca.fix.core.maven.DependencyTree;
import pl.sca.fix.core.maven.DependencyTreeNode;

public final class CorrelationService {
    private static final Logger LOG = LoggerFactory.getLogger(CorrelationService.class);

    public CorrelationResult correlate(CanonicalScanReport report, List<ProjectTree> analysisProjects,
                                       UpdateLevel updateLevel) {
        if (report == null) throw new IllegalArgumentException("Report is required");
        if (updateLevel == null) updateLevel = UpdateLevel.MINOR;
        List<CorrelationEntry> entries = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (VulnerableLibrary library : report.vulnerableLibraries()) {
            List<DependencyTreeOccurrence> occurrences = new ArrayList<>();
            List<String> entryWarnings = new ArrayList<>();
            for (ProjectTree project : analysisProjects == null ? List.<ProjectTree>of() : analysisProjects) {
                collect(library, project, occurrences, warnings, entryWarnings);
            }
            occurrences.sort(Comparator.comparing(DependencyTreeOccurrence::projectId)
                    .thenComparing(DependencyTreeOccurrence::pathId));
            CorrelationStatus status = occurrences.isEmpty() ? CorrelationStatus.ORPHAN
                    : occurrences.size() == 1 ? CorrelationStatus.MATCHED : CorrelationStatus.AMBIGUOUS;
            entries.add(new CorrelationEntry(key(library), status, occurrences, entryWarnings));
        }
        return new CorrelationResult(1, entries, warnings.stream().distinct().toList(), List.of());
    }

    private void collect(VulnerableLibrary library, ProjectTree project,
                         List<DependencyTreeOccurrence> occurrences, List<String> warnings,
                         List<String> entryWarnings) {
        String key = library.groupId() + ':' + library.artifactId();
        List<String> nodeIds = project.tree().references().getOrDefault(key, List.of());
        Map<String, DependencyTreeNode> nodes = index(project.tree());
        for (String nodeId : nodeIds) {
            DependencyTreeNode node = nodes.get(nodeId);
            if (node == null) { warnings.add("Invalid dependency tree node: " + project.projectId() + '/' + nodeId); continue; }
            String resolvedVersion = node.coordinate().version();
            if (library.version().equals(resolvedVersion)) {
                LOG.info("Correlation library={} reportedVersion={} resolvedVersion={} project={} occurrencePath={} result=EXACT_MATCH",
                        key, library.version(), resolvedVersion, project.projectId(), project.projectId() + '/' + nodeId);
                occurrences.add(new DependencyTreeOccurrence(project.projectId(), project.projectId() + '/' + nodeId,
                        nodeId, node.depth(), previous(nodeId), resolvedVersion, "DEPENDENCY"));
                continue;
            }
            String mismatch = "library=" + key + " reportedVersion=" + library.version()
                    + " resolvedVersion=" + resolvedVersion + " project=" + project.projectId()
                    + " occurrencePath=" + project.projectId() + '/' + nodeId;
            LOG.info("Correlation {} result=REJECTED reason=no explicit vulnerability range", mismatch);
            String warning = "REPORT_VERSION_MISMATCH: " + mismatch;
            warnings.add(warning);
            entryWarnings.add(warning);
        }
    }

    private static Map<String, DependencyTreeNode> index(DependencyTree tree) {
        Map<String, DependencyTreeNode> result = new LinkedHashMap<>();
        for (DependencyTreeNode child : tree.root().children()) collect(child, result);
        return result;
    }

    private static void collect(DependencyTreeNode node, Map<String, DependencyTreeNode> index) {
        index.put(node.nodeId(), node);
        node.children().forEach(child -> collect(child, index));
    }

    private static String previous(String nodeId) {
        int separator = nodeId.lastIndexOf('.');
        return separator < 0 ? null : nodeId.substring(0, separator);
    }

    private static String key(VulnerableLibrary library) {
        return library.groupId() + ':' + library.artifactId() + ':' + library.version();
    }
}
