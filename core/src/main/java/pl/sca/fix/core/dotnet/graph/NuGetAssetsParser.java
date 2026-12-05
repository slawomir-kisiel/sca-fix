package pl.sca.fix.core.dotnet.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import pl.sca.fix.core.port.FileSystemPort;

/** Parses the stable project.assets.json sections used for planning. */
public final class NuGetAssetsParser {
    private final FileSystemPort files;
    private final ObjectMapper mapper = new ObjectMapper();

    public NuGetAssetsParser(FileSystemPort files) { this.files = files; }

    public NuGetDependencyGraph parse(Path assetsPath) {
        try {
            JsonNode root = mapper.readTree(files.readBytes(assetsPath));
            JsonNode targets = required(root, "targets");
            JsonNode frameworks = required(root, "project").path("frameworks");
            JsonNode libraries = root.path("libraries");
            List<NuGetDependencyGraph.Occurrence> occurrences = new ArrayList<>();
            for (var framework : targets.properties()) {
                Set<String> direct = directPackages(frameworks.path(framework.getKey()));
                for (var library : framework.getValue().properties()) {
                    String[] coordinate = splitCoordinate(library.getKey());
                    if (coordinate == null) continue;
                    String id = coordinate[0], version = coordinate[1];
                    if (!direct.contains(id)) continue;
                    boolean project = "project".equals(libraries.path(library.getKey()).path("type").asText());
                    collect(framework.getValue(), library.getValue(), id, version, framework.getKey(), direct.contains(id), project,
                            List.of(id), occurrences, new HashSet<>());
                }
            }
            Map<String, List<NuGetDependencyGraph.Occurrence>> index = new LinkedHashMap<>();
            for (var occurrence : occurrences) index.computeIfAbsent(occurrence.packageId(), ignored -> new ArrayList<>()).add(occurrence);
            return new NuGetDependencyGraph(assetsPath, files.sha256(assetsPath), occurrences, index);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Unable to parse assets file " + assetsPath, exception);
        }
    }

    private void collect(JsonNode targetRoot, JsonNode node, String id, String version, String framework, boolean direct, boolean project,
                         List<String> path, List<NuGetDependencyGraph.Occurrence> result, Set<String> visited) {
        String key = framework + "|" + id + "/" + version + "|" + String.join("/", path);
        if (!visited.add(key)) return;
        result.add(new NuGetDependencyGraph.Occurrence(id, version, framework, direct, project, path));
        JsonNode dependencies = node.path("dependencies");
        dependencies.fields().forEachRemaining(entry -> {
            String childId = entry.getKey();
            String range = entry.getValue().asText();
            String childVersion = resolveVersion(node, childId, range);
            if (childVersion != null) collect(targetRoot, targetRoot.path(childId + "/" + childVersion), childId, childVersion,
                    framework, false, false, append(path, childId), result, visited);
        });
    }

    private static String resolveVersion(JsonNode node, String id, String range) {
        if (range == null || range.isBlank()) return null;
        int slash = range.lastIndexOf('/');
        if (slash >= 0) return range.substring(slash + 1);
        String normalized = range.replace("[", "").replace(")", "").replace("]", "");
        int comma = normalized.indexOf(',');
        return (comma >= 0 ? normalized.substring(0, comma) : normalized).trim();
    }

    private static Set<String> directPackages(JsonNode framework) {
        Set<String> result = new HashSet<>();
        framework.path("dependencies").fieldNames().forEachRemaining(result::add);
        return result;
    }

    private static JsonNode required(JsonNode root, String name) {
        JsonNode node = root.path(name);
        if (node.isMissingNode() || !node.isObject()) throw new IllegalArgumentException("Missing assets section: " + name);
        return node;
    }

    private static String[] splitCoordinate(String value) {
        int slash = value.lastIndexOf('/');
        if (slash < 1 || slash == value.length() - 1) return null;
        return new String[]{value.substring(0, slash), value.substring(slash + 1)};
    }

    private static List<String> append(List<String> path, String value) {
        List<String> result = new ArrayList<>(path); result.add(value); return result;
    }
}
