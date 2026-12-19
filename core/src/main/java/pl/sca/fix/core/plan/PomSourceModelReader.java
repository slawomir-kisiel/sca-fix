package pl.sca.fix.core.plan;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.time.Instant;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import pl.sca.fix.core.port.FileSystemPort;

/** Reads only source-POM declarations and properties needed to map version provenance. */
public final class PomSourceModelReader {
    private final FileSystemPort files;
    private final boolean cacheEnabled;
    private final Map<Path, CachedModel> cache = new ConcurrentHashMap<>();
    private final LongAdder reads = new LongAdder();
    private final LongAdder parses = new LongAdder();
    private final LongAdder cacheHits = new LongAdder();

    public PomSourceModelReader(FileSystemPort files) { this(files, false); }

    public PomSourceModelReader(FileSystemPort files, boolean cacheEnabled) {
        this.files = files;
        this.cacheEnabled = cacheEnabled;
    }

    public Model read(Path pomPath) {
        reads.increment();
        try {
            Path key = pomPath.toAbsolutePath().normalize();
            if (cacheEnabled) {
                Instant modified = files.lastModified(key);
                CachedModel cached = cache.get(key);
                if (cached != null && cached.lastModified().equals(modified)) {
                    cacheHits.increment();
                    return withPath(cached.model(), pomPath);
                }
                Model parsed = parse(pomPath);
                parses.increment();
                cache.put(key, new CachedModel(modified, parsed));
                return parsed;
            }
            Model parsed = parse(pomPath);
            parses.increment();
            return parsed;
        } catch (Exception exception) {
            throw new IllegalArgumentException("Unable to read source POM " + pomPath + ": "
                    + exception.getMessage(), exception);
        }
    }

    public void clearCache() { cache.clear(); }

    ReadStats stats() { return new ReadStats(reads.sum(), parses.sum(), cacheHits.sum()); }

    private Model parse(Path pomPath) throws Exception {
            XMLInputFactory factory = XMLInputFactory.newFactory();
            set(factory, XMLInputFactory.SUPPORT_DTD, false);
            set(factory, "javax.xml.stream.isSupportingExternalEntities", false);
            set(factory, XMLConstants.ACCESS_EXTERNAL_DTD, "");
            XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(files.readBytes(pomPath)));
            Deque<String> path = new ArrayDeque<>();
            List<DependencyDefinition> dependencies = new ArrayList<>();
            Map<String, PropertyDefinition> properties = new LinkedHashMap<>();
            Map<String, String> parent = new LinkedHashMap<>();
            List<String> modules = new ArrayList<>();
            MutableDependency currentDependency = null;
            String exclusionGroup = null;
            String exclusionArtifact = null;
            String captureName = null;
            String captureScope = null;
            StringBuilder capture = null;
            int captureDepth = -1;

            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = reader.getLocalName();
                    String parentPath = joined(path);
                    path.addLast(name);
                    int depth = path.size();
                    if ("dependency".equals(name) && currentDependency == null
                            && ("/project/dependencies".equals(parentPath)
                            || "/project/dependencyManagement/dependencies".equals(parentPath))) {
                        VersionSource.SourceSection section = "/project/dependencies".equals(parentPath)
                                ? VersionSource.SourceSection.DEPENDENCIES
                                : VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
                        currentDependency = new MutableDependency(section, reader.getLocation().getLineNumber(), depth);
                    } else if (currentDependency != null && "exclusion".equals(name)
                            && parentPath.endsWith("/dependencies/dependency/exclusions")) {
                        exclusionGroup = null;
                        exclusionArtifact = null;
                    } else if (currentDependency != null && exclusionGroup == null
                            && depth == currentDependency.depth + 3 && "groupId".equals(name)
                            && parentPath.endsWith("/exclusions/exclusion")) {
                        captureName = name; captureScope = "exclusionGroup"; capture = new StringBuilder(); captureDepth = depth;
                    } else if (currentDependency != null && exclusionArtifact == null
                            && depth == currentDependency.depth + 3 && "artifactId".equals(name)
                            && parentPath.endsWith("/exclusions/exclusion")) {
                        captureName = name; captureScope = "exclusionArtifact"; capture = new StringBuilder(); captureDepth = depth;
                    } else if (currentDependency != null && depth == currentDependency.depth + 1
                            && isDependencyField(name)) {
                        captureName = name;
                        captureScope = "dependency";
                        capture = new StringBuilder();
                        captureDepth = depth;
                        if ("version".equals(name)) currentDependency.versionLine = reader.getLocation().getLineNumber();
                    } else if ("/project/properties".equals(parentPath)) {
                        captureName = name;
                        captureScope = "property";
                        capture = new StringBuilder();
                        captureDepth = depth;
                        properties.put(name, new PropertyDefinition(name, null, reader.getLocation().getLineNumber()));
                    } else if ("/project/parent".equals(parentPath)
                            && List.of("groupId", "artifactId", "version").contains(name)) {
                        captureName = name;
                        captureScope = "parent";
                        capture = new StringBuilder();
                        captureDepth = depth;
                    } else if ("/project/modules".equals(parentPath) && "module".equals(name)) {
                        captureName = name;
                        captureScope = "module";
                        capture = new StringBuilder();
                        captureDepth = depth;
                    }
                } else if ((event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA)
                        && capture != null) {
                    capture.append(reader.getText());
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String name = reader.getLocalName();
                    int depth = path.size();
                    if (capture != null && depth == captureDepth && name.equals(captureName)) {
                        String value = capture.toString().trim();
                        switch (captureScope) {
                            case "dependency" -> currentDependency.set(captureName, value);
                            case "exclusionGroup" -> exclusionGroup = value;
                            case "exclusionArtifact" -> exclusionArtifact = value;
                            case "property" -> {
                                PropertyDefinition old = properties.get(captureName);
                                properties.put(captureName, new PropertyDefinition(captureName, value, old.line()));
                            }
                            case "parent" -> parent.put(captureName, value);
                            case "module" -> { if (!value.isBlank()) modules.add(value); }
                            default -> { }
                        }
                        captureName = null;
                        captureScope = null;
                        capture = null;
                        captureDepth = -1;
                    }
                    if (currentDependency != null && "exclusion".equals(name)
                            && depth == currentDependency.depth + 2) {
                        if (exclusionGroup != null && exclusionArtifact != null) {
                            currentDependency.exclusions.add(exclusionGroup + ":" + exclusionArtifact);
                        }
                        exclusionGroup = null;
                        exclusionArtifact = null;
                    }
                    if (currentDependency != null && depth == currentDependency.depth && "dependency".equals(name)) {
                        dependencies.add(currentDependency.toDefinition());
                        currentDependency = null;
                    }
                    path.removeLast();
                }
            }
            reader.close();
            return new Model(pomPath, dependencies, properties, parent.get("groupId"),
                    parent.get("artifactId"), parent.get("version"), modules);
    }

    private static Model withPath(Model model, Path pomPath) {
        return model.pomPath().equals(pomPath) ? model : new Model(pomPath, model.dependencies(),
                model.properties(), model.parentGroupId(), model.parentArtifactId(), model.parentVersion(), model.modules());
    }

    private record CachedModel(Instant lastModified, Model model) { }
    record ReadStats(long reads, long parses, long cacheHits) { }

    private static void set(XMLInputFactory factory, String property, Object value) {
        try { factory.setProperty(property, value); }
        catch (IllegalArgumentException ignored) { /* Unsupported hardening option is not fatal. */ }
    }

    private static boolean isDependencyField(String name) {
        return List.of("groupId", "artifactId", "version", "scope", "type", "classifier", "optional").contains(name);
    }

    private static String joined(Deque<String> path) { return "/" + String.join("/", path); }

    public record Model(Path pomPath, List<DependencyDefinition> dependencies, Map<String, PropertyDefinition> properties,
                 String parentGroupId, String parentArtifactId, String parentVersion, List<String> modules) {
        public Model {
            dependencies = List.copyOf(dependencies);
            properties = Map.copyOf(properties);
            modules = List.copyOf(modules);
        }

        List<DependencyDefinition> dependencies(VersionSource.SourceSection section, String libraryKey) {
            return dependencies.stream().filter(item -> item.section() == section && item.key().equals(libraryKey)).toList();
        }
    }

    public record DependencyDefinition(String groupId, String artifactId, String version, String scope,
                                String type, String classifier, VersionSource.SourceSection section,
                                int startLine, int versionLine, Boolean optional,
                                List<String> exclusions) {
        public DependencyDefinition(String groupId, String artifactId, String version, String scope,
                String type, String classifier, VersionSource.SourceSection section,
                int startLine, int versionLine) {
            this(groupId, artifactId, version, scope, type, classifier, section, startLine, versionLine,
                    false, List.of());
        }
        public DependencyDefinition {
            exclusions = List.copyOf(exclusions == null ? List.of() : exclusions);
            optional = optional == null ? Boolean.FALSE : optional;
        }
        public String key() { return groupId == null || artifactId == null ? "" : groupId + ":" + artifactId; }
    }

    public record PropertyDefinition(String name, String value, int line) { }

    private static final class MutableDependency {
        private final VersionSource.SourceSection section;
        private final int startLine;
        private final int depth;
        private String groupId;
        private String artifactId;
        private String version;
        private String scope;
        private String type;
        private String classifier;
        private boolean optional;
        private final List<String> exclusions = new ArrayList<>();
        private int versionLine;

        private MutableDependency(VersionSource.SourceSection section, int startLine, int depth) {
            this.section = section;
            this.startLine = startLine;
            this.depth = depth;
        }

        private void set(String field, String value) {
            switch (field) {
                case "groupId" -> groupId = value;
                case "artifactId" -> artifactId = value;
                case "version" -> version = value;
                case "scope" -> scope = value;
                case "type" -> type = value;
                case "classifier" -> classifier = value;
                case "optional" -> optional = Boolean.parseBoolean(value);
                default -> { }
            }
        }

        private DependencyDefinition toDefinition() {
            return new DependencyDefinition(groupId, artifactId, version, scope, type, classifier,
                    section, startLine, versionLine, optional, exclusions);
        }
    }
}
