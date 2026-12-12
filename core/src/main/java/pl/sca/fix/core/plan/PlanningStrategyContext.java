package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.List;

/** Precomputed provenance and graph facts consumed by the pure strategy resolver. */
public record PlanningStrategyContext(
        Path repository,
        List<PlanningProject> projects,
        VersionSourceOwnership declarationOwnership,
        VersionSourceOwnership propertyOwnership,
        PlanningProject declarationProject,
        PlanningProject propertyProject,
        PlanningProject matchingParentPropertyProject,
        PlanningProject deepestCommonParentProject,
        boolean matchingExternalParentProperty,
        boolean conflictingPropertyId,
        String shadowedPropertyValue,
        ParentPropertyOverrideStrategy parentPropertyOverrideStrategy,
        ParentUpgrade parentUpgrade) {

    public PlanningStrategyContext {
        projects = List.copyOf(projects == null ? List.of() : projects);
        declarationOwnership = declarationOwnership == null ? VersionSourceOwnership.UNKNOWN : declarationOwnership;
        propertyOwnership = propertyOwnership == null ? VersionSourceOwnership.UNKNOWN : propertyOwnership;
        parentPropertyOverrideStrategy = parentPropertyOverrideStrategy == null
                ? ParentPropertyOverrideStrategy.DEEPEST_PARENT : parentPropertyOverrideStrategy;
    }

    public enum VersionSourceOwnership {
        ANALYZED_PROJECT,
        LOCAL_REPOSITORY,
        UNSELECTED_LOCAL_PARENT,
        EXTERNAL_PARENT,
        FOREIGN_PROJECT,
        TRANSITIVE,
        UNKNOWN
    }

    public PlanningStrategyContext withDeepestCommonParentProject(PlanningProject project) {
        return new PlanningStrategyContext(repository, projects, declarationOwnership, propertyOwnership,
                declarationProject, propertyProject, matchingParentPropertyProject, project,
                matchingExternalParentProperty, conflictingPropertyId, shadowedPropertyValue,
                parentPropertyOverrideStrategy, parentUpgrade);
    }

    /** A version-cache recommendation for the exact external source proven by effective-POM provenance. */
    public record ParentUpgrade(PlanningProject editProject, String groupId, String artifactId,
                                String currentVersion, String targetVersion, String sourceCoordinates,
                                String targetElement, String editCurrentExpression,
                                String editKind, String propertyName, boolean managedExternal) {
        public ParentUpgrade(PlanningProject editProject, String groupId, String artifactId,
                             String currentVersion, String targetVersion, String sourceCoordinates) {
            this(editProject, groupId, artifactId, currentVersion, targetVersion, sourceCoordinates,
                    "/project/parent/version", currentVersion, "PARENT", null, false);
        }
        public ParentUpgrade(PlanningProject editProject, String groupId, String artifactId,
                             String currentVersion, String targetVersion, String sourceCoordinates,
                             String targetElement) {
            this(editProject, groupId, artifactId, currentVersion, targetVersion, sourceCoordinates,
                    targetElement, currentVersion, "PARENT", null, false);
        }
        public ParentUpgrade(PlanningProject editProject, String groupId, String artifactId,
                             String currentVersion, String targetVersion, String sourceCoordinates,
                             String targetElement, String editCurrentExpression) {
            this(editProject, groupId, artifactId, currentVersion, targetVersion, sourceCoordinates,
                    targetElement, editCurrentExpression, "PARENT", null, false);
        }
        public ParentUpgrade(PlanningProject editProject, String groupId, String artifactId,
                             String currentVersion, String targetVersion, String sourceCoordinates,
                             String targetElement, String editCurrentExpression, String editKind,
                             String propertyName) {
            this(editProject, groupId, artifactId, currentVersion, targetVersion, sourceCoordinates,
                    targetElement, editCurrentExpression, editKind, propertyName, false);
        }

        public static ParentUpgrade managedExternal(PlanningProject editProject, String groupId,
                String artifactId, String currentVersion, String sourceCoordinates) {
            return new ParentUpgrade(editProject, groupId, artifactId, currentVersion, null,
                    sourceCoordinates, "/project/parent/version", currentVersion,
                    "EXTERNAL_PARENT", null, true);
        }
    }
}
