package pl.sca.fix.cli;

import java.time.Clock;
import java.util.Objects;
import java.util.function.Consumer;
import pl.sca.fix.core.git.GitProcessAdapter;
import pl.sca.fix.core.maven.NioFileSystemAdapter;
import pl.sca.fix.core.maven.SystemProcessRunner;
import pl.sca.fix.core.pipeline.ScaFixPipeline;
import pl.sca.fix.core.workspace.FileWorkspaceStore;
import pl.sca.fix.core.workspace.WorkspaceStateJsonCodec;

/** Creates the production pipeline used by CLI front ends that embed the CLI runtime. */
public final class CliPipelineFactory {
    private CliPipelineFactory() { }

    public static CliPipelineRunner create(CliConfiguration configuration, Consumer<String> output) {
        Objects.requireNonNull(configuration, "configuration must not be null");
        SystemProcessRunner processes = new SystemProcessRunner(configuration.verbose());
        NioFileSystemAdapter files = new NioFileSystemAdapter();
        FileWorkspaceStore store = new FileWorkspaceStore(configuration.workspaceRoot(), files,
                new WorkspaceStateJsonCodec());
        CliRuntimeStageExecutor executor = new CliRuntimeStageExecutor(configuration, processes);
        ScaFixPipeline pipeline = new ScaFixPipeline(store, executor,
                new GitProcessAdapter(processes), Clock.systemUTC(),
                configuration.verbose() ? exception -> exception.printStackTrace(System.err) : exception -> { });
        return new CliPipelineRunner(pipeline, output);
    }
}
