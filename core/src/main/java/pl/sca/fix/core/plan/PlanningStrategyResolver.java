package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pl.sca.fix.core.report.VulnerableLibrary;

/** Pure strategy-matrix resolver. Maven, filesystem and recommendation work is supplied by the caller. */
public final class PlanningStrategyResolver {
    public StrategyResolution resolve(PlanningCandidate candidate, PlanningStrategyContext context) {
        if (candidate == null || context == null)
            return StrategyResolution.warning("INVALID_STRATEGY_CONTEXT", "candidate and context are required");
        VersionSource source = candidate.source();
        boolean unresolvedTransitive = source.section() == VersionSource.SourceSection.TRANSITIVE
                && "DEPENDENCY_NOT_DECLARED_IN_PROJECT".equals(source.issue());
        if (!source.resolved() && !unresolvedTransitive)
            return warning("VERSION_SOURCE_UNRESOLVED", source, "reason=" + source.issue());
        if (source.section() == VersionSource.SourceSection.UNKNOWN)
            return warning("VERSION_SOURCE_UNRESOLVED", source, "reason=UNKNOWN_SOURCE_SECTION");

        List<PlanIssue> warnings = new ArrayList<>();
        PlanningStrategy strategy;
        PlanningProject target;
        String currentVersion = candidate.currentVersion();
        String targetVersion = candidate.targetVersion();
        String artifactGroup = candidate.library().groupId();
        String artifactName = candidate.library().artifactId();
        String targetElementOverride = null;
        boolean removeShadowedProperty = false;

        if (context.parentUpgrade() != null) {
            PlanningStrategyContext.ParentUpgrade upgrade = context.parentUpgrade();
            if (upgrade.editProject() == null || blank(upgrade.groupId()) || blank(upgrade.artifactId())
                    || blank(upgrade.currentVersion()) || (!upgrade.managedExternal() && blank(upgrade.targetVersion()))
                    || blank(upgrade.targetElement()))
                return warning("INVALID_PARENT_UPGRADE", source,
                        "external source has an incomplete parent recommendation");
            strategy = upgrade.managedExternal() ? PlanningStrategy.UPGRADE_EXT_PARENT : PlanningStrategy.UPGRADE_PARENT;
            target = upgrade.editProject();
            artifactGroup = upgrade.groupId();
            artifactName = upgrade.artifactId();
            currentVersion = upgrade.currentVersion();
            targetVersion = upgrade.targetVersion();
            targetElementOverride = upgrade.targetElement();
        } else if (source.propertyName() != null) {
            if (context.propertyOwnership() == PlanningStrategyContext.VersionSourceOwnership.FOREIGN_PROJECT
                    || context.declarationOwnership() == PlanningStrategyContext.VersionSourceOwnership.FOREIGN_PROJECT) {
                strategy = PlanningStrategy.CVE_OVERRIDE;
                target = overrideTarget(candidate, context);
            } else if (context.conflictingPropertyId()) {
                strategy = PlanningStrategy.CVE_OVERRIDE;
                target = overrideTarget(candidate, context);
                warnings.add(new PlanIssue("PROPERTY_ID_CONFLICT", "property=" + source.propertyName()
                        + " does not identify the same groupId:artifactId in project=" + candidate.project().projectId()));
            } else if (context.matchingParentPropertyProject() != null) {
                strategy = PlanningStrategy.PROPERTY;
                target = context.matchingParentPropertyProject();
                removeShadowedProperty = true;
            } else if (context.matchingExternalParentProperty()
                    || context.propertyOwnership() == PlanningStrategyContext.VersionSourceOwnership.EXTERNAL_PARENT
                    || context.propertyOwnership() == PlanningStrategyContext.VersionSourceOwnership.UNSELECTED_LOCAL_PARENT) {
                strategy = PlanningStrategy.PARENT_PROPERTY_OVERRIDE;
                target = overrideTarget(candidate, context);
            } else if (context.propertyOwnership() == PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT
                    || context.propertyOwnership() == PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY) {
                strategy = PlanningStrategy.PROPERTY;
                target = context.propertyProject();
            } else {
                return warning("VERSION_SOURCE_UNRESOLVED", source,
                        "property=" + source.propertyName() + " has no editable property definition");
            }
            if (target == null) return warning("SOURCE_PROJECT_NOT_FOUND", source,
                    "property=" + source.propertyName() + " target project could not be resolved");
            currentVersion = source.propertyValue() == null ? candidate.currentVersion() : source.propertyValue();
        } else {
            switch (source.section()) {
                case DEPENDENCIES -> {
                    if (local(context.declarationOwnership())) {
                        strategy = PlanningStrategy.DIRECT_DEPENDENCY;
                        target = context.declarationProject();
                    } else {
                        strategy = PlanningStrategy.CVE_OVERRIDE;
                        target = overrideTarget(candidate, context);
                    }
                }
                case DEPENDENCY_MANAGEMENT -> {
                    if (local(context.declarationOwnership())) {
                        strategy = PlanningStrategy.DEPENDENCY_MANAGEMENT;
                        target = context.declarationProject();
                    } else {
                        strategy = PlanningStrategy.CVE_OVERRIDE;
                        target = overrideTarget(candidate, context);
                    }
                }
                case TRANSITIVE -> {
                    strategy = PlanningStrategy.CVE_OVERRIDE;
                    target = overrideTarget(candidate, context);
                }
                default -> { return warning("VERSION_SOURCE_UNRESOLVED", source, "reason=UNSUPPORTED_SOURCE_SECTION"); }
            }
            if (target == null) return warning("SOURCE_PROJECT_NOT_FOUND", source,
                    "declaration project could not be resolved");
        }

        if (strategy == PlanningStrategy.CVE_OVERRIDE) {
            currentVersion = candidate.currentVersion();
            targetVersion = candidate.cveOverrideTargetVersion();
            if (targetVersion == null) return warning("NO_VERSION_RECOMMENDATION", source,
                    "updateLevel=CVE_OVERRIDE has no safe target version");
        }
        List<StrategyDecision> decisions = new ArrayList<>();
        Map<String, String> detail = details(candidate, source, context);
        if ((strategy == PlanningStrategy.UPGRADE_PARENT || strategy == PlanningStrategy.UPGRADE_EXT_PARENT)
                && context.parentUpgrade() != null
                && context.parentUpgrade().editCurrentExpression() != null) {
            detail.put("editCurrentExpression", context.parentUpgrade().editCurrentExpression());
            if ("BOM".equals(context.parentUpgrade().editKind())) {
                detail.put("editKind", "BOM");
                detail.put("upgradeKind", "BOM");
                detail.put("targetElement", context.parentUpgrade().targetElement());
                detail.put("editMode", context.parentUpgrade().propertyName() == null
                        ? "IMPORT_VERSION" : "PROPERTY");
                detail.put("importVersionExpression", context.parentUpgrade().propertyName() == null
                        ? context.parentUpgrade().editCurrentExpression()
                        : "${" + context.parentUpgrade().propertyName() + "}");
                detail.put("importPropertyName", context.parentUpgrade().propertyName() == null
                        ? "" : context.parentUpgrade().propertyName());
            }
            if (context.parentUpgrade().propertyName() != null)
                detail.put("editPropertyName", context.parentUpgrade().propertyName());
        }
        decisions.add(decision(strategy, candidate, source, target, artifactGroup, artifactName,
                currentVersion, targetVersion, targetElementOverride, detail, warnings));
        if (removeShadowedProperty) {
            Map<String, String> removeDetails = new LinkedHashMap<>(detail);
            removeDetails.put("removeProperty", source.propertyName());
            decisions.add(decision(PlanningStrategy.REMOVE_PROPERTY, candidate, source, candidate.project(),
                    artifactGroup, artifactName, context.shadowedPropertyValue() == null
                            ? currentVersion : context.shadowedPropertyValue(), targetVersion, null, removeDetails, List.of()));
        }
        return new StrategyResolution(decisions, warnings, List.of());
    }

    private static StrategyDecision decision(PlanningStrategy strategy, PlanningCandidate candidate,
            VersionSource source, PlanningProject target, String groupId, String artifactId,
            String currentVersion, String targetVersion, String targetElementOverride,
            Map<String, String> details, List<PlanIssue> warnings) {
        List<String> affectedLibraries = candidate.affectedLibraries().isEmpty()
                ? List.of(candidate.library().groupId() + ":" + candidate.library().artifactId() + ":"
                        + candidate.currentVersion()) : candidate.affectedLibraries();
        List<String> cves = candidate.library().cve().stream().distinct().sorted().toList();
        String propertyName = strategy == PlanningStrategy.CVE_OVERRIDE
                ? overrideProperty(candidate.library())
                : (strategy == PlanningStrategy.UPGRADE_PARENT || strategy == PlanningStrategy.UPGRADE_EXT_PARENT)
                        && details.get("editPropertyName") != null
                        ? details.get("editPropertyName") : source.propertyName();
        List<String> targetElements = targetElementOverride == null
                ? targetElements(strategy, propertyName) : List.of(targetElementOverride);
        return new StrategyDecision(strategy, target, new PlanArtifact(groupId, artifactId), currentVersion,
                targetVersion, targetElements, propertyName, source.section(), affectedLibraries, cves,
                candidate.occurrences(), details, warnings);
    }

    private static List<String> targetElements(PlanningStrategy strategy, String propertyName) {
        return switch (strategy) {
            case DIRECT_DEPENDENCY -> List.of("/project/dependencies/dependency/version");
            case DEPENDENCY_MANAGEMENT -> List.of("/project/dependencyManagement/dependencies/dependency/version");
            case REMOVE_VERSION -> List.of("/project/dependencies/dependency/version");
            case REMOVE_DEPENDENCY_MANAGEMENT -> List.of("/project/dependencyManagement/dependencies/dependency");
            case PROPERTY, PARENT_PROPERTY_OVERRIDE, REMOVE_PROPERTY ->
                    List.of("/project/properties/" + propertyName);
            case CVE_OVERRIDE -> List.of("/project/dependencyManagement/dependencies/dependency",
                    "/project/properties/" + propertyName);
            case UPGRADE_PARENT -> List.of("/project/parent/version");
            case UPGRADE_EXT_PARENT -> List.of("/project/parent/version");
        };
    }

    private static Map<String, String> details(PlanningCandidate candidate, VersionSource source,
                                                PlanningStrategyContext context) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("sourceSection", source.section().name());
        if (source.sourceCoordinates() != null) details.put("sourceCoordinates", source.sourceCoordinates());
        if (source.sourcePomRelativePath() != null) details.put("sourcePomPath", source.sourcePomRelativePath());
        if (source.propertyName() != null) details.put("propertyName", source.propertyName());
        if (source.versionExpression() != null) details.put("versionExpression", source.versionExpression());
        details.put("affectedLibraries", String.join(",", affectedLibraries(candidate)));
        List<String> cves = candidate.library().cve().stream().distinct().sorted().toList();
        if (!cves.isEmpty()) details.put("affectedCves", String.join(",", cves));
        List<String> occurrences = candidate.occurrences().stream().map(item -> item.pathId()).distinct().sorted().toList();
        if (!occurrences.isEmpty()) details.put("occurrencePaths", String.join(",", occurrences));
        details.put("sourceOwnership", context.declarationOwnership().name());
        details.put("propertyOwnership", context.propertyOwnership().name());
        return details;
    }

    private static List<String> affectedLibraries(PlanningCandidate candidate) {
        if (!candidate.affectedLibraries().isEmpty()) return candidate.affectedLibraries().stream().sorted().toList();
        VulnerableLibrary library = candidate.library();
        return List.of(library.groupId() + ":" + library.artifactId() + ":" + candidate.currentVersion());
    }

    private static String overrideProperty(VulnerableLibrary library) {
        return "cve-override." + library.groupId() + "." + library.artifactId();
    }

    private static boolean local(PlanningStrategyContext.VersionSourceOwnership ownership) {
        return ownership == PlanningStrategyContext.VersionSourceOwnership.ANALYZED_PROJECT
                || ownership == PlanningStrategyContext.VersionSourceOwnership.LOCAL_REPOSITORY;
    }

    private static PlanningProject overrideTarget(PlanningCandidate candidate, PlanningStrategyContext context) {
        if ((context.parentPropertyOverrideStrategy() == ParentPropertyOverrideStrategy.DEEPEST_COMMON_PARENT
                || context.parentPropertyOverrideStrategy() == ParentPropertyOverrideStrategy.DEEPEST_PARENT)
                && context.deepestCommonParentProject() != null) return context.deepestCommonParentProject();
        return candidate.project();
    }

    private static StrategyResolution warning(String reason, VersionSource source, String detail) {
        return StrategyResolution.warning(reason, "library=" + source.libraryKey() + " " + detail);
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
