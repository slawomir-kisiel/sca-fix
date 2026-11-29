package pl.sca.fix.maven;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

/** Plans upgrades for versioned declarations in managed source POMs. */
@Mojo(name = "upgrade", defaultPhase = LifecyclePhase.VERIFY,
        requiresDependencyResolution = ResolutionScope.TEST, threadSafe = true)
public final class UpgradeMojo extends AbstractScaFixMojo {
    @Override public void execute() throws MojoExecutionException, MojoFailureException {
        execute("upgrade");
    }
}
