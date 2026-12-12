package pl.sca.fix.core.port;

/** Push policy selected by the user. */
public enum GitPushMode {
    NO_FORCE,
    FORCE,
    FORCE_WITH_LEASE;

    public static GitPushMode parse(String value) {
        if (value == null || value.isBlank()) return null;
        return switch (value.trim().toLowerCase()) {
            case "no-force" -> NO_FORCE;
            case "force" -> FORCE;
            case "force-with-lease" -> FORCE_WITH_LEASE;
            default -> throw new IllegalArgumentException("Unsupported push mode: " + value);
        };
    }
}
