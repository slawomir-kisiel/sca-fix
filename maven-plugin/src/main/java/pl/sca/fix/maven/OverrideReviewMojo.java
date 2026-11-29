package pl.sca.fix.maven;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

@Mojo(name = "override-review", requiresDependencyResolution = ResolutionScope.TEST, threadSafe = false)
public final class OverrideReviewMojo extends AbstractScaFixMojo {
    @Override public void execute() throws MojoExecutionException, MojoFailureException {
        execute("override-review");
    }
}
