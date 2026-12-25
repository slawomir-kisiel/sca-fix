package pl.sca.fix.core.plan;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Collections;
import java.util.LinkedHashMap;

public record PlanItem(String itemId, PlanProject project, PlanArtifact artifact,
                       String currentVersion, String targetVersion, String strategy,
                       PlanFinding finding, String pomSha256, String baseCommitSha,
                       String status, List<PlanIssue> warnings, List<PlanIssue> errors,
                       Map<String, String> details, String errorMessage,
                       PlanArtifact vulnerableArtifact, PlanArtifact directRoot) {
    public PlanItem {
        warnings = List.copyOf(Objects.requireNonNullElse(warnings, List.of()));
        errors = List.copyOf(Objects.requireNonNullElse(errors, List.of()));
        details = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNullElse(details, Map.of())));
        errorMessage = errorMessage == null || errorMessage.isBlank() ? null : errorMessage;
        vulnerableArtifact = vulnerableArtifact == null ? artifact : vulnerableArtifact;
        // Older callers and plan files may not have root information. For a
        // direct occurrence the affected artifact is also the direct root.
        directRoot = directRoot == null ? artifact : directRoot;
    }

    /** Compatibility constructor used by existing producers without root metadata. */
    public PlanItem(String itemId, PlanProject project, PlanArtifact artifact,
                    String currentVersion, String targetVersion, String strategy,
                    PlanFinding finding, String pomSha256, String baseCommitSha,
                    String status, List<PlanIssue> warnings, List<PlanIssue> errors,
                    Map<String, String> details, String errorMessage,
                    PlanArtifact vulnerableArtifact) {
        this(itemId, project, artifact, currentVersion, targetVersion, strategy, finding,
                pomSha256, baseCommitSha, status, warnings, errors, details, errorMessage,
                vulnerableArtifact, artifact);
    }

    public PlanItem(String itemId, PlanProject project, PlanArtifact artifact,
                    String currentVersion, String targetVersion, String strategy,
                    PlanFinding finding, String pomSha256, String baseCommitSha,
                    String status, List<PlanIssue> warnings, List<PlanIssue> errors) {
        this(itemId, project, artifact, currentVersion, targetVersion, strategy, finding,
                pomSha256, baseCommitSha, status, warnings, errors, Map.of(), null, artifact, artifact);
    }

    public PlanItem(String itemId, PlanProject project, PlanArtifact artifact,
                    String currentVersion, String targetVersion, String strategy,
                    PlanFinding finding, String pomSha256, String baseCommitSha,
                    String status, List<PlanIssue> warnings, List<PlanIssue> errors,
                    Map<String, String> details) {
        this(itemId, project, artifact, currentVersion, targetVersion, strategy, finding,
                pomSha256, baseCommitSha, status, warnings, errors, details, null, artifact, artifact);
    }

    public PlanItem(String itemId, PlanProject project, PlanArtifact artifact,
                    String currentVersion, String targetVersion, String strategy,
                    PlanFinding finding, String pomSha256, String baseCommitSha,
                    String status, List<PlanIssue> warnings, List<PlanIssue> errors,
                    Map<String, String> details, String errorMessage) {
        this(itemId, project, artifact, currentVersion, targetVersion, strategy, finding,
                pomSha256, baseCommitSha, status, warnings, errors, details, errorMessage, artifact, artifact);
    }
}
