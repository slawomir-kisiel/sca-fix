package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import pl.sca.fix.core.maven.EffectivePom;
import pl.sca.fix.core.maven.MavenProjectStateProvider;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.report.VulnerableLibrary;

/** Resolves effective dependency versions back to source POM declarations and properties. */
public final class VersionSourceResolver {
    private static final Pattern SIMPLE_PROPERTY = Pattern.compile("^\\$\\{([^{}]+)}$");
    private static final Pattern COORDINATES = Pattern.compile("^([^:]+):([^:]+)(?::.*)?$");

    private final FileSystemPort files;
    private final PomSourceModelReader sourceReader;
    private final MavenProjectStateProvider projectStates;

    public VersionSourceResolver(FileSystemPort files) {
        this(files, new PomSourceModelReader(files), null);
    }

    VersionSourceResolver(FileSystemPort files, PomSourceModelReader sourceReader) {
        this(files, sourceReader, null);
    }

    public VersionSourceResolver(FileSystemPort files, MavenProjectStateProvider projectStates) {
        this(files, new PomSourceModelReader(files), projectStates);
    }

    private VersionSourceResolver(FileSystemPort files, PomSourceModelReader sourceReader,
            MavenProjectStateProvider projectStates) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.sourceReader = Objects.requireNonNull(sourceReader, "sourceReader must not be null");
        this.projectStates = projectStates;
    }

    void clearSourceCache() {
        if (projectStates != null) projectStates.clearSourceCache();
        else sourceReader.clearCache();
    }

    /**
     * Resolves the physical source of the version used for a library in one project.
     *
     * <p>The method first selects the effective dependency or dependency-management
     * entry, then follows its {@code versionLocation} to the source POM. The source
     * declaration is matched by GA and location, with a controlled fallback for a
     * dependency whose version is inherited from dependency management. If the
     * declaration uses a simple property, the property is resolved separately and
     * its physical definition is returned as part of the result.</p>
     *
     * <p>No source POM is modified here. The result only describes provenance,
     * editability and possible resolution problems for the caller.</p>
     */
    public VersionSource resolve(VulnerableLibrary library, PlanningProject analyzedProject,
                                 List<PlanningProject> projects, Path repository) {
        Objects.requireNonNull(library, "library must not be null");
        Objects.requireNonNull(analyzedProject, "analyzedProject must not be null");
        Path root = repository.toAbsolutePath().normalize();
        String key = library.groupId() + ":" + library.artifactId();

        // Prefer the effective dependency. It represents the dependency selected
        // by Maven for the analyzed project.
        EffectivePom.Dependency effectiveDependency = analyzedProject.effectivePom().dependencies().stream()
                .filter(item -> item.key().equals(key)).findFirst().orElse(null);
        VersionSource.SourceSection effectiveSection = VersionSource.SourceSection.DEPENDENCIES;

        // If the dependency is not present in the effective dependencies, look for
        // the effective management entry that supplies its version.
        if (effectiveDependency == null) {
            effectiveDependency = analyzedProject.effectivePom().dependencyManagement().stream()
                    .filter(item -> item.key().equals(key)).findFirst().orElse(null);
            effectiveSection = VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
        }
        if (effectiveDependency == null) {
            return unresolved(key, library.version(), VersionSource.SourceSection.TRANSITIVE,
                    "DEPENDENCY_NOT_DECLARED_IN_PROJECT");
        }

        // versionLocation identifies the POM that supplied the effective version;
        // it does not by itself identify a property used by that version.
        EffectivePom.VersionLocation location = effectiveDependency.versionLocation();
        String origin = location == null ? null : location.artifact();
        String originGav = coordinates(origin);
        SourcePom source = locateSourcePom(originGav, analyzedProject, projects, root);
        if (source.path() == null) {
            // The source is external or unavailable locally. We can still report
            // the expression and its property, but the declaration is not editable.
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
            // Read only the source POM selected by versionLocation. All subsequent
            // matching is restricted to this POM and the effective section.
            PomSourceModelReader.Model model = sourceModel(source.path());
            VersionSource.SourceSection effectiveSourceSection = effectiveSection;
            VersionSource.SourceSection sourceSection = effectiveSection;
            List<PomSourceModelReader.DependencyDefinition> definitions = model.dependencies()
                    .stream().filter(item -> item.section() == effectiveSourceSection)
                    .filter(item -> item.key().equals(key) && item.version() != null).toList();
            DeclarationResolution declaration = selectDefinition(definitions,
                    location == null ? null : location.line());
            PomSourceModelReader.DependencyDefinition definition = declaration.definition();

            // A direct dependency may inherit its version from dependencyManagement.
            // In that case the effective dependency still carries provenance of the
            // management declaration, but the source POM's <dependencies> entry has
            // no <version> and therefore cannot be selected above.
            if (definition == null && declaration.status() == DeclarationStatus.NOT_FOUND
                    && effectiveSection == VersionSource.SourceSection.DEPENDENCIES) {
                List<PomSourceModelReader.DependencyDefinition> managedDefinitions = model.dependencies()
                        .stream().filter(item -> item.section() == VersionSource.SourceSection.DEPENDENCY_MANAGEMENT)
                        .filter(item -> item.key().equals(key) && item.version() != null).toList();
                declaration = selectDefinition(managedDefinitions, location == null ? null : location.line());
                definition = declaration.definition();
                if (definition != null) sourceSection = VersionSource.SourceSection.DEPENDENCY_MANAGEMENT;
            }
            if (definition == null) {
                // Never choose an arbitrary declaration when the source is missing
                // or ambiguous; the caller must use a controlled fallback instead.
                return unresolved(key, effectiveDependency.version(), effectiveSection,
                        declaration.status() == DeclarationStatus.AMBIGUOUS
                                ? "SOURCE_DECLARATION_AMBIGUOUS" : "SOURCE_DECLARATION_NOT_FOUND");
            }
            String expression = definition.version();
            // The property location is resolved independently from versionLocation:
            // the latter points to <version>, while the property may be inherited
            // from another source POM.
            String property = propertyName(expression, effectiveDependency.versionProperty());
            PropertySource propertySource = property == null ? null
                    : locateProperty(property, analyzedProject, projects, root);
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
                    matching.projectId(), coordinates(matching.effectivePom()),
                    isSelectedProject(matching.pomPath(), projects));
        }
        if (origin == null || coordinates(analyzed.effectivePom()).equals(origin)) {
            return new SourcePom(analyzed.pomPath().toAbsolutePath().normalize(), analyzed.projectId(),
                    coordinates(analyzed.effectivePom()), isSelectedProject(analyzed.pomPath(), projects));
        }
        for (EffectivePom.PomSource pom : analyzed.effectivePom().pomChain()) {
            if (!coordinates(pom.groupId(), pom.artifactId()).equals(origin)) continue;
            if (pom.local() && pom.pomPath() != null) {
                Path path = repository.resolve(pom.pomPath()).normalize();
                if (path.startsWith(repository) && files.exists(path))
                    return new SourcePom(path, pom.groupId() + ":" + pom.artifactId(), origin,
                            isSelectedProject(path, projects));
            }
            Path externalPom = externalPomPath(pom);
            if (!pom.local() && externalPom != null && files.exists(externalPom))
                return new SourcePom(externalPom, origin, origin, false);
            return new SourcePom(null, origin, origin, false);
        }
        SourcePom traversed = locateSourcePomByParentDeclarations(origin, analyzed, localProjects, repository);
        if (traversed != null) return traversed;
        return new SourcePom(null, origin, origin, false);
    }

    /**
     * Resolves a source POM from the physical parent declarations when the
     * effective-POM cache does not contain the complete parent chain.
     */
    private SourcePom locateSourcePomByParentDeclarations(String origin, PlanningProject analyzed,
            List<PlanningProject> projects, Path repository) {
        if (projectStates != null && origin != null) {
            Coordinate coordinate = Coordinate.parse(origin);
            if (coordinate.isBlank()) return null;
            Path parent = projectStates.findParentPom(analyzed.pomPath(), repository,
                    coordinate.groupId(), coordinate.artifactId());
            if (parent != null) {
                return new SourcePom(parent, origin, origin, isSelectedProject(parent, projects));
            }
        }
        Path currentPath = analyzed.pomPath().toAbsolutePath().normalize();
        java.util.Set<Path> visited = new java.util.HashSet<>();
        while (currentPath != null && visited.add(currentPath)) {
            PomSourceModelReader.Model model;
            try {
                model = sourceModel(currentPath);
            } catch (RuntimeException failure) {
                return null;
            }
            if (model.parentGroupId() == null || model.parentArtifactId() == null
                    || model.parentVersion() == null) {
                return null;
            }
            String parentCoordinates = model.parentGroupId() + ":" + model.parentArtifactId();
            PlanningProject localParent = projects.stream()
                    .filter(project -> parentCoordinates.equals(coordinates(project.effectivePom())))
                    .findFirst().orElse(null);
            Path parentPath;
            boolean local;
            String projectId;
            if (localParent != null) {
                parentPath = localParent.pomPath().toAbsolutePath().normalize();
                local = true;
                projectId = localParent.projectId();
            } else {
                parentPath = externalPomPath(new EffectivePom.PomSource(model.parentGroupId(),
                        model.parentArtifactId(), model.parentVersion(), null, null, null, false));
                local = false;
                projectId = parentCoordinates;
            }
            if (parentCoordinates.equals(origin) && parentPath != null && files.exists(parentPath)) {
                return new SourcePom(parentPath, projectId, parentCoordinates, local
                        && isSelectedProject(parentPath, projects));
            }
            if (parentPath == null || !files.exists(parentPath)) return null;
            currentPath = parentPath;
        }
        return null;
    }

    /**
     * Resolves a property through its effective-POM location, never by scanning
     * unrelated POMs from the inheritance chain.
     */
    private PropertySource locateProperty(String property, PlanningProject analyzed,
                                          List<PlanningProject> projects, Path repository) {
        EffectivePom.Property effectiveProperty = analyzed.effectivePom().properties().get(property);
        EffectivePom.VersionLocation location = effectiveProperty == null
                ? null : effectiveProperty.location();
        String owner = location == null ? null : coordinates(location.artifact());
        if (owner == null) return null;

        SourcePom source = locateSourcePom(owner, analyzed, projects, repository);
        if (source.path() == null || !files.exists(source.path())) return null;
        PomSourceModelReader.PropertyDefinition definition = sourceModel(source.path())
                .properties().get(property);
        if (definition == null) return null;
        Path path = source.path().toAbsolutePath().normalize();
        return new PropertySource(path, definition.value(), definition.line(), isSelectedProject(path, projects));
    }

    private PomSourceModelReader.Model sourceModel(Path path) {
        return projectStates == null ? sourceReader.read(path) : projectStates.sourceModel(path);
    }

    private static boolean isSelectedProject(Path pomPath, List<PlanningProject> projects) {
        if (pomPath == null || projects == null) return false;
        Path normalized = pomPath.toAbsolutePath().normalize();
        return projects.stream().anyMatch(project -> project.editable()
                && normalized.equals(project.pomPath().toAbsolutePath().normalize()));
    }

    private static Path externalPomPath(EffectivePom.PomSource pom) {
        Path localRepository = Path.of(System.getProperty("maven.repo.local",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
        String groupPath = pom.groupId().replace('.', java.io.File.separatorChar);
        return localRepository.resolve(groupPath).resolve(pom.artifactId()).resolve(pom.version())
                .resolve(pom.artifactId() + "-" + pom.version() + ".pom").toAbsolutePath().normalize();
    }

    /** Resolves one source declaration without guessing when the source is ambiguous. */
    static DeclarationResolution selectDefinition(List<PomSourceModelReader.DependencyDefinition> definitions,
            Integer sourceLine) {
        if (definitions == null || definitions.isEmpty()) {
            return new DeclarationResolution(DeclarationStatus.NOT_FOUND, null);
        }
        if (sourceLine != null) {
            List<PomSourceModelReader.DependencyDefinition> exact = definitions.stream()
                    .filter(item -> item.versionLine() == sourceLine || item.startLine() == sourceLine).toList();
            if (exact.size() == 1) {
                return new DeclarationResolution(DeclarationStatus.MATCHED, exact.get(0));
            }
            if (exact.size() > 1) {
                return new DeclarationResolution(DeclarationStatus.AMBIGUOUS, null);
            }
            return definitions.size() == 1
                    ? new DeclarationResolution(DeclarationStatus.MATCHED, definitions.get(0))
                    : new DeclarationResolution(DeclarationStatus.AMBIGUOUS, null);
        }
        return definitions.size() == 1
                ? new DeclarationResolution(DeclarationStatus.MATCHED, definitions.get(0))
                : new DeclarationResolution(DeclarationStatus.AMBIGUOUS, null);
    }

    enum DeclarationStatus { MATCHED, NOT_FOUND, AMBIGUOUS }

    record DeclarationResolution(DeclarationStatus status,
            PomSourceModelReader.DependencyDefinition definition) { }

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
