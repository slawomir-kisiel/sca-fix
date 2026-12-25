package pl.sca.fix.core.plan;

/** GroupId and artifactId without a version. */
public record Coordinate(String groupId, String artifactId) {
    public Coordinate {
        groupId = groupId == null ? "" : groupId.trim();
        artifactId = artifactId == null ? "" : artifactId.trim();
    }

    /** Parses a GA or GAV string and ignores the optional version suffix. */
    public static Coordinate parse(String value) {
        if (value == null || value.isBlank()) return new Coordinate("", "");
        int separator = value.indexOf(':');
        if (separator <= 0) return new Coordinate(value, "");
        int end = value.indexOf(':', separator + 1);
        return new Coordinate(value.substring(0, separator),
                end < 0 ? value.substring(separator + 1) : value.substring(separator + 1, end));
    }

    public String key() { return groupId + ":" + artifactId; }

    public boolean isBlank() { return groupId.isBlank() || artifactId.isBlank(); }
}
