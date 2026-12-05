package pl.sca.fix.core.dotnet.evaluation;

/** Port for the controlled MSBuild diagnostic invocation. */
public interface DotNetMsBuildPort {
    String evaluate(DotNetEvaluationRequest request);
}
