package pl.sca.fix.maven;

import java.util.Locale;

public enum MavenPluginMode {
    NORMAL,
    QUIET,
    UP_TO_DATE;

    public static MavenPluginMode parse(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("mode is required");
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "normal" -> NORMAL;
            case "quiet" -> QUIET;
            case "up-to-date" -> UP_TO_DATE;
            default -> throw new IllegalArgumentException("Invalid SCA-fix mode: " + value
                    + " (expected normal, quiet or up-to-date)");
        };
    }
}
