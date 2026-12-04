package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.Objects;
import pl.sca.fix.core.maven.EffectivePom;

/** Immutable provenance for the effective version and its editable source. */
public record VersionSource(String libraryKey, String effectiveVersion, SourceSection section,
                            String sourceCoordinates, String sourceProjectId, Path sourcePomPath,
                            String sourcePomRelativePath, Integer sourceLine, String versionExpression,
                            String propertyName, String propertyValue, Path propertyPomPath,
                            Integer propertyLine, boolean editable, Status status, String issue,
                            EffectivePom.VersionLocation versionLocation) {
    public VersionSource {
        libraryKey = required(libraryKey, "libraryKey");
        section = Objects.requireNonNull(section, "section");
        sourceCoordinates = blankToNull(sourceCoordinates);
        sourceProjectId = blankToNull(sourceProjectId);
        sourcePomRelativePath = blankToNull(sourcePomRelativePath);
        versionExpression = blankToNull(versionExpression);
        propertyName = blankToNull(propertyName);
        propertyValue = blankToNull(propertyValue);
        issue = blankToNull(issue);
        status = Objects.requireNonNull(status, "status");
        if (status != Status.RESOLVED && issue == null)
            throw new IllegalArgumentException("unresolved version source requires an issue");
        if (!editable && propertyPomPath != null && sourcePomPath == null)
            throw new IllegalArgumentException("property source cannot be editable without a source POM");
    }

    public VersionSource(String libraryKey, String effectiveVersion, SourceSection section,
                         String sourceCoordinates, String sourceProjectId, Path sourcePomPath,
                         String sourcePomRelativePath, Integer sourceLine, String versionExpression,
                         String propertyName, String propertyValue, Path propertyPomPath,
                         Integer propertyLine, boolean editable, Status status, String issue) {
        this(libraryKey, effectiveVersion, section, sourceCoordinates, sourceProjectId, sourcePomPath,
                sourcePomRelativePath, sourceLine, versionExpression, propertyName, propertyValue,
                propertyPomPath, propertyLine, editable, status, issue,
                sourceCoordinates == null && sourceLine == null
                        ? null : new EffectivePom.VersionLocation(sourceCoordinates, sourceLine));
    }

    public boolean resolved() { return status == Status.RESOLVED; }

    /** Stable key for the physical property definition that controls this dependency. */
    public String physicalPropertyKey() {
        if (propertyName == null) return null;
        String location = propertyPomPath == null ? "origin:" + sourceCoordinates
                : propertyPomPath.toAbsolutePath().normalize().toString();
        return location + "|" + propertyName;
    }

    private static String required(String value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        String normalized = value.trim();
        if (normalized.isEmpty()) throw new IllegalArgumentException(field + " must not be blank");
        return normalized;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public enum SourceSection { DEPENDENCIES, DEPENDENCY_MANAGEMENT, TRANSITIVE, UNKNOWN }
    public enum Status { RESOLVED, UNRESOLVED, UNSUPPORTED_EXPRESSION }
}
