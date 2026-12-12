package pl.sca.fix.core.plan;

public enum AmbiguousStrategy {
    SKIP, COMMON_SOURCE, ALL;

    public static AmbiguousStrategy parse(String value) {
        if (value == null || value.isBlank()) return ALL;
        return valueOf(value.trim().toUpperCase());
    }
}
