package pl.sca.fix.core.dotnet.model;

import java.nio.file.Path;
import java.util.Objects;

/** Exact source location that can be used by a future .NET editor. */
public record DotNetChangeLocation(Path file, String element, String propertyName, String condition) {
    public DotNetChangeLocation {
        file = Objects.requireNonNull(file, "file must not be null").normalize();
        if (file.isAbsolute() || file.startsWith("..")) throw new IllegalArgumentException("file must be relative");
        element = element == null || element.isBlank() ? null : element.trim();
        propertyName = propertyName == null || propertyName.isBlank() ? null : propertyName.trim();
        condition = condition == null || condition.isBlank() ? null : condition.trim();
    }
}
