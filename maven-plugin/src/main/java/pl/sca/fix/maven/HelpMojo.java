package pl.sca.fix.maven;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugins.annotations.Mojo;
import pl.sca.fix.cli.CliConfigurationPreview;

@Mojo(name = "help", threadSafe = true)
public final class HelpMojo extends AbstractMojo {
    @Override public void execute() {
        CliConfigurationPreview.printHelp();
    }
}
