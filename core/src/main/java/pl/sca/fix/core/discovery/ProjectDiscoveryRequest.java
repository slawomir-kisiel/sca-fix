package pl.sca.fix.core.discovery;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Discovery input prepared by CLI or Maven Plugin adapter. */
public record ProjectDiscoveryRequest(Path repositoryRoot, List<String> selectors,
                                      List<String> folders, List<String> skipSelectors,
                                      List<String> skipFolders, boolean expandModules) {
    public ProjectDiscoveryRequest {
        repositoryRoot = Objects.requireNonNull(repositoryRoot, "repositoryRoot must not be null")
                .toAbsolutePath().normalize();
        selectors = selectors == null ? List.of() : List.copyOf(selectors);
        folders = folders == null ? List.of() : List.copyOf(folders);
        skipSelectors = skipSelectors == null ? List.of() : List.copyOf(skipSelectors);
        skipFolders = skipFolders == null ? List.of() : List.copyOf(skipFolders);
    }

    public static ProjectDiscoveryRequest cli(Path repositoryRoot, List<String> selectors) {
        return new ProjectDiscoveryRequest(repositoryRoot, selectors, List.of(), List.of(), List.of(), false);
    }

    public static ProjectDiscoveryRequest cli(Path repositoryRoot, List<String> selectors,
                                              List<String> folders, List<String> skipSelectors,
                                              List<String> skipFolders) {
        return new ProjectDiscoveryRequest(repositoryRoot, selectors, folders, skipSelectors, skipFolders, false);
    }

    public static ProjectDiscoveryRequest mavenPlugin(Path repositoryRoot, String currentProject) {
        return new ProjectDiscoveryRequest(repositoryRoot, List.of(currentProject), List.of(), List.of(), List.of(), true);
    }
}
