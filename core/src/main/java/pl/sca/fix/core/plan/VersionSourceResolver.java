package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.report.VulnerableLibrary;

/** Resolves effective dependency versions back to source POM declarations and properties. */
public final class VersionSourceResolver {
    private static final Pattern SIMPLE_PROPERTY = Pattern.compile("^\\$\\{([^{}]+)}$");
    private static final Pattern COORDINATES = Pattern.compile("^([^:]+):([^:]+)(?::.*)?$");

    private final FileSystemPort files;
    private final PomSourceModelReader sourceReader;

    public VersionSourceResolver(FileSystemPort files) {
        this(files, new PomSourceModelReader(files));
    }

    VersionSourceResolver(FileSystemPort files, PomSourceModelReader sourceReader) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.sourceReader = Objects.requireNonNull(sourceReader, "sourceReader must not be null");
    }

    void clearSourceCache() { sourceReader.clearCache(); }

    public VersionSource resolve(VulnerableLibrary library, PlanningProject analyzedProject,
                                 List<PlanningProject> projects, Path repository) {
        Objects.requireNonNull(library, "library must not be null");
        Objects.requireNonNull(analyzedProject, "analyzedProject must not be null");
        Path root = repository.toAbsolutePath().normalize();
        String key = library.groupId() + ":" + library.artifactId();
        EffectivePom.Dependency effectiveDependency = analyzedProject.effectivePom().dependencies().stream()
                .filter(item -> item.key().equals(key)).findFirst().orElse(null);
        VersionSource.SourceSection effectiveSection = VersionSource.SourceSection.DEPENDENCIES;
        if (effectiveDependency == null) {
            effectiveDependency = analyzedProject.effectivePom().dependencyManagement().stream()
                    .filter(item -> item.key().equals(key)).findFirst().orElse(null);
            effectiveSection = VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
        }
        if (effectiveDependency == null) {
            return unresolved(key, library.version(), VersionSource.SourceSection.TRANSITIVE,
                    "DEPENDENCY_NOT_DECLARED_IN_PROJECT");
        }

        EffectivePom.VersionLocation location = effectiveDependency.versionLocation();
        String origin = location == null ? null : location.artifact();
        String originGav = coordinates(origin);
        SourcePom source = locateSourcePom(originGav, analyzedProject, projects, root);
        if (source.path() == null) {
            String expression = versionExpression(effectiveDependency);
            String property = propertyName(expression, effectiveDependency.versionProperty());
            VersionSource.Status status = unsupported(expression) ? VersionSource.Status.UNSUPPORTED_EXPRESSION
                    : VersionSource.Status.RESOLVED;
            return new VersionSource(key, effectiveDependency.version(), effectiveSection,
                    originGav, source.projectId(), null, null, location == null ? null : location.line(),
                    expression, property, null, null, null, false, status,
                    status == VersionSource.Status.RESOLVED ? null : "COMPLEX_VERSION_EXPRESSION", location);
        }

        try {
            PomSourceModelReader.Model model = sourceReader.read(source.path());
            VersionSource.SourceSection effectiveSourceSection = effectiveSection;
            VersionSource.SourceSection sourceSection = effectiveSection;
            List<PomSourceModelReader.DependencyDefinition> definitions = model.dependencies()
                    .stream().filter(item -> item.section() == effectiveSourceSection)
                    .filter(item -> item.key().equals(key) && item.version() != null).toList();
            PomSourceModelReader.DependencyDefinition definition = selectDefinition(definitions,
                    location == null ? null : location.line(), sourceSection);
            // A direct dependency may inherit its version from dependencyManagement.
            // In that case the effective dependency still carries provenance of the
            // management declaration, but the source POM's <dependencies> entry has
            // no <version> and therefore cannot be selected above.
            if (definition == null && effectiveSection == VersionSource.SourceSection.DEPENDENCIES) {
                List<PomSourceModelReader.DependencyDefinition> managedDefinitions = model.dependencies()
                        .stream().filter(item -> item.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT)
                        .filter(item -> item.key().equals(key) && item.version() != null).toList();
                definition = selectDefinition(managedDefinitions, location == null ? null : location.line(),
                        VersionSource.SourceSection.DEPENDENCY_MANAGEMENT);
                if (definition != null) sourceSection = VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
            }
            if (definition == null) {
                return unresolved(key, effectiveDependency.version(), effectiveSection,
                        definitions.isEmpty() ? "SOURCE_DECLARATION_NOT_FOUND" : "SOURCE_DECLARATION_AMBIGUOUS");
            }
            String expression = definition.version();
            String property = propertyName(expression, effectiveDependency.versionProperty());
            PropertySource propertySource = property == null ? null
                    : locateProperty(property, analyzedProject, projects, root, source);
            VersionSource.Status status = unsupported(expression) ? VersionSource.Status.UNSUPPORTED_EXPRESSION
                    : VersionSource.Status.RESOLVED;
            boolean editable = status == VersionSource.Status.RESOLVED && (property == null ? source.editable()
                    : propertySource != null && propertySource.editable());
            return new VersionSource(key, effectiveDependency.version(), sourceSection,
                    originGav == null ? source.coordinates() : originGav,
                    source.projectId(), source.path(), relative(root, source.path()),
                    definition.versionLine() > 0 ? definition.versionLine()
                            : location == null ? null : location.line(),
                    expression, property,
                    propertySource == null ? null : propertySource.value(),
                    propertySource == null ? null : propertySource.path(),
                    propertySource == null ? null : propertySource.line(), editable, status,
                    status == VersionSource.Status.RESOLVED ? null : "COMPLEX_VERSION_EXPRESSION", location);
        } catch (RuntimeException exception) {
            return unresolved(key, effectiveDependency.version(), effectiveSection,
                    "SOURCE_POM_READ_FAILED: " + safeMessage(exception));
        }
    }

    private SourcePom locateSourcePom(String origin, PlanningProject analyzed,
                                      List<PlanningProject> projects, Path repository) {
        List<PlanningProject> localProjects = projects == null ? List.of() : projects;
        if (origin != null) {
            PlanningProject matching = localProjects.stream()
                    .filter(project -> coordinates(project.effectivePom()).equals(origin))
                    .filter(PlanningProject::editable).findFirst().orElse(null);
            if (matching != null) return new SourcePom(matching.pomPath().toAbsolutePath().normalize(),
                    matching.projectId(), coordinates(matching.effectivePom()), true);
        }
        if (origin == null || coordinates(analyzed.effectivePom()).equals(origin)) {
            return new SourcePom(analyzed.pomPath().toAbsolutePath().normalize(), analyzed.projectId(),
                    coordinates(analyzed.effectivePom()), analyzed.editable());
        }
        for (EffectivePom.PomSource pom : analyzed.effectivePom().pomChain()) {
            if (!coordinates(pom.groupId(), pom.artifactId()).equals(origin)) continue;
            if (pom.local() && pom.pomPath() != null) {
                Path path = repository.resolve(pom.pomPath()).normalize();
                if (path.startsWith(repository) && files.exists(path))
                    return new SourcePom(path, pom.groupId() + ":" + pom.artifactId(), origin, true);
            }
            Path externalPom = externalPomPath(pom);
            if (!pom.local() && externalPom != null && files.exists(externalPom))
                return new SourcePom(externalPom, origin, origin, false);
            return new SourcePom(null, origin, origin, false);
        }
        return new SourcePom(null, origin, origin, false);
    }

    private PropertySource locateProperty(String property, PlanningProject analyzed,
                                          List<PlanningProject> projects, Path repository, SourcePom source) {
        Map<Path, String> chain = new LinkedHashMap<>();
        addPom(chain, analyzed.pomPath(), analyzed.projectId(), repository);
        for (EffectivePom.PomSource pom : analyzed.effectivePom().pomChain()) {
            if (pom.local() && pom.pomPath() != null) {
                Path path = repository.resolve(pom.pomPath()).normalize();
                if (path.startsWith(repository)) addPom(chain, path, pom.groupId() + ":" + pom.artifactId(), repository);
            } else {
                Path path = externalPomPath(pom);
                if (path != null && files.exists(path)) chain.putIfAbsent(path, pom.groupId() + ":" + pom.artifactId());
            }
        }
        if (source.path() != null) {
            Path path = source.path().toAbsolutePath().normalize();
            if (path.startsWith(repository)) addPom(chain, path, source.projectId(), repository);
            else if (files.exists(path)) chain.putIfAbsent(path, source.projectId());
        }
        if (projects != null) {
            projects.stream().filter(PlanningProject::editable)
                    .filter(project -> coordinates(project.effectivePom()).equals(source.coordinates()))
                    .forEach(project -> addPom(chain, project.pomPath(), project.projectId(), repository));
        }
        for (Map.Entry<Path, String> entry : chain.entrySet()) {
            if (!files.exists(entry.getKey())) continue;
            PomSourceModelReader.PropertyDefinition definition = sourceReader.read(entry.getKey())
                    .properties().get(property);
            if (definition != null) return new PropertySource(entry.getKey(), definition.value(), definition.line(),
                    entry.getKey().toAbsolutePath().normalize().startsWith(repository));
        }
        return null;
    }

    private void addPom(Map<Path, String> chain, Path path, String projectId, Path repository) {
        Path absolute = path.isAbsolute() ? path.normalize() : repository.resolve(path).normalize();
        if (absolute.startsWith(repository) && files.exists(absolute)) chain.putIfAbsent(absolute, projectId);
    }

    private static Path externalPomPath(EffectivePom.PomSource pom) {
        Path localRepository = Path.of(System.getProperty("maven.repo.local",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
        String groupPath = pom.groupId().replace('.', java.io.File.separatorChar);
        return localRepository.resolve(groupPath).resolve(pom.artifactId()).resolve(pom.version())
                .resolve(pom.artifactId() + "-" + pom.version() + ".pom").toAbsolutePath().normalize();
    }

    private static PomSourceModelReader.DependencyDefinition selectDefinition(
            List<PomSourceModelReader.DependencyDefinition> definitions, Integer sourceLine,
            VersionSource.SourceSection effectiveSection) {
        if (sourceLine != null) {
            List<PomSourceModelReader.DependencyDefinition> exact = definitions.stream()
                    .filter(item -> item.versionLine() == sourceLine || item.startLine() == sourceLine).toList();
            if (exact.size() == 1) return exact.get(0);
            if (exact.size() > 1) return null;
        }
        List<PomSourceModelReader.DependencyDefinition> sameSection = definitions.stream()
                .filter(item -> item.section() == effectiveSection).toList();
        if (sameSection.size() == 1) return sameSection.get(0);
        return definitions.size() == 1 ? definitions.get(0) : null;
    }

    private static String versionExpression(EffectivePom.Dependency dependency) {
        return dependency.versionProperty() == null ? dependency.version() : "${" + dependency.versionProperty() + "}";
    }

    private static String propertyName(String expression, String effectiveProperty) {
        if (expression == null) return effectiveProperty;
        Matcher matcher = SIMPLE_PROPERTY.matcher(expression.trim());
        return matcher.matches() ? matcher.group(1).trim() : null;
    }

    private static boolean unsupported(String expression) {
        return expression != null && expression.contains("${") && !SIMPLE_PROPERTY.matcher(expression.trim()).matches();
    }

    private static String coordinates(String value) {
        if (value == null) return null;
        Matcher matcher = COORDINATES.matcher(value.trim());
        return matcher.matches() ? matcher.group(1) + ":" + matcher.group(2) : null;
    }

    private static String coordinates(EffectivePom pom) { return coordinates(pom.groupId(), pom.artifactId()); }
    private static String coordinates(String groupId, String artifactId) { return groupId + ":" + artifactId; }

    private static String relative(Path root, Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        return absolute.startsWith(root) ? root.relativize(absolute).toString().replace('\\', '/') : null;
    }

    private static VersionSource unresolved(String key, String effectiveVersion,
                                            VersionSource.SourceSection section, String issue) {
        return new VersionSource(key, effectiveVersion, section, null, null, null, null,
                null, null, null, null, null, null, false, VersionSource.Status.UNRESOLVED, issue);
    }

    private static String safeMessage(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private record SourcePom(Path path, String projectId, String coordinates, boolean editable) { }
    private record PropertySource(Path path, String value, int line, boolean editable) { }
}
