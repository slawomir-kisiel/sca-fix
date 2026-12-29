package pl.sca.fix.core.plan;

import java.nio.file.Path;
import pl.sca.fix.core.maven.EffectivePom;

public sealed interface StrategyAttempt
        permits DirectDependencyStrategyAttempt,
                PropertyStrategyAttempt,
                DependencyManagementStrategyAttempt,
                UpgradeParentStrategyAttempt,
                ParentPropertyOverrideStrategyAttempt,
                CveOverrideStrategyAttempt {
    String projectId();
    String targetVersion();

    PomEditRequest toPomEditRequest(Path pomPath, EffectivePom effectivePom, String expectedSha256);

    String changeKey();

    StrategyAttemptDescription describe(EffectivePom effectivePom);
}
