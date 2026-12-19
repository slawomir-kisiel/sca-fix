package pl.sca.fix.core.plan;

/** Strategies that can be selected by the new planning matrix. */
public enum PlanningStrategy {
    UPGRADE_PARENT,
    UPGRADE_EXT_PARENT,
    PARENT_PROPERTY_OVERRIDE,
    REMOVE_PROPERTY,
    PROPERTY,
    DIRECT_DEPENDENCY,
    DEPENDENCY_MANAGEMENT,
    REMOVE_VERSION,
    REMOVE_DEPENDENCY_MANAGEMENT,
    CVE_OVERRIDE
}
