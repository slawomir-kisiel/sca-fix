package pl.sca.fix.core.dotnet.validation;

import java.time.Duration;

public record DotNetValidationResult(String project, String operation, boolean success,
                                     int exitCode, String stdout, String stderr, Duration duration) { }
