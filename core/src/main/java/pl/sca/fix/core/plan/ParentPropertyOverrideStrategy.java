package pl.sca.fix.core.plan;

/** Selects where a local property override for an external property is written. */
public enum ParentPropertyOverrideStrategy {
    PROJECT,
    DEEPEST_COMMON_PARENT,
    DEEPEST_PARENT
}
