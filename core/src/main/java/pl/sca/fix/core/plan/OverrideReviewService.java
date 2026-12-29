package pl.sca.fix.core.plan;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import pl.sca.fix.core.maven.VersionCacheDocument;
import pl.sca.fix.core.maven.MavenProjectStateProvider;
import pl.sca.fix.core.port.FileSystemPort;
import pl.sca.fix.core.port.MavenPort;
import pl.sca.fix.core.report.ProjectTree;
import pl.sca.fix.core.report.UpdateLevel;

/** Domain service for the standalone OVERRIDE_REVIEW stage. */
public final class OverrideReviewService {
    private final PlanningOverrideReviewer reviewer;
    private final PlanningPlanAssembler assembler = new PlanningPlanAssembler();

    public OverrideReviewService(FileSystemPort files, MavenPort maven, Path probeDirectory) {
        this(files, maven, probeDirectory, null);
    }

    public OverrideReviewService(FileSystemPort files, MavenPort maven, Path probeDirectory,
            MavenProjectStateProvider projectStates) {
        reviewer = new PlanningOverrideReviewer(files, maven,
                probeDirectory.resolve("override-review"), projectStates);
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, Path repository,
            String commitSha, UpdateLevel updateLevel, UpdateLevelPatternRules patternRules,
            RejectPatternRules rejectRules, CustomUpdateLevelRules customRules,
            PlanningSourceTransaction transaction) {
        return reviewer.review(projects, trees, versions, repository, commitSha, updateLevel,
                patternRules, rejectRules, customRules, transaction);
    }

    public PlanningOverrideReviewResult review(List<PlanningProject> projects, List<ProjectTree> trees,
            Map<String, List<VersionCacheDocument.VersionEntry>> versions, Path repository,
            String commitSha, PipelineVersionPolicy policy, PlanningSourceTransaction transaction) {
        return reviewer.review(projects, trees, versions, repository, commitSha, policy, transaction);
    }

    public Set<String> versionKeysForReview(List<PlanningProject> projects, List<ProjectTree> trees) {
        return reviewer.versionKeysForReview(projects, trees);
    }

    /** Converts review decisions into the public plan without invoking report planning. */
    public AutomaticPlanningResult reviewOnly(PlanningOverrideReviewResult review, Path repository,
            String commitSha, UpdateLevel updateLevel) {
        return assembler.assemble(review == null ? List.of() : review.decisions(),
                review == null ? List.of() : review.warnings(),
                review == null ? List.of() : review.errors(), repository, commitSha, updateLevel,
                0, 0, 0, 0);
    }
}
