package pl.sca.fix.core.dotnet.discovery;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Input for .NET project discovery. Selectors are repository-relative paths or glob patterns. */
public record DotNetDiscoveryRequest(Path repositoryRoot, List<String> selectors) {
    public DotNetDiscoveryRequest {
        repositoryRoot = Objects.requireNonNull(repositoryRoot, "repositoryRoot must not be null")
                .toAbsolutePath().normalize();
        selectors = selectors == null || selectors.isEmpty() ? List.of("*") : List.copyOf(selectors);
    }
}
