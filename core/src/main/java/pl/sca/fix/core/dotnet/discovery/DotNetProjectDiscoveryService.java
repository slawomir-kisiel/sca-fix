package pl.sca.fix.core.dotnet.discovery;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.GitPort;

/** Discovers tracked .NET projects and the repository configuration files that affect them. */
public final class DotNetProjectDiscoveryService {
    private static final Set<String> CONFIG_NAMES = Set.of("global.json", "NuGet.config",
            "Directory.Packages.props", "Directory.Build.props", "Directory.Build.targets");
    private final GitPort git;
    private final FileSystemPort fileSystem;

    public DotNetProjectDiscoveryService(GitPort git, FileSystemPort fileSystem) {
        this.git = git;
        this.fileSystem = fileSystem;
    }

    public DotNetDiscoveryResult discover(DotNetDiscoveryRequest request) {
        Path root = request.repositoryRoot();
        List<Path> tracked = git.trackedFiles(root).stream().map(Path::normalize)
                .filter(path -> !path.isAbsolute() && !path.startsWith(".."))
                .distinct().sorted().toList();
        List<Path> projectPaths = tracked.stream().filter(DotNetProjectDiscoveryService::isProjectFile)
                .filter(path -> matchesAny(path, request.selectors())).toList();
        Map<Path, DotNetProject> byPath = new LinkedHashMap<>();
        List<Path> unsupported = new ArrayList<>();
        for (Path path : projectPaths) {
            if (!path.toString().endsWith(".csproj")) { unsupported.add(path); continue; }
            byPath.put(path, parse(root, path, tracked));
        }
        closeOverProjectReferences(root, tracked, byPath, unsupported);
        List<DotNetProject> projects = byPath.values().stream()
                .sorted(Comparator.comparing(DotNetProject::projectPath)).toList();
        List<Path> configs = tracked.stream().filter(DotNetProjectDiscoveryService::isConfigurationFile).toList();
        return new DotNetDiscoveryResult(projects, configs, unsupported.stream().distinct().sorted().toList());
    }

    private void closeOverProjectReferences(Path root, List<Path> tracked, Map<Path, DotNetProject> projects,
                                            List<Path> unsupported) {
        Deque<Path> queue = new ArrayDeque<>(projects.keySet());
        while (!queue.isEmpty()) {
            Path current = queue.removeFirst();
            for (Path reference : projects.get(current).projectReferences()) {
                if (projects.containsKey(reference)) continue;
                if (!tracked.contains(reference)) continue;
                if (!reference.toString().endsWith(".csproj")) { unsupported.add(reference); continue; }
                projects.put(reference, parse(root, reference, tracked));
                queue.addLast(reference);
            }
        }
    }

    private DotNetProject parse(Path root, Path projectPath, List<Path> tracked) {
        Document document = document(root.resolve(projectPath));
        Element project = document.getDocumentElement();
        String fileName = projectPath.getFileName().toString();
        String projectName = fileName.substring(0, fileName.lastIndexOf('.'));
        String assemblyName = text(project, "AssemblyName");
        String targetFramework = text(project, "TargetFramework");
        String targetFrameworks = text(project, "TargetFrameworks");
        List<String> tfms = new ArrayList<>();
        if (targetFramework != null) tfms.add(targetFramework);
        if (targetFrameworks != null) for (String value : targetFrameworks.split(";")) if (!value.isBlank()) tfms.add(value.trim());
        List<Path> references = new ArrayList<>();
        NodeList nodes = project.getElementsByTagName("ProjectReference");
        for (int i = 0; i < nodes.getLength(); i++) {
            String include = ((Element) nodes.item(i)).getAttribute("Include")
                    .replace('\\', '/');
            if (include.isBlank()) continue;
            Path resolved = projectPath.getParent() == null ? Path.of(include) : projectPath.getParent().resolve(include);
            references.add(resolved.normalize());
        }
        List<Path> configurations = influencingConfigs(projectPath, tracked);
        return new DotNetProject(projectPath, projectName, assemblyName, tfms, references, configurations, true);
    }

    private List<Path> influencingConfigs(Path project, List<Path> tracked) {
        Set<Path> result = new LinkedHashSet<>();
        Path directory = project.getParent();
        while (true) {
            for (String name : CONFIG_NAMES) {
                Path candidate = directory == null ? Path.of(name) : directory.resolve(name);
                if (tracked.contains(candidate)) result.add(candidate);
            }
            if (directory == null) break;
            directory = directory.getParent();
        }
        return result.stream().sorted().toList();
    }

    private Document document(Path path) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(fileSystem.readBytes(path)));
        } catch (Exception exception) {
            throw new IllegalArgumentException("Unable to parse .NET project " + path, exception);
        }
    }

    private static String text(Element root, String name) {
        NodeList nodes = root.getElementsByTagName(name);
        if (nodes.getLength() == 0) return null;
        String value = nodes.item(0).getTextContent();
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static boolean isProjectFile(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        return name.endsWith(".csproj") || name.endsWith(".fsproj") || name.endsWith(".vbproj");
    }

    private static boolean isConfigurationFile(Path path) {
        return CONFIG_NAMES.contains(path.getFileName().toString())
                || path.getFileName().toString().toLowerCase().endsWith(".sln")
                || path.getFileName().toString().toLowerCase().endsWith(".slnx");
    }

    private static boolean matchesAny(Path path, List<String> selectors) {
        String value = path.toString().replace('\\', '/');
        for (String selector : selectors) {
            String pattern = selector.trim().replace('\\', '/');
            if (pattern.equals("*")) return true;
            if (globMatches(pattern, value) || globMatches(pattern, path.getFileName().toString())) return true;
        }
        return false;
    }

    private static boolean globMatches(String pattern, String value) {
        String regex = pattern.replace(".", "\\.").replace("**", ".*").replace("*", "[^/]*");
        return value.matches(regex);
    }
}
